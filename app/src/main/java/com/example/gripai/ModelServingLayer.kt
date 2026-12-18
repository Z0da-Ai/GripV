package com.example.gripai

import android.util.Log
import com.example.data.IntelligenceProfile
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "GripModelServing"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class StructuredModelResult(
    val data: JSONObject,
    val engineUsed: String,
    val modelId: String
)

/**
 * Provider-independent inference contract so GRIP AI can run completely independently of Gemini
 * (via a Phase A self-hosted open-weight model server or on-device local behavioral engine),
 * or optionally via Firebase AI Logic without rewriting any intelligence layer code.
 */
interface ModelProvider {
    val providerId: String
    suspend fun generateStructuredJson(
        task: GripAiTaskSchema,
        systemPrompt: String,
        userPrompt: String
    ): StructuredModelResult
}

class FirebaseAiModelProvider : ModelProvider {
    override val providerId: String = "gemini"

    private fun buildModel(
        modelName: String,
        level: ThinkingLevel,
        task: GripAiTaskSchema,
        systemPrompt: String
    ): GenerativeModel {
        val maxTokens = when (task) {
            GripAiTaskSchema.DISTILL_MEMORY,
            GripAiTaskSchema.SYNTHESIZE_CONSCIOUSNESS,
            GripAiTaskSchema.MIRROR_ANALYSIS -> 6144
            else -> 4096
        }
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = GripAiSchemas.schemaFor(task)
                maxOutputTokens = maxTokens
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content { text(systemPrompt) }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    override suspend fun generateStructuredJson(
        task: GripAiTaskSchema,
        systemPrompt: String,
        userPrompt: String
    ): StructuredModelResult {
        val primary by lazy {
            buildModel("gemini-4-hydrogen", ThinkingLevel.LOW, task, systemPrompt)
        }
        val fallback by lazy {
            buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, task, systemPrompt)
        }

        val (rawJson, modelUsed) = try {
            val text = withTimeout(PRIMARY_TIMEOUT_MS) {
                streamToText(primary, userPrompt)
            }
            text to "gemini-4-hydrogen"
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
            val text = withTimeout(FALLBACK_TIMEOUT_MS) {
                streamToText(fallback, userPrompt)
            }
            text to "gemini-3.5-flash-lite"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                Log.e(TAG, "Non-transient Firebase AI Logic error", e)
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; failing over", e)
            val text = withTimeout(FALLBACK_TIMEOUT_MS) {
                streamToText(fallback, userPrompt)
            }
            text to "gemini-3.5-flash-lite"
        }

        if (rawJson.isBlank()) {
            throw IllegalStateException("Model returned an empty JSON payload.")
        }
        return StructuredModelResult(
            data = JSONObject(rawJson),
            engineUsed = "gemini",
            modelId = modelUsed
        )
    }

    private suspend fun streamToText(model: GenerativeModel, userPrompt: String): String {
        val buffer = StringBuilder()
        model.generateContentStream(userPrompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }
        }
        return buffer.toString()
    }
}

/**
 * Phase A Self-Hosted Open-Weight Foundation Model Provider.
 * Connects over HTTPS to any GRIP-operated OpenAI-compatible inference server (vLLM, Ollama, TGI, SGLang)
 * with optional Bearer token authentication — completely independent of Gemini.
 */
class CustomEndpointModelProvider(
    private val endpointUrl: String,
    private val modelName: String,
    private val bearerToken: String = "",
    private val temperature: Double = 0.3
) : ModelProvider {
    override val providerId: String = "opensource"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private fun resolveChatUrl(): String {
        val normalized = endpointUrl.trim().trimEnd('/')
        return when {
            normalized.endsWith("/chat/completions") -> normalized
            normalized.endsWith("/v1") -> "$normalized/chat/completions"
            else -> "$normalized/v1/chat/completions"
        }
    }

    private fun resolveModelsUrl(): String {
        val normalized = endpointUrl.trim().trimEnd('/')
        return when {
            normalized.endsWith("/chat/completions") -> normalized.removeSuffix("/chat/completions") + "/models"
            normalized.endsWith("/v1") -> "$normalized/models"
            else -> "$normalized/v1/models"
        }
    }

    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(endpointUrl.startsWith("https://")) {
                "يجب أن يبدأ الرابط بـ https://"
            }
            val reqBuilder = Request.Builder().url(resolveModelsUrl()).get()
            if (bearerToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $bearerToken")
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    return@withContext Result.success("متصل بنجاح بنقطة الاستضافة الذاتية (${modelName.ifBlank { "default" }})")
                }
                return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun generateStructuredJson(
        task: GripAiTaskSchema,
        systemPrompt: String,
        userPrompt: String
    ): StructuredModelResult = withContext(Dispatchers.IO) {
        require(endpointUrl.startsWith("https://")) {
            "Self-hosted model endpoint must use HTTPS."
        }
        val bodyJson = JSONObject().apply {
            put("model", modelName.ifBlank { "gemma3:4b" })
            put("temperature", temperature)
            put("response_format", JSONObject().put("type", "json_object"))
            put(
                "messages",
                JSONArray().apply {
                    put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", "$systemPrompt\nReturn ONLY a single valid JSON object matching the expected fields.")
                    )
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                }
            )
        }
        val reqBuilder = Request.Builder()
            .url(resolveChatUrl())
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $bearerToken")
        }

        client.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Self-hosted model returned HTTP ${response.code}")
            }
            val raw = response.body?.string().orEmpty()
            val root = JSONObject(raw)
            val contentText = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
                .trim()
            val start = contentText.indexOf('{')
            val end = contentText.lastIndexOf('}')
            if (start < 0 || end <= start) {
                throw IllegalStateException("Self-hosted model did not return a JSON object.")
            }
            StructuredModelResult(
                data = JSONObject(contentText.substring(start, end + 1)),
                engineUsed = "opensource",
                modelId = modelName.ifBlank { "gemma3:4b" }
            )
        }
    }
}

/**
 * Provider-independent Model Router enforcing strict Gemini isolation when configured:
 * - `local_behavioral_only`: 100% on-device local engine, ZERO Gemini calls, ZERO external network calls.
 * - `self_hosted_only`: Strictly uses GRIP's self-hosted HTTPS model server; if unreachable, falls back
 *   ONLY to LocalOfflineBehavioralProvider (NEVER calls Gemini).
 * - `self_hosted_preferred`: Uses self-hosted HTTPS model server first whenever configured; falls back to
 *   Firebase AI Logic -> local engine only if unavailable.
 * - `gemini_default`: Uses Firebase AI Logic unless user selected `opensource` with a configured endpoint.
 */
class ModelRouter(
    private val tokenStore: LocalModelTokenStore? = null,
    val registry: ModelRegistry = ModelRegistry(),
    private val firebaseProvider: ModelProvider = FirebaseAiModelProvider(),
    private val localProvider: ModelProvider = LocalOfflineBehavioralProvider(),
    private val onDeviceProvider: ModelProvider? = null,
    private val isOnDeviceAvailable: () -> Boolean = { false }
) {
    suspend fun testSelfHostedEndpoint(endpointUrl: String, modelName: String): Result<String> {
        val token = tokenStore?.getBearerToken().orEmpty()
        return CustomEndpointModelProvider(endpointUrl.trim(), modelName.trim(), token).testConnection()
    }

    private suspend fun invokeTracked(
        providerKey: String,
        fallbackModelName: String,
        block: suspend () -> StructuredModelResult
    ): StructuredModelResult {
        val start = System.currentTimeMillis()
        return try {
            val res = block()
            registry.recordCall(providerKey, res.modelId, System.currentTimeMillis() - start, succeeded = true)
            res
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            registry.recordCall(providerKey, fallbackModelName, System.currentTimeMillis() - start, succeeded = false)
            throw e
        }
    }

    /**
     * 100% offline, zero-Gemini inference chain:
     * 1. Runs downloaded LiteRT-LM `.litertlm` open-weight model directly on the device if installed.
     * 2. Falls back cleanly to LocalOfflineBehavioralProvider if no model is installed or output isn't valid JSON.
     */
    private suspend fun runOfflineChain(
        task: GripAiTaskSchema,
        systemPrompt: String,
        userPrompt: String
    ): StructuredModelResult {
        val deviceLlm = onDeviceProvider
        if (deviceLlm != null && isOnDeviceAvailable()) {
            try {
                return invokeTracked("on_device_llm", "litert-lm") {
                    deviceLlm.generateStructuredJson(task, systemPrompt, userPrompt)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "On-device LiteRT-LM failed or returned non-JSON; falling back to local behavioral engine", e)
            }
        }
        return invokeTracked("offline", "grip-local-behavioral-v2") {
            localProvider.generateStructuredJson(task, systemPrompt, userPrompt)
        }
    }

    suspend fun routeAndGenerate(
        task: GripAiTaskSchema,
        enginePreference: String,
        profile: IntelligenceProfile,
        systemPrompt: String,
        userPrompt: String
    ): StructuredModelResult {
        val customUrl = profile.customModelEndpoint?.trim().orEmpty()
        val customModel = profile.customModelName?.trim().orEmpty().ifBlank { "gemma3:4b" }
        val hasSelfHosted = customUrl.startsWith("https://")
        val bearerToken = tokenStore?.getBearerToken().orEmpty()
        val spec = registry.specFor(task)

        return when (profile.providerMode) {
            "local_behavioral_only" -> {
                runOfflineChain(task, systemPrompt, userPrompt)
            }

            "self_hosted_only" -> {
                if (!hasSelfHosted) {
                    Log.i(TAG, "self_hosted_only active without endpoint; running offline chain (Gemini disabled).")
                    return runOfflineChain(task, systemPrompt, userPrompt)
                }
                try {
                    invokeTracked("opensource", customModel) {
                        CustomEndpointModelProvider(customUrl, customModel, bearerToken, spec.temperature)
                            .generateStructuredJson(task, systemPrompt, userPrompt)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Self-hosted endpoint unreachable under self_hosted_only; falling back to offline chain (Gemini disabled).", e)
                    runOfflineChain(task, systemPrompt, userPrompt)
                }
            }

            "self_hosted_preferred" -> {
                if (hasSelfHosted) {
                    try {
                        return invokeTracked("opensource", customModel) {
                            CustomEndpointModelProvider(customUrl, customModel, bearerToken, spec.temperature)
                                .generateStructuredJson(task, systemPrompt, userPrompt)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Self-hosted endpoint failed; falling back to next provider", e)
                    }
                }
                if (onDeviceProvider != null && isOnDeviceAvailable()) {
                    try {
                        return invokeTracked("on_device_llm", "litert-lm") {
                            onDeviceProvider.generateStructuredJson(task, systemPrompt, userPrompt)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "On-device LiteRT-LM failed; falling back", e)
                    }
                }
                try {
                    invokeTracked("gemini", "gemini-4-hydrogen") {
                        firebaseProvider.generateStructuredJson(task, systemPrompt, userPrompt)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Cloud AI unavailable; using local behavioral provider", e)
                    invokeTracked("offline", "grip-local-behavioral-v2") {
                        localProvider.generateStructuredJson(task, systemPrompt, userPrompt)
                    }
                }
            }

            else -> {
                if (enginePreference == "offline") {
                    return runOfflineChain(task, systemPrompt, userPrompt)
                }
                if (enginePreference == "opensource" && hasSelfHosted) {
                    try {
                        return invokeTracked("opensource", customModel) {
                            CustomEndpointModelProvider(customUrl, customModel, bearerToken, spec.temperature)
                                .generateStructuredJson(task, systemPrompt, userPrompt)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Self-hosted endpoint failed; falling back", e)
                    }
                }
                try {
                    invokeTracked("gemini", "gemini-4-hydrogen") {
                        firebaseProvider.generateStructuredJson(task, systemPrompt, userPrompt)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Firebase AI unavailable; falling back to offline chain", e)
                    runOfflineChain(task, systemPrompt, userPrompt)
                }
            }
        }
    }
}
