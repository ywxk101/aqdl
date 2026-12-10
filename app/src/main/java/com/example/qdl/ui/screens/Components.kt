package com.example.qdl.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.qdl.model.*
import com.example.qdl.ui.LocalLocalizedResources
import com.example.qdl.ui.StringKeyResolver
import com.example.qdl.ui.lStr
import com.example.ui.theme.AmberPulse
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal

@Composable
fun StatusBadgePill(
    sessionState: QdlSessionState,
    modifier: Modifier = Modifier
) {
    val (labelRes, dotColor, bgColor) = when (sessionState) {
        QdlSessionState.DISCONNECTED -> Triple(
            R.string.status_disconnected,
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant
        )
        QdlSessionState.PERMISSION_REQUIRED -> Triple(
            R.string.status_perm_needed,
            AmberPulse,
            MaterialTheme.colorScheme.secondaryContainer
        )
        QdlSessionState.SAHARA_HANDSHAKE, QdlSessionState.UPLOADING_PROGRAMMER -> Triple(
            R.string.status_edl_ready,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer
        )
        QdlSessionState.FIREHOSE_READY -> Triple(
            R.string.status_firehose_ready,
            EmeraldSignal,
            MaterialTheme.colorScheme.tertiaryContainer
        )
        QdlSessionState.FASTBOOT_READY -> Triple(
            R.string.status_fastboot_ready,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer
        )
        QdlSessionState.BUSY -> Triple(
            R.string.status_busy,
            AmberPulse,
            MaterialTheme.colorScheme.secondaryContainer
        )
        QdlSessionState.ERROR -> Triple(
            R.string.status_error,
            CoralAlert,
            MaterialTheme.colorScheme.errorContainer
        )
    }

    val animatedDot by animateColorAsState(dotColor, label = "status_dot")

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = bgColor,
        border = BorderStroke(1.dp, animatedDot.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(animatedDot)
            )
            Text(
                text = lStr(labelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun ErrorDiagnosticsCard(
    error: QdlError,
    onDismiss: () -> Unit,
    onViewLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val res = LocalLocalizedResources.current
    val title = StringKeyResolver.resolve(res, error.titleKey)
    val cause = StringKeyResolver.resolve(res, error.causeKey)
    val recoveries = error.recoveryKeys.map { StringKeyResolver.resolve(res, it) }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.9f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.error
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "[${error.code}] $title",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.Bold
                    )
                    if (error.rawDetail.isNotBlank()) {
                        Text(
                            text = error.rawDetail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                        )
                    }
                }
            }

            Text(
                text = cause,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                recoveries.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onViewLogs,
                    modifier = Modifier.testTag("error_view_logs_button")
                ) {
                    Text(lStr(R.string.btn_view_logs))
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("error_dismiss_button")
                ) {
                    Text(lStr(R.string.btn_dismiss))
                }
            }
        }
    }
}

@Composable
fun OneClickPipelineStepper(
    steps: List<OneClickStepProgress>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = lStr(R.string.pipeline_title),
                style = MaterialTheme.typography.titleMedium
            )
            steps.forEach { step ->
                val labelRes = when (step.stage) {
                    OneClickStage.USB_HANDSHAKE -> R.string.stage_usb
                    OneClickStage.SAHARA_UPLOAD -> R.string.stage_sahara
                    OneClickStage.FIREHOSE_INIT -> R.string.stage_firehose
                    OneClickStage.BACKUP_CRITICAL -> R.string.stage_backup
                    OneClickStage.FLASH_FIRMWARE -> R.string.stage_flash
                    OneClickStage.VERIFY_SHA256 -> R.string.stage_verify
                    OneClickStage.SAFE_REBOOT -> R.string.stage_reboot
                }
                val (icon, tint) = when (step.status) {
                    OneClickStageStatus.PENDING -> Icons.Filled.RadioButtonUnchecked to MaterialTheme.colorScheme.onSurfaceVariant
                    OneClickStageStatus.RUNNING -> Icons.Filled.Sync to MaterialTheme.colorScheme.primary
                    OneClickStageStatus.DONE -> Icons.Filled.CheckCircle to EmeraldSignal
                    OneClickStageStatus.SKIPPED -> Icons.Filled.FastForward to MaterialTheme.colorScheme.onSurfaceVariant
                    OneClickStageStatus.FAILED -> Icons.Filled.Cancel to CoralAlert
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = lStr(labelRes),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        color = if (step.status == OneClickStageStatus.PENDING) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    if (step.detail.isNotBlank()) {
                        Text(
                            text = step.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = tint
                        )
                    }
                }
            }
        }
    }
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    val gb = mb / 1024.0
    return "%.2f GB".format(gb)
}
