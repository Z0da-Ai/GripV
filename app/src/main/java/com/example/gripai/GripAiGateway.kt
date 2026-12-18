package com.example.gripai

import android.util.Log
import com.example.data.GripFirestoreRepository
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "GripAiGateway"

data class GatewayResponse(
    val status: Int,
    val bodyJson: String
)

/**
 * Versioned internal GRIP AI Gateway servicing all GRIP-MAX frontend endpoints natively on Android.
 * Preserves 100% compatibility with existing GRIP-MAX API contracts while routing every request
 * through ContextEngine -> AdaptiveInterventionEngine -> PermissionService -> ModelRouter -> OutcomeEvaluation.
 */
class GripAiGateway(
    private val repository: GripFirestoreRepository,
    private val behavioralEngine: BehavioralIntelligenceEngine = BehavioralIntelligenceEngine(repository),
    private val modelRouter: ModelRouter = ModelRouter(),
    private val autonomyService: AutonomyPermissionService = AutonomyPermissionService(),
    private val profileProvider: suspend () -> com.example.data.IntelligenceProfile = { repository.getIntelligenceProfileOnce() },
    private val latestWorkspaceMetricsProvider: () -> WorkspaceSnapshotMetrics? = { null },
    private val recentInterventionsProvider: () -> List<com.example.data.InterventionRecord> = { emptyList() },
    private val longTermSummaryProvider: () -> LongTermBehavioralSummary? = { null },
    private val onDeviceStatusProvider: () -> OnDeviceModelState? = { null },
    private val onProposalQueued: (PendingProposedAction) -> Unit = {}
) {

    suspend fun handleRequest(path: String, method: String, rawBody: String): GatewayResponse {
        val cleanPath = path.substringBefore('?')
        val body = try {
            if (rawBody.isBlank()) JSONObject() else JSONObject(rawBody)
        } catch (_: Exception) {
            JSONObject()
        }

        return try {
            when {
                cleanPath == "/api/health" -> handleHealth()
                cleanPath == "/api/admin/me" -> GatewayResponse(
                    200,
                    JSONObject()
                        .put("isAdmin", false)
                        .put("role", JSONObject.NULL)
                        .put("permissions", JSONArray())
                        .toString()
                )
                cleanPath == "/api/ai/agent" && method == "POST" -> handleAgent(body)
                cleanPath == "/api/ai/life-reset" && method == "POST" -> handleLifeReset(body)
                cleanPath == "/api/ai/mirror-analysis" && method == "POST" -> handleMirrorAnalysis(body)
                cleanPath == "/api/ai/chunk-task" && method == "POST" -> handleChunkTask(body)
                cleanPath == "/api/ai/verify-recall" && method == "POST" -> handleVerifyRecall(body)
                cleanPath == "/api/ai/distill-memory" && method == "POST" -> handleDistillMemory(body)
                cleanPath == "/api/ai/synthesize-consciousness" && method == "POST" -> handleSynthesizeConsciousness(body)
                cleanPath == "/api/ai/intelligence/status" -> handleIntelligenceStatus()
                cleanPath == "/api/ai/intelligence/outcome" && method == "POST" -> handleOutcomeEvaluation(body)
                else -> GatewayResponse(
                    404,
                    JSONObject().put("error", "Unknown GRIP AI gateway route: $cleanPath").toString()
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gateway error on $cleanPath", e)
            GatewayResponse(
                503,
                JSONObject().put("error", e.localizedMessage ?: "GRIP AI service temporarily unavailable.").toString()
            )
        }
    }

    private suspend fun handleHealth(): GatewayResponse {
        val profile = profileProvider()
        val onDevice = onDeviceStatusProvider()
        val hasCustom = !profile.customModelEndpoint.isNullOrBlank() &&
            profile.customModelEndpoint.startsWith("https://")
        val geminiDisabled = profile.providerMode == "self_hosted_only" ||
            profile.providerMode == "local_behavioral_only"
        val payload = JSONObject().apply {
            put("ok", true)
            put("geminiConfigured", !geminiDisabled)
            put("geminiModel", if (geminiDisabled) "disabled" else "gemini-4-hydrogen")
            put("standaloneOnDevice", true)
            put("onDeviceModelInstalled", onDevice?.isInstalled == true)
            put("onDeviceModelId", onDevice?.installedModelId ?: JSONObject.NULL)
            put("onDeviceEngineReady", onDevice?.isEngineReady == true)
            put("openSourceConfigured", hasCustom)
            put("openSourceModel", profile.customModelName?.ifBlank { "gemma3:4b" } ?: "gemma3:4b")
            put("providerMode", profile.providerMode)
            put("geminiIndependentMode", geminiDisabled)
            put("gripAiGatewayVersion", "2.1-android-litertlm-offline")
            put("autonomyLevel", profile.autonomyLevel)
            put("registry", modelRouter.registry.toStatusJson())
        }
        return GatewayResponse(200, payload.toString())
    }

    private suspend fun handleIntelligenceStatus(): GatewayResponse {
        val profile = profileProvider()
        val onDevice = onDeviceStatusProvider()
        val payload = JSONObject().apply {
            put("autonomyLevel", profile.autonomyLevel)
            put("allowScheduleAutoApply", profile.allowScheduleAutoApply)
            put("allowBudgetAlerts", profile.allowBudgetAlerts)
            put("researchConsent", profile.researchConsent)
            put("effectiveStrategies", JSONArray(profile.effectiveStrategies))
            put("avoidStrategies", JSONArray(profile.avoidStrategies))
            put("providerMode", profile.providerMode)
            put("geminiIndependent", profile.providerMode == "self_hosted_only" || profile.providerMode == "local_behavioral_only")
            put("selfHostedConfigured", !profile.customModelEndpoint.isNullOrBlank())
            put("onDeviceModelInstalled", onDevice?.isInstalled == true)
            put("onDeviceModelId", onDevice?.installedModelId ?: JSONObject.NULL)
            put("onDeviceEngineReady", onDevice?.isEngineReady == true)
            put("registry", modelRouter.registry.toStatusJson())
        }
        return GatewayResponse(200, payload.toString())
    }

    private suspend fun handleOutcomeEvaluation(body: JSONObject): GatewayResponse {
        val interventionId = body.optString("interventionId").trim()
        if (interventionId.isBlank()) {
            return GatewayResponse(400, JSONObject().put("error", "interventionId is required").toString())
        }
        val res = behavioralEngine.recordOutcomeEvaluation(
            interventionId = interventionId,
            domain = body.optString("domain", "execution"),
            obstacleCategory = body.optString("obstacleCategory", "general_friction"),
            strategySelected = body.optString("strategySelected", "contextual_support"),
            uncertainty = body.optDouble("uncertainty", 0.5),
            outcomeStatus = body.optString("outcomeStatus", "mixed"),
            executionSucceeded = body.optBoolean("executionSucceeded", false),
            effortReduced = body.optBoolean("effortReduced", false),
            sustainable = body.optBoolean("sustainable", false),
            independenceDelta = body.optInt("independenceDelta", 0)
        )
        return if (res.isSuccess) {
            GatewayResponse(200, JSONObject().put("ok", true).toString())
        } else {
            GatewayResponse(500, JSONObject().put("error", res.exceptionOrNull()?.message ?: "Failed to record outcome").toString())
        }
    }

    private suspend fun handleAgent(body: JSONObject): GatewayResponse {
        val message = body.optString("message").trim()
        if (message.isBlank()) {
            return GatewayResponse(400, JSONObject().put("error", "Message is required.").toString())
        }
        val lang = if (body.optString("lang") == "en") "en" else "ar"
        val currency = body.optString("currency", "PTS").trim().uppercase().take(8).ifBlank { "PTS" }
        val enginePreference = body.optString("enginePreference", "gemini")
        val userMemory = body.optString("userMemory").trim().take(7000)
        val contextObj = body.optJSONObject("context")
        val historyArr = body.optJSONArray("history")
        val transcript = formatTranscript(historyArr, maxItems = 10, maxChars = 280)

        val profile = profileProvider()
        val signal = behavioralEngine.analyzeContext(
            message = message,
            contextObj = contextObj,
            profile = profile,
            workspaceMetrics = latestWorkspaceMetricsProvider(),
            recentInterventions = recentInterventionsProvider()
        )
        val behavioralGuidance = behavioralEngine.buildBehavioralGuidanceBlock(
            signal = signal,
            profile = profile,
            longTermSummary = longTermSummaryProvider()
        )

        val systemPrompt = """
            You are Grip (جريب), a calm, intelligent, context-aware behavioral assistance and execution partner for managing execution, time, and finances.
            Match the user's EXACT language and dialect (Egyptian Arabic if Egyptian, Gulf/Levantine if used, English if English).
            $behavioralGuidance
            Core Rules:
            1. Give a genuinely helpful, direct, calm answer (2-4 sentences max, plain text, no markdown asterisks). Never shame, guilt, judge, diagnose, or give repetitive generic advice.
            2. If the user asks a real question, answer it clearly — NEVER claim you saved something if you did not extract any tasks/calendarBlocks/intentions.
            3. Extract structured tasks ONLY when the user explicitly mentions something they need to do, study, call, submit, or prepare. Each task must have 2-3 tiny concrete microSteps (3-15 min each).
            4. Extract calendarBlocks ONLY when a concrete time is mentioned (24h HH:MM format). Respect user autonomy: propose schedule changes clearly in your reply when auto-apply is off.
            5. Extract intentions ONLY when the user drops a fleeting idea or future wish.
            6. Do NOT invent fake tasks or blocks for normal conversation or questions. Finance math/FX is reconciled deterministically by the client ledger.
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("Language preference: $lang")
            appendLine("Preferred currency: $currency")
            if (userMemory.isNotBlank()) {
                appendLine("User Memory Vault:\n$userMemory")
            }
            if (contextObj != null) {
                appendLine("Workspace Context: ${contextObj.toString().take(2200)}")
            }
            if (transcript.isNotBlank()) {
                appendLine("Recent conversation:\n$transcript")
            }
            appendLine("User message: \"\"\"$message\"\"\"")
        }

        val result = modelRouter.routeAndGenerate(
            task = GripAiTaskSchema.AGENT,
            enginePreference = enginePreference,
            profile = profile,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )

        // Deterministically enforce autonomy boundaries BEFORE returning payload to frontend
        val preliminaryEnforcement = autonomyService.enforceAgentOutput(
            rawData = result.data,
            profile = profile,
            lang = lang,
            interventionId = null
        )

        // Log behavioral decision with the ACTUAL enforced actionTier for Level 2 outcome learning
        val interventionId = behavioralEngine.logDecisionAndMaybeEvaluate(
            signal = signal,
            enforcedActionTier = preliminaryEnforcement.effectiveActionTier
        )

        preliminaryEnforcement.pendingProposal?.let { proposal ->
            onProposalQueued(proposal.copy(interventionId = interventionId))
        }

        val responseJson = JSONObject().apply {
            put("data", preliminaryEnforcement.gatedResponseData)
            put("engineUsed", result.engineUsed)
            put("modelId", result.modelId)
            put("actionTier", preliminaryEnforcement.effectiveActionTier)
            if (interventionId != null) {
                put("interventionId", interventionId)
            }
        }
        return GatewayResponse(200, responseJson.toString())
    }

    private suspend fun handleLifeReset(body: JSONObject): GatewayResponse {
        val rawMsg = body.optString("userMessage").ifBlank { body.optString("message") }.trim().take(4000)
        val userMemory = body.optString("userMemory").trim().take(8000)
        val currentStage = body.optInt("currentStage", body.optInt("stage", 1)).coerceIn(1, 3)
        val isStart = body.optBoolean("isStart", false)
        val lang = if (body.optString("lang") == "en") "en" else "ar"
        val enginePreference = body.optString("enginePreference", "gemini")
        val transcript = formatTranscript(body.optJSONArray("history"), maxItems = 14, maxChars = 600)
        val profile = profileProvider()

        val systemPrompt = """
            You are Grip (جريب), a candid, calm, psychologically grounded strategic partner guiding the user through the 3-stage Life Reset protocol.
            Match the user's language (Arabic/Egyptian or English). Zero shame, zero guilt, zero fluff.
            Stage 1 extracts antiVision (the reality they refuse to repeat).
            Stage 2 extracts vision and oneYearGoal (who they are building toward).
            Stage 3 extracts oneMonthProject, 2-3 concrete dailyLevers, and 2 constraints.
            Ask only 1-2 sharp, natural questions per turn. Never use markdown symbols. Keep replies to 2-4 concise sentences.
            Only populate blueprintUpdate fields that the user actually answered.
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("Language: ${if (lang == "ar") "Arabic (natural conversational Egyptian/MSA)" else "English"}")
            if (userMemory.isNotBlank()) appendLine("User Memory Vault:\n$userMemory")
            appendLine("Current Stage: $currentStage of 3.")
            if (transcript.isNotBlank()) appendLine("Session History:\n$transcript")
            if (isStart) {
                appendLine("Start the 1-Day Reset session now with Stage 1 (Anti-Vision) and ask 1 piercing, grounded question.")
            } else {
                appendLine("User reply: \"\"\"$rawMsg\"\"\"")
                appendLine("Respond thoughtfully, update the relevant blueprintUpdate fields, and advance stage cleanly when ready.")
            }
        }

        val result = modelRouter.routeAndGenerate(
            task = GripAiTaskSchema.LIFE_RESET,
            enginePreference = enginePreference,
            profile = profile,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )
        return wrapModelResult(result)
    }

    private suspend fun handleMirrorAnalysis(body: JSONObject): GatewayResponse {
        val userMemory = body.optString("userMemory").trim().take(12000)
        val extraAnswers = body.optString("extraAnswers").trim().take(4000)
        val lang = if (body.optString("lang") == "en") "en" else "ar"
        val enginePreference = body.optString("enginePreference", "gemini")
        val behavioralContext = body.optJSONObject("context") ?: JSONObject()
        val profile = profileProvider()

        val systemPrompt = """
            You are Grip's Strategic Mirror — an honest, calm, sharp behavioral analyst.
            Analyze the user's saved memory vault, their real in-app behavioral telemetry, and any follow-up answers.
            Never reduce difficulties to diagnoses or lack of discipline. Be specific to their actual evidence (never generic platitudes).
            Match their language (Arabic or English).
            Return 5 distinct sections (unfairAdvantages, blindSpots, rootIssues, actionPlan, lifeBalanceMap) plus 3 sharp, non-repetitive deepQuestions tailored to what is still unclear.
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("Language: ${if (lang == "ar") "Arabic" else "English"}")
            appendLine("User Memory Vault: ${userMemory.ifBlank { "None uploaded yet" }}")
            appendLine("Real Behavioral Context from Grip: ${behavioralContext.toString().take(4000)}")
            if (extraAnswers.isNotBlank()) {
                appendLine("User Follow-Up Answers to Previous Deep Questions:\n$extraAnswers")
            }
        }

        val result = modelRouter.routeAndGenerate(
            task = GripAiTaskSchema.MIRROR_ANALYSIS,
            enginePreference = enginePreference,
            profile = profile,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )
        return wrapModelResult(result)
    }

    private suspend fun handleChunkTask(body: JSONObject): GatewayResponse {
        val title = body.optString("title").trim().take(300)
        val notes = body.optString("notes").trim().take(4000)
        if (title.isBlank() && notes.isBlank()) {
            return GatewayResponse(400, JSONObject().put("error", "Provide a task or topic to chunk.").toString())
        }
        val lang = if (body.optString("lang") == "en") "en" else "ar"
        val enginePreference = body.optString("enginePreference", "gemini")
        val profile = profileProvider()

        val systemPrompt = "You are Grip, a calm execution partner. Break the given task or topic into 4 to 6 concrete, tiny, friction-free physical micro-steps (first step 3-5 minutes to lower initiation friction; remaining steps 8-18 minutes). Plain text, no markdown, zero guilt."
        val userPrompt = "Language: ${if (lang == "ar") "Arabic" else "English"}\nTask: \"${title.ifBlank { "Execution Session" }}\"\nNotes / Details: \"\"\"${notes.ifBlank { "None" }}\"\"\""

        val result = modelRouter.routeAndGenerate(
            task = GripAiTaskSchema.CHUNK_TASK,
            enginePreference = enginePreference,
            profile = profile,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )
        return wrapModelResult(result)
    }

    private suspend fun handleVerifyRecall(body: JSONObject): GatewayResponse {
        val checkpointTitle = body.optString("checkpointTitle").trim().take(200)
        val sourceExcerpt = body.optString("sourceExcerpt").trim().take(5000)
        val studentAnswer = body.optString("studentAnswer").trim().take(2500)
        if (studentAnswer.isBlank()) {
            return GatewayResponse(400, JSONObject().put("error", "Student recall answer is required.").toString())
        }
        val questionsArr = body.optJSONArray("recallQuestions")
        val questions = buildList {
            if (questionsArr != null) {
                for (i in 0 until minOf(questionsArr.length(), 5)) {
                    add(questionsArr.optString(i))
                }
            }
        }
        val lang = if (body.optString("lang") == "en") "en" else "ar"
        val enginePreference = body.optString("enginePreference", "gemini")
        val profile = profileProvider()

        val systemPrompt = """
            You are Grip's honest, constructive Active Recall verifier.
            Grade the student's closed-book recall answer fairly against the actual reference content.
            - Reject gibberish, random numbers, empty filler, or off-topic answers (passed: false, score < 60).
            - Pass (passed: true, score >= 60) when the user demonstrates genuine grasp of the core concept/mechanism, even if phrased casually in Egyptian Arabic or brief bullet points.
            - Give 1-2 sentences of specific, calm, zero-shame feedback and list up to 3 missingPoints.
        """.trimIndent()

        val userPrompt = """
            Language: ${if (lang == "ar") "Arabic" else "English"}
            Checkpoint: $checkpointTitle
            Recall Questions Asked: ${questions.joinToString(" | ")}
            Actual Reference Excerpt:
            \"\"\"${sourceExcerpt.ifBlank { checkpointTitle }}\"\"\"
            Student's Closed-Book Answer:
            \"\"\"$studentAnswer\"\"\"
        """.trimIndent()

        val result = modelRouter.routeAndGenerate(
            task = GripAiTaskSchema.VERIFY_RECALL,
            enginePreference = enginePreference,
            profile = profile,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )
        return wrapModelResult(result)
    }

    private suspend fun handleDistillMemory(body: JSONObject): GatewayResponse {
        val transcriptArr = body.optJSONArray("transcript")
        if (transcriptArr == null || transcriptArr.length() == 0) {
            return GatewayResponse(400, JSONObject().put("error", "Conversation transcript is required to distill.").toString())
        }
        val existingConsciousness = body.optString("existingConsciousness").trim().take(7000)
        val importedMemories = body.optString("importedMemories").trim().take(4000)
        val lang = if (body.optString("lang") == "en") "en" else "ar"
        val enginePreference = body.optString("enginePreference", "gemini")
        val formatted = formatTranscript(transcriptArr, maxItems = 28, maxChars = 500)
        val profile = profileProvider()

        val systemPrompt = """
            You are Grip's Individual Memory Architect.
            Grip never hoards raw chat transcripts. Merge every meaningful signal from the ending conversation into the user's persistent Living Consciousness.
            Rules:
            - Produce "updatedConsciousness": a structured plain-text profile (clear section headers, NO markdown asterisks, 1200 to 5500 chars) preserving established long-term facts while updating evolving goals, execution patterns, friction triggers, financial mindset, and preferences.
            - Never assign rigid permanent behavioral labels or diagnoses.
            - Return "sessionHighlights": 2 to 4 short insights extracted from this session.
            - Write in ${if (lang == "ar") "clear Arabic" else "clear English"}.
        """.trimIndent()

        val userPrompt = """
            Existing Living Consciousness:
            \"\"\"${existingConsciousness.ifBlank { "None yet — first distilled session." }}\"\"\"
            Reference Imported Memories:
            \"\"\"${importedMemories.ifBlank { "None" }}\"\"\"
            Ending Raw Chat Transcript:
            \"\"\"$formatted\"\"\"
        """.trimIndent()

        val result = modelRouter.routeAndGenerate(
            task = GripAiTaskSchema.DISTILL_MEMORY,
            enginePreference = enginePreference,
            profile = profile,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )
        return wrapModelResult(result)
    }

    private suspend fun handleSynthesizeConsciousness(body: JSONObject): GatewayResponse {
        val answers = body.optJSONObject("answers") ?: JSONObject()
        val importedMemories = body.optString("importedMemories").trim().take(9000)
        val lang = if (body.optString("lang") == "en") "en" else "ar"
        val enginePreference = body.optString("enginePreference", "gemini")
        val profile = profileProvider()

        val systemPrompt = """
            You are Grip's Personal Consciousness Architect.
            Build a deeply personalized, respectful, zero-shame partner memory profile from the user's discovery answers and optional imported memories:
            1. "unifiedConsciousness": structured plain text (no markdown asterisks, 1200-5000 chars) capturing daily anchors, goals, execution friction patterns, and preferences without rigid diagnostic labels.
            2. Tailored Reset Blueprint: antiVision, vision, oneYearGoal, oneMonthProject, dailyLevers (2-3 concrete actions).
            3. "starterHabits": 2 to 3 realistic habits stacked onto daily anchors ("attachedTo") and gently displacing friction habits ("replaces").
            4. "partnerGreeting": 2 warm, calm, grounded sentences welcoming them.
            Write in ${if (lang == "ar") "natural Egyptian/clear Arabic" else "clear, warm English"}.
        """.trimIndent()

        val userPrompt = """
            Discovery Interview Answers:
            ${answers.toString().take(4500)}
            Combined Imported AI Memories:
            \"\"\"${importedMemories.ifBlank { "None pasted yet — rely on Discovery Interview answers." }}\"\"\"
        """.trimIndent()

        val result = modelRouter.routeAndGenerate(
            task = GripAiTaskSchema.SYNTHESIZE_CONSCIOUSNESS,
            enginePreference = enginePreference,
            profile = profile,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )
        return wrapModelResult(result)
    }

    private fun wrapModelResult(result: StructuredModelResult): GatewayResponse {
        val out = JSONObject()
            .put("data", result.data)
            .put("engineUsed", result.engineUsed)
            .put("modelId", result.modelId)
        return GatewayResponse(200, out.toString())
    }

    private fun formatTranscript(arr: JSONArray?, maxItems: Int, maxChars: Int): String {
        if (arr == null || arr.length() == 0) return ""
        val startIdx = (arr.length() - maxItems).coerceAtLeast(0)
        return buildString {
            for (i in startIdx until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val role = if (item.optString("role") == "user") "User" else "Grip"
                val text = item.optString("text").trim().take(maxChars)
                if (text.isNotBlank()) {
                    appendLine("$role: $text")
                }
            }
        }.trim()
    }
}
