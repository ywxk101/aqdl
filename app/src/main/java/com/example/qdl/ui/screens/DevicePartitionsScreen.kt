package com.example.qdl.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.qdl.model.GptPartition
import com.example.qdl.model.QdlSessionState
import com.example.qdl.ui.QdlUiState
import com.example.qdl.ui.lStr
import com.example.ui.theme.AmberPulse
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal

private sealed interface ConfirmDangerOp {
    data class FastbootAction(val action: String, val label: String) : ConfirmDangerOp
    data class FastbootErase(val partition: String) : ConfirmDangerOp
    data class EdlErase(val partition: GptPartition) : ConfirmDangerOp
}

private sealed interface PendingPartitionImagePick {
    data class EdlFlash(val partition: GptPartition) : PendingPartitionImagePick
    data class FastbootFlash(val partitionName: String) : PendingPartitionImagePick
}

private val FASTBOOT_QUICK_PARTITIONS = listOf(
    "boot", "boot_a", "boot_b", "init_boot_a", "vbmeta_a", "vendor_boot", "recovery", "dtbo", "super"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicePartitionsScreen(
    state: QdlUiState,
    onSetBackupFolder: (Uri) -> Unit,
    onBackupPartition: (GptPartition) -> Unit,
    onFlashPartitionEdl: (GptPartition, Uri?) -> Unit,
    onErasePartitionEdl: (GptPartition) -> Unit,
    onBackupCritical: () -> Unit,
    onFastbootAction: (String) -> Unit,
    onFlashPartitionFastboot: (String, Uri?) -> Unit,
    onErasePartitionFastboot: (String) -> Unit,
    onSwitchSlotAndReboot: (Int) -> Unit,
    onHandshakeAndGpt: () -> Unit,
    onOpenFastbootCommandConsole: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingPick by remember { mutableStateOf<PendingPartitionImagePick?>(null) }
    var dryRunFlashChoice by remember { mutableStateOf<PendingPartitionImagePick?>(null) }

    val backupFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri -> uri?.let(onSetBackupFolder) }

    val partitionImgLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val req = pendingPick
        pendingPick = null
        if (uri != null && req != null) {
            when (req) {
                is PendingPartitionImagePick.EdlFlash -> onFlashPartitionEdl(req.partition, uri)
                is PendingPartitionImagePick.FastbootFlash -> onFlashPartitionFastboot(req.partitionName, uri)
            }
        }
    }

    var searchQuery by remember { mutableStateOf("") }
    var selectedLun by remember { mutableStateOf<Int?>(null) }
    var fbPartitionName by remember { mutableStateOf("boot_a") }
    var dangerConfirm by remember { mutableStateOf<ConfirmDangerOp?>(null) }

    val isBusy = state.sessionState == QdlSessionState.BUSY
    val dryRun = state.settings.dryRunMode
    val hasDevice = state.activeDevice != null
    val filteredPartitions = remember(state.partitions, searchQuery, selectedLun) {
        state.partitions.filter { part ->
            (selectedLun == null || part.lun == selectedLun) &&
                (searchQuery.isBlank() || part.name.contains(searchQuery, ignoreCase = true))
        }
    }

    fun launchOrDryRunFlash(req: PendingPartitionImagePick) {
        if (dryRun) {
            dryRunFlashChoice = req
        } else {
            pendingPick = req
            partitionImgLauncher.launch(arrayOf("*/*"))
        }
    }

    // Dry-run partition flash choice dialog
    dryRunFlashChoice?.let { choice ->
        val targetLabel = when (choice) {
            is PendingPartitionImagePick.EdlFlash -> "EDL 9008 分区「${choice.partition.name}」"
            is PendingPartitionImagePick.FastbootFlash -> "Fastboot 分区「${choice.partitionName}」"
        }
        AlertDialog(
            onDismissRequest = { dryRunFlashChoice = null },
            icon = { Icon(Icons.Filled.Science, contentDescription = null, tint = AmberPulse) },
            title = { Text("模拟刷写 $targetLabel") },
            text = { Text("当前处于“模拟空刷模式”。可直接使用虚拟镜像测试协议流程，或从手机存储选择真实 .img 文件测试。") },
            confirmButton = {
                Button(
                    onClick = {
                        dryRunFlashChoice = null
                        when (choice) {
                            is PendingPartitionImagePick.EdlFlash -> onFlashPartitionEdl(choice.partition, null)
                            is PendingPartitionImagePick.FastbootFlash -> onFlashPartitionFastboot(choice.partitionName, null)
                        }
                    },
                    modifier = Modifier.testTag("dry_run_flash_virtual_btn")
                ) {
                    Text("虚拟镜像模拟刷写")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        dryRunFlashChoice = null
                        pendingPick = choice
                        partitionImgLauncher.launch(arrayOf("*/*"))
                    }
                ) {
                    Text("选择真实文件")
                }
            }
        )
    }

    // Dangerous action confirmation dialog
    dangerConfirm?.let { op ->
        val detail = when (op) {
            is ConfirmDangerOp.FastbootAction -> op.label
            is ConfirmDangerOp.FastbootErase -> "Fastboot 擦除分区「${op.partition}」"
            is ConfirmDangerOp.EdlErase -> "EDL 9008 擦除分区「${op.partition.name}」(LUN${op.partition.lun})"
        }
        AlertDialog(
            onDismissRequest = { dangerConfirm = null },
            icon = { Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = CoralAlert) },
            title = { Text(lStr(R.string.unlock_warning_title)) },
            text = { Text("即将执行：$detail\n\n${lStr(R.string.unlock_warning_body)}") },
            confirmButton = {
                Button(
                    onClick = {
                        dangerConfirm = null
                        when (op) {
                            is ConfirmDangerOp.FastbootAction -> onFastbootAction(op.action)
                            is ConfirmDangerOp.FastbootErase -> onErasePartitionFastboot(op.partition)
                            is ConfirmDangerOp.EdlErase -> onErasePartitionEdl(op.partition)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralAlert),
                    modifier = Modifier.testTag("confirm_unlock_button")
                ) {
                    Text(lStr(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { dangerConfirm = null }) {
                    Text(lStr(R.string.btn_cancel))
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Fastboot Partition Flash, Unlock, Slot & Reboot Card
        item(key = "fastboot_tools_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LockOpen,
                            contentDescription = null,
                            tint = AmberPulse
                        )
                        Text(
                            text = lStr(R.string.section_fastboot_tools),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Fastboot Flash / Erase Target Partition
                    OutlinedTextField(
                        value = fbPartitionName,
                        onValueChange = { fbPartitionName = it },
                        singleLine = true,
                        label = { Text(lStr(R.string.fb_partition_label)) },
                        leadingIcon = { Icon(Icons.Filled.Memory, contentDescription = null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("fb_partition_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FASTBOOT_QUICK_PARTITIONS.forEach { preset ->
                            FilterChip(
                                selected = fbPartitionName == preset,
                                onClick = { fbPartitionName = preset },
                                label = { Text(preset) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val target = fbPartitionName.trim()
                                if (target.isNotEmpty()) {
                                    launchOrDryRunFlash(PendingPartitionImagePick.FastbootFlash(target))
                                }
                            },
                            enabled = !isBusy && hasDevice && fbPartitionName.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_flash_partition_button")
                        ) {
                            Icon(Icons.Filled.FlashOn, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(lStr(R.string.btn_fb_flash_part), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                val target = fbPartitionName.trim()
                                if (target.isNotEmpty()) {
                                    dangerConfirm = ConfirmDangerOp.FastbootErase(target)
                                }
                            },
                            enabled = !isBusy && hasDevice && fbPartitionName.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(0.95f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_erase_partition_button")
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = CoralAlert, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(lStr(R.string.btn_fb_erase_part), color = CoralAlert, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Fastboot Query & Bootloader Unlock
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onFastbootAction("query") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_query_button")
                        ) {
                            Text(lStr(R.string.btn_fb_query), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { onFastbootAction("oem_device_info") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_device_info_button")
                        ) {
                            Text(lStr(R.string.btn_fb_device_info), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onFastbootAction("unlock_data") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_token_button")
                        ) {
                            Text(lStr(R.string.btn_fb_unlock_data), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = {
                                dangerConfirm = ConfirmDangerOp.FastbootAction("unlock", "Flashing 解锁 Bootloader")
                            },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onSecondary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_unlock_button")
                        ) {
                            Text(lStr(R.string.btn_fb_unlock), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                dangerConfirm = ConfirmDangerOp.FastbootAction("oem_unlock", "OEM 解锁 Bootloader")
                            },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_oem_unlock_button")
                        ) {
                            Text(lStr(R.string.btn_fb_oem_unlock), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                dangerConfirm = ConfirmDangerOp.FastbootAction("unlock_critical", "解锁关键分区")
                            },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("fb_unlock_critical_button")
                        ) {
                            Text(lStr(R.string.btn_fb_unlock_critical), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            dangerConfirm = ConfirmDangerOp.FastbootAction("lock", "回锁 Bootloader")
                        },
                        enabled = !isBusy && hasDevice,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("fb_lock_button")
                    ) {
                        Text(lStr(R.string.btn_fb_lock))
                    }

                    // Fastboot Slot & Reboot quick controls (FlowRow wraps cleanly across all widths)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onFastbootAction("set_active_a") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("fb_slot_a_button")
                        ) { Text(lStr(R.string.btn_fb_slot_a), maxLines = 1) }
                        FilledTonalButton(
                            onClick = { onFastbootAction("set_active_b") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("fb_slot_b_button")
                        ) { Text(lStr(R.string.btn_fb_slot_b), maxLines = 1) }
                        FilledTonalButton(
                            onClick = { onFastbootAction("reboot_edl") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("fb_reboot_edl_button")
                        ) { Text(lStr(R.string.btn_fb_reboot_edl), maxLines = 1) }
                        OutlinedButton(
                            onClick = { onFastbootAction("reboot_bootloader") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) { Text(lStr(R.string.btn_fb_reboot_bl), maxLines = 1) }
                        OutlinedButton(
                            onClick = { onFastbootAction("reboot_fastbootd") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) { Text(lStr(R.string.btn_fb_reboot_fb), maxLines = 1) }
                        OutlinedButton(
                            onClick = { onFastbootAction("reboot_recovery") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) { Text(lStr(R.string.btn_fb_reboot_rec), maxLines = 1) }
                        OutlinedButton(
                            onClick = { onFastbootAction("reboot") },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) { Text(lStr(R.string.btn_fb_reboot_sys), maxLines = 1) }
                    }

                    // Integrated Fastboot Command Console (exclusively inside Fastboot module)
                    val lastFastbootCmd = state.fastbootCommandHistory.lastOrNull()
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, AmberPulse.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenFastbootCommandConsole() }
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        ) {
                            val stackAction = maxWidth < 340.dp
                            if (stackAction) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = AmberPulse.copy(alpha = 0.16f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Terminal,
                                                contentDescription = null,
                                                tint = AmberPulse,
                                                modifier = Modifier.padding(8.dp)
                                            )
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = lStr(R.string.fb_cmd_window_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = if (lastFastbootCmd != null) {
                                                    "最近指令: ${lastFastbootCmd.command} (${if (lastFastbootCmd.success) "成功" else "失败"})"
                                                } else {
                                                    lStr(R.string.fb_cmd_card_desc)
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    FilledTonalButton(
                                        onClick = onOpenFastbootCommandConsole,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .testTag("fastboot_open_cmd_button")
                                    ) {
                                        Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(lStr(R.string.fb_cmd_window_open), maxLines = 1, softWrap = false)
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = AmberPulse.copy(alpha = 0.16f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Terminal,
                                            contentDescription = null,
                                            tint = AmberPulse,
                                            modifier = Modifier.padding(8.dp)
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = lStr(R.string.fb_cmd_window_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = if (lastFastbootCmd != null) {
                                                "最近指令: ${lastFastbootCmd.command} (${if (lastFastbootCmd.success) "成功" else "失败"})"
                                            } else {
                                                lStr(R.string.fb_cmd_card_desc)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = onOpenFastbootCommandConsole,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("fastboot_open_cmd_button")
                                    ) {
                                        Text(lStr(R.string.fb_cmd_window_open), maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = lStr(R.string.fb_backup_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (state.fastbootVars.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                state.fastbootVars.entries.forEach { (k, v) ->
                                    Text(
                                        text = "$k: $v",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Partition Table, Single-Partition Flash & Backup Header
        item(key = "partitions_header") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lStr(R.string.section_partitions),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.backupFolderName != null) {
                            Text(
                                text = state.backupFolderName,
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldSignal
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { backupFolderLauncher.launch(null) },
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("backup_folder_button")
                        ) {
                            Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(lStr(R.string.btn_backup_folder), maxLines = 1, softWrap = false)
                        }

                        Button(
                            onClick = onBackupCritical,
                            enabled = !isBusy && state.partitions.any { it.isCritical },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("backup_critical_button")
                        ) {
                            Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(lStr(R.string.btn_backup_critical), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    // EDL Bootable LUN Slot Control (lives with 9008 EDL GPT operations)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSwitchSlotAndReboot(4) },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("slot_a_button")
                        ) {
                            Text(lStr(R.string.btn_slot_a), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { onSwitchSlotAndReboot(5) },
                            enabled = !isBusy && hasDevice,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("slot_b_button")
                        ) {
                            Text(lStr(R.string.btn_slot_b), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        placeholder = { Text(lStr(R.string.search_partitions_hint)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_partitions_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedLun == null,
                            onClick = { selectedLun = null },
                            label = { Text("全部 (${state.partitions.size})") }
                        )
                        for (lun in 0..5) {
                            val count = state.partitions.count { it.lun == lun }
                            if (count > 0) {
                                FilterChip(
                                    selected = selectedLun == lun,
                                    onClick = { selectedLun = if (selectedLun == lun) null else lun },
                                    label = { Text("LUN$lun ($count)") }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (state.partitions.isEmpty()) {
            item(key = "empty_partitions") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = lStr(R.string.empty_partitions_tip),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (hasDevice && (state.programmerEntry != null || dryRun)) {
                            FilledTonalButton(onClick = onHandshakeAndGpt) {
                                Text(lStr(R.string.btn_connect_handshake))
                            }
                        }
                    }
                }
            }
        } else {
            items(items = filteredPartitions, key = { "${it.lun}_${it.index}_${it.name}" }) { part ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = part.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "LUN${part.lun}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                            if (part.isCritical) {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = lStr(R.string.critical_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${formatByteSize(part.sizeBytes)} · LBA ${part.startSector} (+${part.numSectors} · ${part.sectorSize}B)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { launchOrDryRunFlash(PendingPartitionImagePick.EdlFlash(part)) },
                                enabled = !isBusy && hasDevice,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("flash_part_${part.name}")
                            ) {
                                Icon(Icons.Filled.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(lStr(R.string.btn_flash_one), maxLines = 1, softWrap = false)
                            }
                            FilledTonalButton(
                                onClick = { onBackupPartition(part) },
                                enabled = !isBusy && hasDevice,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("backup_part_${part.name}")
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(lStr(R.string.btn_backup_one), maxLines = 1, softWrap = false)
                            }
                            IconButton(
                                onClick = { dangerConfirm = ConfirmDangerOp.EdlErase(part) },
                                enabled = !isBusy && hasDevice,
                                modifier = Modifier.testTag("erase_part_${part.name}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = lStr(R.string.btn_erase_one),
                                    tint = CoralAlert
                                )
                            }
                        }
                    }
                }
            }
        }

        // Verified Backup History
        if (state.backupHistory.isNotEmpty()) {
            item(key = "backup_history_header") {
                Text(
                    text = lStr(R.string.backup_history_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            items(items = state.backupHistory, key = { it.id }) { rec ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Verified,
                            contentDescription = lStr(R.string.verified_tag),
                            tint = EmeraldSignal
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${rec.partitionName} (LUN${rec.lun}) · ${formatByteSize(rec.sizeBytes)}",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "SHA-256: ${rec.sha256Hex}",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldSignal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
