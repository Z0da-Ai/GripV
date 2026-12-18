package com.example.gripai

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class TaskModelSpec(
    val task: GripAiTaskSchema,
    val temperature: Double,
    val maxOutputTokens: Int,
    val preferredRole: String
)

data class ProviderTelemetry(
    val calls: Int = 0,
    val successes: Int = 0,
    val failures: Int = 0,
    val totalLatencyMs: Long = 0L,
    val lastModelId: String = ""
) {
    val avgLatencyMs: Long get() = if (calls > 0) totalLatencyMs / calls else 0L
    val successRatePct: Int get() = if (calls > 0) (successes * 100) / calls else 100
}

/**
 * Provider-independent Model Registry & Observability Layer (Phase A -> B -> C ready).
 * Decouples task inference parameters, model versioning, and live latency/success telemetry
 * from any specific LLM vendor so models can be swapped, specialized, or rolled back cleanly.
 */
class ModelRegistry {

    private val taskSpecs: Map<GripAiTaskSchema, TaskModelSpec> = mapOf(
        GripAiTaskSchema.AGENT to TaskModelSpec(GripAiTaskSchema.AGENT, 0.35, 4096, "behavioral_partner"),
        GripAiTaskSchema.CHUNK_TASK to TaskModelSpec(GripAiTaskSchema.CHUNK_TASK, 0.25, 3072, "execution_planner"),
        GripAiTaskSchema.LIFE_RESET to TaskModelSpec(GripAiTaskSchema.LIFE_RESET, 0.40, 4096, "strategic_reflection"),
        GripAiTaskSchema.MIRROR_ANALYSIS to TaskModelSpec(GripAiTaskSchema.MIRROR_ANALYSIS, 0.30, 6144, "behavioral_analyst"),
        GripAiTaskSchema.VERIFY_RECALL to TaskModelSpec(GripAiTaskSchema.VERIFY_RECALL, 0.15, 2048, "strict_recall_grader"),
        GripAiTaskSchema.DISTILL_MEMORY to TaskModelSpec(GripAiTaskSchema.DISTILL_MEMORY, 0.20, 6144, "memory_architect"),
        GripAiTaskSchema.SYNTHESIZE_CONSCIOUSNESS to TaskModelSpec(GripAiTaskSchema.SYNTHESIZE_CONSCIOUSNESS, 0.35, 6144, "profile_synthesizer")
    )

    private val telemetryByProvider = ConcurrentHashMap<String, ProviderTelemetry>()

    @Volatile
    var lastActiveEngine: String = "standby"
        private set

    @Volatile
    var lastActiveModelId: String = "grip-local-behavioral-v2"
        private set

    fun specFor(task: GripAiTaskSchema): TaskModelSpec {
        return taskSpecs[task] ?: TaskModelSpec(task, 0.3, 4096, "general")
    }

    fun recordCall(providerKey: String, modelId: String, latencyMs: Long, succeeded: Boolean) {
        telemetryByProvider.compute(providerKey) { _, prev ->
            val current = prev ?: ProviderTelemetry()
            current.copy(
                calls = current.calls + 1,
                successes = current.successes + if (succeeded) 1 else 0,
                failures = current.failures + if (succeeded) 0 else 1,
                totalLatencyMs = current.totalLatencyMs + latencyMs.coerceAtLeast(0L),
                lastModelId = modelId
            )
        }
        if (succeeded) {
            lastActiveEngine = providerKey
            lastActiveModelId = modelId
        }
    }

    fun snapshotTelemetry(): Map<String, ProviderTelemetry> = telemetryByProvider.toMap()

    fun toStatusJson(): JSONObject {
        val providersObj = JSONObject()
        for ((key, t) in telemetryByProvider) {
            providersObj.put(
                key,
                JSONObject()
                    .put("calls", t.calls)
                    .put("successRatePct", t.successRatePct)
                    .put("avgLatencyMs", t.avgLatencyMs)
                    .put("lastModelId", t.lastModelId)
            )
        }
        return JSONObject()
            .put("registryVersion", "2.0-phase-a-ready")
            .put("lastActiveEngine", lastActiveEngine)
            .put("lastActiveModelId", lastActiveModelId)
            .put("providers", providersObj)
    }
}
