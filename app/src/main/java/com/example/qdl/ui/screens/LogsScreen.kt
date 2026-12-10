package com.example.qdl.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.qdl.model.LogEntry
import com.example.qdl.model.LogLevel
import com.example.qdl.ui.QdlUiState
import com.example.qdl.ui.lStr
import com.example.ui.theme.AmberPulse
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogsScreen(
    state: QdlUiState,
    onClearLogs: () -> Unit,
    onBuildExportText: () -> String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var levelFilter by remember { mutableStateOf<LogLevel?>(null) }
    var autoScroll by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val copiedMsg = lStr(R.string.logs_copied)

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(onBuildExportText().toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    val filtered = remember(state.logs, search, levelFilter) {
        state.logs.filter { entry ->
            (levelFilter == null || entry.level == levelFilter) &&
                (search.isBlank() ||
                    entry.message.contains(search, ignoreCase = true) ||
                    entry.tag.contains(search, ignoreCase = true))
        }
    }

    LaunchedEffect(filtered.size, autoScroll) {
        if (autoScroll && filtered.isNotEmpty()) {
            listState.animateScrollToItem(filtered.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = lStr(R.string.logs_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("qdl_logs", onBuildExportText()))
                        Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.testTag("copy_logs_button")
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = lStr(R.string.btn_copy_logs))
                }
                IconButton(
                    onClick = { exportLauncher.launch("qdl_session_${System.currentTimeMillis()}.log") },
                    modifier = Modifier.testTag("export_logs_button")
                ) {
                    Icon(Icons.Filled.SaveAlt, contentDescription = lStr(R.string.btn_export_logs))
                }
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier.testTag("clear_logs_button")
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = lStr(R.string.btn_clear_logs))
                }
            }
        }

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text(lStr(R.string.logs_search_hint)) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_logs_input")
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = autoScroll,
                onClick = { autoScroll = !autoScroll },
                leadingIcon = {
                    Icon(
                        imageVector = if (autoScroll) Icons.Filled.VerticalAlignBottom else Icons.Filled.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text(lStr(R.string.logs_autoscroll)) }
            )
            FilterChip(
                selected = levelFilter == null,
                onClick = { levelFilter = null },
                label = { Text("全部 (${state.logs.size})") }
            )
            listOf(LogLevel.TX, LogLevel.RX, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR, LogLevel.SUCCESS).forEach { lvl ->
                FilterChip(
                    selected = levelFilter == lvl,
                    onClick = { levelFilter = if (levelFilter == lvl) null else lvl },
                    label = { Text(lvl.name) }
                )
            }
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = lStr(R.string.logs_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(items = filtered, key = { it.id }) { entry ->
                        LogRow(entry = entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val timeStr = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(entry.timestampMs))
    }
    val levelColor = when (entry.level) {
        LogLevel.TX -> MaterialTheme.colorScheme.primary
        LogLevel.RX -> MaterialTheme.colorScheme.secondary
        LogLevel.SUCCESS -> EmeraldSignal
        LogLevel.WARN -> AmberPulse
        LogLevel.ERROR -> CoralAlert
        LogLevel.DEBUG, LogLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = timeStr,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
        Text(
            text = "[${entry.level.name}]",
            style = MaterialTheme.typography.labelSmall,
            color = levelColor
        )
        Text(
            text = "[${entry.tag}] ${entry.message}",
            style = MaterialTheme.typography.labelSmall,
            color = if (entry.level == LogLevel.ERROR) CoralAlert else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}
