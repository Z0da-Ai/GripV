package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class GripFirestoreRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun sanitizeCurrency(raw: String?): String {
        val cleaned = raw.orEmpty().trim().uppercase().replace(Regex("[^A-Z0-9$]"), "").take(8)
        return cleaned.ifBlank { "PTS" }
    }

    private suspend fun ensureUserProfileExists(preferredCurrency: String) {
        val user = auth.currentUser ?: throw IllegalStateException("Unauthenticated")
        val uid = user.uid
        val path = "users/$uid"
        val userRef = db.collection("users").document(uid)
        val snap = userRef.get().await()
        val displayName = (user.displayName ?: "Grip User").trim().ifBlank { "Grip User" }.take(120)
        val email = (user.email ?: "$uid@grip.local").trim().ifBlank { "$uid@grip.local" }.take(254)
        val photoUrl = user.photoUrl?.toString()?.take(1000)?.takeIf { it.isNotBlank() }

        if (!snap.exists()) {
            val createPayload = mutableMapOf<String, Any?>(
                "uid" to uid,
                "displayName" to displayName,
                "email" to email,
                "photoURL" to photoUrl,
                "preferredCurrency" to preferredCurrency,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            userRef.set(createPayload).await()
        } else {
            val updatePayload = mutableMapOf<String, Any?>(
                "displayName" to displayName,
                "photoURL" to photoUrl,
                "preferredCurrency" to preferredCurrency,
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            userRef.update(updatePayload).await()
        }
    }

    suspend fun syncUserPreferences(payloadJson: JSONObject): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/preferences/main"
        return try {
            val uid = requireUserId()
            val currency = sanitizeCurrency(payloadJson.optString("currency", "PTS"))
            ensureUserProfileExists(currency)
            path = "users/$uid/preferences/main"
            val lang = if (payloadJson.optString("lang") == "en") "en" else "ar"
            val theme = if (payloadJson.optString("theme") == "light") "light" else "dark"
            val focusSpan = payloadJson.optInt("focusSpanMin", 25).coerceIn(5, 120)
            val dailyGoal = payloadJson.optInt("dailyFocusGoalMin", 120).coerceIn(15, 720)
            val budgetTotal = payloadJson.optDouble("budgetTotal", 0.0).coerceIn(0.0, 100_000_000.0)
            val budgetPeriodDays = payloadJson.optInt("budgetPeriodDays", 7).coerceIn(1, 365)

            val docRef = db.collection("users").document(uid).collection("preferences").document("main")
            val data = mapOf(
                "uid" to uid,
                "lang" to lang,
                "theme" to theme,
                "bionicReading" to payloadJson.optBoolean("bionicReading", false),
                "focusSpanMin" to focusSpan,
                "dailyFocusGoalMin" to dailyGoal,
                "currency" to currency,
                "budgetTotal" to budgetTotal,
                "budgetPeriodDays" to budgetPeriodDays,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveWorkspaceSnapshot(payloadJson: JSONObject): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/workspace/main"
        return try {
            val uid = requireUserId()
            val budgetObj = payloadJson.optJSONObject("budget") ?: JSONObject()
            val currency = sanitizeCurrency(budgetObj.optString("currency", "PTS"))
            ensureUserProfileExists(currency)
            path = "users/$uid/workspace/main"

            val tasks = jsonArrayToList(payloadJson.optJSONArray("tasks")).take(100)
            val blocks = jsonArrayToList(payloadJson.optJSONArray("blocks")).take(100)
            val ledger = jsonArrayToList(payloadJson.optJSONArray("ledger")).takeLast(200)
            val intentions = jsonArrayToList(payloadJson.optJSONArray("intentions")).take(100)
            val wins = jsonArrayToList(payloadJson.optJSONArray("wins")).take(100)
            val habits = jsonArrayToList(payloadJson.optJSONArray("habits")).take(40)
            val budgetMap = jsonObjectToMap(budgetObj).toMutableMap().apply { put("currency", currency) }
            val focusLogMap = jsonObjectToMap(payloadJson.optJSONObject("dailyFocusLog"))
            val blueprintMap = jsonObjectToMap(payloadJson.optJSONObject("blueprint"))
            val memoryText = payloadJson.optString("memoryText", "").take(16000)

            val docRef = db.collection("users").document(uid).collection("workspace").document("main")
            val data = mapOf(
                "uid" to uid,
                "tasks" to tasks,
                "blocks" to blocks,
                "budget" to budgetMap,
                "ledger" to ledger,
                "intentions" to intentions,
                "wins" to wins,
                "dailyFocusLog" to focusLogMap,
                "blueprint" to blueprintMap,
                "memoryText" to memoryText,
                "habits" to habits,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun loadHydratedCloudStateJson(): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/preferences/main"
        return try {
            val uid = requireUserId()
            val result = JSONObject()
            var hasData = false

            path = "users/$uid/preferences/main"
            val prefSnap = db.collection("users").document(uid)
                .collection("preferences").document("main").get().await()
            if (prefSnap.exists()) {
                val p = prefSnap.data.orEmpty()
                val prefJson = JSONObject().apply {
                    (p["lang"] as? String)?.let { put("lang", it) }
                    (p["theme"] as? String)?.let { put("theme", it) }
                    (p["bionicReading"] as? Boolean)?.let { put("bionicReading", it) }
                    (p["focusSpanMin"] as? Number)?.toInt()?.let { put("focusSpanMin", it) }
                    (p["dailyFocusGoalMin"] as? Number)?.toInt()?.let { put("dailyFocusGoalMin", it) }
                    (p["currency"] as? String)?.let { put("currency", it) }
                    (p["budgetTotal"] as? Number)?.toDouble()?.let { put("budgetTotal", it) }
                    (p["budgetPeriodDays"] as? Number)?.toInt()?.let { put("budgetPeriodDays", it) }
                }
                result.put("preferences", prefJson)
                hasData = true
            }

            path = "users/$uid/workspace/main"
            val wsSnap = db.collection("users").document(uid)
                .collection("workspace").document("main").get().await()
            if (wsSnap.exists()) {
                val w = wsSnap.data.orEmpty()
                val wsJson = JSONObject().apply {
                    (w["tasks"] as? List<*>)?.let { put("tasks", anyToJson(it)) }
                    (w["blocks"] as? List<*>)?.let { put("blocks", anyToJson(it)) }
                    (w["budget"] as? Map<*, *>)?.let { put("budget", anyToJson(it)) }
                    (w["ledger"] as? List<*>)?.let { put("ledger", anyToJson(it)) }
                    (w["intentions"] as? List<*>)?.let { put("intentions", anyToJson(it)) }
                    (w["wins"] as? List<*>)?.let { put("wins", anyToJson(it)) }
                    (w["dailyFocusLog"] as? Map<*, *>)?.let { put("dailyFocusLog", anyToJson(it)) }
                    (w["blueprint"] as? Map<*, *>)?.let { put("blueprint", anyToJson(it)) }
                    (w["memoryText"] as? String)?.let { put("memoryText", it) }
                    (w["habits"] as? List<*>)?.let { put("habits", anyToJson(it)) }
                }
                result.put("workspace", wsJson)
                hasData = true
            }

            Result.success(if (hasData) result.toString() else "null")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    fun observeIntelligenceProfile(): Flow<IntelligenceProfile> = flow {
        val uid = requireUserId()
        val path = "users/$uid/intelligence/profile"
        emitAll(
            db.collection("users").document(uid)
                .collection("intelligence").document("profile")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        IntelligenceProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ) ?: IntelligenceProfile(
                        uid = uid,
                        pseudonymousResearchId = "ps_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun getIntelligenceProfileOnce(): IntelligenceProfile {
        val uid = requireUserId()
        val path = "users/$uid/intelligence/profile"
        return try {
            val snap = db.collection("users").document(uid)
                .collection("intelligence").document("profile").get().await()
            snap.toObject(
                IntelligenceProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: IntelligenceProfile(
                uid = uid,
                pseudonymousResearchId = "ps_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            IntelligenceProfile(
                uid = uid,
                pseudonymousResearchId = "ps_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            )
        }
    }

    suspend fun saveIntelligenceProfile(profile: IntelligenceProfile): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/intelligence/profile"
        return try {
            val uid = requireUserId()
            path = "users/$uid/intelligence/profile"
            val allowedAutonomy = setOf("observe_only", "propose_first", "preauthorized_minor")
            val autonomy = if (profile.autonomyLevel in allowedAutonomy) profile.autonomyLevel else "propose_first"
            val allowedProviderModes = setOf(
                "self_hosted_only",
                "self_hosted_preferred",
                "local_behavioral_only",
                "gemini_default"
            )
            val providerMode = if (profile.providerMode in allowedProviderModes) {
                profile.providerMode
            } else {
                "self_hosted_preferred"
            }
            val pseudoId = profile.pseudonymousResearchId.takeIf { it.length in 8..128 }
                ?: "ps_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val payload = mutableMapOf<String, Any?>(
                "uid" to uid,
                "autonomyLevel" to autonomy,
                "allowScheduleAutoApply" to profile.allowScheduleAutoApply,
                "allowBudgetAlerts" to profile.allowBudgetAlerts,
                "researchConsent" to profile.researchConsent,
                "pseudonymousResearchId" to pseudoId,
                "effectiveStrategies" to profile.effectiveStrategies.take(30),
                "avoidStrategies" to profile.avoidStrategies.take(30),
                "providerMode" to providerMode,
                "customModelEndpoint" to profile.customModelEndpoint?.trim()?.take(512)?.takeIf { it.isNotBlank() },
                "customModelName" to profile.customModelName?.trim()?.take(128)?.takeIf { it.isNotBlank() },
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            db.collection("users").document(uid)
                .collection("intelligence").document("profile")
                .set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeRecentInterventions(limitCount: Long = 20L): Flow<List<InterventionRecord>> = flow {
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() }
        if (uid == null) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$uid/interventions"
        emitAll(
            db.collection("users").document(uid).collection("interventions")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(limitCount)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        InterventionRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun recordIntervention(
        domain: String,
        obstacleHypothesis: String,
        uncertainty: Double,
        strategySelected: String,
        actionTier: String
    ): Result<String> {
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: return Result.success("")
        var path = "users/$uid/interventions"
        return try {
            val safeDomain = if (domain in setOf("execution", "time", "finance", "consistency")) domain else "execution"
            val safeTier = if (actionTier in setOf("observation", "recommendation", "proposed_change", "prepared_action", "executed_action", "restraint")) {
                actionTier
            } else {
                "recommendation"
            }
            val docId = "int_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val docRef = db.collection("users").document(uid).collection("interventions").document(docId)
            path = docRef.path
            val payload = mapOf(
                "uid" to uid,
                "domain" to safeDomain,
                "obstacleHypothesis" to obstacleHypothesis.trim().ifBlank { "Context evaluation" }.take(300),
                "uncertainty" to uncertainty.coerceIn(0.0, 1.0),
                "strategySelected" to strategySelected.trim().ifBlank { "contextual_support" }.take(120),
                "actionTier" to safeTier,
                "outcomeStatus" to "pending",
                "executionSucceeded" to false,
                "effortReduced" to false,
                "sustainable" to false,
                "independenceDelta" to 0,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun evaluateInterventionOutcome(
        interventionId: String,
        outcomeStatus: String,
        executionSucceeded: Boolean,
        effortReduced: Boolean,
        sustainable: Boolean,
        independenceDelta: Int
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/interventions/$interventionId"
        return try {
            val uid = requireUserId()
            require(interventionId.isNotBlank()) { "interventionId must not be blank" }
            val safeOutcome = if (outcomeStatus in setOf("pending", "effective", "mixed", "ineffective", "declined")) {
                outcomeStatus
            } else {
                "mixed"
            }
            val docRef = db.collection("users").document(uid).collection("interventions").document(interventionId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "outcomeStatus" to safeOutcome,
                    "executionSucceeded" to executionSucceeded,
                    "effortReduced" to effortReduced,
                    "sustainable" to sustainable,
                    "independenceDelta" to independenceDelta.coerceIn(-2, 2),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun recordOptInResearchObservation(
        pseudonymousId: String,
        domain: String,
        obstacleCategory: String,
        strategyCategory: String,
        uncertaintyBucket: String,
        outcomeCategory: String,
        effortDelta: Int
    ): Result<Unit> {
        val docId = "obs_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val path = "researchObservations/$docId"
        return try {
            val uid = requireUserId()
            val payload = mapOf(
                "authorUid" to uid,
                "pseudonymousId" to pseudonymousId.take(128),
                "domain" to if (domain in setOf("execution", "time", "finance", "consistency")) domain else "execution",
                "obstacleCategory" to obstacleCategory.trim().ifBlank { "general_friction" }.take(80),
                "strategyCategory" to strategyCategory.trim().ifBlank { "contextual_support" }.take(80),
                "uncertaintyBucket" to if (uncertaintyBucket in setOf("low", "medium", "high")) uncertaintyBucket else "medium",
                "outcomeCategory" to if (outcomeCategory in setOf("effective", "mixed", "ineffective", "declined")) outcomeCategory else "mixed",
                "effortDelta" to effortDelta.coerceIn(-2, 2),
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("researchObservations").document(docId).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun withdrawAndDeleteResearchObservations(): Result<Int> {
        val path = "researchObservations"
        return try {
            val uid = requireUserId()
            val snap = db.collection("researchObservations")
                .whereEqualTo("authorUid", uid)
                .get()
                .await()
            var deleted = 0
            for (doc in snap.documents) {
                doc.reference.delete().await()
                deleted++
            }
            Result.success(deleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- JSON <-> Firestore Map/List Converters ---
    private fun jsonObjectToMap(obj: JSONObject?): Map<String, Any> {
        if (obj == null) return emptyMap()
        val map = mutableMapOf<String, Any>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            if (value != null && value != JSONObject.NULL) {
                map[key] = jsonValueToFirestore(value)
            }
        }
        return map
    }

    private fun jsonArrayToList(arr: JSONArray?): List<Any> {
        if (arr == null) return emptyList()
        val list = mutableListOf<Any>()
        for (i in 0 until arr.length()) {
            val value = arr.opt(i)
            if (value != null && value != JSONObject.NULL) {
                list.add(jsonValueToFirestore(value))
            }
        }
        return list
    }

    private fun jsonValueToFirestore(value: Any): Any = when (value) {
        is JSONObject -> jsonObjectToMap(value)
        is JSONArray -> jsonArrayToList(value)
        else -> value
    }

    private fun anyToJson(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply {
            for ((k, v) in value) {
                if (k is String && v != null) put(k, anyToJson(v))
            }
        }
        is List<*> -> JSONArray().apply {
            for (item in value) {
                if (item != null) put(anyToJson(item))
            }
        }
        else -> value
    }
}
