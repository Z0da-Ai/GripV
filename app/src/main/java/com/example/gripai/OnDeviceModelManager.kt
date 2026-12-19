package com.example.gripai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "GripOnDeviceLM"

data class OnDeviceModelSpec(
    val id: String,
    val displayLabel: String,
    val fileName: String,
    val downloadUrl: String,
    val approxSizeMb: Long,
    val minValidBytes: Long
)

sealed interface OnDeviceModelStatus {
    data object NotInstalled : OnDeviceModelStatus
    data class Downloading(val progressPct: Int, val downloadedMb: Long, val totalMb: Long) : OnDeviceModelStatus
    data object Importing : OnDeviceModelStatus
    data object InstalledIdle : OnDeviceModelStatus
    data object LoadingEngine : OnDeviceModelStatus
    data class Ready(val backendLabel: String) : OnDeviceModelStatus
    data class Error(val message: String) : OnDeviceModelStatus
}

data class OnDeviceModelState(
    val selectedModelId: String = OnDeviceModelCatalog.QWEN3_1_7B.id,
    val installedModelId: String? = null,
    val installedModelPath: String? = null,
    val installedSizeMb: Long = 0L,
    val preferredBackend: String = "gpu",
    val activeBackend: String? = null,
    val status: OnDeviceModelStatus = OnDeviceModelStatus.NotInstalled
) {
    val isInstalled: Boolean get() = !installedModelPath.isNullOrBlank()
    val isEngineReady: Boolean get() = status is OnDeviceModelStatus.Ready
    val isDownloading: Boolean get() = status is OnDeviceModelStatus.Downloading || status is OnDeviceModelStatus.Importing
}

/** Download error that should not be retried (bad URL, missing license acceptance, HTML page). */
private class FatalDownloadException(message: String) : IOException(message)

object OnDeviceModelCatalog {
    val QWEN3_0_6B = OnDeviceModelSpec(
        id = "qwen3_0_6b",
        displayLabel = "Qwen3-0.6B",
        fileName = "Qwen3-0.6B.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
        approxSizeMb = 586L,
        minValidBytes = 400_000_000L
    )

    val QWEN3_1_7B = OnDeviceModelSpec(
        id = "qwen3_1_7b",
        displayLabel = "Qwen3-1.7B",
        fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        approxSizeMb = 932L,
        minValidBytes = 900_000_000L
    )

    val GEMMA_4_E2B = OnDeviceModelSpec(
        id = "gemma_4_e2b",
        displayLabel = "gemma-4-E2B-it",
        fileName = "gemma-4-E2B-it.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        approxSizeMb = 2600L,
        minValidBytes = 1_800_000_000L
    )

    val ALL: List<OnDeviceModelSpec> = listOf(QWEN3_0_6B, QWEN3_1_7B, GEMMA_4_E2B)

    fun byId(id: String): OnDeviceModelSpec = ALL.firstOrNull { it.id == id } ?: QWEN3_1_7B
}

/**
 * Manages downloading, importing, validating, loading, running, and safely closing an
 * on-device open-weight `.litertlm` LLM via Google's official LiteRT-LM Android runtime.
 *
 * Follows LiteRT-LM best practices strictly:
 * - Models live strictly in app `filesDir/models/` (never bundled inside APK `assets/`).
 * - A single-thread background executor owns `Engine` and `Conversation`.
 * - `initialize()`, `sendMessageAsync()`, `cancelProcess()`, and `close()` never run on main thread.
 * - Falls back automatically from `Backend.GPU()` to `Backend.CPU()` if OpenCL/GPU isn't available.
 * - Safe single-close semantics guarded by a mutex + busy drain.
 */
class OnDeviceModelManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modelsDir: File = File(appContext.filesDir, "models").apply { mkdirs() }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "grip-litertlm-worker").apply { isDaemon = true }
    }
    private val engineScope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private val engineMutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    @Volatile
    private var engine: Engine? = null

    @Volatile
    private var activeConversation: Conversation? = null

    @Volatile
    private var loadedModelPath: String? = null

    @Volatile
    private var isGenerating: Boolean = false

    @Volatile
    private var downloadJob: Job? = null

    @Volatile
    private var activeCall: Call? = null

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<OnDeviceModelState> = _state.asStateFlow()

    init {
        autoProvisionBundledModelIfPresent()
    }

    /**
     * Automatically detects any `.litertlm` model shipped inside the app's install-time
     * Play Asset Delivery pack (`grip_model_pack/src/main/assets/models/`), extracts it once
     * into app-private storage (required by LiteRT-LM `EngineConfig.modelPath`), and loads it
     * offline with zero user download step.
     */
    private fun autoProvisionBundledModelIfPresent() {
        if (_state.value.isDownloading) return
        ioScope.launch {
            val bundledName = try {
                appContext.assets.list(BUNDLED_MODELS_ASSET_DIR)
                    ?.firstOrNull { it.endsWith(".litertlm", ignoreCase = true) }
            } catch (e: Exception) {
                Log.d(TAG, "No bundled asset models directory found", e)
                null
            } ?: return@launch

            val destFile = File(modelsDir, bundledName)
            val alreadyProvisioned = prefs.getString(KEY_BUNDLED_MODEL_NAME, null) == bundledName &&
                destFile.exists() && destFile.length() >= 50_000_000L

            if (alreadyProvisioned) {
                _state.update {
                    it.copy(
                        installedModelId = "bundled:${destFile.nameWithoutExtension}",
                        installedModelPath = destFile.absolutePath,
                        installedSizeMb = destFile.length() / (1024L * 1024L),
                        status = if (loadedModelPath == destFile.absolutePath && engine != null) {
                            OnDeviceModelStatus.Ready(it.activeBackend ?: it.preferredBackend.uppercase())
                        } else {
                            OnDeviceModelStatus.InstalledIdle
                        }
                    )
                }
                // Keep engine lazy-loaded on launch to avoid cold-start OOM / native GPU crashes.
                // It initializes on demand when the user sends a message or taps Load.
                return@launch
            }

            // Skip overwriting if user explicitly installed another model already
            if (_state.value.isInstalled) return@launch

            val partFile = File(modelsDir, "$bundledName.part")
            _state.update { it.copy(status = OnDeviceModelStatus.Importing) }
            try {
                val assetSizeBytes = runCatching {
                    appContext.assets.openFd("$BUNDLED_MODELS_ASSET_DIR/$bundledName").use { it.length }
                }.getOrDefault(-1L)
                val availableBytes = runCatching { StatFs(modelsDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                if (assetSizeBytes > 0L && availableBytes < assetSizeBytes + 64L * 1024L * 1024L) {
                    throw IOException("مساحة التخزين غير كافية لاستخراج النموذج المدمج")
                }

                appContext.assets.open("$BUNDLED_MODELS_ASSET_DIR/$bundledName").use { input ->
                    FileOutputStream(partFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                        output.flush()
                    }
                }
                if (partFile.length() < 50_000_000L) {
                    throw IllegalStateException("Bundled .litertlm file is smaller than expected.")
                }
                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                prefs.edit()
                    .putString(KEY_BUNDLED_MODEL_NAME, bundledName)
                    .putString(KEY_CUSTOM_IMPORTED_PATH, destFile.absolutePath)
                    .apply()

                _state.update {
                    it.copy(
                        installedModelId = "bundled:${destFile.nameWithoutExtension}",
                        installedModelPath = destFile.absolutePath,
                        installedSizeMb = destFile.length() / (1024L * 1024L),
                        status = OnDeviceModelStatus.InstalledIdle
                    )
                }
                Log.i(TAG, "Auto-provisioned bundled install-time model (lazy-ready): $bundledName")
            } catch (e: CancellationException) {
                partFile.delete()
                throw e
            } catch (t: Throwable) {
                partFile.delete()
                Log.e(TAG, "Failed extracting bundled install-time model $bundledName", t)
                _state.update {
                    it.copy(status = OnDeviceModelStatus.Error(t.localizedMessage ?: "تعذر تجهيز النموذج المدمج"))
                }
            }
        }
    }

    private fun buildInitialState(): OnDeviceModelState {
        val selectedId = prefs.getString(KEY_SELECTED_MODEL_ID, OnDeviceModelCatalog.QWEN3_1_7B.id)
            ?: OnDeviceModelCatalog.QWEN3_1_7B.id
        val preferredBackend = prefs.getString(KEY_PREFERRED_BACKEND, "gpu") ?: "gpu"
        val customPath = prefs.getString(KEY_CUSTOM_IMPORTED_PATH, null)

        val spec = OnDeviceModelCatalog.byId(selectedId)
        val installedFile = findInstalledFile(spec, customPath)
        val installedId = if (installedFile != null) {
            if (installedFile.absolutePath == customPath) {
                "imported:${installedFile.nameWithoutExtension}"
            } else {
                spec.id
            }
        } else {
            // Check if the other curated model is already present
            OnDeviceModelCatalog.ALL
                .firstOrNull { candidate -> File(modelsDir, candidate.fileName).let { it.exists() && it.length() >= candidate.minValidBytes } }
                ?.id
        }

        val resolvedFile = installedFile ?: installedId?.let { id ->
            val candidate = OnDeviceModelCatalog.byId(id)
            File(modelsDir, candidate.fileName).takeIf { it.exists() && it.length() >= candidate.minValidBytes }
        }

        return OnDeviceModelState(
            selectedModelId = selectedId,
            installedModelId = installedId,
            installedModelPath = resolvedFile?.absolutePath,
            installedSizeMb = resolvedFile?.let { it.length() / (1024L * 1024L) } ?: 0L,
            preferredBackend = preferredBackend,
            status = if (resolvedFile != null) OnDeviceModelStatus.InstalledIdle else OnDeviceModelStatus.NotInstalled
        )
    }

    private fun findInstalledFile(spec: OnDeviceModelSpec, customPath: String?): File? {
        val curated = File(modelsDir, spec.fileName)
        if (curated.exists() && curated.length() >= spec.minValidBytes) {
            return curated
        }
        if (!customPath.isNullOrBlank()) {
            val custom = File(customPath)
            if (custom.exists() && custom.length() >= 50_000_000L) {
                return custom
            }
        }
        return null
    }

    fun hasInstalledModel(): Boolean {
        val path = _state.value.installedModelPath ?: return false
        return File(path).exists()
    }

    fun currentModelLabel(): String {
        val st = _state.value
        val id = st.installedModelId ?: st.selectedModelId
        return when {
            id.startsWith("imported:") -> id.removePrefix("imported:")
            id.startsWith("bundled:") -> id.removePrefix("bundled:")
            else -> OnDeviceModelCatalog.byId(id).displayLabel
        }
    }

    fun selectModel(modelId: String) {
        val spec = OnDeviceModelCatalog.byId(modelId)
        prefs.edit().putString(KEY_SELECTED_MODEL_ID, spec.id).apply()
        val existing = File(modelsDir, spec.fileName).takeIf { it.exists() && it.length() >= spec.minValidBytes }
        _state.update { current ->
            current.copy(
                selectedModelId = spec.id,
                installedModelId = if (existing != null) spec.id else current.installedModelId,
                installedModelPath = existing?.absolutePath ?: current.installedModelPath,
                installedSizeMb = existing?.let { it.length() / (1024L * 1024L) } ?: current.installedSizeMb,
                status = when {
                    current.isDownloading -> current.status
                    existing != null && loadedModelPath == existing.absolutePath && engine != null ->
                        OnDeviceModelStatus.Ready(current.activeBackend ?: current.preferredBackend.uppercase())
                    existing != null -> OnDeviceModelStatus.InstalledIdle
                    current.installedModelPath != null -> current.status
                    else -> OnDeviceModelStatus.NotInstalled
                }
            )
        }
    }

    fun setPreferredBackend(backend: String) {
        val safe = if (backend == "cpu") "cpu" else "gpu"
        prefs.edit().putString(KEY_PREFERRED_BACKEND, safe).apply()
        _state.update { it.copy(preferredBackend = safe) }
    }

    fun startDownloadSelectedModel() {
        if (_state.value.isDownloading) return
        val spec = OnDeviceModelCatalog.byId(_state.value.selectedModelId)
        val targetFile = File(modelsDir, spec.fileName)
        val partFile = File(modelsDir, "${spec.fileName}.part")

        // Check that enough free storage is available before starting the download.
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val totalNeededBytes = (spec.approxSizeMb * 1024L * 1024L) - existingBytes
        if (totalNeededBytes > 0L) {
            val availableBytes = runCatching { StatFs(modelsDir.absolutePath).availableBytes }.getOrDefault(0L)
            if (availableBytes < totalNeededBytes) {
                val neededMb = (totalNeededBytes / (1024L * 1024L)).coerceAtLeast(1L)
                val availableMb = availableBytes / (1024L * 1024L)
                _state.update {
                    it.copy(
                        status = OnDeviceModelStatus.Error(
                            "مساحة التخزين غير كافية: مطلوب ${neededMb} ميغابايت، متوفر ${availableMb} ميغابايت"
                        )
                    )
                }
                return
            }
        }

        runCatching { ModelDownloadService.start(appContext) }
        downloadJob = ioScope.launch {
            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            val estimateBytes = spec.approxSizeMb * 1024L * 1024L
            val startPct = ((existingBytes * 100L) / estimateBytes).toInt().coerceIn(0, 100)
            _state.update {
                it.copy(
                    status = OnDeviceModelStatus.Downloading(
                        progressPct = startPct,
                        downloadedMb = existingBytes / (1024L * 1024L),
                        totalMb = spec.approxSizeMb
                    )
                )
            }
            try {
                var attempt = 0
                while (true) {
                    try {
                        downloadToPartFile(spec, partFile)
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: FatalDownloadException) {
                        throw e
                    } catch (e: Exception) {
                        if (!isActive) throw CancellationException("تم إلغاء التحميل")
                        attempt++
                        if (attempt > MAX_DOWNLOAD_RETRIES) throw e
                        val waitMs = RETRY_BASE_DELAY_MS * attempt
                        Log.w(TAG, "Download attempt $attempt failed for ${spec.id}; retrying in ${waitMs}ms", e)
                        delay(waitMs)
                    }
                }

                if (partFile.length() < spec.minValidBytes) {
                    throw IllegalStateException("حجم الملف المحمّل أصغر من المتوقع")
                }

                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }
                prefs.edit()
                    .putString(KEY_SELECTED_MODEL_ID, spec.id)
                    .remove(KEY_CUSTOM_IMPORTED_PATH)
                    .apply()

                _state.update {
                    it.copy(
                        installedModelId = spec.id,
                        installedModelPath = targetFile.absolutePath,
                        installedSizeMb = targetFile.length() / (1024L * 1024L),
                        status = OnDeviceModelStatus.InstalledIdle
                    )
                }
                loadSelectedModel()
            } catch (e: CancellationException) {
                // Keep the .part file so the next start resumes from where it stopped.
                _state.update {
                    it.copy(
                        status = if (it.isInstalled) OnDeviceModelStatus.InstalledIdle else OnDeviceModelStatus.NotInstalled
                    )
                }
                throw e
            } catch (e: Exception) {
                // Keep the .part file so a later retry resumes instead of starting from zero.
                Log.e(TAG, "Failed downloading on-device model ${spec.id}", e)
                _state.update {
                    it.copy(status = OnDeviceModelStatus.Error(e.localizedMessage ?: "تعذر تحميل النموذج"))
                }
            } finally {
                runCatching { ModelDownloadService.stop(appContext) }
            }
        }
    }

    /**
     * Downloads or resumes the model into [partFile]. When the .part file has data, a
     * Range header is sent and the new bytes are appended. Network errors are thrown to
     * the caller for retry; the partial file stays on disk for the next attempt.
     */
    private suspend fun downloadToPartFile(spec: OnDeviceModelSpec, partFile: File) {
        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        val requestBuilder = Request.Builder().url(spec.downloadUrl).get()
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }
        val call = httpClient.newCall(requestBuilder.build())
        activeCall = call
        try {
            call.execute().use { response ->
                var append = false
                when {
                    response.code == 206 && existingBytes > 0L -> {
                        append = true
                    }
                    response.code == 416 && existingBytes > 0L -> {
                        val total = parseTotalFromContentRange(response.header("Content-Range"))
                        if ((total != null && existingBytes >= total) || existingBytes >= spec.minValidBytes) {
                            return
                        }
                        partFile.delete()
                        throw IOException("نطاق الاستئناف غير صالح — سيبدأ التحميل من جديد")
                    }
                    response.isSuccessful -> {
                        // Fresh download, or the server ignored Range and sent the full file (200).
                        existingBytes = 0L
                        append = false
                    }
                    else -> {
                        if (response.code == 401 || response.code == 403) {
                            throw FatalDownloadException("هذا النموذج يتطلب قبول شروط Hugging Face أولاً — اختر Qwen3 (تحميل مباشر) أو استورد ملف .litertlm محلياً")
                        }
                        throw FatalDownloadException("فشل التحميل (HTTP ${response.code})")
                    }
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if ("text/html" in contentType) {
                    throw FatalDownloadException("الرابط أعاد صفحة ويب بدلاً من ملف النموذج")
                }
                val body = response.body ?: throw IOException("استجابة التحميل فارغة")
                val remainingBytes = body.contentLength()
                val expectedTotal = if (append && remainingBytes > 0L) {
                    existingBytes + remainingBytes
                } else {
                    remainingBytes.takeIf { it > 0L } ?: (spec.approxSizeMb * 1024L * 1024L)
                }
                val totalMb = (expectedTotal / (1024L * 1024L)).coerceAtLeast(1L)

                var downloaded = existingBytes
                var lastReportedPct = -1
                body.byteStream().use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = ((downloaded * 100L) / expectedTotal).toInt().coerceIn(0, 100)
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                _state.update {
                                    it.copy(
                                        status = OnDeviceModelStatus.Downloading(
                                            progressPct = pct,
                                            downloadedMb = downloaded / (1024L * 1024L),
                                            totalMb = totalMb
                                        )
                                    )
                                }
                                runCatching {
                                    ModelDownloadService.updateProgress(appContext, pct, spec.displayLabel)
                                }
                            }
                        }
                        output.flush()
                    }
                }

                if (remainingBytes > 0L && downloaded != expectedTotal) {
                    throw IOException("التحميل غير مكتمل — سيتم استئنافه")
                }
            }
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun parseTotalFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        return header.substringAfterLast('/', "").trim().toLongOrNull()
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        // Coroutine cancel alone does not abort OkHttp's blocking read; cancel the call too.
        activeCall?.cancel()
        downloadJob = null
        runCatching { ModelDownloadService.stop(appContext) }
    }

    fun importLocalModel(uri: Uri) {
        if (_state.value.isDownloading) return
        ioScope.launch {
            _state.update { it.copy(status = OnDeviceModelStatus.Importing) }
            val destFile = File(modelsDir, "imported_grip_model.litertlm")
            val partFile = File(modelsDir, "imported_grip_model.litertlm.part")
            try {
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("تعذر فتح الملف المحدد")
                input.use { stream ->
                    FileOutputStream(partFile).use { output ->
                        stream.copyTo(output, bufferSize = 64 * 1024)
                        output.flush()
                    }
                }
                if (partFile.length() < 50_000_000L) {
                    throw IllegalStateException("الملف صغير جداً — اختر ملف نموذج .litertlm صالح")
                }
                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                prefs.edit().putString(KEY_CUSTOM_IMPORTED_PATH, destFile.absolutePath).apply()
                _state.update {
                    it.copy(
                        installedModelId = "imported:${destFile.nameWithoutExtension}",
                        installedModelPath = destFile.absolutePath,
                        installedSizeMb = destFile.length() / (1024L * 1024L),
                        status = OnDeviceModelStatus.InstalledIdle
                    )
                }
                loadSelectedModel()
            } catch (e: CancellationException) {
                partFile.delete()
                throw e
            } catch (e: Exception) {
                partFile.delete()
                Log.e(TAG, "Failed importing local model", e)
                _state.update {
                    it.copy(status = OnDeviceModelStatus.Error(e.localizedMessage ?: "تعذر استيراد ملف النموذج"))
                }
            }
        }
    }

    fun loadSelectedModel() {
        val modelPath = _state.value.installedModelPath ?: return
        val useGpu = _state.value.preferredBackend == "gpu"
        engineScope.launch {
            engineMutex.withLock {
                ensureEngineLoadedLocked(modelPath, useGpu)
            }
        }
    }

    fun deleteInstalledModel() {
        cancelDownload()
        engineScope.launch {
            engineMutex.withLock {
                releaseEngineLocked()
                modelsDir.listFiles()?.forEach { file ->
                    try {
                        file.delete()
                    } catch (_: Exception) {
                    }
                }
                prefs.edit().remove(KEY_CUSTOM_IMPORTED_PATH).apply()
                _state.update {
                    it.copy(
                        installedModelId = null,
                        installedModelPath = null,
                        installedSizeMb = 0L,
                        activeBackend = null,
                        status = OnDeviceModelStatus.NotInstalled
                    )
                }
            }
        }
    }

    suspend fun generateJson(
        systemPrompt: String,
        userPrompt: String,
        temperature: Double
    ): String {
        val modelPath = _state.value.installedModelPath
            ?: throw IllegalStateException("No on-device model installed.")
        val useGpu = _state.value.preferredBackend == "gpu"

        return withContext(engineScope.coroutineContext) {
            engineMutex.withLock {
                val activeEngine = ensureEngineLoadedLocked(modelPath, useGpu)
                    ?: throw IllegalStateException("On-device LiteRT-LM engine failed to initialize.")

                var conv: Conversation? = null
                isGenerating = true
                try {
                    conv = activeEngine.createConversation(
                        ConversationConfig(
                            systemInstruction = Contents.of(systemPrompt),
                            samplerConfig = SamplerConfig(
                                topK = 20,
                                topP = 0.9,
                                temperature = temperature.coerceIn(0.05, 1.0)
                            )
                        )
                    )
                    activeConversation = conv
                    val buffer = StringBuilder()
                    conv.sendMessageAsync(userPrompt).collect { chunk ->
                        buffer.append(chunk.toString())
                    }
                    buffer.toString()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "LiteRT-LM inference failed; falling back to local behavioral engine", t)
                    throw IllegalStateException(t.localizedMessage ?: "On-device inference error", t)
                } finally {
                    isGenerating = false
                    activeConversation = null
                    try {
                        conv?.close()
                    } catch (e: Exception) {
                        Log.w(TAG, "Error closing LiteRT-LM conversation", e)
                    }
                }
            }
        }
    }

    private suspend fun ensureEngineLoadedLocked(modelPath: String, preferGpu: Boolean): Engine? {
        if (engine != null && loadedModelPath == modelPath) {
            return engine
        }
        releaseEngineLocked()
        if (!File(modelPath).exists()) {
            _state.update {
                it.copy(
                    installedModelPath = null,
                    installedModelId = null,
                    installedSizeMb = 0L,
                    status = OnDeviceModelStatus.NotInstalled
                )
            }
            return null
        }

        _state.update { it.copy(status = OnDeviceModelStatus.LoadingEngine) }

        // Check device RAM headroom before asking native LiteRT-LM to map the model
        val memInfo = ActivityManager.MemoryInfo()
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        activityManager?.getMemoryInfo(memInfo)
        val availMb = memInfo.availMem / (1024L * 1024L)
        if (activityManager != null && availMb < 450L) {
            val msg = "الذاكرة المتاحة منخفضة (${availMb} ميجابايت) — أغلق التطبيقات الأخرى لتشغيل النموذج المحلي."
            Log.w(TAG, "Skipping LiteRT-LM init due to low available RAM: ${availMb}MB")
            _state.update { it.copy(activeBackend = null, status = OnDeviceModelStatus.Error(msg)) }
            return null
        }

        // Persistent crash guard: if GPU previously triggered a hard native SIGSEGV during init,
        // skip GPU automatically and prefer CPU so the app never crash-loops.
        val previousInterruptedBackend = prefs.getString(KEY_ENGINE_INIT_IN_PROGRESS, null)
        val gpuBlacklisted = prefs.getBoolean(KEY_GPU_INIT_FAILED, false) || previousInterruptedBackend == "GPU"
        if (previousInterruptedBackend == "GPU") {
            prefs.edit().putBoolean(KEY_GPU_INIT_FAILED, true).remove(KEY_ENGINE_INIT_IN_PROGRESS).commit()
            Log.w(TAG, "Previous GPU init crashed natively; switching to CPU automatically.")
        } else if (previousInterruptedBackend == "CPU") {
            prefs.edit().remove(KEY_ENGINE_INIT_IN_PROGRESS).commit()
            val msg = "تعذر تشغيل النموذج المحلي بأمان على هذا الجهاز — يستمر التطبيق بالمحرك السلوكي المحلي."
            _state.update { it.copy(activeBackend = null, status = OnDeviceModelStatus.Error(msg)) }
            return null
        }

        val backendOrder = if (preferGpu && !gpuBlacklisted) {
            listOf("GPU" to { Backend.GPU() }, "CPU" to { Backend.CPU() })
        } else {
            listOf("CPU" to { Backend.CPU() })
        }

        var lastError: Throwable? = null
        for ((label, backendFactory) in backendOrder) {
            try {
                // Synchronous commit so a hard native SIGSEGV leaves a detectable breadcrumb for next launch.
                prefs.edit().putString(KEY_ENGINE_INIT_IN_PROGRESS, label).commit()
                val backend = backendFactory()
                val config = EngineConfig(
                    modelPath = modelPath,
                    backend = backend,
                    cacheDir = appContext.cacheDir.path
                )
                val initialized = Engine(config).also { it.initialize() }
                prefs.edit().remove(KEY_ENGINE_INIT_IN_PROGRESS).commit()
                engine = initialized
                loadedModelPath = modelPath
                _state.update {
                    it.copy(
                        activeBackend = label,
                        status = OnDeviceModelStatus.Ready(label)
                    )
                }
                Log.i(TAG, "LiteRT-LM engine initialized on $label for $modelPath")
                return initialized
            } catch (e: CancellationException) {
                prefs.edit().remove(KEY_ENGINE_INIT_IN_PROGRESS).commit()
                throw e
            } catch (t: Throwable) {
                prefs.edit().remove(KEY_ENGINE_INIT_IN_PROGRESS).commit()
                if (label == "GPU") {
                    prefs.edit().putBoolean(KEY_GPU_INIT_FAILED, true).commit()
                }
                lastError = t
                Log.w(TAG, "LiteRT-LM init failed on $label; trying next backend if available", t)
            }
        }

        _state.update {
            it.copy(
                activeBackend = null,
                status = OnDeviceModelStatus.Error(lastError?.localizedMessage ?: "تعذر تشغيل المحرك المحلي")
            )
        }
        return null
    }

    private suspend fun releaseEngineLocked() {
        while (isGenerating) {
            try {
                activeConversation?.cancelProcess()
            } catch (_: Exception) {
            }
            delay(80L)
        }
        val convToClose = activeConversation
        activeConversation = null
        if (convToClose != null) {
            try {
                convToClose.close()
            } catch (e: Exception) {
                Log.w(TAG, "Conversation close error", e)
            }
        }

        val engineToClose = engine
        engine = null
        loadedModelPath = null
        if (engineToClose != null) {
            try {
                engineToClose.close()
            } catch (e: Exception) {
                Log.w(TAG, "Engine close error", e)
            }
        }
    }

    fun shutdown() {
        cancelDownload()
        ioScope.cancel()
        engineScope.launch {
            engineMutex.withLock {
                releaseEngineLocked()
            }
            executor.shutdown()
        }.invokeOnCompletion {
            engineScope.cancel()
        }
    }

    companion object {
        @Volatile
        private var instance: OnDeviceModelManager? = null

        /**
         * Returns the single process-wide manager so downloads and the loaded engine
         * survive when the UI (Activity/ViewModel) is closed.
         */
        fun getInstance(context: Context): OnDeviceModelManager {
            return instance ?: synchronized(this) {
                instance ?: OnDeviceModelManager(context.applicationContext).also { instance = it }
            }
        }

        private const val PREFS_NAME = "grip_on_device_model_prefs"
        private const val BUNDLED_MODELS_ASSET_DIR = "models"
        private const val KEY_SELECTED_MODEL_ID = "selected_model_id"
        private const val KEY_PREFERRED_BACKEND = "preferred_backend"
        private const val KEY_CUSTOM_IMPORTED_PATH = "custom_imported_path"
        private const val KEY_BUNDLED_MODEL_NAME = "bundled_model_name"
        private const val KEY_ENGINE_INIT_IN_PROGRESS = "engine_init_in_progress"
        private const val KEY_GPU_INIT_FAILED = "gpu_init_failed"
        private const val MAX_DOWNLOAD_RETRIES = 3
        private const val RETRY_BASE_DELAY_MS = 3_000L
    }
}
