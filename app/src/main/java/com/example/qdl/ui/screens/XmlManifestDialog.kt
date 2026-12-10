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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.qdl.model.FlashItemStatus
import com.example.qdl.model.FlashProgramItem
import com.example.qdl.ui.QdlUiState
import com.example.qdl.ui.lStr
import com.example.ui.theme.AmberPulse
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XmlManifestDialog(
    state: QdlUiState,
    onDismiss: () -> Unit,
    onToggleXmlFile: (String) -> Unit,
    onToggleItem: (String) -> Unit,
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    onSelectBoundOnly: () -> Unit,
    onBindImage: (String, Uri) -> Unit,
    onPickXmlFiles: (List<Uri>) -> Unit,
    onLoadSampleManifest: () -> Unit,
    onFlashSelected: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var lunFilter by remember { mutableStateOf<Int?>(null) }
    var showPatches by remember { mutableStateOf(false) }
    var pendingBindId by remember { mutableStateOf<String?>(null) }

    val xmlPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) onPickXmlFiles(uris) }

    val imgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val id = pendingBindId
        pendingBindId = null
        if (uri != null && id != null) onBindImage(id, uri)
    }

    val isBusy = state.sessionState.name == "BUSY"
    val dryRun = state.settings.dryRunMode
    val selectedCount = state.flashItems.count { it.selected }
    val filtered = remember(state.flashItems, search, lunFilter) {
        state.flashItems.filter { item ->
            (lunFilter == null || item.lun == lunFilter) &&
                (search.isBlank() ||
                    item.label.contains(search, ignoreCase = true) ||
                    item.filename.contains(search, ignoreCase = true))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 760.dp)
                .fillMaxHeight(0.88f),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Checklist,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = lStr(R.string.xml_window_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (state.xmlFileNames.isNotEmpty()) {
                                "${state.selectedXmlFiles.size}/${state.xmlFiles.size} XML · ${lStr(R.string.xml_window_selected_summary, selectedCount, state.flashItems.size)}"
                            } else {
                                lStr(R.string.xml_manifest_missing)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("xml_window_close")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = lStr(R.string.btn_dismiss))
                    }
                }

                if (state.xmlFiles.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.xmlFiles.forEach { xml ->
                            FilterChip(
                                selected = xml.selected,
                                onClick = { onToggleXmlFile(xml.id) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (xml.selected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text(xml.name, maxLines = 1) },
                                modifier = Modifier.testTag("xml_dialog_file_${xml.name}")
                            )
                        }
                    }
                }

                // Batch selection & file actions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onSelectAll,
                        enabled = !isBusy && state.flashItems.isNotEmpty(),
                        modifier = Modifier.testTag("xml_select_all_btn")
                    ) {
                        Icon(Icons.Filled.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(lStr(R.string.xml_window_select_all))
                    }
                    OutlinedButton(
                        onClick = onSelectNone,
                        enabled = !isBusy && state.flashItems.isNotEmpty(),
                        modifier = Modifier.testTag("xml_select_none_btn")
                    ) {
                        Text(lStr(R.string.xml_window_select_none))
                    }
                    OutlinedButton(
                        onClick = onSelectBoundOnly,
                        enabled = !isBusy && state.flashItems.isNotEmpty(),
                        modifier = Modifier.testTag("xml_select_bound_btn")
                    ) {
                        Text(lStr(R.string.xml_window_select_bound))
                    }
                    OutlinedButton(
                        onClick = { xmlPicker.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("xml_window_repick_btn")
                    ) {
                        Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(lStr(R.string.btn_pick_rawprogram))
                    }
                    if (dryRun || state.flashItems.isEmpty()) {
                        OutlinedButton(
                            onClick = onLoadSampleManifest,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("xml_load_sample_btn")
                        ) {
                            Icon(Icons.Filled.Science, contentDescription = null, modifier = Modifier.size(16.dp), tint = AmberPulse)
                            Spacer(Modifier.width(4.dp))
                            Text(lStr(R.string.xml_window_load_sample))
                        }
                    }
                }

                // Search & LUN filter
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    placeholder = { Text(lStr(R.string.xml_window_search_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("xml_window_search_input")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = lunFilter == null,
                        onClick = { lunFilter = null },
                        label = { Text("全部 (${state.flashItems.size})") }
                    )
                    for (lun in 0..5) {
                        val count = state.flashItems.count { it.lun == lun }
                        if (count > 0) {
                            FilterChip(
                                selected = lunFilter == lun,
                                onClick = { lunFilter = if (lunFilter == lun) null else lun },
                                label = { Text("LUN$lun ($count)") }
                            )
                        }
                    }
                    if (state.patchItems.isNotEmpty()) {
                        FilterChip(
                            selected = showPatches,
                            onClick = { showPatches = !showPatches },
                            label = { Text(lStr(R.string.xml_window_patches_header, state.patchItems.size)) }
                        )
                    }
                }

                // Item list
                Box(modifier = Modifier.weight(1f)) {
                    if (filtered.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = lStr(R.string.xml_manifest_missing),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(items = filtered, key = { it.id }) { item ->
                                XmlManifestEntryRow(
                                    item = item,
                                    enabled = !isBusy,
                                    dryRun = dryRun,
                                    onToggle = { onToggleItem(item.id) },
                                    onBindImage = {
                                        pendingBindId = item.id
                                        imgPicker.launch(arrayOf("*/*"))
                                    }
                                )
                            }

                            if (showPatches && state.patchItems.isNotEmpty()) {
                                item(key = "patches_title") {
                                    Text(
                                        text = lStr(R.string.xml_window_patches_header, state.patchItems.size),
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.padding(top = 8.dp)
                                    )
                                }
                                items(items = state.patchItems) { patch ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "LUN${patch.lun} · LBA=${patch.startSector} +${patch.byteOffset} (${patch.sizeInBytes}B): ${patch.what}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Footer actions
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = lStr(R.string.xml_window_selected_summary, selectedCount, state.flashItems.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackFooter = maxWidth < 330.dp && selectedCount > 0
                        if (stackFooter) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        onDismiss()
                                        onFlashSelected()
                                    },
                                    enabled = !isBusy && state.activeDevice != null,
                                    colors = if (dryRun) {
                                        ButtonDefaults.buttonColors(
                                            containerColor = AmberPulse,
                                            contentColor = Color(0xFF281900)
                                        )
                                    } else {
                                        ButtonDefaults.buttonColors()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("xml_window_flash_btn")
                                ) {
                                    Icon(
                                        imageVector = if (dryRun) Icons.Filled.Science else Icons.Filled.Bolt,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = lStr(
                                            if (dryRun) R.string.btn_flash_dry_run else R.string.btn_flash_selected,
                                            selectedCount
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = onDismiss,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                ) {
                                    Text("确认勾选", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onDismiss,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(if (selectedCount > 0) 0.85f else 1f)
                                        .minimumInteractiveComponentSize()
                                ) {
                                    Text("确认勾选", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (selectedCount > 0) {
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            onFlashSelected()
                                        },
                                        enabled = !isBusy && state.activeDevice != null,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        colors = if (dryRun) {
                                            ButtonDefaults.buttonColors(
                                                containerColor = AmberPulse,
                                                contentColor = Color(0xFF281900)
                                            )
                                        } else {
                                            ButtonDefaults.buttonColors()
                                        },
                                        modifier = Modifier
                                            .weight(1.35f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("xml_window_flash_btn")
                                    ) {
                                        Icon(
                                            imageVector = if (dryRun) Icons.Filled.Science else Icons.Filled.Bolt,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = lStr(
                                                if (dryRun) R.string.btn_flash_dry_run else R.string.btn_flash_selected,
                                                selectedCount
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
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XmlManifestEntryRow(
    item: FlashProgramItem,
    enabled: Boolean,
    dryRun: Boolean,
    onToggle: () -> Unit,
    onBindImage: () -> Unit
) {
    val isBound = item.fileUriString != null
    val statusColor = when {
        item.status == FlashItemStatus.VERIFIED -> EmeraldSignal
        item.status == FlashItemStatus.FAILED -> CoralAlert
        isBound -> EmeraldSignal
        dryRun -> AmberPulse
        else -> AmberPulse
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onToggle() },
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (item.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(
                checked = item.selected,
                onCheckedChange = { onToggle() },
                enabled = enabled,
                modifier = Modifier.testTag("xml_check_${item.label}")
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
                                text = "SPARSE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "${item.filename} · start=${item.startSector} · sectors=${item.numSectors} (${item.sectorSize}B)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val stateLabel = when {
                    item.status == FlashItemStatus.VERIFIED -> "已烧录并校验 SHA-256"
                    isBound -> "已关联本地镜像 (${formatByteSize(item.fileSizeBytes)})"
                    dryRun -> "模拟数据流可用 · 可勾选空刷或绑定真实文件"
                    else -> "未绑定真实镜像（请关联文件或开启模拟空刷）"
                }
                Text(
                    text = stateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor
                )
            }
            TextButton(
                onClick = onBindImage,
                enabled = enabled,
                modifier = Modifier.testTag("xml_bind_${item.label}")
            ) {
                Text(
                    text = if (isBound) "更换" else lStr(R.string.bind_image_hint),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}
