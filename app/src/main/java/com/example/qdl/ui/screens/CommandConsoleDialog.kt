package com.example.qdl.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.qdl.model.CommandChannel
import com.example.qdl.model.CommandHistoryEntry
import com.example.qdl.ui.QdlUiState
import com.example.qdl.ui.lStr
import com.example.ui.theme.AmberPulse
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CommandConsoleMode(val channel: CommandChannel) {
    QDL(CommandChannel.FIREHOSE),
    FASTBOOT(CommandChannel.FASTBOOT)
}

private val QDL_PRESET_COMMANDS = listOf(
    "<nop/>",
    "<getstorageinfo physical_partition_number=\"0\"/>",
    "<getsha256digest physical_partition_number=\"0\" start_sector=\"34\" num_partition_sectors=\"4\"/>",
    "<setbootablestoragedrive value=\"4\"/>",
    "<power value=\"reset\"/>",
    "status",
    "help"
)

private val FASTBOOT_PRESET_COMMANDS = listOf(
    "getvar:all",
    "getvar:unlocked",
    "oem device-info",
    "flashing get_unlock_ability",
    "set_active:a",
    "set_active:b",
    "reboot-edl",
    "reboot-bootloader",
    "status",
    "help"
)

@Composable
fun CommandConsoleDialog(
    mode: CommandConsoleMode,
    state: QdlUiState,
    onDismiss: () -> Unit,
    onExecuteCommand: (String, CommandChannel) -> Unit,
    onClearOutput: (CommandChannel) -> Unit
) {
    val isFastboot = mode == CommandConsoleMode.FASTBOOT
    val title = lStr(if (isFastboot) R.string.fb_cmd_window_title else R.string.cmd_window_title)
    val history = if (isFastboot) state.fastbootCommandHistory else state.qdlCommandHistory
    val presets = if (isFastboot) FASTBOOT_PRESET_COMMANDS else QDL_PRESET_COMMANDS
    val emptyTip = lStr(if (isFastboot) R.string.fb_cmd_empty_tip else R.string.cmd_empty_tip)
    val inputHint = lStr(if (isFastboot) R.string.fb_cmd_input_hint else R.string.cmd_input_hint)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 780.dp)
                .fillMaxHeight(0.86f)
                .imePadding(),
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = if (isFastboot) AmberPulse else MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val modeTag = if (isFastboot) "Fastboot USB" else "EDL 9008 / Firehose XML"
                        val modeDesc = if (state.settings.dryRunMode) {
                            "模拟通道 · $modeTag (${state.settings.preferredStorage.uppercase()})"
                        } else {
                            state.activeDevice?.let { "$modeTag · ${it.vidHex}:${it.pidHex}" }
                                ?: "未连接 USB 设备 · $modeTag"
                        }
                        Text(
                            text = modeDesc,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.settings.dryRunMode) AmberPulse else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onClearOutput(mode.channel) },
                        modifier = Modifier.testTag("cmd_clear_btn")
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = lStr(R.string.cmd_clear))
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("cmd_close_btn")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = lStr(R.string.btn_dismiss))
                    }
                }

                CommandConsoleBody(
                    history = history,
                    presets = presets,
                    emptyTip = emptyTip,
                    inputHint = inputHint,
                    isExecuting = state.isCommandExecuting,
                    onExecuteCommand = { cmd -> onExecuteCommand(cmd, mode.channel) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun CommandConsoleBody(
    history: List<CommandHistoryEntry>,
    presets: List<String>,
    emptyTip: String,
    inputHint: String,
    isExecuting: Boolean,
    onExecuteCommand: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(history.size) {
        if (history.isNotEmpty()) {
            listState.animateScrollToItem(history.size - 1)
        }
    }

    fun submit() {
        val cmd = inputText.trim()
        if (cmd.isNotEmpty() && !isExecuting) {
            onExecuteCommand(cmd)
            inputText = ""
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Mode-specific preset command chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            presets.forEach { preset ->
                SuggestionChip(
                    onClick = { inputText = preset },
                    label = {
                        Text(
                            text = preset,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                )
            }
        }

        // Terminal output history
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            if (history.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = emptyTip,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items = history, key = { it.id }) { entry ->
                        CommandHistoryRow(
                            entry = entry,
                            onRerun = { inputText = entry.command }
                        )
                    }
                }
            }
        }

        // Command input bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                singleLine = true,
                placeholder = { Text(inputHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cmd_input_field")
            )
            Button(
                onClick = { submit() },
                enabled = inputText.isNotBlank() && !isExecuting,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cmd_run_button")
            ) {
                if (isExecuting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = lStr(R.string.cmd_run),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(lStr(R.string.cmd_run), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun CommandHistoryRow(
    entry: CommandHistoryEntry,
    onRerun: () -> Unit
) {
    val timeStr = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(entry.timestampMs))
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "[$timeStr] $ ${entry.command}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRerun, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                Text("填入", style = MaterialTheme.typography.labelSmall)
            }
        }
        Text(
            text = entry.output,
            style = MaterialTheme.typography.labelSmall,
            color = if (entry.success) EmeraldSignal else CoralAlert
        )
    }
}
