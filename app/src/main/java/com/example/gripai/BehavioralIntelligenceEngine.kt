package com.example.gripai

import com.example.data.GripFirestoreRepository
import com.example.data.IntelligenceProfile
import com.example.data.InterventionRecord
import org.json.JSONObject

data class ContextSignalSummary(
    val domain: String,
    val taskCount: Int,
    val completedTasks: Int,
    val scheduledBlockCount: Int,
    val budgetPressureRatio: Double,
    val primaryObstacleHypothesis: String,
    val alternativeHypotheses: List<String>,
    val uncertainty: Double,
    val recommendedStrategy: String,
    val actionTier: String,
    val restraintRecommended: Boolean,
    val constructiveDisagreementNeeded: Boolean = false,
    val disagreementReason: String? = null
)

/**
 * Context Engine + Adaptive Intervention Engine + Outcome Learning Coordinator.
 * Implements GRIP's core behavioral philosophy: zero shame, zero guilt, hypothesis-driven
 * uncertainty calibration, restraint when intervention is unnecessary, constructive disagreement
 * when a plan looks unrealistic, and strict autonomy boundaries.
 */
class BehavioralIntelligenceEngine(
    private val repository: GripFirestoreRepository? = null
) {
    fun analyzeContext(
        message: String,
        contextObj: JSONObject?,
        profile: IntelligenceProfile,
        workspaceMetrics: WorkspaceSnapshotMetrics? = null,
        recentInterventions: List<InterventionRecord> = emptyList()
    ): ContextSignalSummary {
        val tasksArr = contextObj?.optJSONArray("tasks")
        val taskCount = workspaceMetrics?.openTasksCount
            ?: tasksArr?.length()
            ?: contextObj?.optInt("openTasksCount", 0)
            ?: 0
        val completedTasks = workspaceMetrics?.completedTasksCount
            ?: contextObj?.optInt("completedTasksCount", 0)
            ?: 0
        val blocksArr = contextObj?.optJSONArray("blocks")
        val blockCount = workspaceMetrics?.scheduledBlocksCount
            ?: blocksArr?.length()
            ?: contextObj?.optInt("todayBlocksCount", 0)
            ?: 0

        val budgetSpent = contextObj?.optDouble("spent", 0.0) ?: 0.0
        val budgetTotal = contextObj?.optDouble("budgetTotal", 0.0) ?: 0.0
        val budgetRatio = when {
            workspaceMetrics != null && workspaceMetrics.budgetTotal > 0.0 -> workspaceMetrics.budgetRatio
            budgetTotal > 0.0 -> (budgetSpent / budgetTotal).coerceIn(0.0, 2.5)
            else -> 0.0
        }

        val lower = message.lowercase()
        val domain = when {
            listOf("budget", "spent", "money", "egp", "usd", "buy", "اشتري", "ميزانية", "صرفت", "فلوس", "مصروف").any { it in lower } -> "finance"
            listOf("schedule", "time", "clock", "block", "today", "جدول", "وقت", "ساعة", "محاضرة", "ميعاد", "النهارده").any { it in lower } -> "time"
            listOf("habit", "routine", "streak", "again", "missed", "عادة", "روتين", "مواظب", "رجعت", "فوت").any { it in lower } -> "consistency"
            else -> "execution"
        }

        val isSimpleGreetingOrQuestion = message.length < 40 &&
            listOf("?", "؟", "hello", "hi", "سلام", "ازيك", "عامل ايه", "ايه اخبار", "شكرا", "thanks").any { it in lower } &&
            !listOf("جدول", "مهمة", "ميزانية", "ذاكر", "schedule", "task", "budget", "study").any { it in lower }

        // Detect when GRIP should calmly, constructively disagree with an unrealistic plan
        val unrealisticOverloadCue = listOf(
            "كل حاجة النهارده", "اخلص كله", "10 ساعات", "بدون راحة", "all today", "finish everything tonight", "no breaks", "12 hours"
        ).any { it in lower }
        val hasRealOverlap = (workspaceMetrics?.overlappingBlockPairs?.isNotEmpty() == true)
        val hasHeavySchedule = (workspaceMetrics?.totalScheduledMinutes ?: 0) >= 390 || blockCount >= 6
        val constructiveDisagreement = when {
            unrealisticOverloadCue -> true to "Trying to pack everything into one intense stretch raises burnout and drop-off risk; picking 1-2 realistic anchors is more sustainable."
            domain == "time" && hasRealOverlap -> true to "There is already a direct time overlap in the schedule; adding more blocks before clearing the conflict makes execution fragile."
            domain == "finance" && budgetRatio >= 0.90 && listOf("اشتري", "buy", "spend", "اصرف").any { it in lower } ->
                true to "Spending is already at ${(budgetRatio * 100).toInt()}% of the planned allowance; pausing or adjusting the baseline is safer than adding an unplanned expense."
            else -> false to null
        }

        // Learn from recent failures in the same domain so GRIP never blindly repeats ineffective strategies
        val recentlyFailedStrategies = recentInterventions
            .filter { it.domain == domain && (it.outcomeStatus == "ineffective" || it.outcomeStatus == "declined") }
            .map { it.strategySelected }
            .toSet()

        val (primaryHypothesis, alternatives, uncertainty, strategy) = when {
            isSimpleGreetingOrQuestion -> Quadruple(
                "Conversational check-in with no active execution obstacle signaled",
                listOf("User may be warming up before sharing a task", "User simply wants natural conversation"),
                0.78,
                "conversational_restraint"
            )
            constructiveDisagreement.first -> Quadruple(
                "Proposed plan or pace may conflict with realistic capacity or existing commitments",
                listOf("External deadline pressure is compressing available time", "Baseline priorities have not been narrowed yet"),
                0.30,
                choosePersonalizedStrategy("constructive_scope_negotiation", profile, recentlyFailedStrategies)
            )
            domain == "finance" && budgetRatio >= 0.85 -> Quadruple(
                "Spending trajectory is approaching or exceeding planned period allowance",
                listOf("Unplanned essential expense occurred", "Budget baseline may be set unrealistically low"),
                0.38,
                if (profile.allowBudgetAlerts) {
                    choosePersonalizedStrategy("calm_budget_reality_check", profile, recentlyFailedStrategies)
                } else {
                    "neutral_observation"
                }
            )
            domain == "time" && (hasRealOverlap || hasHeavySchedule) -> Quadruple(
                "Schedule density or overlapping blocks may exceed realistic daily cognitive capacity",
                listOf("Competing commitments lack transition buffers", "Priority order among blocks is unclear"),
                if (hasRealOverlap) 0.22 else 0.40,
                choosePersonalizedStrategy("propose_schedule_decompression", profile, recentlyFailedStrategies)
            )
            domain == "consistency" -> Quadruple(
                "Routine interruption or recovery friction after a break in rhythm",
                listOf("Current routine trigger no longer fits daily schedule", "Expected daily volume is too heavy for low-energy days"),
                0.46,
                choosePersonalizedStrategy("low_friction_rhythm_recovery", profile, recentlyFailedStrategies)
            )
            taskCount >= 7 && completedTasks == 0 -> Quadruple(
                "High open-task load may be creating initiation friction or unclear starting priority",
                listOf("Current energy or available time does not match task size", "Emotional resistance or competing priority"),
                0.48,
                choosePersonalizedStrategy("clarify_single_entry_point", profile, recentlyFailedStrategies)
            )
            else -> Quadruple(
                "User is seeking practical execution clarity or next-step structure",
                listOf("Scope definition needed", "Contextual planning or decision support"),
                0.50,
                choosePersonalizedStrategy("practical_collaborative_step", profile, recentlyFailedStrategies)
            )
        }

        val actionTier = when {
            isSimpleGreetingOrQuestion -> "restraint"
            profile.autonomyLevel == "observe_only" -> "observation"
            domain == "time" && !profile.allowScheduleAutoApply -> "proposed_change"
            profile.autonomyLevel == "preauthorized_minor" -> "prepared_action"
            else -> "recommendation"
        }

        return ContextSignalSummary(
            domain = domain,
            taskCount = taskCount,
            completedTasks = completedTasks,
            scheduledBlockCount = blockCount,
            budgetPressureRatio = budgetRatio,
            primaryObstacleHypothesis = primaryHypothesis,
            alternativeHypotheses = alternatives,
            uncertainty = uncertainty,
            recommendedStrategy = strategy,
            actionTier = actionTier,
            restraintRecommended = isSimpleGreetingOrQuestion,
            constructiveDisagreementNeeded = constructiveDisagreement.first,
            disagreementReason = constructiveDisagreement.second
        )
    }

    private fun choosePersonalizedStrategy(
        defaultStrategy: String,
        profile: IntelligenceProfile,
        recentlyFailed: Set<String>
    ): String {
        val blocked = profile.avoidStrategies.toSet() + recentlyFailed
        if (defaultStrategy !in blocked) return defaultStrategy
        val preferred = profile.effectiveStrategies.firstOrNull { it !in blocked }
        if (preferred != null) return preferred
        val fallbackPool = listOf(
            "collaborative_option_framing",
            "scope_reduction_proposal",
            "clarify_single_entry_point",
            "calm_priority_triage"
        )
        return fallbackPool.firstOrNull { it !in blocked } ?: "collaborative_option_framing"
    }

    fun buildBehavioralGuidanceBlock(
        signal: ContextSignalSummary,
        profile: IntelligenceProfile,
        longTermSummary: LongTermBehavioralSummary? = null
    ): String {
        val effective = profile.effectiveStrategies.take(5).joinToString(", ").ifBlank { "none confirmed yet" }
        val avoid = profile.avoidStrategies.take(5).joinToString(", ").ifBlank { "none marked" }
        return buildString {
            appendLine("[GRIP AI BEHAVIORAL INTELLIGENCE LAYER]")
            appendLine("Philosophy: Zero shame, zero guilt, zero judgment, no diagnostic labels, no repetitive generic advice (never default to 'take a 5-minute break').")
            appendLine("Autonomy Policy: ${profile.autonomyLevel} | Action Tier: ${signal.actionTier} | Auto-apply schedule: ${profile.allowScheduleAutoApply}.")
            if (signal.constructiveDisagreementNeeded && signal.disagreementReason != null) {
                appendLine("CONSTRUCTIVE DISAGREEMENT ACTIVE: Calmly disagree with the unrealistic pace/conflict, explain why (${signal.disagreementReason}), offer a grounded alternative, and leave the final decision to the user.")
            } else {
                appendLine("If a user plan looks unrealistic, calmly disagree, explain why, and offer a grounded alternative while letting the user decide.")
            }
            appendLine("Primary Hypothesis (uncertainty=${"%.2f".format(signal.uncertainty)}): ${signal.primaryObstacleHypothesis}")
            appendLine("Alternative Hypotheses: ${signal.alternativeHypotheses.joinToString("; ")}")
            appendLine("Selected Strategy: ${signal.recommendedStrategy} (restraint=${signal.restraintRecommended})")
            appendLine("Individual Evidence — Effective: [$effective] | Avoid repeating: [$avoid]")
            if (longTermSummary != null) {
                appendLine("Multi-Day Rhythm Memory: ${longTermSummary.toPromptContext()}")
            }
        }
    }

    suspend fun logDecisionAndMaybeEvaluate(
        signal: ContextSignalSummary,
        enforcedActionTier: String = signal.actionTier
    ): String? {
        val repo = repository ?: return null
        return repo.recordIntervention(
            domain = signal.domain,
            obstacleHypothesis = signal.primaryObstacleHypothesis,
            uncertainty = signal.uncertainty,
            strategySelected = signal.recommendedStrategy,
            actionTier = enforcedActionTier
        ).getOrNull()
    }

    suspend fun recordOutcomeEvaluation(
        interventionId: String,
        domain: String,
        obstacleCategory: String,
        strategySelected: String,
        uncertainty: Double,
        outcomeStatus: String,
        executionSucceeded: Boolean,
        effortReduced: Boolean,
        sustainable: Boolean,
        independenceDelta: Int
    ): Result<Unit> {
        val repo = repository ?: return Result.success(Unit)
        val updateResult = repo.evaluateInterventionOutcome(
            interventionId = interventionId,
            outcomeStatus = outcomeStatus,
            executionSucceeded = executionSucceeded,
            effortReduced = effortReduced,
            sustainable = sustainable,
            independenceDelta = independenceDelta
        )
        if (updateResult.isFailure) return updateResult

        // Update Level 2 Individual Intelligence based on actual outcomes (not mere compliance)
        val profile = repo.getIntelligenceProfileOnce()
        val updatedEffective = profile.effectiveStrategies.toMutableList()
        val updatedAvoid = profile.avoidStrategies.toMutableList()
        if (outcomeStatus == "effective" && (effortReduced || sustainable)) {
            if (strategySelected !in updatedEffective) updatedEffective.add(0, strategySelected)
            updatedAvoid.remove(strategySelected)
        } else if (outcomeStatus == "ineffective" || outcomeStatus == "declined") {
            if (strategySelected !in updatedAvoid) updatedAvoid.add(0, strategySelected)
            updatedEffective.remove(strategySelected)
        }
        repo.saveIntelligenceProfile(
            profile.copy(
                effectiveStrategies = updatedEffective.take(30),
                avoidStrategies = updatedAvoid.take(30)
            )
        )

        // Level 1 Global Behavioral Research: strictly opt-in, pseudonymous, ZERO PII or task content
        if (profile.researchConsent) {
            val bucket = when {
                uncertainty < 0.35 -> "low"
                uncertainty < 0.70 -> "medium"
                else -> "high"
            }
            val effortDelta = when {
                effortReduced && sustainable -> 2
                effortReduced -> 1
                outcomeStatus == "ineffective" -> -1
                else -> 0
            }
            repo.recordOptInResearchObservation(
                pseudonymousId = profile.pseudonymousResearchId,
                domain = domain,
                obstacleCategory = obstacleCategory,
                strategyCategory = strategySelected,
                uncertaintyBucket = bucket,
                outcomeCategory = outcomeStatus,
                effortDelta = effortDelta
            )
        }
        return Result.success(Unit)
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
