package com.example.gripai

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.IntelligenceProfile
import java.util.concurrent.TimeUnit

private const val TAG = "GripBgReviewWorker"

/**
 * Quiet, restrained background review worker (WorkManager).
 * Runs at most twice per day when battery is not low to inspect cached workspace telemetry
 * and multi-day patterns, storing at most 1 calm note for the next in-app session—never
 * spamming intrusive OS notifications.
 */
class GripProactiveBackgroundWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val patternStore = BehavioralPatternMemoryStore(applicationContext)
            if (!patternStore.isBackgroundReviewEnabled()) {
                patternStore.saveBackgroundReviewNote(null)
                return Result.success()
            }

            val workspace = patternStore.getLastWorkspaceJson() ?: return Result.success()
            val proactive = ProactiveIntelligenceEngine()
            val metrics = proactive.extractMetrics(workspace)
            val summary = patternStore.recordDailySnapshot(metrics)
            val signals = proactive.analyzeWorkspace(
                metrics = metrics,
                profile = IntelligenceProfile(allowBudgetAlerts = true)
            )

            val topSignal = signals.firstOrNull()
            val calmNote = when {
                topSignal != null -> "مراجعة خلفية هادئة: ${topSignal.titleAr} — ${topSignal.suggestedAlternativeAr}"
                summary.recurringFrictionDayLabelAr() != null ->
                    "ملاحظة نمط متعددة الأيام: يوم ${summary.recurringFrictionDayLabelAr()} يشهد عادةً احتكاكاً أعلى في البدء؛ خطوة أولى خفيفة قد تجعل البداية أسهل."
                else -> null
            }

            patternStore.saveBackgroundReviewNote(calmNote)
            Log.i(TAG, "Quiet background review completed (insightPresent=${calmNote != null})")
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Background review skipped due to transient error", e)
            Result.success()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "grip_quiet_proactive_review"

        fun syncSchedule(context: Context, enabled: Boolean) {
            try {
                val wm = WorkManager.getInstance(context.applicationContext)
                if (!enabled) {
                    wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                    return
                }
                val constraints = Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .build()
                val request = PeriodicWorkRequestBuilder<GripProactiveBackgroundWorker>(
                    12L,
                    TimeUnit.HOURS
                )
                    .setConstraints(constraints)
                    .build()
                wm.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not schedule WorkManager background review", e)
            }
        }
    }
}
