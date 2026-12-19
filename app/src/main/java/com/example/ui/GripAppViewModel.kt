package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GripFirestoreRepository
import com.example.data.IntelligenceProfile
import com.example.data.InterventionRecord
import com.example.gripai.AutomaticOutcomeEvaluator
import com.example.gripai.AutonomyPermissionService
import com.example.gripai.BehavioralIntelligenceEngine
import com.example.gripai.BehavioralPatternMemoryStore
import com.example.gripai.GripAiGateway
import com.example.gripai.LiteRtLmModelProvider
import com.example.gripai.LocalModelTokenStore
import com.example.gripai.LongTermBehavioralSummary
import com.example.gripai.ModelRegistry
import com.example.gripai.ModelRouter
import com.example.gripai.OnDeviceModelManager
import com.example.gripai.OnDeviceModelState
import com.example.gripai.OutcomeAndMetaScorecard
import com.example.gripai.PendingProposedAction
import com.example.gripai.ProactiveIntelligenceEngine
import com.example.gripai.ProactiveSignal
import com.example.gripai.WorkspaceSnapshotMetrics
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

sealed interface DataUiState<out T> {
    data object Loading : DataUiState<Nothing>
    data class Success<T>(val data: T) : DataUiState<T>
    data class Error(val message: String) : DataUiState<Nothing>
}

@OptIn(ExperimentalCoroutinesApi::class)
class GripAppViewModel(
    val repository: GripFirestoreRepository,
    private val tokenStore: LocalModelTokenStore,
    private val patternMemory: BehavioralPatternMemoryStore = BehavioralPatternMemoryStore(),
    private val onBackgroundScheduleChanged: (Boolean) -> Unit = {},
    private val onDeviceModelManager: OnDeviceModelManager? = null
) : ViewModel() {

    val behavioralEngine = BehavioralIntelligenceEngine(repository)
    val modelRegistry = ModelRegistry()
    private val onDeviceProvider = onDeviceModelManager?.let {
        LiteRtLmModelProvider(modelManager = it, registry = modelRegistry)
    }
    private val modelRouter = ModelRouter(
        tokenStore = tokenStore,
        registry = modelRegistry,
        onDeviceProvider = onDeviceProvider,
        isOnDeviceAvailable = { onDeviceModelManager?.hasInstalledModel() == true }
    )
    private val proactiveEngine = ProactiveIntelligenceEngine()
    private val outcomeEvaluator = AutomaticOutcomeEvaluator()
    private val autonomyService = AutonomyPermissionService()

    private val fallbackOnDeviceState = MutableStateFlow(OnDeviceModelState())
    val onDeviceModelState: StateFlow<OnDeviceModelState> =
        onDeviceModelManager?.state ?: fallbackOnDeviceState.asStateFlow()

    private val _authUid = MutableStateFlow<String?>(null)
    private val _localProfile = MutableStateFlow(IntelligenceProfile(providerMode = "self_hosted_preferred"))

    private val _latestWorkspaceMetrics = MutableStateFlow(WorkspaceSnapshotMetrics())
    private val _proactiveSignals = MutableStateFlow<List<ProactiveSignal>>(emptyList())
    val proactiveSignals: StateFlow<List<ProactiveSignal>> = _proactiveSignals.asStateFlow()

    private val _pendingProposals = MutableStateFlow<List<PendingProposedAction>>(emptyList())
    val pendingProposals: StateFlow<List<PendingProposedAction>> = _pendingProposals.asStateFlow()

    private val _longTermSummary = MutableStateFlow(patternMemory.getSummary())
    val longTermSummary: StateFlow<LongTermBehavioralSummary> = _longTermSummary.asStateFlow()

    private val _backgroundReviewEnabled = MutableStateFlow(patternMemory.isBackgroundReviewEnabled())
    val backgroundReviewEnabled: StateFlow<Boolean> = _backgroundReviewEnabled.asStateFlow()

    fun onAuthStateChanged(uid: String?) {
        _authUid.value = uid
    }

    val intelligenceProfileState: StateFlow<DataUiState<IntelligenceProfile>> =
        _authUid.flatMapLatest { uid ->
            if (uid.isNullOrBlank()) {
                _localProfile.map<IntelligenceProfile, DataUiState<IntelligenceProfile>> { DataUiState.Success(it) }
            } else {
                repository.observeIntelligenceProfile()
                    .map<IntelligenceProfile, DataUiState<IntelligenceProfile>> { DataUiState.Success(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        emit(DataUiState.Error(rootError.message ?: "Failed to load GRIP AI profile"))
                    }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DataUiState.Success(IntelligenceProfile(providerMode = "self_hosted_preferred"))
        )

    val interventionsState: StateFlow<DataUiState<List<InterventionRecord>>> =
        _authUid.flatMapLatest { uid ->
            if (uid.isNullOrBlank()) {
                flowOf<DataUiState<List<InterventionRecord>>>(DataUiState.Success(emptyList()))
            } else {
                repository.observeRecentInterventions()
                    .map<List<InterventionRecord>, DataUiState<List<InterventionRecord>>> { DataUiState.Success(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        emit(DataUiState.Error(rootError.message ?: "Failed to load interventions"))
                    }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DataUiState.Success(emptyList())
        )

    val scorecardState: StateFlow<OutcomeAndMetaScorecard> = combine(
        _latestWorkspaceMetrics,
        interventionsState
    ) { metrics, interventionsUi ->
        val records = (interventionsUi as? DataUiState.Success)?.data.orEmpty()
        outcomeEvaluator.computeScorecard(metrics, records)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = OutcomeAndMetaScorecard()
    )

    val gateway = GripAiGateway(
        repository = repository,
        behavioralEngine = behavioralEngine,
        modelRouter = modelRouter,
        autonomyService = autonomyService,
        profileProvider = {
            if (_authUid.value.isNullOrBlank()) _localProfile.value
            else repository.getIntelligenceProfileOnce()
        },
        latestWorkspaceMetricsProvider = { _latestWorkspaceMetrics.value },
        recentInterventionsProvider = { (interventionsState.value as? DataUiState.Success)?.data.orEmpty() },
        longTermSummaryProvider = { _longTermSummary.value },
        onDeviceStatusProvider = { onDeviceModelManager?.state?.value },
        onProposalQueued = { proposal ->
            _pendingProposals.update { current -> (listOf(proposal) + current).take(5) }
        }
    )

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    fun getSelfHostedBearerToken(): String = tokenStore.getBearerToken()

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun setBackgroundReviewEnabled(enabled: Boolean) {
        patternMemory.setBackgroundReviewEnabled(enabled)
        _backgroundReviewEnabled.value = enabled
        onBackgroundScheduleChanged(enabled)
        if (!enabled) {
            patternMemory.saveBackgroundReviewNote(null)
            _longTermSummary.value = patternMemory.getSummary()
        }
    }

    fun dismissBackgroundNote() {
        patternMemory.saveBackgroundReviewNote(null)
        _longTermSummary.value = patternMemory.getSummary()
    }

    /**
     * Called automatically whenever the GRIP-MAX WebView saves or loads workspace state.
     * Persists multi-day behavioral memory, runs restrained proactive analysis, and verifies outcomes.
     */
    fun onWorkspaceSnapshot(workspaceJson: JSONObject) {
        patternMemory.saveLastWorkspaceJson(workspaceJson)
        val metrics = proactiveEngine.extractMetrics(workspaceJson)
        _latestWorkspaceMetrics.value = metrics
        _longTermSummary.value = patternMemory.recordDailySnapshot(metrics)

        val profile = (intelligenceProfileState.value as? DataUiState.Success)?.data ?: IntelligenceProfile()
        _proactiveSignals.value = proactiveEngine.analyzeWorkspace(metrics, profile)

        val recent = (interventionsState.value as? DataUiState.Success)?.data.orEmpty()
        val autoInferences = outcomeEvaluator.evaluateWorkspaceDelta(metrics, recent)
        if (autoInferences.isNotEmpty()) {
            viewModelScope.launch {
                for (inf in autoInferences) {
                    behavioralEngine.recordOutcomeEvaluation(
                        interventionId = inf.interventionId,
                        domain = inf.domain,
                        obstacleCategory = inf.obstacleCategory,
                        strategySelected = inf.strategySelected,
                        uncertainty = inf.uncertainty,
                        outcomeStatus = inf.outcomeStatus,
                        executionSucceeded = inf.executionSucceeded,
                        effortReduced = inf.effortReduced,
                        sustainable = inf.sustainable,
                        independenceDelta = inf.independenceDelta
                    )
                }
            }
        }
    }

    fun dismissProactiveSignal(signalId: String) {
        proactiveEngine.dismissSignal(signalId)
        _proactiveSignals.update { list -> list.filterNot { it.id == signalId } }
    }

    fun approveProposal(
        proposal: PendingProposedAction,
        onWorkspaceMutated: () -> Unit
    ) {
        viewModelScope.launch {
            try {
                val hydrated = repository.loadHydratedCloudStateJson().getOrNull()
                val workspace = if (!hydrated.isNullOrBlank() && hydrated != "null" && hydrated.startsWith("{")) {
                    JSONObject(hydrated).optJSONObject("workspace") ?: JSONObject()
                } else {
                    JSONObject()
                }
                appendArrayIntoWorkspace(workspace, "tasks", proposal.proposedTasks)
                appendArrayIntoWorkspace(workspace, "blocks", proposal.proposedBlocks)
                appendArrayIntoWorkspace(workspace, "intentions", proposal.proposedIntentions)

                val saveRes = repository.saveWorkspaceSnapshot(workspace)
                if (saveRes.isSuccess) {
                    _pendingProposals.update { list -> list.filterNot { it.id == proposal.id } }
                    onWorkspaceSnapshot(workspace)
                    _statusBanner.value = "تم اعتماد التغيير وتحديث مساحتك بنجاح"
                    onWorkspaceMutated()
                } else {
                    _statusBanner.value = "تعذر تطبيق التغيير حالياً — حاول مجدداً"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _statusBanner.value = e.localizedMessage ?: "تعذر تطبيق المقترح"
            }
        }
    }

    fun declineProposal(proposal: PendingProposedAction) {
        _pendingProposals.update { list -> list.filterNot { it.id == proposal.id } }
        viewModelScope.launch {
            val id = proposal.interventionId
            if (!id.isNullOrBlank()) {
                behavioralEngine.recordOutcomeEvaluation(
                    interventionId = id,
                    domain = proposal.domain,
                    obstacleCategory = proposal.summaryEn.take(80),
                    strategySelected = "proposed_workspace_change",
                    uncertainty = 0.5,
                    outcomeStatus = "declined",
                    executionSucceeded = false,
                    effortReduced = false,
                    sustainable = false,
                    independenceDelta = 0
                )
            }
            _statusBanner.value = "تم رفض المقترح بدون أي تعديل على بياناتك"
        }
    }

    private fun appendArrayIntoWorkspace(workspace: JSONObject, key: String, items: JSONArray) {
        if (items.length() == 0) return
        val existing = workspace.optJSONArray(key) ?: JSONArray()
        for (i in 0 until items.length()) {
            val item = items.opt(i) ?: continue
            existing.put(item)
        }
        workspace.put(key, existing)
    }

    fun updateIntelligenceProfile(updated: IntelligenceProfile, bearerToken: String) {
        viewModelScope.launch {
            tokenStore.saveBearerToken(bearerToken)
            _localProfile.value = updated
            if (_authUid.value.isNullOrBlank()) {
                _statusBanner.value = "تم حفظ إعدادات GRIP AI محلياً (سجّل الدخول بحساب Google للمزامنة السحابية)"
                return@launch
            }
            val result = repository.saveIntelligenceProfile(updated)
            _statusBanner.value = if (result.isSuccess) {
                "تم حفظ إعدادات GRIP AI بنجاح"
            } else {
                result.exceptionOrNull()?.localizedMessage ?: "تعذر حفظ الإعدادات"
            }
        }
    }

    fun testSelfHostedConnection(endpointUrl: String, modelName: String, bearerToken: String) {
        viewModelScope.launch {
            tokenStore.saveBearerToken(bearerToken)
            _statusBanner.value = "جارٍ فحص الاتصال بالنموذج المستضاف…"
            val res = modelRouter.testSelfHostedEndpoint(endpointUrl, modelName)
            _statusBanner.value = res.fold(
                onSuccess = { it },
                onFailure = { "تعذر الاتصال بالنموذج المستضاف: ${it.localizedMessage ?: "تحقق من الرابط والشبكة"}" }
            )
        }
    }

    fun withdrawResearchConsent(currentProfile: IntelligenceProfile) {
        viewModelScope.launch {
            val saveRes = repository.saveIntelligenceProfile(currentProfile.copy(researchConsent = false))
            val delRes = repository.withdrawAndDeleteResearchObservations()
            _statusBanner.value = if (saveRes.isSuccess && delRes.isSuccess) {
                "تم سحب الموافقة وحذف ${delRes.getOrDefault(0)} سجل بحث"
            } else {
                "تعذر حذف بعض السجلات — حاول مجدداً"
            }
        }
    }

    fun evaluateIntervention(record: InterventionRecord, effective: Boolean) {
        viewModelScope.launch {
            val res = behavioralEngine.recordOutcomeEvaluation(
                interventionId = record.id,
                domain = record.domain,
                obstacleCategory = record.obstacleHypothesis.take(80),
                strategySelected = record.strategySelected,
                uncertainty = record.uncertainty,
                outcomeStatus = if (effective) "effective" else "ineffective",
                executionSucceeded = effective,
                effortReduced = effective,
                sustainable = effective,
                independenceDelta = if (effective) 1 else -1
            )
            _statusBanner.value = if (res.isSuccess) {
                "تم تحديث نموذج الذكاء الفردي بناءً على النتيجة الفعلية"
            } else {
                res.exceptionOrNull()?.localizedMessage ?: "تعذر حفظ التقييم"
            }
        }
    }

    fun selectOnDeviceModel(modelId: String) {
        onDeviceModelManager?.selectModel(modelId)
    }

    fun setOnDeviceBackend(backend: String) {
        onDeviceModelManager?.setPreferredBackend(backend)
    }

    fun downloadOnDeviceModel() {
        onDeviceModelManager?.startDownloadSelectedModel()
    }

    fun cancelOnDeviceDownload() {
        onDeviceModelManager?.cancelDownload()
    }

    fun importOnDeviceModel(uri: Uri) {
        onDeviceModelManager?.importLocalModel(uri)
    }

    fun loadOnDeviceModel() {
        onDeviceModelManager?.loadSelectedModel()
    }

    fun deleteOnDeviceModel() {
        onDeviceModelManager?.deleteInstalledModel()
    }

    override fun onCleared() {
        // OnDeviceModelManager is process-wide and owns its executor scope.
        // Do not shut it down here so model downloads keep running when the UI closes.
        super.onCleared()
    }
}
