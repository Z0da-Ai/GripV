package com.example.gripai

import com.example.data.IntelligenceProfile
import com.example.data.InterventionRecord
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GripAiIntelligenceTest {

    @Test
    fun proactiveEngine_detectsScheduleOverlap_andRespectsBudgetPermissionAndDismissal() {
        val engine = ProactiveIntelligenceEngine()
        val workspace = JSONObject().apply {
            put(
                "blocks",
                JSONArray().apply {
                    put(JSONObject().put("title", "Physics Lecture").put("startTime", "10:00").put("durationMin", 90))
                    put(JSONObject().put("title", "Project Sync").put("startTime", "11:00").put("durationMin", 60))
                }
            )
            put("budget", JSONObject().put("total", 1000.0).put("spent", 920.0))
        }

        val metrics = engine.extractMetrics(workspace)
        assertEquals(1, metrics.overlappingBlockPairs.size)
        assertTrue(metrics.budgetRatio >= 0.90)

        // Respects allowBudgetAlerts = false
        val profileNoBudgetAlerts = IntelligenceProfile(allowBudgetAlerts = false)
        val signalsMutedBudget = engine.analyzeWorkspace(metrics, profileNoBudgetAlerts)
        assertEquals(1, signalsMutedBudget.size)
        assertEquals("schedule_overlap", signalsMutedBudget.first().id)

        // With allowBudgetAlerts = true, surfaces both (capped at 2)
        val profileWithBudget = IntelligenceProfile(allowBudgetAlerts = true)
        val signalsBoth = engine.analyzeWorkspace(metrics, profileWithBudget)
        assertEquals(2, signalsBoth.size)

        // Dismissal teaches restraint
        engine.dismissSignal("schedule_overlap")
        val afterDismiss = engine.analyzeWorkspace(metrics, profileWithBudget)
        assertEquals(1, afterDismiss.size)
        assertEquals("budget_drift", afterDismiss.first().id)
    }

    @Test
    fun autonomyPermissionService_blocksScheduleMutationWhenAutoApplyDisabled() {
        val service = AutonomyPermissionService()
        val raw = JSONObject().apply {
            put("reply", "I prepared your 14:00 study session.")
            put("tasks", JSONArray().put(JSONObject().put("title", "Read Chapter 2")))
            put("calendarBlocks", JSONArray().put(JSONObject().put("title", "Study").put("startTime", "14:00").put("durationMin", 45)))
            put("intentions", JSONArray())
        }

        val profile = IntelligenceProfile(autonomyLevel = "propose_first", allowScheduleAutoApply = false)
        val enforced = service.enforceAgentOutput(raw, profile, lang = "en")

        assertEquals("proposed_change", enforced.effectiveActionTier)
        assertEquals(0, enforced.gatedResponseData.getJSONArray("calendarBlocks").length())
        assertEquals(1, enforced.gatedResponseData.getJSONArray("tasks").length())
        assertNotNull(enforced.pendingProposal)
        assertEquals(1, enforced.pendingProposal!!.proposedBlocks.length())
    }

    @Test
    fun autonomyPermissionService_blocksAllMutationsInObserveOnlyMode() {
        val service = AutonomyPermissionService()
        val raw = JSONObject().apply {
            put("reply", "Let us organize this.")
            put("tasks", JSONArray().put(JSONObject().put("title", "Draft report")))
            put("calendarBlocks", JSONArray())
            put("intentions", JSONArray().put(JSONObject().put("text", "Learn Rust someday")))
        }

        val profile = IntelligenceProfile(autonomyLevel = "observe_only", allowScheduleAutoApply = true)
        val enforced = service.enforceAgentOutput(raw, profile, lang = "ar")

        assertEquals("proposed_change", enforced.effectiveActionTier)
        assertEquals(0, enforced.gatedResponseData.getJSONArray("tasks").length())
        assertEquals(0, enforced.gatedResponseData.getJSONArray("intentions").length())
        assertNotNull(enforced.pendingProposal)
    }

    @Test
    fun automaticOutcomeEvaluator_infersOutcomeFromRealTaskCompletionDeltaAndComputesScorecard() {
        val evaluator = AutomaticOutcomeEvaluator()
        val baseline = WorkspaceSnapshotMetrics(
            openTasksCount = 4,
            completedTasksCount = 1,
            totalMicroSteps = 8,
            completedMicroSteps = 2,
            totalFocusMinutesLogged = 20,
            hasBlueprint = true
        )
        val pendingIntervention = InterventionRecord(
            id = "int_1",
            domain = "execution",
            obstacleHypothesis = "High open task load",
            uncertainty = 0.45,
            strategySelected = "clarify_single_entry_point",
            actionTier = "recommendation",
            outcomeStatus = "pending"
        )

        // First call establishes baseline only (no false positives)
        assertTrue(evaluator.evaluateWorkspaceDelta(baseline, listOf(pendingIntervention)).isEmpty())

        // Second snapshot shows genuine task + micro-step + focus progress
        val progressed = baseline.copy(
            openTasksCount = 3,
            completedTasksCount = 2,
            completedMicroSteps = 4,
            totalFocusMinutesLogged = 45
        )
        val inferences = evaluator.evaluateWorkspaceDelta(progressed, listOf(pendingIntervention))
        assertEquals(1, inferences.size)
        assertEquals("effective", inferences.first().outcomeStatus)
        assertTrue(inferences.first().executionSucceeded)
        assertEquals(1, inferences.first().independenceDelta)

        val evaluatedRecord = pendingIntervention.copy(
            outcomeStatus = "effective",
            executionSucceeded = true,
            independenceDelta = 1
        )
        val restraintRecord = InterventionRecord(
            id = "int_2",
            domain = "execution",
            actionTier = "restraint",
            outcomeStatus = "pending",
            uncertainty = 0.75
        )
        val scorecard = evaluator.computeScorecard(progressed, listOf(evaluatedRecord, restraintRecord))
        assertTrue(scorecard.goalsAligned)
        assertEquals(100, scorecard.gripEffectivenessPct)
        assertEquals(50, scorecard.gripRestraintRatePct)
        assertEquals(1, scorecard.independenceTrend)
    }

    @Test
    fun behavioralEngine_activatesConstructiveDisagreementAndAvoidsFailedStrategies() {
        val engine = BehavioralIntelligenceEngine(repository = null)
        val profile = IntelligenceProfile(
            avoidStrategies = listOf("constructive_scope_negotiation"),
            effectiveStrategies = listOf("scope_reduction_proposal")
        )
        val signal = engine.analyzeContext(
            message = "عايز اخلص كله النهارده في 10 ساعات بدون راحة",
            contextObj = null,
            profile = profile
        )

        assertTrue(signal.constructiveDisagreementNeeded)
        assertNotNull(signal.disagreementReason)
        assertEquals("scope_reduction_proposal", signal.recommendedStrategy)
    }

    @Test
    fun modelRouter_neverCallsGeminiInIndependentModesAndTracksRegistryTelemetry() = runBlocking {
        var geminiCalls = 0
        val fakeGemini = object : ModelProvider {
            override val providerId: String = "gemini"
            override suspend fun generateStructuredJson(
                task: GripAiTaskSchema,
                systemPrompt: String,
                userPrompt: String
            ): StructuredModelResult {
                geminiCalls++
                throw AssertionError("Gemini MUST NOT be called in independent modes!")
            }
        }
        val registry = ModelRegistry()
        val router = ModelRouter(
            tokenStore = null,
            registry = registry,
            firebaseProvider = fakeGemini,
            localProvider = LocalOfflineBehavioralProvider()
        )

        // 1. local_behavioral_only
        val resLocal = router.routeAndGenerate(
            task = GripAiTaskSchema.AGENT,
            enginePreference = "gemini",
            profile = IntelligenceProfile(providerMode = "local_behavioral_only"),
            systemPrompt = "test",
            userPrompt = "Language preference: ar\nUser message: \"\"\"لازم اذاكر الفصل الأول\"\"\""
        )
        assertEquals("offline", resLocal.engineUsed)
        assertEquals(0, geminiCalls)

        // 2. self_hosted_only with unreachable/missing endpoint must NEVER fall back to Gemini
        val resSelfHostedOnly = router.routeAndGenerate(
            task = GripAiTaskSchema.AGENT,
            enginePreference = "gemini",
            profile = IntelligenceProfile(providerMode = "self_hosted_only", customModelEndpoint = null),
            systemPrompt = "test",
            userPrompt = "Language preference: en\nUser message: \"\"\"I need to finish my report\"\"\""
        )
        assertEquals("offline", resSelfHostedOnly.engineUsed)
        assertEquals(0, geminiCalls)

        // Registry recorded telemetry cleanly
        val telemetry = registry.snapshotTelemetry()["offline"]
        assertNotNull(telemetry)
        assertEquals(2, telemetry!!.calls)
        assertEquals(100, telemetry.successRatePct)
    }

    @Test
    fun patternMemoryStore_tracksMultiDayRhythmsRecoveriesAndFrictionDay() {
        val store = BehavioralPatternMemoryStore(context = null)
        val records = listOf(
            DailyBehavioralRecord("2026-12-01", java.util.Calendar.TUESDAY, tasksCompleted = 0, openTasksPeak = 6, focusMinutes = 0, habitsCompleted = 0, budgetRatio = 0.4, scheduleOverlaps = 0, bestHourBucket = "unknown"),
            DailyBehavioralRecord("2026-12-02", java.util.Calendar.WEDNESDAY, tasksCompleted = 3, openTasksPeak = 4, focusMinutes = 40, habitsCompleted = 1, budgetRatio = 0.5, scheduleOverlaps = 0, bestHourBucket = "morning"),
            DailyBehavioralRecord("2026-12-08", java.util.Calendar.TUESDAY, tasksCompleted = 0, openTasksPeak = 7, focusMinutes = 0, habitsCompleted = 0, budgetRatio = 0.6, scheduleOverlaps = 1, bestHourBucket = "unknown"),
            DailyBehavioralRecord("2026-12-09", java.util.Calendar.WEDNESDAY, tasksCompleted = 2, openTasksPeak = 3, focusMinutes = 35, habitsCompleted = 1, budgetRatio = 0.6, scheduleOverlaps = 0, bestHourBucket = "morning")
        )

        val summary = store.computeSummary(records)
        assertEquals(4, summary.trackedDays)
        assertEquals(2, summary.activeDaysLast7)
        assertEquals(2, summary.recoveryEventsCount)
        assertEquals("morning", summary.bestTimeWindow)
        assertEquals(java.util.Calendar.TUESDAY, summary.recurringFrictionDayOfWeek)
        assertTrue(summary.toPromptContext().contains("Best execution window: morning"))
    }

    @Test
    fun modelRouter_usesOnDeviceLlmWhenInstalled_andFallsBackWithoutGemini() = runBlocking {
        var geminiCalls = 0
        var onDeviceCalls = 0
        var shouldFailOnDevice = false

        val fakeGemini = object : ModelProvider {
            override val providerId: String = "gemini"
            override suspend fun generateStructuredJson(
                task: GripAiTaskSchema,
                systemPrompt: String,
                userPrompt: String
            ): StructuredModelResult {
                geminiCalls++
                throw AssertionError("Gemini MUST NOT be called when offline/independent mode is active!")
            }
        }

        val fakeOnDevice = object : ModelProvider {
            override val providerId: String = "on_device_llm"
            override suspend fun generateStructuredJson(
                task: GripAiTaskSchema,
                systemPrompt: String,
                userPrompt: String
            ): StructuredModelResult {
                onDeviceCalls++
                if (shouldFailOnDevice) {
                    throw IllegalStateException("Simulated malformed JSON from local model")
                }
                return StructuredModelResult(
                    data = JSONObject().put("reply", "On-device local response"),
                    engineUsed = "offline",
                    modelId = "litert:Qwen3-0.6B"
                )
            }
        }

        val registry = ModelRegistry()
        val router = ModelRouter(
            tokenStore = null,
            registry = registry,
            firebaseProvider = fakeGemini,
            localProvider = LocalOfflineBehavioralProvider(),
            onDeviceProvider = fakeOnDevice,
            isOnDeviceAvailable = { true }
        )

        // 1. local_behavioral_only uses on-device LLM when available
        val resLocalOnDevice = router.routeAndGenerate(
            task = GripAiTaskSchema.AGENT,
            enginePreference = "offline",
            profile = IntelligenceProfile(providerMode = "local_behavioral_only"),
            systemPrompt = "test",
            userPrompt = "Language preference: ar\nUser message: \"\"\"ساعدني ابدأ\"\"\""
        )
        assertEquals("offline", resLocalOnDevice.engineUsed)
        assertEquals("litert:Qwen3-0.6B", resLocalOnDevice.modelId)
        assertEquals(1, onDeviceCalls)
        assertEquals(0, geminiCalls)

        // 2. When on-device LLM throws, falls back to LocalOfflineBehavioralProvider (still 0 Gemini)
        shouldFailOnDevice = true
        val resFallback = router.routeAndGenerate(
            task = GripAiTaskSchema.AGENT,
            enginePreference = "offline",
            profile = IntelligenceProfile(providerMode = "local_behavioral_only"),
            systemPrompt = "test",
            userPrompt = "Language preference: en\nUser message: \"\"\"Help me start\"\"\""
        )
        assertEquals("offline", resFallback.engineUsed)
        assertEquals(2, onDeviceCalls)
        assertEquals(0, geminiCalls)

        // 3. self_hosted_only with no endpoint tries on-device LLM and never calls Gemini
        shouldFailOnDevice = false
        val resSelfHostedFallback = router.routeAndGenerate(
            task = GripAiTaskSchema.AGENT,
            enginePreference = "gemini",
            profile = IntelligenceProfile(providerMode = "self_hosted_only", customModelEndpoint = null),
            systemPrompt = "test",
            userPrompt = "Language preference: en\nUser message: \"\"\"Plan my morning\"\"\""
        )
        assertEquals("offline", resSelfHostedFallback.engineUsed)
        assertEquals("litert:Qwen3-0.6B", resSelfHostedFallback.modelId)
        assertEquals(3, onDeviceCalls)
        assertEquals(0, geminiCalls)

        val telemetry = registry.snapshotTelemetry()["on_device_llm"]
        assertNotNull(telemetry)
        assertEquals(3, telemetry!!.calls)
        assertEquals(66, telemetry.successRatePct)
    }
}
