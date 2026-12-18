package com.example.gripai

import org.json.JSONObject

/**
 * 100% offline, zero-Gemini, zero-server ModelProvider backed by an open-weight `.litertlm`
 * model running directly on the Android device via Google's official LiteRT-LM runtime.
 */
class LiteRtLmModelProvider(
    private val modelManager: OnDeviceModelManager,
    private val registry: ModelRegistry = ModelRegistry()
) : ModelProvider {

    override val providerId: String = "on_device_llm"

    fun isAvailable(): Boolean = modelManager.hasInstalledModel()

    override suspend fun generateStructuredJson(
        task: GripAiTaskSchema,
        systemPrompt: String,
        userPrompt: String
    ): StructuredModelResult {
        val spec = registry.specFor(task)
        val jsonContract = schemaHintFor(task)
        val strictSystemPrompt = buildString {
            appendLine(systemPrompt)
            appendLine()
            appendLine("OUTPUT REQUIREMENT: Reply with ONLY one valid JSON object matching this shape. No markdown fences, no extra text.")
            appendLine(jsonContract)
        }
        val raw = modelManager.generateJson(
            systemPrompt = strictSystemPrompt,
            userPrompt = userPrompt,
            temperature = spec.temperature
        )
        val cleaned = raw
            .replace("```json", "")
            .replace("```", "")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) {
            throw IllegalStateException("On-device LLM did not emit a valid JSON object.")
        }
        val parsed = JSONObject(cleaned.substring(start, end + 1))
        return StructuredModelResult(
            data = parsed,
            engineUsed = "offline",
            modelId = "litert:${modelManager.currentModelLabel()}"
        )
    }

    private fun schemaHintFor(task: GripAiTaskSchema): String = when (task) {
        GripAiTaskSchema.AGENT -> """{"reply":"string","mood":"happy|excited|listening|reading|lightbulb|stern|sleeping|celebrating|peeking|confused","spendingAdvice":"string","tasks":[{"title":"string","subject":"string","estimatedMinutes":20,"microSteps":[{"text":"string","minutes":5}]}],"calendarBlocks":[{"title":"string","startTime":"HH:MM","durationMin":45,"category":"lecture|study|personal|rest","isFirstLecture":false,"prepMinutesBefore":10}],"intentions":[{"text":"string"}]}"""
        GripAiTaskSchema.CHUNK_TASK -> """{"suggestedTitle":"string","subject":"string","estimatedMinutes":35,"steps":[{"text":"string","minutes":5}]}"""
        GripAiTaskSchema.LIFE_RESET -> """{"reply":"string","stage":1,"mood":"reading","blueprintUpdate":{"antiVision":"string","vision":"string","oneYearGoal":"string","oneMonthProject":"string","dailyLevers":["string"],"constraints":["string"]}}"""
        GripAiTaskSchema.MIRROR_ANALYSIS -> """{"unfairAdvantages":"string","blindSpots":"string","rootIssues":"string","actionPlan":"string","lifeBalanceMap":"string","deepQuestions":["string"]}"""
        GripAiTaskSchema.VERIFY_RECALL -> """{"passed":true,"score":75,"feedback":"string","missingPoints":["string"]}"""
        GripAiTaskSchema.DISTILL_MEMORY -> """{"updatedConsciousness":"string","sessionHighlights":["string"]}"""
        GripAiTaskSchema.SYNTHESIZE_CONSCIOUSNESS -> """{"unifiedConsciousness":"string","antiVision":"string","vision":"string","oneYearGoal":"string","oneMonthProject":"string","dailyLevers":["string"],"starterHabits":[{"title":"string","frequency":"daily|weekly","attachedTo":"string","replaces":"string"}],"partnerGreeting":"string"}"""
    }
}
