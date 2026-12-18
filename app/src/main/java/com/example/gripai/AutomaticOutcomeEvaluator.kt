package com.example.gripai

import com.example.data.InterventionRecord
import kotlin.math.roundToInt

data class AutoOutcomeInference(
    val interventionId: String,
    val domain: String,
    val obstacleCategory: String,
    val strategySelected: String,
    val uncertainty: Double,
    val outcomeStatus: String,
    val executionSucceeded: Boolean,
    val effortReduced: Boolean,
    val sustainable: Boolean,
    val independenceDelta: Int,
    val evidenceSummary: String
)

data class OutcomeAndMetaScorecard(
    val executionRatePct: Int = 0,
    val consistencyRatePct: Int = 0,
    val independenceTrend: Int = 0,
    val goalsAligned: Boolean = false,
    val totalInterventions: Int = 0,
    val evaluatedInterventions: Int = 0,
    val gripEffectivenessPct: Int = 0,
    val gripRestraintRatePct: Int = 0,
    val avgUncertaintyPct: Int = 50
)

/**
 * Automatic Outcome Evaluation & Meta-Intelligence Service.
 * Evaluates real-world behavioral progress from workspace deltas rather than confusing
 * user compliance with genuine improvement, and audits GRIP's own decision quality.
 */
class AutomaticOutcomeEvaluator {

    private var previousMetrics: WorkspaceSnapshotMetrics? = null

    /**
     * Compares new workspace telemetry against the prior baseline to infer real-world
     * outcomes for any pending interventions without claiming causation from weak signals.
     */
    fun evaluateWorkspaceDelta(
        current: WorkspaceSnapshotMetrics,
        recentInterventions: List<InterventionRecord>
    ): List<AutoOutcomeInference> {
        val prev = previousMetrics
        previousMetrics = current
        if (prev == null) return emptyList()

        val completedTasksDelta = (current.completedTasksCount - prev.completedTasksCount).coerceAtLeast(0)
        val completedMicroDelta = (current.completedMicroSteps - prev.completedMicroSteps).coerceAtLeast(0)
        val focusDelta = (current.totalFocusMinutesLogged - prev.totalFocusMinutesLogged).coerceAtLeast(0)
        val habitsDelta = (current.completedHabitsToday - prev.completedHabitsToday).coerceAtLeast(0)
        val resolvedOverlaps = (prev.overlappingBlockPairs.size - current.overlappingBlockPairs.size).coerceAtLeast(0)
        val reducedOverload = prev.totalScheduledMinutes >= 420 &&
            current.totalScheduledMinutes < prev.totalScheduledMinutes - 30

        val pending = recentInterventions.filter { it.outcomeStatus == "pending" && it.actionTier != "restraint" }
        if (pending.isEmpty()) return emptyList()

        val inferences = mutableListOf<AutoOutcomeInference>()
        // Only attribute the most recent matching pending intervention per domain to avoid over-crediting
        val matchedDomains = mutableSetOf<String>()

        for (record in pending) {
            if (record.domain in matchedDomains) continue
            when (record.domain) {
                "execution" -> {
                    val strongExecution = completedTasksDelta >= 1 || (completedMicroDelta >= 2 && focusDelta >= 10)
                    val partialExecution = completedMicroDelta >= 1 || focusDelta >= 10
                    if (strongExecution || partialExecution) {
                        matchedDomains.add("execution")
                        inferences.add(
                            AutoOutcomeInference(
                                interventionId = record.id,
                                domain = record.domain,
                                obstacleCategory = record.obstacleHypothesis.take(80),
                                strategySelected = record.strategySelected,
                                uncertainty = record.uncertainty,
                                outcomeStatus = if (strongExecution) "effective" else "mixed",
                                executionSucceeded = true,
                                effortReduced = completedMicroDelta >= 1,
                                sustainable = strongExecution && focusDelta >= 10,
                                independenceDelta = if (strongExecution) 1 else 0,
                                evidenceSummary = "Auto-verified: +$completedTasksDelta tasks, +$completedMicroDelta steps, +${focusDelta}m focus"
                            )
                        )
                    }
                }

                "time" -> {
                    if (resolvedOverlaps >= 1 || reducedOverload) {
                        matchedDomains.add("time")
                        inferences.add(
                            AutoOutcomeInference(
                                interventionId = record.id,
                                domain = record.domain,
                                obstacleCategory = record.obstacleHypothesis.take(80),
                                strategySelected = record.strategySelected,
                                uncertainty = record.uncertainty,
                                outcomeStatus = "effective",
                                executionSucceeded = true,
                                effortReduced = true,
                                sustainable = true,
                                independenceDelta = 1,
                                evidenceSummary = "Auto-verified: resolved $resolvedOverlaps overlap(s) / decompressed schedule"
                            )
                        )
                    }
                }

                "consistency" -> {
                    if (habitsDelta >= 1 || focusDelta >= 15) {
                        matchedDomains.add("consistency")
                        inferences.add(
                            AutoOutcomeInference(
                                interventionId = record.id,
                                domain = record.domain,
                                obstacleCategory = record.obstacleHypothesis.take(80),
                                strategySelected = record.strategySelected,
                                uncertainty = record.uncertainty,
                                outcomeStatus = if (habitsDelta >= 1) "effective" else "mixed",
                                executionSucceeded = true,
                                effortReduced = habitsDelta >= 1,
                                sustainable = habitsDelta >= 1,
                                independenceDelta = if (habitsDelta >= 1) 1 else 0,
                                evidenceSummary = "Auto-verified: +$habitsDelta habit check-in(s), +${focusDelta}m focus"
                            )
                        )
                    }
                }
            }
        }
        return inferences
    }

    /**
     * Computes GRIP's 4 fundamental outcome metrics (Execution, Consistency, Independence, Goals)
     * plus Meta-Intelligence self-evaluation metrics (Effectiveness, Restraint Rate, Uncertainty).
     */
    fun computeScorecard(
        metrics: WorkspaceSnapshotMetrics,
        interventions: List<InterventionRecord>
    ): OutcomeAndMetaScorecard {
        val totalTasks = metrics.openTasksCount + metrics.completedTasksCount
        val taskExecPct = if (totalTasks > 0) {
            ((metrics.completedTasksCount.toDouble() / totalTasks) * 100.0).roundToInt()
        } else {
            0
        }

        val evaluated = interventions.filter { it.outcomeStatus != "pending" }
        val effectiveCount = evaluated.count { it.outcomeStatus == "effective" }
        val executionSucceededCount = evaluated.count { it.executionSucceeded }

        val combinedExecutionPct = when {
            totalTasks > 0 && evaluated.isNotEmpty() -> {
                val intExecPct = ((executionSucceededCount.toDouble() / evaluated.size) * 100.0).roundToInt()
                ((taskExecPct + intExecPct) / 2.0).roundToInt()
            }
            totalTasks > 0 -> taskExecPct
            evaluated.isNotEmpty() -> ((executionSucceededCount.toDouble() / evaluated.size) * 100.0).roundToInt()
            else -> 0
        }

        val consistencyPct = when {
            metrics.habitsCount > 0 -> ((metrics.completedHabitsToday.toDouble() / metrics.habitsCount) * 100.0).roundToInt().coerceIn(0, 100)
            metrics.totalFocusMinutesLogged > 0 -> (metrics.totalFocusMinutesLogged.coerceAtMost(120) * 100 / 120)
            else -> 0
        }

        val independenceTrend = evaluated.sumOf { it.independenceDelta }

        val restraintCount = interventions.count {
            it.actionTier == "restraint" || it.actionTier == "observation"
        }
        val restraintPct = if (interventions.isNotEmpty()) {
            ((restraintCount.toDouble() / interventions.size) * 100.0).roundToInt()
        } else {
            100
        }

        val effectivenessPct = if (evaluated.isNotEmpty()) {
            ((effectiveCount.toDouble() / evaluated.size) * 100.0).roundToInt()
        } else {
            0
        }

        val avgUncertaintyPct = if (interventions.isNotEmpty()) {
            ((interventions.map { it.uncertainty }.average()) * 100.0).roundToInt().coerceIn(0, 100)
        } else {
            50
        }

        return OutcomeAndMetaScorecard(
            executionRatePct = combinedExecutionPct.coerceIn(0, 100),
            consistencyRatePct = consistencyPct.coerceIn(0, 100),
            independenceTrend = independenceTrend,
            goalsAligned = metrics.hasBlueprint,
            totalInterventions = interventions.size,
            evaluatedInterventions = evaluated.size,
            gripEffectivenessPct = effectivenessPct.coerceIn(0, 100),
            gripRestraintRatePct = restraintPct.coerceIn(0, 100),
            avgUncertaintyPct = avgUncertaintyPct
        )
    }
}
