package com.fileflow.studio.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fileflow.studio.data.model.HistoryEntity
import com.fileflow.studio.data.model.HistoryStatus
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.QueueTask
import com.fileflow.studio.processing.FileStorageManager
import com.fileflow.studio.ui.components.DottedDivider
import com.fileflow.studio.ui.components.EmptyStateView
import com.fileflow.studio.ui.components.SectionHeader
import com.fileflow.studio.ui.theme.NothingRed
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    history: List<HistoryEntity>,
    queueTasks: List<QueueTask>,
    onCancelTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onDismissTask: (String) -> Unit,
    onShareOutput: (OutputFile) -> Unit,
    onSaveOutput: (OutputFile, android.net.Uri) -> Unit,
    onOpenOutput: (OutputFile) -> Unit,
    onDeleteHistory: (HistoryEntity) -> Unit,
    onClearAll: () -> Unit,
) {
    var statusFilter by remember { mutableStateOf("ALL") }
    var search by remember { mutableStateOf("") }
    var pendingSaveFile by remember { mutableStateOf<OutputFile?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = pendingSaveFile
        if (uri != null && file != null) onSaveOutput(file, uri)
        pendingSaveFile = null
    }

    val filteredHistory = remember(history, statusFilter, search) {
        history.filter { h ->
            val stOk = statusFilter == "ALL" || h.status == statusFilter
            val q = search.trim()
            val qOk = q.isEmpty() || h.toolTitle.contains(q, true) || h.inputNames.contains(q, true) || h.summary.contains(q, true)
            stOk && qOk
        }
    }

    val activeOrFailedQueue = queueTasks.filter {
        it.status == HistoryStatus.RUNNING || it.status == HistoryStatus.QUEUED || it.status == HistoryStatus.FAILED
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("CLEAR HISTORY?", style = MaterialTheme.typography.headlineSmall) },
            text = { Text("Removes local Room database log entries. Exported files stay untouched.") },
            confirmButton = {
                TextButton(onClick = { showClearDialog = false; onClearAll() }) {
                    Text("CLEAR", color = NothingRed, style = MaterialTheme.typography.labelLarge)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("CANCEL", style = MaterialTheme.typography.labelLarge) }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("HISTORY", style = MaterialTheme.typography.headlineMedium)
                if (history.isNotEmpty()) {
                    TextButton(onClick = { showClearDialog = true }) {
                        Text("CLEAR ALL", color = NothingRed, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (activeOrFailedQueue.isNotEmpty()) {
            item { SectionHeader(title = "Queue") }
            items(activeOrFailedQueue, key = { "q_${it.id}" }) { task ->
                QueueTaskCard(
                    task = task,
                    onCancel = { onCancelTask(task.id) },
                    onRetry = { onRetryTask(task.id) },
                    onDismiss = { onDismissTask(task.id) },
                )
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth().testTag("history_search_input"),
                placeholder = { Text("Search history…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(19.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chips = listOf("ALL" to "All", HistoryStatus.COMPLETED to "Done", HistoryStatus.FAILED to "Failed", HistoryStatus.CANCELLED to "Cancelled")
                items(chips) { (key, label) ->
                    FilterChip(
                        selected = statusFilter == key,
                        onClick = { statusFilter = key },
                        label = { Text(label.uppercase(), style = MaterialTheme.typography.labelSmall) },
                        shape = RoundedCornerShape(999.dp),
                    )
                }
            }
        }

        if (filteredHistory.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Outlined.History,
                    title = "No Records",
                    subtitle = "Offline PDF, image, OCR, conversion, and scan jobs are logged locally here.",
                )
            }
        } else {
            items(filteredHistory, key = { it.id }) { item ->
                HistoryDetailCard(
                    item = item,
                    onSave = { out -> pendingSaveFile = out; saveLauncher.launch(out.displayName) },
                    onShare = onShareOutput,
                    onOpen = onOpenOutput,
                    onDelete = { onDeleteHistory(item) },
                )
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun QueueTaskCard(
    task: QueueTask,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isFailed = task.status == HistoryStatus.FAILED
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (isFailed) NothingRed else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(NothingRed))
                        Text(task.toolTitle.uppercase(), style = MaterialTheme.typography.labelLarge)
                    }
                    Text(
                        text = task.errorMessage ?: task.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (task.status == HistoryStatus.RUNNING) {
                    TextButton(onClick = onCancel) {
                        Text("CANCEL", color = NothingRed, style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    Row {
                        TextButton(onClick = onRetry) { Text("RETRY", style = MaterialTheme.typography.labelMedium) }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            if (task.status == HistoryStatus.RUNNING) {
                LinearProgressIndicator(
                    progress = { task.progress },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = MaterialTheme.colorScheme.onBackground,
                    trackColor = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun HistoryDetailCard(
    item: HistoryEntity,
    onSave: (OutputFile) -> Unit,
    onShare: (OutputFile) -> Unit,
    onOpen: (OutputFile) -> Unit,
    onDelete: () -> Unit,
) {
    val fileExists = remember(item.outputPath) { item.outputPath?.let { File(it).exists() } == true }
    val outFile = remember(item) {
        if (fileExists && item.outputPath != null) {
            OutputFile(
                file = File(item.outputPath),
                displayName = item.outputDisplayName ?: File(item.outputPath).name,
                mimeType = item.outputMimeType ?: "application/octet-stream",
            )
        } else null
    }
    val dateLabel = SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(item.createdAt)).uppercase()
    val isFailed = item.status == HistoryStatus.FAILED

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("history_item_${item.id}"),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isFailed) NothingRed else MaterialTheme.colorScheme.onSurface)
                        )
                        Text(item.toolTitle, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = item.status,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isFailed) NothingRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = item.inputNames,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete entry", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                }
            }

            if (item.errorMessage != null) {
                Text(item.errorMessage, style = MaterialTheme.typography.bodySmall, color = NothingRed)
            } else if (item.summary.isNotBlank()) {
                Text(item.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }

            DottedDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(dateLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (item.outputBytes > 0) {
                    Text(
                        "${FileStorageManager.formatBytes(item.outputBytes).uppercase()} · ${item.durationMs}MS",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            if (outFile != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onSave(outFile) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("EXPORT", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { onShare(outFile) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("SHARE", style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick = { onOpen(outFile) }) {
                        Icon(Icons.Outlined.OpenInNew, contentDescription = "Open file", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
