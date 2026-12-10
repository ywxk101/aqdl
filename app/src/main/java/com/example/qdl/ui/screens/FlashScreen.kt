package com.example.qdl.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.qdl.model.*
import com.example.qdl.ui.LocalLocalizedResources
import com.example.qdl.ui.QdlUiState
import com.example.qdl.ui.StringKeyResolver
import com.example.qdl.ui.lStr
import com.example.ui.theme.AmberPulse
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FlashScreen(
    state: QdlUiState,
    onScanUsb: () -> Unit,
    onRequestPermission: (Int) -> Unit,
    onHandshakeAndGpt: () -> Unit,
    onPickFirmwareFolder: (Uri) -> Unit,
    onPickProgrammer: (Uri) -> Unit,
    onPickRawProgramXmls: (List<Uri>) -> Unit,
    onToggleXmlFile: (String) -> Unit,
    onSelectAllXmlFiles: (Boolean) -> Unit,
    onBindImageToItem: (String, Uri) -> Unit,
    onToggleFlashItem: (String) -> Unit,
    onSelectAllFlashItems: (Boolean) -> Unit,
    onSelectBoundOnlyFlashItems: () -> Unit,
    onLoadSampleManifest: () -> Unit,
    onToggleDryRun: (Boolean) -> Unit,
    onSelectStorage: (String) -> Unit,
    onOpenQdlCommandConsole: () -> Unit,
    onOneClickFlash: () -> Unit,
    onFlashSelected: () -> Unit,
    onDismissError: () -> Unit,
    onNavigateLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingBindItemId by remember { mutableStateOf<String?>(null) }
    var showXmlManifestWindow by remember { mutableStateOf(false) }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri -> uri?.let(onPickFirmwareFolder) }

    val programmerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onPickProgrammer) }

    val xmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onPickRawProgramXmls(uris)
        }
    }

    val imageBindLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val itemId = pendingBindItemId
        pendingBindItemId = null
        if (uri != null && itemId != null) {
            onBindImageToItem(itemId, uri)
        }
    }

    val isBusy = state.sessionState == QdlSessionState.BUSY
    val dryRun = state.settings.dryRunMode
    val activeDevice = state.activeDevice
    val selectedFlashCount = state.flashItems.count { it.selected }
    val storageLabel = if (state.settings.preferredStorage.equals("emmc", ignoreCase = true)) {
        "eMMC 512B"
    } else {
        "UFS 4096B"
    }
    val res = LocalLocalizedResources.current

    if (showXmlManifestWindow) {
        XmlManifestDialog(
            state = state,
            onDismiss = { showXmlManifestWindow = false },
            onToggleXmlFile = onToggleXmlFile,
            onToggleItem = onToggleFlashItem,
            onSelectAll = { onSelectAllFlashItems(true) },
            onSelectNone = { onSelectAllFlashItems(false) },
            onSelectBoundOnly = onSelectBoundOnlyFlashItems,
            onBindImage = onBindImageToItem,
            onPickXmlFiles = onPickRawProgramXmls,
            onLoadSampleManifest = onLoadSampleManifest,
            onFlashSelected = onFlashSelected
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Prominent Dry-Run Simulation Banner
        if (dryRun) {
            item(key = "dry_run_banner") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    border = BorderStroke(1.dp, AmberPulse.copy(alpha = 0.7f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Science,
                            contentDescription = null,
                            tint = AmberPulse
                        )
                        Text(
                            text = lStr(R.string.dry_run_active_banner, storageLabel),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Error banner if present
        if (state.activeError != null) {
            item(key = "error_banner") {
                ErrorDiagnosticsCard(
                    error = state.activeError,
                    onDismiss = onDismissError,
                    onViewLogs = onNavigateLogs
                )
            }
        }

        // Hero OTG Connection Bridge Card
        item(key = "hero_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 148.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_otg_bridge_1796746858689),
                            contentDescription = lStr(R.string.hero_title),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = 0.30f),
                                            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f)
                                        )
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 148.dp)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color.Black.copy(alpha = 0.55f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Usb,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = lStr(R.string.rootless_badge),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            maxLines = 1
                                        )
                                    }
                                }
                                StatusBadgePill(sessionState = state.sessionState)
                            }

                            Spacer(Modifier.height(14.dp))

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = lStr(R.string.hero_title),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lStr(R.string.hero_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (activeDevice == null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Cable,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = lStr(R.string.no_device_tip),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TelemetryRow(
                                    label = lStr(R.string.device_driver),
                                    value = activeDevice.driverProfile.vendorName
                                )
                                TelemetryRow(
                                    label = lStr(R.string.device_vid_pid),
                                    value = "${activeDevice.vidHex}:${activeDevice.pidHex} · ${activeDevice.driverProfile.protocolName}",
                                    mono = true
                                )
                                if (state.hardwareInfo.msmHwid != "--" || state.hardwareInfo.totalBlocks > 0L) {
                                    TelemetryRow(
                                        label = lStr(R.string.device_hwid),
                                        value = "${state.hardwareInfo.msmHwid} · ${state.hardwareInfo.storageType.uppercase()} (${state.hardwareInfo.sectorSizeBytes}B)",
                                        mono = true
                                    )
                                }
                                Text(
                                    text = StringKeyResolver.resolve(res, activeDevice.driverProfile.driverNotesKey),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val narrow = maxWidth < 340.dp
                            if (narrow) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = onScanUsb,
                                        enabled = !isBusy,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .testTag("scan_usb_button")
                                    ) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(lStr(R.string.btn_refresh_usb))
                                    }
                                    HeroPrimaryUsbAction(
                                        activeDevice = activeDevice,
                                        isBusy = isBusy,
                                        onRequestPermission = onRequestPermission,
                                        onHandshakeAndGpt = onHandshakeAndGpt,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = onScanUsb,
                                        enabled = !isBusy,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("scan_usb_button")
                                    ) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(lStr(R.string.btn_refresh_usb), maxLines = 1, softWrap = false)
                                    }

                                    HeroPrimaryUsbAction(
                                        activeDevice = activeDevice,
                                        isBusy = isBusy,
                                        onRequestPermission = onRequestPermission,
                                        onHandshakeAndGpt = onHandshakeAndGpt,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Dry-Run Toggle & Redesigned Segmented Storage Selector (eMMC / UFS)
        item(key = "dry_run_switch_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(
                    1.dp,
                    if (dryRun) AmberPulse.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Science,
                            contentDescription = null,
                            tint = if (dryRun) AmberPulse else MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = lStr(R.string.dry_run_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = lStr(R.string.dry_run_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dryRun,
                            onCheckedChange = onToggleDryRun,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("flash_dry_run_switch")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lStr(R.string.storage_selector_label),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (state.settings.preferredStorage.equals("emmc", ignoreCase = true)) {
                                    "1 LUN · 512B/扇区"
                                } else {
                                    "6 LUN · 4096B/扇区"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        val storageOptions = listOf(
                            "ufs" to "UFS 4096B",
                            "emmc" to "eMMC 512B"
                        )
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            storageOptions.forEachIndexed { index, (id, label) ->
                                val isSelected = state.settings.preferredStorage.equals(id, ignoreCase = true)
                                SegmentedButton(
                                    selected = isSelected,
                                    onClick = { onSelectStorage(id) },
                                    enabled = !isBusy,
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = storageOptions.size
                                    ),
                                    icon = {
                                        SegmentedButtonDefaults.Icon(active = isSelected) {
                                            Icon(
                                                imageVector = Icons.Filled.Memory,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("flash_storage_chip_$id")
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (dryRun) {
                        OutlinedButton(
                            onClick = { onLoadSampleManifest() },
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("dry_run_load_sample_xml")
                        ) {
                            Icon(Icons.Filled.Checklist, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "加载 ${if (state.settings.preferredStorage.equals("emmc", true)) "eMMC" else "UFS"} 模拟 XML 清单",
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // QDL Command Console Card (exclusively on FlashScreen)
        item(key = "qdl_command_card") {
            val lastCmd = state.qdlCommandHistory.lastOrNull()
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenQdlCommandConsole() }
                        .padding(16.dp)
                ) {
                    val stackAction = maxWidth < 380.dp
                    if (stackAction) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Terminal,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = lStr(R.string.cmd_window_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (lastCmd != null) {
                                            "最近指令: ${lastCmd.command} (${if (lastCmd.success) "成功" else "失败"})"
                                        } else {
                                            lStr(R.string.cmd_card_desc)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            FilledTonalButton(
                                onClick = onOpenQdlCommandConsole,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("flash_open_cmd_button")
                            ) {
                                Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(lStr(R.string.cmd_window_open), maxLines = 1, softWrap = false)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Terminal,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = lStr(R.string.cmd_window_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (lastCmd != null) {
                                        "最近指令: ${lastCmd.command} (${if (lastCmd.success) "成功" else "失败"})"
                                    } else {
                                        lStr(R.string.cmd_card_desc)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalButton(
                                onClick = onOpenQdlCommandConsole,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("flash_open_cmd_button")
                            ) {
                                Text(lStr(R.string.cmd_window_open), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        // Progress card while busy
        item(key = "progress_card") {
            AnimatedVisibility(visible = isBusy || (state.progress > 0f && state.progress < 1f)) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = state.progressLabel.ifBlank { lStr(R.string.status_busy) },
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            val speedText = if (state.transferSpeedMbps > 0.05) {
                                "%.1f MB/s · %d%%".format(state.transferSpeedMbps, (state.progress * 100).toInt())
                            } else {
                                "${(state.progress * 100).toInt()}%"
                            }
                            Text(
                                text = speedText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    }
                }
            }
        }

        // Pipeline Stepper
        if (state.showPipeline) {
            item(key = "pipeline_stepper") {
                OneClickPipelineStepper(steps = state.pipelineSteps)
            }
        }

        // Firmware Package Directory & Auto-Selected XML Checklist Card
        item(key = "firmware_loader") {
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
                            text = lStr(R.string.section_firmware),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.firmwareFolderName != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = state.firmwareFolderName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .widthIn(max = 160.dp)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // One-click firmware directory picker
                    FilledTonalButton(
                        onClick = { folderLauncher.launch(null) },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("pick_firmware_folder_button")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(lStr(R.string.btn_pick_folder), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    // Standalone Programmer & XML Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { programmerLauncher.launch(arrayOf("*/*")) },
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("pick_programmer_button")
                        ) {
                            Icon(Icons.Filled.DeveloperBoard, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = lStr(R.string.btn_pick_programmer),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }

                        OutlinedButton(
                            onClick = { xmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("pick_xml_button")
                        ) {
                            Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = lStr(R.string.btn_pick_rawprogram),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Programmer File Status Row
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isBusy) {
                                programmerLauncher.launch(arrayOf("*/*"))
                            }
                            .testTag("pick_programmer_row")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeveloperBoard,
                                contentDescription = null,
                                tint = if (state.programmerEntry != null) EmeraldSignal else AmberPulse
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = lStr(R.string.programmer_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = state.programmerEntry?.name ?: lStr(R.string.programmer_missing),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (state.programmerEntry != null) {
                                Text(
                                    text = formatByteSize(state.programmerEntry.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Auto-Discovered / Selected XML Files Checklist
                    if (state.xmlFiles.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = lStr(R.string.xml_files_section_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            onClick = { onSelectAllXmlFiles(true) },
                                            enabled = !isBusy,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.testTag("xml_files_select_all")
                                        ) {
                                            Text(lStr(R.string.xml_window_select_all), style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(
                                            onClick = { onSelectAllXmlFiles(false) },
                                            enabled = !isBusy,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.testTag("xml_files_select_none")
                                        ) {
                                            Text(lStr(R.string.xml_window_select_none), style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }

                                state.xmlFiles.forEach { xml ->
                                    XmlManifestFileCheckRow(
                                        xml = xml,
                                        enabled = !isBusy,
                                        onToggle = { onToggleXmlFile(xml.id) }
                                    )
                                }

                                if (state.flashItems.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { showXmlManifestWindow = true },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .testTag("open_xml_manifest_button")
                                    ) {
                                        Icon(Icons.Filled.Checklist, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "查看与勾选分区镜像 (${selectedFlashCount}/${state.flashItems.size})",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isBusy) {
                                    if (dryRun) {
                                        showXmlManifestWindow = true
                                    } else {
                                        xmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*"))
                                    }
                                }
                                .testTag("pick_xml_row")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Checklist,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = lStr(R.string.xml_manifest_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = lStr(R.string.xml_manifest_missing),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Text(
                            text = lStr(R.string.empty_firmware_tip),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Full-width One-Click Automation & Flash Selected buttons (zero truncation on narrow phones)
                    val canRunOneClick = if (dryRun) {
                        !isBusy
                    } else {
                        !isBusy && activeDevice != null && state.programmerEntry != null && selectedFlashCount > 0
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onOneClickFlash,
                            enabled = canRunOneClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (dryRun) AmberPulse else MaterialTheme.colorScheme.primary,
                                contentColor = if (dryRun) Color(0xFF281900) else MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("one_click_flash_button")
                        ) {
                            Icon(
                                imageVector = if (dryRun) Icons.Filled.Science else Icons.Filled.Bolt,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = lStr(if (dryRun) R.string.btn_one_click_dry_run else R.string.btn_one_click_flash),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (selectedFlashCount > 0) {
                            FilledTonalButton(
                                onClick = onFlashSelected,
                                enabled = !isBusy && activeDevice != null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("flash_selected_button")
                            ) {
                                Text(
                                    text = lStr(
                                        if (dryRun) R.string.btn_flash_dry_run else R.string.btn_flash_selected,
                                        selectedFlashCount
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Flash queue items
        items(items = state.flashItems, key = { it.id }) { item ->
            FlashQueueItemCard(
                item = item,
                enabled = !isBusy,
                onToggle = { onToggleFlashItem(item.id) },
                onBindImage = {
                    pendingBindItemId = item.id
                    imageBindLauncher.launch(arrayOf("*/*"))
                }
            )
        }
    }
}

@Composable
private fun HeroPrimaryUsbAction(
    activeDevice: ConnectedUsbDevice?,
    isBusy: Boolean,
    onRequestPermission: (Int) -> Unit,
    onHandshakeAndGpt: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (activeDevice != null && !activeDevice.hasPermission) {
        Button(
            onClick = { onRequestPermission(activeDevice.deviceId) },
            enabled = !isBusy,
            modifier = modifier
                .minimumInteractiveComponentSize()
                .testTag("grant_usb_button")
        ) {
            Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(lStr(R.string.btn_grant_usb), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else if (activeDevice != null && activeDevice.driverProfile.supportsSahara) {
        Button(
            onClick = onHandshakeAndGpt,
            enabled = !isBusy,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = modifier
                .minimumInteractiveComponentSize()
                .testTag("handshake_gpt_button")
        ) {
            Icon(Icons.Filled.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = lStr(R.string.btn_connect_handshake),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XmlManifestFileCheckRow(
    xml: XmlManifestFile,
    enabled: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onToggle() }
            .testTag("xml_file_row_${xml.name}"),
        shape = RoundedCornerShape(8.dp),
        color = if (xml.selected) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            1.dp,
            if (xml.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(
                checked = xml.selected,
                onCheckedChange = { onToggle() },
                enabled = enabled,
                modifier = Modifier.testTag("xml_file_check_${xml.name}")
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = xml.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val summary = buildString {
                        if (xml.programCount > 0) append("${xml.programCount} 个分区镜像")
                        if (xml.patchCount > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("${xml.patchCount} 条补丁")
                        }
                        if (xml.sizeBytes > 0L) {
                            if (isNotEmpty()) append(" · ")
                            append(formatByteSize(xml.sizeBytes))
                        }
                    }.ifEmpty { "XML 清单" }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (xml.isPatch) AmberPulse else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryRow(
    label: String,
    value: String,
    mono: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = if (mono) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlashQueueItemCard(
    item: FlashProgramItem,
    enabled: Boolean,
    onToggle: () -> Unit,
    onBindImage: () -> Unit
) {
    val statusColor = when (item.status) {
        FlashItemStatus.VERIFIED -> EmeraldSignal
        FlashItemStatus.FLASHING, FlashItemStatus.VERIFYING -> MaterialTheme.colorScheme.primary
        FlashItemStatus.FAILED, FlashItemStatus.MISSING_FILE -> CoralAlert
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onToggle() }
            .testTag("flash_item_${item.label}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (item.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(
                checked = item.selected,
                onCheckedChange = { onToggle() },
                enabled = enabled
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "LUN${item.lun}",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                    if (item.isSparse) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = lStr(R.string.sparse_tag),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "${item.filename} · ${formatByteSize(item.fileSizeBytes)} · start=${item.startSector}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.sourceXmlName.isNotBlank()) {
                    Text(
                        text = item.sourceXmlName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.sha256Actual != null) {
                    Text(
                        text = "SHA-256: ${item.sha256Actual.take(24)}…",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldSignal
                    )
                }
            }
            if (item.status == FlashItemStatus.VERIFIED) {
                Icon(Icons.Filled.Verified, contentDescription = lStr(R.string.verified_tag), tint = statusColor)
            } else if (item.fileUriString == null) {
                TextButton(
                    onClick = onBindImage,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("bind_img_${item.label}")
                ) {
                    Text(
                        text = lStr(R.string.bind_image_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberPulse,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
