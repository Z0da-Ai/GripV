package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.IntelligenceProfile
import com.example.data.InterventionRecord
import com.example.gripai.OnDeviceModelState
import com.example.gripai.OutcomeAndMetaScorecard
import com.example.gripai.PendingProposedAction
import com.example.gripai.ProactiveSignal

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GripAiIntelligenceSheet(
    isSignedIn: Boolean,
    profileState: DataUiState<IntelligenceProfile>,
    interventionsState: DataUiState<List<InterventionRecord>>,
    pendingProposals: List<PendingProposedAction>,
    proactiveSignals: List<ProactiveSignal>,
    scorecard: OutcomeAndMetaScorecard,
    longTermSummary: com.example.gripai.LongTermBehavioralSummary,
    backgroundReviewEnabled: Boolean,
    activeEngineLabel: String,
    initialBearerToken: String,
    statusBanner: String?,
    onDeviceModelState: OnDeviceModelState,
    onSelectOnDeviceModel: (String) -> Unit,
    onSelectOnDeviceBackend: (String) -> Unit,
    onDownloadOnDeviceModel: () -> Unit,
    onCancelOnDeviceDownload: () -> Unit,
    onImportOnDeviceModel: () -> Unit,
    onLoadOnDeviceModel: () -> Unit,
    onDeleteOnDeviceModel: () -> Unit,
    onDismiss: () -> Unit,
    onApproveProposal: (PendingProposedAction) -> Unit,
    onDeclineProposal: (PendingProposedAction) -> Unit,
    onDismissProactiveSignal: (String) -> Unit,
    onDismissBackgroundNote: () -> Unit,
    onToggleBackgroundReview: (Boolean) -> Unit,
    onSaveProfile: (IntelligenceProfile, String) -> Unit,
    onTestSelfHosted: (String, String, String) -> Unit,
    onWithdrawResearch: (IntelligenceProfile) -> Unit,
    onEvaluateIntervention: (InterventionRecord, Boolean) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val baseProfile = (profileState as? DataUiState.Success)?.data ?: IntelligenceProfile()

    var autonomyLevel by remember(baseProfile) { mutableStateOf(baseProfile.autonomyLevel) }
    var allowScheduleAuto by remember(baseProfile) { mutableStateOf(baseProfile.allowScheduleAutoApply) }
    var allowBudgetAlerts by remember(baseProfile) { mutableStateOf(baseProfile.allowBudgetAlerts) }
    var researchConsent by remember(baseProfile) { mutableStateOf(baseProfile.researchConsent) }
    var providerMode by remember(baseProfile) { mutableStateOf(baseProfile.providerMode) }
    var customEndpoint by remember(baseProfile) { mutableStateOf(baseProfile.customModelEndpoint.orEmpty()) }
    var customModel by remember(baseProfile) { mutableStateOf(baseProfile.customModelName.orEmpty()) }
    var bearerToken by remember(initialBearerToken) { mutableStateOf(initialBearerToken) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.ai_panel_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_ai_sheet_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.ai_close)
                    )
                }
            }

            statusBanner?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // 0. Pending Autonomy Proposals & Restrained Proactive Insights + 4-Outcome Scorecard
            PendingProposalsSection(
                proposals = pendingProposals,
                onApprove = onApproveProposal,
                onDecline = onDeclineProposal
            )
            ProactiveInsightsSection(
                signals = proactiveSignals,
                onDismissSignal = onDismissProactiveSignal
            )
            OutcomeAndMetaScorecardSection(
                scorecard = scorecard,
                activeEngineLabel = activeEngineLabel
            )
            MultiDayRhythmSection(
                summary = longTermSummary,
                onDismissBackgroundNote = onDismissBackgroundNote
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            // 1. Model Independence & Phase A Self-Hosted Serving
            Text(
                text = stringResource(R.string.ai_model_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val providerOptions = listOf(
                    "self_hosted_only" to stringResource(R.string.ai_provider_self_hosted_only),
                    "local_behavioral_only" to stringResource(R.string.ai_provider_local_only),
                    "self_hosted_preferred" to stringResource(R.string.ai_provider_self_hosted_first),
                    "gemini_default" to stringResource(R.string.ai_provider_gemini_default)
                )
                providerOptions.forEach { (key, label) ->
                    FilterChip(
                        selected = providerMode == key,
                        onClick = { providerMode = key },
                        label = { Text(label) },
                        modifier = Modifier.testTag("provider_mode_chip_$key")
                    )
                }
            }

            OnDeviceModelSection(
                state = onDeviceModelState,
                onSelectModel = onSelectOnDeviceModel,
                onSelectBackend = onSelectOnDeviceBackend,
                onDownloadClick = onDownloadOnDeviceModel,
                onCancelDownloadClick = onCancelOnDeviceDownload,
                onImportModelClick = onImportOnDeviceModel,
                onLoadModelClick = onLoadOnDeviceModel,
                onDeleteModelClick = onDeleteOnDeviceModel
            )

            OutlinedTextField(
                value = customEndpoint,
                onValueChange = { customEndpoint = it },
                label = { Text(stringResource(R.string.ai_model_endpoint_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_model_endpoint_input")
            )
            OutlinedTextField(
                value = customModel,
                onValueChange = { customModel = it },
                label = { Text(stringResource(R.string.ai_model_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_model_name_input")
            )
            OutlinedTextField(
                value = bearerToken,
                onValueChange = { bearerToken = it },
                label = { Text(stringResource(R.string.ai_model_token_label)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_model_token_input")
            )

            OutlinedButton(
                onClick = {
                    onTestSelfHosted(customEndpoint, customModel, bearerToken)
                },
                enabled = customEndpoint.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("test_self_hosted_button")
            ) {
                Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.ai_model_test_connection))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            // 2. Autonomy & Permission Model
            Text(
                text = stringResource(R.string.ai_panel_autonomy_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = listOf(
                    "observe_only" to stringResource(R.string.ai_autonomy_observe),
                    "propose_first" to stringResource(R.string.ai_autonomy_propose),
                    "preauthorized_minor" to stringResource(R.string.ai_autonomy_minor)
                )
                options.forEach { (key, label) ->
                    FilterChip(
                        selected = autonomyLevel == key,
                        onClick = { autonomyLevel = key },
                        label = { Text(label) },
                        modifier = Modifier.testTag("autonomy_chip_$key")
                    )
                }
            }

            ToggleRow(
                title = stringResource(R.string.ai_allow_schedule_auto),
                checked = allowScheduleAuto,
                onCheckedChange = { allowScheduleAuto = it },
                tag = "schedule_auto_switch"
            )
            ToggleRow(
                title = stringResource(R.string.ai_allow_budget_alerts),
                checked = allowBudgetAlerts,
                onCheckedChange = { allowBudgetAlerts = it },
                tag = "budget_alerts_switch"
            )
            ToggleRow(
                title = stringResource(R.string.ai_allow_bg_review),
                checked = backgroundReviewEnabled,
                onCheckedChange = onToggleBackgroundReview,
                tag = "background_review_switch"
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            // 3. Privacy-by-Design Level 1 Behavioral Research Opt-In
            Text(
                text = stringResource(R.string.ai_research_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary
            )
            ToggleRow(
                title = stringResource(R.string.ai_research_desc),
                checked = researchConsent,
                onCheckedChange = { researchConsent = it },
                tag = "research_consent_switch"
            )
            OutlinedButton(
                onClick = {
                    researchConsent = false
                    onWithdrawResearch(baseProfile)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("withdraw_research_button")
            ) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.ai_research_withdraw))
            }

            Button(
                onClick = {
                    onSaveProfile(
                        baseProfile.copy(
                            autonomyLevel = autonomyLevel,
                            allowScheduleAutoApply = allowScheduleAuto,
                            allowBudgetAlerts = allowBudgetAlerts,
                            researchConsent = researchConsent,
                            providerMode = providerMode,
                            customModelEndpoint = customEndpoint.trim().takeIf { it.isNotBlank() },
                            customModelName = customModel.trim().takeIf { it.isNotBlank() }
                        ),
                        bearerToken
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_ai_settings_button")
            ) {
                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.ai_save_settings))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            // 4. Recent Adaptive Intervention History & Outcome Evaluation
            Text(
                text = stringResource(R.string.ai_interventions_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary
            )

            val records = (interventionsState as? DataUiState.Success)?.data.orEmpty()
            if (records.isEmpty()) {
                Text(
                    text = stringResource(R.string.ai_interventions_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                records.take(5).forEach { record ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${record.domain.uppercase()} • ${record.strategySelected}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = record.obstacleHypothesis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Status: ${record.outcomeStatus}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                TextButton(
                                    onClick = { onEvaluateIntervention(record, true) },
                                    modifier = Modifier.testTag("eval_effective_${record.id}")
                                ) {
                                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.ai_mark_effective))
                                }
                                TextButton(
                                    onClick = { onEvaluateIntervention(record, false) },
                                    modifier = Modifier.testTag("eval_ineffective_${record.id}")
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.ai_mark_ineffective))
                                }
                            }
                        }
                    }
                }
            }

            if (isSignedIn) {
                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.ai_sign_out))
                }
            } else {
                Button(
                    onClick = onSignIn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("sheet_google_sign_in_button")
                ) {
                    Text(stringResource(R.string.auth_sign_in_google))
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
