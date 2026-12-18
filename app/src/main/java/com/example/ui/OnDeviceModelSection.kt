package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.gripai.OnDeviceModelCatalog
import com.example.gripai.OnDeviceModelState
import com.example.gripai.OnDeviceModelStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnDeviceModelSection(
    state: OnDeviceModelState,
    onSelectModel: (String) -> Unit,
    onSelectBackend: (String) -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownloadClick: () -> Unit,
    onImportModelClick: () -> Unit,
    onLoadModelClick: () -> Unit,
    onDeleteModelClick: () -> Unit
) {
    val activeModelLabel = state.installedModelId?.let { id ->
        if (id.startsWith("imported:")) id.removePrefix("imported:")
        else OnDeviceModelCatalog.byId(id).displayLabel
    } ?: OnDeviceModelCatalog.byId(state.selectedModelId).displayLabel

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ondevice_model_section_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.ai_ondevice_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Text(
                text = stringResource(R.string.ai_ondevice_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Model selector
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedModelId == OnDeviceModelCatalog.QWEN3_0_6B.id,
                    onClick = { onSelectModel(OnDeviceModelCatalog.QWEN3_0_6B.id) },
                    enabled = !state.isDownloading,
                    label = { Text(stringResource(R.string.ai_ondevice_model_qwen)) },
                    modifier = Modifier.testTag("ondevice_chip_qwen")
                )
                FilterChip(
                    selected = state.selectedModelId == OnDeviceModelCatalog.QWEN3_1_7B.id,
                    onClick = { onSelectModel(OnDeviceModelCatalog.QWEN3_1_7B.id) },
                    enabled = !state.isDownloading,
                    label = { Text(stringResource(R.string.ai_ondevice_model_qwen17)) },
                    modifier = Modifier.testTag("ondevice_chip_qwen17")
                )
                FilterChip(
                    selected = state.selectedModelId == OnDeviceModelCatalog.GEMMA_4_E2B.id,
                    onClick = { onSelectModel(OnDeviceModelCatalog.GEMMA_4_E2B.id) },
                    enabled = !state.isDownloading,
                    label = { Text(stringResource(R.string.ai_ondevice_model_gemma)) },
                    modifier = Modifier.testTag("ondevice_chip_gemma")
                )
            }

            // Hardware backend selector
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.preferredBackend == "gpu",
                    onClick = { onSelectBackend("gpu") },
                    enabled = !state.isDownloading,
                    label = { Text(stringResource(R.string.ai_ondevice_backend_gpu)) },
                    modifier = Modifier.testTag("ondevice_backend_gpu")
                )
                FilterChip(
                    selected = state.preferredBackend == "cpu",
                    onClick = { onSelectBackend("cpu") },
                    enabled = !state.isDownloading,
                    label = { Text(stringResource(R.string.ai_ondevice_backend_cpu)) },
                    modifier = Modifier.testTag("ondevice_backend_cpu")
                )
            }

            // Live status indicator
            val status = state.status
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (status) {
                    is OnDeviceModelStatus.NotInstalled -> {
                        Text(
                            text = stringResource(R.string.ai_ondevice_status_not_installed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is OnDeviceModelStatus.Downloading -> {
                        Text(
                            text = stringResource(
                                R.string.ai_ondevice_status_downloading,
                                status.progressPct,
                                status.downloadedMb,
                                status.totalMb
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                        LinearProgressIndicator(
                            progress = { (status.progressPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .testTag("ondevice_download_progress")
                        )
                    }

                    is OnDeviceModelStatus.Importing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = stringResource(R.string.ai_ondevice_status_importing),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    is OnDeviceModelStatus.InstalledIdle -> {
                        Text(
                            text = stringResource(
                                R.string.ai_ondevice_status_installed_idle,
                                activeModelLabel,
                                state.installedSizeMb
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    is OnDeviceModelStatus.LoadingEngine -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = stringResource(R.string.ai_ondevice_status_loading),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    is OnDeviceModelStatus.Ready -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    R.string.ai_ondevice_status_ready,
                                    status.backendLabel,
                                    activeModelLabel
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    is OnDeviceModelStatus.Error -> {
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // Primary actions
            if (status is OnDeviceModelStatus.Downloading) {
                OutlinedButton(
                    onClick = onCancelDownloadClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("ondevice_cancel_download_button")
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.ai_ondevice_cancel))
                }
            } else {
                Button(
                    onClick = onDownloadClick,
                    enabled = !state.isDownloading && status !is OnDeviceModelStatus.LoadingEngine,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("ondevice_download_button")
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.ai_ondevice_download))
                }
            }

            OutlinedButton(
                onClick = onImportModelClick,
                enabled = !state.isDownloading && status !is OnDeviceModelStatus.LoadingEngine,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("ondevice_import_button")
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.ai_ondevice_import))
            }

            if (state.isInstalled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (status is OnDeviceModelStatus.InstalledIdle || status is OnDeviceModelStatus.Error) {
                        Button(
                            onClick = onLoadModelClick,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("ondevice_load_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.ai_ondevice_load))
                        }
                    }
                    OutlinedButton(
                        onClick = onDeleteModelClick,
                        enabled = !state.isDownloading,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("ondevice_delete_button")
                    ) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.ai_ondevice_delete))
                    }
                }
            }
        }
    }
}
