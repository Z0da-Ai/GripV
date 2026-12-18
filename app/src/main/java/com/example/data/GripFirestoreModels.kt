package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class IntelligenceProfile(
    val uid: String = "",
    val autonomyLevel: String = "propose_first",
    val allowScheduleAutoApply: Boolean = false,
    val allowBudgetAlerts: Boolean = true,
    val researchConsent: Boolean = false,
    val pseudonymousResearchId: String = "",
    val effectiveStrategies: List<String> = emptyList(),
    val avoidStrategies: List<String> = emptyList(),
    val providerMode: String = "self_hosted_preferred",
    val customModelEndpoint: String? = null,
    val customModelName: String? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class InterventionRecord(
    @DocumentId val id: String = "",
    val uid: String = "",
    val domain: String = "execution",
    val obstacleHypothesis: String = "",
    val uncertainty: Double = 0.5,
    val strategySelected: String = "clarify_entry_step",
    val actionTier: String = "recommendation",
    val outcomeStatus: String = "pending",
    val executionSucceeded: Boolean = false,
    val effortReduced: Boolean = false,
    val sustainable: Boolean = false,
    val independenceDelta: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
