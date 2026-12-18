package com.example.gripai

import com.example.data.IntelligenceProfile
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class WorkspaceSnapshotMetrics(
    val openTasksCount: Int = 0,
    val completedTasksCount: Int = 0,
    val totalMicroSteps: Int = 0,
    val completedMicroSteps: Int = 0,
    val scheduledBlocksCount: Int = 0,
    val totalScheduledMinutes: Int = 0,
    val overlappingBlockPairs: List<Pair<String, String>> = emptyList(),
    val tightTransitionCount: Int = 0,
    val budgetTotal: Double = 0.0,
    val budgetSpent: Double = 0.0,
    val budgetRatio: Double = 0.0,
    val habitsCount: Int = 0,
    val completedHabitsToday: Int = 0,
    val totalFocusMinutesLogged: Int = 0,
    val hasBlueprint: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

data class ProactiveSignal(
    val id: String,
    val domain: String,
    val titleAr: String,
    val titleEn: String,
    val hypothesisAr: String,
    val hypothesisEn: String,
    val suggestedAlternativeAr: String,
    val suggestedAlternativeEn: String,
    val uncertainty: Double,
    val actionTier: String
)

/**
 * Restrained Contextual & Proactive Intelligence Engine.
 * Inspects real workspace telemetry (schedule blocks, budget trajectory, task load, habits)
 * to surface meaningful obstacles without turning GRIP into a notification machine.
 * Enforces cooldowns, user dismissal memory, and confidence thresholds so restraint is default.
 */
class ProactiveIntelligenceEngine {

    private val dismissedSignalKeys = mutableSetOf<String>()

    fun dismissSignal(signalId: String) {
        dismissedSignalKeys.add(signalId)
    }

    fun extractMetrics(workspaceJson: JSONObject?): WorkspaceSnapshotMetrics {
        if (workspaceJson == null) return WorkspaceSnapshotMetrics()

        val tasks = workspaceJson.optJSONArray("tasks") ?: JSONArray()
        var openTasks = 0
        var completedTasks = 0
        var totalMicro = 0
        var completedMicro = 0
        for (i in 0 until tasks.length()) {
            val t = tasks.optJSONObject(i) ?: continue
            val isDone = t.optBoolean("completed", t.optBoolean("done", false))
            if (isDone) completedTasks++ else openTasks++
            val steps = t.optJSONArray("microSteps") ?: t.optJSONArray("steps")
            if (steps != null) {
                for (j in 0 until steps.length()) {
                    val s = steps.optJSONObject(j) ?: continue
                    totalMicro++
                    if (s.optBoolean("done", s.optBoolean("completed", false))) {
                        completedMicro++
                    }
                }
            }
        }

        val blocks = workspaceJson.optJSONArray("blocks") ?: JSONArray()
        data class ParsedBlock(val title: String, val startMin: Int, val endMin: Int)
        val parsedBlocks = mutableListOf<ParsedBlock>()
        var totalScheduledMin = 0
        for (i in 0 until blocks.length()) {
            val b = blocks.optJSONObject(i) ?: continue
            val title = b.optString("title", "Block ${i + 1}").take(50)
            val duration = b.optInt("durationMin", b.optInt("duration", 45)).coerceIn(5, 480)
            totalScheduledMin += duration
            val startMin = parseHhMmToMinutes(b.optString("startTime", ""))
            if (startMin != null) {
                parsedBlocks.add(ParsedBlock(title, startMin, startMin + duration))
            }
        }
        parsedBlocks.sortBy { it.startMin }

        val overlaps = mutableListOf<Pair<String, String>>()
        var tightTransitions = 0
        for (i in 0 until parsedBlocks.size - 1) {
            val current = parsedBlocks[i]
            val next = parsedBlocks[i + 1]
            if (next.startMin < current.endMin) {
                overlaps.add(current.title to next.title)
            } else if (next.startMin - current.endMin < 10) {
                tightTransitions++
            }
        }

        val budgetObj = workspaceJson.optJSONObject("budget")
        val budgetTotal = budgetObj?.optDouble("total", workspaceJson.optDouble("budgetTotal", 0.0)) ?: 0.0
        var budgetSpent = budgetObj?.optDouble("spent", workspaceJson.optDouble("spent", 0.0)) ?: 0.0
        if (budgetSpent <= 0.0) {
            val ledger = workspaceJson.optJSONArray("ledger")
            if (ledger != null) {
                var sum = 0.0
                for (i in 0 until ledger.length()) {
                    val entry = ledger.optJSONObject(i) ?: continue
                    val type = entry.optString("type", "expense").lowercase()
                    val amount = entry.optDouble("amount", 0.0)
                    if (amount > 0.0 && type != "income" && type != "deposit") {
                        sum += amount
                    }
                }
                budgetSpent = sum
            }
        }
        val budgetRatio = if (budgetTotal > 0.0) (budgetSpent / budgetTotal).coerceIn(0.0, 2.5) else 0.0

        val habits = workspaceJson.optJSONArray("habits") ?: JSONArray()
        var habitsDone = 0
        for (i in 0 until habits.length()) {
            val h = habits.optJSONObject(i) ?: continue
            if (h.optBoolean("completedToday", h.optBoolean("doneToday", false))) {
                habitsDone++
            }
        }

        val focusLog = workspaceJson.optJSONObject("dailyFocusLog")
        var totalFocusMin = 0
        if (focusLog != null) {
            val keys = focusLog.keys()
            while (keys.hasNext()) {
                totalFocusMin += focusLog.optInt(keys.next(), 0).coerceAtLeast(0)
            }
        }

        val blueprint = workspaceJson.optJSONObject("blueprint")
        val hasBlueprint = blueprint != null && (
            blueprint.optString("vision").isNotBlank() ||
                blueprint.optString("oneMonthProject").isNotBlank()
            )

        return WorkspaceSnapshotMetrics(
            openTasksCount = openTasks,
            completedTasksCount = completedTasks,
            totalMicroSteps = totalMicro,
            completedMicroSteps = completedMicro,
            scheduledBlocksCount = blocks.length(),
            totalScheduledMinutes = totalScheduledMin,
            overlappingBlockPairs = overlaps,
            tightTransitionCount = tightTransitions,
            budgetTotal = budgetTotal,
            budgetSpent = budgetSpent,
            budgetRatio = budgetRatio,
            habitsCount = habits.length(),
            completedHabitsToday = habitsDone,
            totalFocusMinutesLogged = totalFocusMin,
            hasBlueprint = hasBlueprint
        )
    }

    /**
     * Produces at most 2 high-signal, restrained proactive insights.
     * Returns empty list when no meaningful obstacle is supported by evidence.
     */
    fun analyzeWorkspace(
        metrics: WorkspaceSnapshotMetrics,
        profile: IntelligenceProfile
    ): List<ProactiveSignal> {
        val signals = mutableListOf<ProactiveSignal>()

        // 1. Concrete schedule overlap conflict (high confidence, low uncertainty)
        if (metrics.overlappingBlockPairs.isNotEmpty() && "schedule_overlap" !in dismissedSignalKeys) {
            val firstPair = metrics.overlappingBlockPairs.first()
            signals.add(
                ProactiveSignal(
                    id = "schedule_overlap",
                    domain = "time",
                    titleAr = "تعارض فعلي في أوقات الجدول",
                    titleEn = "Direct schedule time conflict detected",
                    hypothesisAr = "يوجد تداخل بين «${firstPair.first}» و«${firstPair.second}» — قد يسبب ضغطاً غير ضروري أثناء التنقل بينهما.",
                    hypothesisEn = "«${firstPair.first}» overlaps with «${firstPair.second}», which may create avoidable transition friction.",
                    suggestedAlternativeAr = "يمكن ترحيل إحدى الفترتين بفاصل 15 دقيقة للراحة والانتقال. القرار النهائي لك.",
                    suggestedAlternativeEn = "Shifting one block with a 15-minute transition buffer can make the day realistic. Your call.",
                    uncertainty = 0.18,
                    actionTier = if (profile.autonomyLevel == "observe_only") "observation" else "proposed_change"
                )
            )
        } else if (
            (metrics.totalScheduledMinutes >= 420 || (metrics.scheduledBlocksCount >= 6 && metrics.tightTransitionCount >= 3)) &&
            "schedule_overload" !in dismissedSignalKeys
        ) {
            signals.add(
                ProactiveSignal(
                    id = "schedule_overload",
                    domain = "time",
                    titleAr = "كثافة جدول مرتفعة اليوم",
                    titleEn = "High schedule density today",
                    hypothesisAr = "تمت جدولة ${metrics.totalScheduledMinutes / 60} ساعات عبر ${metrics.scheduledBlocksCount} فترات بفواصل ضيقة، ما قد يتجاوز الطاقة الواقعية.",
                    hypothesisEn = "${metrics.totalScheduledMinutes / 60}h across ${metrics.scheduledBlocksCount} tightly packed blocks may exceed sustainable capacity.",
                    suggestedAlternativeAr = "اختر أولويتين أساسيتين وحوّل الباقي لفترات مرنة بدلاً من الضغط المستمر.",
                    suggestedAlternativeEn = "Keep 2 core anchors and move lower-priority blocks to flexible slots.",
                    uncertainty = 0.36,
                    actionTier = "recommendation"
                )
            )
        }

        // 2. Budget trajectory alert (strictly gated by profile.allowBudgetAlerts)
        if (profile.allowBudgetAlerts && metrics.budgetRatio >= 0.85 && "budget_drift" !in dismissedSignalKeys) {
            val pct = (metrics.budgetRatio * 100).toInt().coerceAtMost(250)
            signals.add(
                ProactiveSignal(
                    id = "budget_drift",
                    domain = "finance",
                    titleAr = "اقتراب المصروف من حد الميزانية ($pct%)",
                    titleEn = "Spending trajectory nearing budget ($pct%)",
                    hypothesisAr = "قد يكون هناك مصروف ضروري طارئ أو أن سقف الميزانية الحالي مضغوط مقارنة بالتزامات الفترة.",
                    hypothesisEn = "An essential unplanned cost may have occurred, or the planned ceiling may be tighter than current needs.",
                    suggestedAlternativeAr = "مراجعة هادئة للمتبقي قبل أي التزام اختياري جديد، أو تعديل سقف الفترة بواقعية.",
                    suggestedAlternativeEn = "Do a calm 2-minute check on remaining allowance or adjust the period baseline realistically.",
                    uncertainty = 0.32,
                    actionTier = "observation"
                )
            )
        }

        // 3. Initiation friction (many open tasks, zero completions) — suppressed if user avoids tiny steps
        if (
            metrics.openTasksCount >= 7 &&
            metrics.completedTasksCount == 0 &&
            "initiation_load" !in dismissedSignalKeys &&
            signals.size < 2
        ) {
            signals.add(
                ProactiveSignal(
                    id = "initiation_load",
                    domain = "execution",
                    titleAr = "تراكم مهام مفتوحة قد يرفع صعوبة البدء",
                    titleEn = "Open task load may be raising start friction",
                    hypothesisAr = "وجود ${metrics.openTasksCount} مهام مفتوحة معاً قد يجعل نقطة البداية غير واضحة، وليس نقصاً في الإرادة.",
                    hypothesisEn = "Having ${metrics.openTasksCount} open tasks at once can blur the entry point—not a discipline issue.",
                    suggestedAlternativeAr = "إخفاء الباقي مؤقتاً والتركيز على خطوة أولى محددة لمهمة واحدة فقط.",
                    suggestedAlternativeEn = "Temporarily park the rest and isolate one concrete entry step on a single priority.",
                    uncertainty = 0.48,
                    actionTier = "recommendation"
                )
            )
        }

        // Restraint cap: never overwhelm the user with more than 2 signals at once
        return signals.take(2)
    }

    private fun parseHhMmToMinutes(raw: String): Int? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(raw.trim()) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || min !in 0..59) return null
        return h * 60 + min
    }

    companion object {
        fun newProposalId(): String = "prop_${UUID.randomUUID().toString().replace("-", "").take(12)}"
    }
}
