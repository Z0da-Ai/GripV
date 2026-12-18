package com.example.gripai

import com.example.data.IntelligenceProfile
import org.json.JSONArray
import org.json.JSONObject

data class PendingProposedAction(
    val id: String,
    val domain: String,
    val summaryAr: String,
    val summaryEn: String,
    val reasonAr: String,
    val reasonEn: String,
    val proposedTasks: JSONArray,
    val proposedBlocks: JSONArray,
    val proposedIntentions: JSONArray,
    val interventionId: String?,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class AutonomyEnforcementResult(
    val gatedResponseData: JSONObject,
    val effectiveActionTier: String,
    val pendingProposal: PendingProposedAction?
)

/**
 * Deterministic Tool Execution & Permission Enforcement Service.
 * Ensures GRIP AI NEVER silently mutates schedules or tasks beyond the user's granted autonomy tier.
 * Distinguishes Observation -> Recommendation -> Proposed Change -> Prepared Action -> Executed Action.
 */
class AutonomyPermissionService {

    fun enforceAgentOutput(
        rawData: JSONObject,
        profile: IntelligenceProfile,
        lang: String,
        interventionId: String? = null
    ): AutonomyEnforcementResult {
        val copy = JSONObject(rawData.toString())
        val tasks = copy.optJSONArray("tasks") ?: JSONArray()
        val blocks = copy.optJSONArray("calendarBlocks") ?: JSONArray()
        val intentions = copy.optJSONArray("intentions") ?: JSONArray()

        val hasTasks = tasks.length() > 0
        val hasBlocks = blocks.length() > 0
        val hasIntentions = intentions.length() > 0

        if (!hasTasks && !hasBlocks && !hasIntentions) {
            return AutonomyEnforcementResult(
                gatedResponseData = copy,
                effectiveActionTier = if (profile.autonomyLevel == "observe_only") "observation" else "recommendation",
                pendingProposal = null
            )
        }

        // Case 1: observe_only — NEVER auto-apply any tasks, blocks, or intentions
        if (profile.autonomyLevel == "observe_only") {
            copy.put("tasks", JSONArray())
            copy.put("calendarBlocks", JSONArray())
            copy.put("intentions", JSONArray())
            val note = if (lang == "en") {
                " (Prepared as a proposal awaiting your approval in the GRIP AI panel — observe-only mode is active.)"
            } else {
                " (جهّزت التغييرات كمقترح ينتظر موافقتك في لوحة GRIP AI لأن وضع «مراقبة فقط» مفعّل.)"
            }
            copy.put("reply", copy.optString("reply") + note)

            val proposal = PendingProposedAction(
                id = ProactiveIntelligenceEngine.newProposalId(),
                domain = if (hasBlocks) "time" else "execution",
                summaryAr = buildSummaryAr(tasks, blocks, intentions),
                summaryEn = buildSummaryEn(tasks, blocks, intentions),
                reasonAr = "وضع الاستقلالية مضبوط على «مراقبة فقط» — لن يتم تعديل بياناتك بدون موافقة صريحة.",
                reasonEn = "Autonomy is set to observe-only — nothing changes without explicit approval.",
                proposedTasks = tasks,
                proposedBlocks = blocks,
                proposedIntentions = intentions,
                interventionId = interventionId
            )
            return AutonomyEnforcementResult(
                gatedResponseData = copy,
                effectiveActionTier = "proposed_change",
                pendingProposal = proposal
            )
        }

        // Case 2: Schedule mutation requested when allowScheduleAutoApply == false
        if (hasBlocks && !profile.allowScheduleAutoApply) {
            copy.put("calendarBlocks", JSONArray())
            val note = if (lang == "en") {
                " (Schedule changes are held as a prepared proposal for your approval in the GRIP AI panel before updating your calendar.)"
            } else {
                " (حفظت تعديل الجدول كمقترح جاهز ينتظر موافقتك في لوحة GRIP AI قبل تعديل مواعيدك فعلياً.)"
            }
            copy.put("reply", copy.optString("reply") + note)

            val proposal = PendingProposedAction(
                id = ProactiveIntelligenceEngine.newProposalId(),
                domain = "time",
                summaryAr = buildSummaryAr(JSONArray(), blocks, JSONArray()),
                summaryEn = buildSummaryEn(JSONArray(), blocks, JSONArray()),
                reasonAr = "تعديل الجدول التلقائي غير مفعّل — يمكنك مراجعة الأوقات واعتمادها أو رفضها بحرية.",
                reasonEn = "Auto-applying schedule changes is disabled — review and approve or decline freely.",
                proposedTasks = JSONArray(),
                proposedBlocks = blocks,
                proposedIntentions = JSONArray(),
                interventionId = interventionId
            )
            return AutonomyEnforcementResult(
                gatedResponseData = copy,
                effectiveActionTier = "proposed_change",
                pendingProposal = proposal
            )
        }

        // Case 3: Authorized minor or schedule auto-apply granted
        val tier = if (profile.autonomyLevel == "preauthorized_minor" || (hasBlocks && profile.allowScheduleAutoApply)) {
            "executed_action"
        } else {
            "prepared_action"
        }
        return AutonomyEnforcementResult(
            gatedResponseData = copy,
            effectiveActionTier = tier,
            pendingProposal = null
        )
    }

    private fun buildSummaryAr(tasks: JSONArray, blocks: JSONArray, intentions: JSONArray): String {
        val parts = mutableListOf<String>()
        if (blocks.length() > 0) {
            val first = blocks.optJSONObject(0)
            val title = first?.optString("title", "فترة زمنية").orEmpty()
            val time = first?.optString("startTime", "").orEmpty()
            parts.add("تعديل جدول: ${blocks.length()} فترة (أولها: $title ${if (time.isNotBlank()) "الساعة $time" else ""})".trim())
        }
        if (tasks.length() > 0) {
            val title = tasks.optJSONObject(0)?.optString("title", "مهمة").orEmpty()
            parts.add("إضافة ${tasks.length()} مهمة ($title)")
        }
        if (intentions.length() > 0) {
            parts.add("حفظ ${intentions.length()} فكرة في النوايا")
        }
        return parts.joinToString(" • ").ifBlank { "مقترح تعديل جاهز" }
    }

    private fun buildSummaryEn(tasks: JSONArray, blocks: JSONArray, intentions: JSONArray): String {
        val parts = mutableListOf<String>()
        if (blocks.length() > 0) {
            val first = blocks.optJSONObject(0)
            val title = first?.optString("title", "Time block").orEmpty()
            val time = first?.optString("startTime", "").orEmpty()
            parts.add("Schedule: ${blocks.length()} block(s) ($title ${if (time.isNotBlank()) "at $time" else ""})".trim())
        }
        if (tasks.length() > 0) {
            val title = tasks.optJSONObject(0)?.optString("title", "Task").orEmpty()
            parts.add("Add ${tasks.length()} task(s) ($title)")
        }
        if (intentions.length() > 0) {
            parts.add("Capture ${intentions.length()} intention(s)")
        }
        return parts.joinToString(" • ").ifBlank { "Prepared proposal" }
    }
}
