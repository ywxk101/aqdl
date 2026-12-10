package com.example.qdl.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.qdl.driver.DeviceDriverRegistry
import com.example.qdl.ui.LocalLocalizedResources
import com.example.qdl.ui.QdlUiState
import com.example.qdl.ui.StringKeyResolver
import com.example.qdl.ui.lStr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: QdlUiState,
    onToggleDryRun: (Boolean) -> Unit,
    onToggleAutoVerify: (Boolean) -> Unit,
    onToggleAutoBackup: (Boolean) -> Unit,
    onToggleProbeIds: (Boolean) -> Unit,
    onSelectStorage: (String) -> Unit,
    onSelectPayloadKb: (Int) -> Unit,
    onToggleDarkTheme: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val res = LocalLocalizedResources.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // QDL Protocol & Safety Settings
        item(key = "protocol_settings") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = lStr(R.string.settings_protocol),
                        style = MaterialTheme.typography.titleLarge
                    )

                    SettingToggleRow(
                        title = lStr(R.string.dry_run_title),
                        subtitle = lStr(R.string.dry_run_desc),
                        checked = state.settings.dryRunMode,
                        onCheckedChange = onToggleDryRun,
                        testTag = "switch_dry_run"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        title = lStr(R.string.setting_auto_verify),
                        subtitle = lStr(R.string.setting_auto_verify_desc),
                        checked = state.settings.autoVerifySha256,
                        onCheckedChange = onToggleAutoVerify,
                        testTag = "switch_auto_verify"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        title = lStr(R.string.setting_auto_backup),
                        subtitle = lStr(R.string.setting_auto_backup_desc),
                        checked = state.settings.autoBackupCritical,
                        onCheckedChange = onToggleAutoBackup,
                        testTag = "switch_auto_backup"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        title = lStr(R.string.setting_probe_ids),
                        subtitle = lStr(R.string.setting_probe_ids_desc),
                        checked = state.settings.probeSaharaIds,
                        onCheckedChange = onToggleProbeIds,
                        testTag = "switch_probe_ids"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        title = lStr(R.string.setting_dark_theme),
                        subtitle = null,
                        checked = state.settings.darkTheme,
                        onCheckedChange = onToggleDarkTheme,
                        testTag = "switch_dark_theme"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = lStr(R.string.setting_storage_type),
                        style = MaterialTheme.typography.titleSmall
                    )
                    val storageOptions = listOf("ufs" to "UFS 4096B", "emmc" to "eMMC 512B")
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        storageOptions.forEachIndexed { idx, (id, label) ->
                            val selected = state.settings.preferredStorage.equals(id, ignoreCase = true)
                            SegmentedButton(
                                selected = selected,
                                onClick = { onSelectStorage(id) },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = storageOptions.size),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("storage_chip_$id")
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Text(
                        text = lStr(R.string.setting_payload_size),
                        style = MaterialTheme.typography.titleSmall
                    )
                    val payloadOptions = listOf(128, 512, 1024)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        payloadOptions.forEachIndexed { idx, kb ->
                            val selected = state.settings.maxPayloadKb == kb
                            SegmentedButton(
                                selected = selected,
                                onClick = { onSelectPayloadKb(kb) },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = payloadOptions.size),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("payload_chip_$kb")
                            ) {
                                Text(
                                    text = "${kb} KB",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Adapted Drivers Directory
        item(key = "drivers_header") {
            Text(
                text = lStr(R.string.section_drivers),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(items = DeviceDriverRegistry.supportedProfiles, key = { it.id }) { profile ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = profile.vendorName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        val pidStr = if (profile.pid == 0) "ALL" else "0x%04X".format(profile.pid)
                        Text(
                            text = "0x%04X:$pidStr".format(profile.vid),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = profile.protocolName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = StringKeyResolver.resolve(res, profile.driverNotesKey),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
