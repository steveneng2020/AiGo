package com.aicode.feature.schedule.selfdev

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.SegmentedTabs
import com.aicode.core.ui.SettingsDivider
import com.aicode.core.ui.SettingsGroup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val NOTIFY_MODES = listOf(
    SelfDevScheduledTask.NOTIFY_ALWAYS,
    SelfDevScheduledTask.NOTIFY_ON_CHANGE,
    SelfDevScheduledTask.NOTIFY_SILENT
)

/** 定时任务管理页：摘要、列表、新建/编辑、开关、立即执行、历史与删除。 */
@Composable
internal fun SelfDevScheduledTasksScreen(
    viewModel: SelfDevScheduledTasksViewModel,
    initialSessionId: String? = null,
    onInitialSessionConsumed: () -> Unit = {}
) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val runningIds by viewModel.runningTaskIds.collectAsStateWithLifecycle()
    val runConflict by viewModel.runConflict.collectAsStateWithLifecycle()
    val skillMarketStatus by viewModel.skillMarketStatus.collectAsStateWithLifecycle()
    val healthReport by viewModel.healthReport.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var boundSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(initialSessionId) {
        if (initialSessionId != null) {
            boundSessionId = initialSessionId
            showAdd = true
            onInitialSessionConsumed()
        }
    }
    var editingTask by remember { mutableStateOf<SelfDevScheduledTask?>(null) }
    var pendingDelete by remember { mutableStateOf<SelfDevScheduledTask?>(null) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }

    val enabledCount = tasks.count { it.enabled }
    val nextTask = tasks.filter { it.enabled && it.nextRunAt > 0L }.minByOrNull { it.nextRunAt }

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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "共 ${tasks.size} 个任务 · 启用 $enabledCount",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = nextTask?.let { "下次：${it.title} · ${formatTime(it.nextRunAt)}" } ?: "暂无已启用的定时任务",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                if (tasks.isNotEmpty()) {
                    val hasWarnings = healthReport.warnings.isNotEmpty()
                    Text(
                        text = if (hasWarnings) {
                            "健康检查：${healthReport.attentionCount} 个任务需要关注 · ${healthReport.warnings.first()}"
                        } else {
                            "健康检查：${healthReport.enabled} 个已启用任务正常"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasWarnings) MaterialTheme.semanticColors.warning else MaterialTheme.semanticColors.subtleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(
                onClick = {
                    boundSessionId = null
                    showAdd = true
                }
            ) { Text("新建") }
        }
        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
        }
        SettingsGroup {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "技能市场自动更新",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.refreshSkillMarketStatus() }) {
                        Text("刷新状态")
                    }
                }
                Text(
                    text = "每 12 小时后台检查；每天成功后不再重复拉取",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                val status = skillMarketStatus
                val today = remember {
                    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                }
                val successToday = status != null && status.lastSuccessDate == today
                val attemptsToday = if (status != null && status.lastAttemptDate == today) status.attemptsToday else 0
                val summary = when {
                    status == null -> "读取中…"
                    successToday -> "今日已成功更新"
                    attemptsToday > 0 -> "今日已尝试 $attemptsToday 次，尚未成功"
                    else -> "暂无今日自动刷新记录"
                }
                Text(
                    text = "状态：$summary",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.xs)
                )
                if (status != null) {
                    Text(
                        text = "今日尝试 $attemptsToday 次 · 最近尝试 ${formatStatusTime(status.lastAttemptAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                    Text(
                        text = "最近成功 ${status.lastSuccessDate.ifBlank { "无记录" }} · 最近手动 ${formatStatusTime(status.lastManualAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
            }
        }
        if (tasks.isEmpty()) {
            Text(
                text = "还没有定时任务。可以点「新建」，或在聊天里让 AI 用 schedule 工具创建（如：每天早上 8 点汇总…）。支持 cron、in 30m、at 时间与中文计划（每天 08:00 / 每周一 09:30 / 每 30 分钟）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(vertical = Spacing.lg)
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                items(tasks, key = { it.id }) { task ->
                    ScheduledTaskCard(
                        task = task,
                        healthLevel = healthReport.levels[task.id],
                        running = task.id in runningIds,
                        expanded = expandedId == task.id,
                        onToggleExpand = { expandedId = if (expandedId == task.id) null else task.id },
                        onToggle = { viewModel.toggle(task.id, it) },
                        onRunNow = { viewModel.runNow(task.id) },
                        onEdit = { editingTask = task },
                        onDelete = { pendingDelete = task }
                    )
                }
            }
        }
    }

    runConflict?.let { conflict ->
        AlertDialog(
            onDismissRequest = { viewModel.cancelRunConflict() },
            title = { Text(stringResource(R.string.scheduled_task_conflict_title)) },
            text = { Text(stringResource(R.string.scheduled_task_conflict_message, conflict.title)) },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveRunConflict(interrupt = true) }) {
                    Text(stringResource(R.string.scheduled_task_conflict_interrupt))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { viewModel.resolveRunConflict(interrupt = false) }) {
                        Text(stringResource(R.string.scheduled_task_conflict_wait))
                    }
                    TextButton(onClick = { viewModel.cancelRunConflict() }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            }
        )
    }

    if (showAdd) {
        ScheduledTaskDialog(
            initial = null,
            boundSessionId = boundSessionId,
            onDismiss = {
                showAdd = false
                boundSessionId = null
            },
            onSave = { title, prompt, schedule, notifyMode, triggerKind, sourceId, keepActive, prefillName, prefillArgs, useTodo, handoffCheck, retryLimit, retryDelaySeconds ->
                viewModel.create(
                    title, prompt, schedule, notifyMode, triggerKind, sourceId, keepActive,
                    prefillName, prefillArgs, useTodo, handoffCheck,
                    sessionId = boundSessionId,
                    retryLimit = retryLimit,
                    retryDelaySeconds = retryDelaySeconds
                )
                showAdd = false
                boundSessionId = null
            }
        )
    }
    editingTask?.let { task ->
        ScheduledTaskDialog(
            initial = task,
            boundSessionId = null,
            onDismiss = { editingTask = null },
            onSave = { title, prompt, schedule, notifyMode, triggerKind, sourceId, keepActive, prefillName, prefillArgs, useTodo, handoffCheck, retryLimit, retryDelaySeconds ->
                viewModel.update(task.id, title, prompt, schedule, notifyMode, triggerKind, sourceId, keepActive, prefillName, prefillArgs, useTodo, handoffCheck, retryLimit, retryDelaySeconds)
                editingTask = null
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
    healthLevel: SelfDevTaskHealthLevel?,
    running: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    SettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleExpand() }
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm)
        ) {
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
            val failureLabel = if (task.consecutiveFailures > 0) " · 连续失败 ${task.consecutiveFailures}" else ""
            val overdueLabel = if (healthLevel == SelfDevTaskHealthLevel.OVERDUE) " · 已错过触发" else ""
            Text(
                text = "${SelfDevScheduleParser.describe(task.schedule)} · $nextLabel · ${SelfDevScheduledTask.notifyLabel(task.notifyMode)}$failureLabel$overdueLabel",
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
                TextButton(onClick = onRunNow, enabled = !running) {
                    Text(if (running) "执行中…" else "立即执行")
                }
                TextButton(onClick = onEdit, enabled = !running) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
            Text(
                text = if (expanded) "收起详情" else "点击展开详情",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText
            )
            if (expanded) {
                Spacer(Modifier.height(Spacing.xs))
                SettingsDivider()
                Spacer(Modifier.height(Spacing.xs))
                DetailLine("计划原文", task.schedule)
                DetailLine("通知策略", SelfDevScheduledTask.notifyLabel(task.notifyMode))
                DetailLine(
                    "失败重试",
                    SelfDevScheduledTaskRetryPolicy.describe(task.retryLimit, task.retryDelaySeconds) +
                        if (task.retryAttempt > 0) " · 本次第 ${task.retryAttempt}/${task.retryLimit} 次重试" else ""
                )
                DetailLine("失败统计", "累计 ${task.failureCount} 次，连续 ${task.consecutiveFailures} 次")
                val runReport = task.runReport()
                DetailLine(
                    "运行报告",
                    if (runReport.total == 0) "暂无执行记录"
                    else "成功 ${runReport.success} / 失败 ${runReport.failed}（成功率 ${runReport.successRatePercent}%）"
                )
                if (task.lastResult.isNotBlank()) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text("最近结果：${task.lastResult}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (task.history.isNotEmpty()) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text("执行记录（最近 ${task.history.size} 次）：", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.semanticColors.subtleText)
                    task.history.takeLast(5).reversed().forEach { run ->
                        val snippet = run.result.lineSequence().firstOrNull()?.take(60).orEmpty()
                        Text(
                            text = "${formatTime(run.at)} [${run.status}] $snippet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.semanticColors.subtleText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduledTaskDialog(
    initial: SelfDevScheduledTask?,
    boundSessionId: String?,
    onDismiss: () -> Unit,
    onSave: (title: String, prompt: String, schedule: String, notifyMode: String, triggerKind: String, completionSourceTaskId: String, keepSessionActive: Boolean, prefillToolName: String, prefillToolArgs: String, useTodoContext: Boolean, triggerHandoffCheck: Boolean, retryLimit: Int, retryDelaySeconds: Int) -> Unit
) {
    var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var prompt by remember(initial?.id) { mutableStateOf(initial?.prompt.orEmpty()) }
    var schedule by remember(initial?.id) { mutableStateOf(initial?.schedule.orEmpty()) }
    var notifyMode by remember(initial?.id) { mutableStateOf(initial?.notifyMode ?: SelfDevScheduledTask.NOTIFY_ALWAYS) }
    var triggerKind by remember(initial?.id) { mutableStateOf(initial?.triggerKind ?: SelfDevScheduledTask.TRIGGER_SCHEDULE) }
    var sourceId by remember(initial?.id) { mutableStateOf(initial?.completionSourceTaskId.orEmpty()) }
    var keepActive by remember(initial?.id) { mutableStateOf(initial?.keepSessionActive ?: false) }
    var prefillName by remember(initial?.id) { mutableStateOf(initial?.prefillToolName.orEmpty()) }
    var prefillArgs by remember(initial?.id) { mutableStateOf(initial?.prefillToolArgs.orEmpty()) }
    var useTodo by remember(initial?.id) { mutableStateOf(initial?.useTodoContext ?: false) }
    var handoffCheck by remember(initial?.id) { mutableStateOf(initial?.triggerHandoffCheck ?: false) }
    var retryLimitText by remember(initial?.id) { mutableStateOf((initial?.retryLimit ?: 0).toString()) }
    var retryDelayText by remember(initial?.id) {
        mutableStateOf((initial?.retryDelaySeconds ?: SelfDevScheduledTaskRetryPolicy.DEFAULT_DELAY_SECONDS).toString())
    }
    val modeIndex = NOTIFY_MODES.indexOf(notifyMode).coerceAtLeast(0)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建定时任务" else "编辑定时任务") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                if (boundSessionId != null) {
                    Text(
                        text = "将绑定到所选的会话",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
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
                    label = { Text("计划表达式") },
                    singleLine = true,
                    enabled = triggerKind == SelfDevScheduledTask.TRIGGER_SCHEDULE,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "支持：每天 08:00、每周一 09:30、工作日 09:00、每 30 分钟、30 分钟后、每月 1 号 08:00、cron 0 8 * * *、at 2026-12-16 08:00",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                Text(
                    text = "通知策略",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                SegmentedTabs(
                    selected = modeIndex,
                    labels = listOf("总是通知", "仅变化时", "静默"),
                    onSelect = { notifyMode = NOTIFY_MODES.getOrElse(it) { SelfDevScheduledTask.NOTIFY_ALWAYS } },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = true
                )
                Text(
                    text = "触发方式",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                SegmentedTabs(
                    selected = if (triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) 1 else 0,
                    labels = listOf("按计划", "任务完成后"),
                    onSelect = { triggerKind = if (it == 1) SelfDevScheduledTask.TRIGGER_COMPLETION else SelfDevScheduledTask.TRIGGER_SCHEDULE },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = true
                )
                if (triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) {
                    OutlinedTextField(
                        value = sourceId,
                        onValueChange = { sourceId = it },
                        label = { Text("源任务 ID（完成后触发）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "指令里的 {{result}} 会替换为源任务的执行结果",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keepActive, onCheckedChange = { keepActive = it })
                    Text("保持会话活跃等待", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = useTodo, onCheckedChange = { useTodo = it })
                    Text("触发前附上当前未完成待办", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = handoffCheck, onCheckedChange = { handoffCheck = it })
                    Text("结束后触发自动交接检查", style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedTextField(
                    value = prefillName,
                    onValueChange = { prefillName = it },
                    label = { Text("预填工具名（可选，如 readFile）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = prefillArgs,
                    onValueChange = { prefillArgs = it },
                    label = { Text("预填工具参数 JSON（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "失败自动重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    OutlinedTextField(
                        value = retryLimitText,
                        onValueChange = { retryLimitText = it },
                        label = { Text("重试次数（0=不重试）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = retryDelayText,
                        onValueChange = { retryDelayText = it },
                        label = { Text("间隔（秒）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = "失败后按间隔自动重试（最多 5 次），成功或次数耗尽后恢复原计划 / 关闭一次性任务",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        title, prompt, schedule, notifyMode, triggerKind, sourceId, keepActive,
                        prefillName, prefillArgs, useTodo, handoffCheck,
                        retryLimitText.trim().toIntOrNull() ?: 0,
                        retryDelayText.trim().toIntOrNull() ?: SelfDevScheduledTaskRetryPolicy.DEFAULT_DELAY_SECONDS
                    )
                },
                enabled = prompt.isNotBlank() &&
                    (if (triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) sourceId.isNotBlank() else schedule.isNotBlank())
            ) { Text(if (initial == null) "创建" else "保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            text = "$label：",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

private fun formatStatusTime(millis: Long): String =
    if (millis > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis)) else "暂无"
