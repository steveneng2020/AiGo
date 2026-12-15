package com.aicode.feature.schedule.selfdev

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.feature.settings.presentation.component.SettingsDivider
import com.aicode.feature.settings.presentation.component.SettingsGroup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 定时任务管理页：列表、新建、开关、立即执行、删除。自研功能独立组件。 */
@Composable
internal fun SelfDevScheduledTasksScreen(viewModel: SelfDevScheduledTasksViewModel) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SelfDevScheduledTask?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "定时任务",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showAdd = true }, enabled = !busy) { Text("新建") }
        }
        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
        }
        if (tasks.isEmpty()) {
            Text(
                text = "还没有定时任务。可以点「新建」，或在聊天里让 AI 用 schedule 工具创建（如：每天早上 8 点汇总…）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(vertical = Spacing.lg)
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                items(tasks, key = { it.id }) { task ->
                    ScheduledTaskCard(
                        task = task,
                        busy = busy,
                        onToggle = { viewModel.toggle(task.id, it) },
                        onRunNow = { viewModel.runNow(task.id) },
                        onDelete = { pendingDelete = task }
                    )
                }
            }
        }
    }

    if (showAdd) {
        AddScheduledTaskDialog(
            onDismiss = { showAdd = false },
            onCreate = { title, prompt, schedule ->
                viewModel.create(title, prompt, schedule)
                showAdd = false
            }
        )
    }
    pendingDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除定时任务") },
            text = { Text("确定删除「${task.title}」？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(task.id)
                    pendingDelete = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun ScheduledTaskCard(
    task: SelfDevScheduledTask,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onDelete: () -> Unit
) {
    SettingsGroup {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = task.prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                AppSwitch(
                    checked = task.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier,
                    enabled = true
                )
            }
            Spacer(Modifier.height(Spacing.xs))
            val nextLabel = if (task.enabled && task.nextRunAt > 0L) "下次 ${formatTime(task.nextRunAt)}" else "未启用"
            Text(
                text = "${SelfDevScheduleParser.describe(task.schedule)} · $nextLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText
            )
            if (task.lastRunAt > 0L) {
                val result = task.lastResult.lineSequence().firstOrNull()?.take(80).orEmpty()
                Text(
                    text = "上次 ${formatTime(task.lastRunAt)} [${task.lastStatus}] $result",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onRunNow, enabled = !busy) { Text("立即执行") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

@Composable
private fun AddScheduledTaskDialog(
    onDismiss: () -> Unit,
    onCreate: (title: String, prompt: String, schedule: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var schedule by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建定时任务") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("标题（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("任务指令") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = schedule,
                    onValueChange = { schedule = it },
                    label = { Text("计划：cron / in 30m / at 2026-12-16 08:00") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(title, prompt, schedule) },
                enabled = prompt.isNotBlank() && schedule.isNotBlank()
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
