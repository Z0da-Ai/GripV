package com.example.gripai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DailyBehavioralRecord(
    val dateKey: String,
    val dayOfWeek: Int,
    val tasksCompleted: Int,
    val openTasksPeak: Int,
    val focusMinutes: Int,
    val habitsCompleted: Int,
    val budgetRatio: Double,
    val scheduleOverlaps: Int,
    val bestHourBucket: String
)

data class LongTermBehavioralSummary(
    val trackedDays: Int = 0,
    val activeDaysLast7: Int = 0,
    val recoveryEventsCount: Int = 0,
    val avgDailyCompletedTasks: Double = 0.0,
    val bestTimeWindow: String = "unknown",
    val recurringFrictionDayOfWeek: Int? = null,
    val lastBackgroundCheckSummaryAr: String? = null
) {
    fun bestTimeWindowLabelAr(): String = when (bestTimeWindow) {
        "morning" -> "الصباح"
        "afternoon" -> "الظهر/العصر"
        "evening" -> "المساء"
        "late_night" -> "الليل المتأخر"
        else -> "قيد التعلّم"
    }

    fun recurringFrictionDayLabelAr(): String? = when (recurringFrictionDayOfWeek) {
        Calendar.SATURDAY -> "السبت"
        Calendar.SUNDAY -> "الأحد"
        Calendar.MONDAY -> "الاثنين"
        Calendar.TUESDAY -> "الثلاثاء"
        Calendar.WEDNESDAY -> "الأربعاء"
        Calendar.THURSDAY -> "الخميس"
        Calendar.FRIDAY -> "الجمعة"
        else -> null
    }

    fun toPromptContext(): String {
        if (trackedDays == 0) return "No multi-day history yet (treat patterns with high uncertainty)."
        val dayNote = recurringFrictionDayLabelAr()?.let { " | Recurring higher-friction day: $it" } ?: ""
        return "Tracked days: $trackedDays | Active last 7d: $activeDaysLast7 | Recoveries: $recoveryEventsCount | Best execution window: $bestTimeWindow$dayNote."
    }
}

/**
 * Multi-Day Time-Series Behavioral Pattern Memory (device-local, privacy-preserving).
 * Retains up to 30 days of aggregated behavioral signals (zero raw task text or PII) so GRIP AI
 * can detect real multi-day rhythms, recovery after interruptions, and recurring friction windows.
 */
class BehavioralPatternMemoryStore(context: Context? = null) {

    private val prefs = context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val inMemoryRecords = mutableListOf<DailyBehavioralRecord>()
    private var inMemoryWorkspaceCache: String? = null
    private var inMemoryBgEnabled: Boolean = true
    private var inMemoryBgNoteAr: String? = null

    fun isBackgroundReviewEnabled(): Boolean {
        return prefs?.getBoolean(KEY_BG_ENABLED, true) ?: inMemoryBgEnabled
    }

    fun setBackgroundReviewEnabled(enabled: Boolean) {
        inMemoryBgEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_BG_ENABLED, enabled)?.apply()
    }

    fun saveLastWorkspaceJson(workspaceJson: JSONObject) {
        val raw = workspaceJson.toString().take(64_000)
        inMemoryWorkspaceCache = raw
        prefs?.edit()?.putString(KEY_LAST_WORKSPACE, raw)?.apply()
    }

    fun getLastWorkspaceJson(): JSONObject? {
        val raw = prefs?.getString(KEY_LAST_WORKSPACE, null) ?: inMemoryWorkspaceCache
        if (raw.isNullOrBlank()) return null
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun saveBackgroundReviewNote(noteAr: String?) {
        inMemoryBgNoteAr = noteAr
        prefs?.edit()?.putString(KEY_BG_NOTE, noteAr ?: "")?.apply()
    }

    fun getBackgroundReviewNote(): String? {
        val raw = prefs?.getString(KEY_BG_NOTE, null) ?: inMemoryBgNoteAr
        return raw?.takeIf { it.isNotBlank() }
    }

    fun recordDailySnapshot(
        metrics: WorkspaceSnapshotMetrics,
        nowMs: Long = System.currentTimeMillis()
    ): LongTermBehavioralSummary {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dateKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val hourBucket = hourToBucket(cal.get(Calendar.HOUR_OF_DAY))

        val records = loadRecords().toMutableList()
        val idx = records.indexOfFirst { it.dateKey == dateKey }
        val updated = if (idx >= 0) {
            val prev = records[idx]
            val progressed = metrics.completedTasksCount > prev.tasksCompleted || metrics.totalFocusMinutesLogged > prev.focusMinutes
            prev.copy(
                tasksCompleted = maxOf(prev.tasksCompleted, metrics.completedTasksCount),
                openTasksPeak = maxOf(prev.openTasksPeak, metrics.openTasksCount),
                focusMinutes = maxOf(prev.focusMinutes, metrics.totalFocusMinutesLogged),
                habitsCompleted = maxOf(prev.habitsCompleted, metrics.completedHabitsToday),
                budgetRatio = maxOf(prev.budgetRatio, metrics.budgetRatio),
                scheduleOverlaps = metrics.overlappingBlockPairs.size,
                bestHourBucket = if (progressed) hourBucket else prev.bestHourBucket
            )
        } else {
            DailyBehavioralRecord(
                dateKey = dateKey,
                dayOfWeek = dayOfWeek,
                tasksCompleted = metrics.completedTasksCount,
                openTasksPeak = metrics.openTasksCount,
                focusMinutes = metrics.totalFocusMinutesLogged,
                habitsCompleted = metrics.completedHabitsToday,
                budgetRatio = metrics.budgetRatio,
                scheduleOverlaps = metrics.overlappingBlockPairs.size,
                bestHourBucket = if (metrics.completedTasksCount > 0 || metrics.totalFocusMinutesLogged > 0) hourBucket else "unknown"
            )
        }

        if (idx >= 0) records[idx] = updated else records.add(updated)
        val trimmed = records.sortedBy { it.dateKey }.takeLast(30)
        saveRecords(trimmed)
        return computeSummary(trimmed)
    }

    fun getSummary(): LongTermBehavioralSummary = computeSummary(loadRecords())

    fun computeSummary(records: List<DailyBehavioralRecord>): LongTermBehavioralSummary {
        if (records.isEmpty()) {
            return LongTermBehavioralSummary(lastBackgroundCheckSummaryAr = getBackgroundReviewNote())
        }
        val sorted = records.sortedBy { it.dateKey }
        val last7 = sorted.takeLast(7)
        val activeLast7 = last7.count { it.tasksCompleted > 0 || it.focusMinutes >= 10 || it.habitsCompleted > 0 }

        // Recovery count: returned to execution/focus after a quiet/interrupted day
        var recoveries = 0
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val prevQuiet = prev.tasksCompleted == 0 && prev.focusMinutes < 10
            val curActive = cur.tasksCompleted > 0 || cur.focusMinutes >= 10
            if (prevQuiet && curActive) recoveries++
        }

        val avgCompleted = sorted.map { it.tasksCompleted }.average()

        // Best execution time window (requires at least 2 active buckets to avoid overfitting)
        val bucketCounts = sorted
            .filter { it.bestHourBucket != "unknown" && (it.tasksCompleted > 0 || it.focusMinutes >= 10) }
            .groupingBy { it.bestHourBucket }
            .eachCount()
        val bestWindow = bucketCounts.maxByOrNull { it.value }
            ?.takeIf { it.value >= 2 }
            ?.key ?: "unknown"

        // Recurring friction day-of-week: requires >= 2 separate instances of high open load & zero completions
        val frictionDays = sorted
            .filter { it.openTasksPeak >= 5 && it.tasksCompleted == 0 }
            .groupingBy { it.dayOfWeek }
            .eachCount()
        val recurringFrictionDay = frictionDays.maxByOrNull { it.value }
            ?.takeIf { it.value >= 2 }
            ?.key

        return LongTermBehavioralSummary(
            trackedDays = sorted.size,
            activeDaysLast7 = activeLast7,
            recoveryEventsCount = recoveries,
            avgDailyCompletedTasks = avgCompleted,
            bestTimeWindow = bestWindow,
            recurringFrictionDayOfWeek = recurringFrictionDay,
            lastBackgroundCheckSummaryAr = getBackgroundReviewNote()
        )
    }

    private fun loadRecords(): List<DailyBehavioralRecord> {
        val raw = prefs?.getString(KEY_DAILY_RECORDS, null)
        if (raw.isNullOrBlank()) return inMemoryRecords.toList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        DailyBehavioralRecord(
                            dateKey = o.optString("dateKey"),
                            dayOfWeek = o.optInt("dayOfWeek", Calendar.MONDAY),
                            tasksCompleted = o.optInt("tasksCompleted", 0),
                            openTasksPeak = o.optInt("openTasksPeak", 0),
                            focusMinutes = o.optInt("focusMinutes", 0),
                            habitsCompleted = o.optInt("habitsCompleted", 0),
                            budgetRatio = o.optDouble("budgetRatio", 0.0),
                            scheduleOverlaps = o.optInt("scheduleOverlaps", 0),
                            bestHourBucket = o.optString("bestHourBucket", "unknown")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            inMemoryRecords.toList()
        }
    }

    private fun saveRecords(records: List<DailyBehavioralRecord>) {
        inMemoryRecords.clear()
        inMemoryRecords.addAll(records)
        if (prefs == null) return
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject().apply {
                    put("dateKey", r.dateKey)
                    put("dayOfWeek", r.dayOfWeek)
                    put("tasksCompleted", r.tasksCompleted)
                    put("openTasksPeak", r.openTasksPeak)
                    put("focusMinutes", r.focusMinutes)
                    put("habitsCompleted", r.habitsCompleted)
                    put("budgetRatio", r.budgetRatio)
                    put("scheduleOverlaps", r.scheduleOverlaps)
                    put("bestHourBucket", r.bestHourBucket)
                }
            )
        }
        prefs.edit().putString(KEY_DAILY_RECORDS, arr.toString()).apply()
    }

    private fun hourToBucket(hour24: Int): String = when (hour24) {
        in 5..11 -> "morning"
        in 12..16 -> "afternoon"
        in 17..22 -> "evening"
        else -> "late_night"
    }

    companion object {
        private const val PREFS_NAME = "grip_behavioral_pattern_memory"
        private const val KEY_DAILY_RECORDS = "daily_records_v1"
        private const val KEY_LAST_WORKSPACE = "last_workspace_snapshot"
        private const val KEY_BG_ENABLED = "background_review_enabled"
        private const val KEY_BG_NOTE = "background_review_note_ar"
    }
}
