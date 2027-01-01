package com.aicode.feature.schedule.selfdev

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.model.MessageRole
import com.aicode.feature.agent.domain.repository.MessageRepository
import com.aicode.feature.agent.domain.repository.TodoRepository
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.ScheduledTaskAgentPort
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.tool.ToolRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** 触发已到点的定时任务：把 prompt 发到绑定会话，等这一轮结束后记录结果并排下一次。 */
@Singleton
class SelfDevScheduledTaskRunner @Inject constructor(
    private val repository: SelfDevScheduledTaskRepository,
    val scheduler: SelfDevScheduledTaskScheduler,
    private val sessionUseCase: SessionUseCase,
    private val agentRunPort: ScheduledTaskAgentPort,
    private val runStateStore: AgentRunStateStore,
    private val messageRepository: MessageRepository,
    private val notifier: SelfDevScheduledTaskNotifier,
    private val toolRegistry: ToolRegistry,
    private val todoRepository: TodoRepository
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val runningTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val runningTasks = ConcurrentHashMap<String, SelfDevActiveTask>()
    private val runScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _runningTaskIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    val runningTaskIdsFlow: StateFlow<Set<String>> = _runningTaskIdsFlow.asStateFlow()
    private val _runningTasksFlow = MutableStateFlow<List<SelfDevActiveTask>>(emptyList())
    val runningTasksFlow: StateFlow<List<SelfDevActiveTask>> = _runningTasksFlow.asStateFlow()
    private val _lastFinishedTask = MutableStateFlow<SelfDevFinishedTask?>(null)
    val lastFinishedTask: StateFlow<SelfDevFinishedTask?> = _lastFinishedTask.asStateFlow()

    private fun publishRunning() {
        _runningTaskIdsFlow.value = runningTaskIds.toSet()
        _runningTasksFlow.value = runningTasks.values.sortedBy { it.startedAt }
    }

    private fun markRunning(task: SelfDevScheduledTask) {
        runningTasks[task.id] = SelfDevActiveTask(task.id, task.title, System.currentTimeMillis())
        publishRunning()
    }

    private fun clearRunning(taskId: String) {
        runningTasks.remove(taskId)
        runningTaskIds.remove(taskId)
        publishRunning()
    }

    suspend fun runTask(task: SelfDevScheduledTask, depth: Int = 0, promptOverride: String? = null): String {
        // 同一任务可能同时被 Alarm、WorkManager 与立即执行触发；进程内只允许一个在跑。
        if (!runningTaskIds.add(task.id)) return "skipped"
        markRunning(task)
        try {
            return executeTask(task, depth, promptOverride)
        } finally {
            clearRunning(task.id)
        }
    }

    /**
     * 立即执行：由应用级作用域持有，不随任务列表页面销毁而取消；
     * 执行状态通过 [runningTaskIdsFlow] 暴露给界面。
     */
    fun launchNow(task: SelfDevScheduledTask): Boolean {
        if (!runningTaskIds.add(task.id)) return false
        markRunning(task)
        FileLogger.i(TAG, "立即执行开始: ${task.id} ${task.title}")
        runScope.launch {
            try {
                val status = executeTask(task, 0, null)
                FileLogger.i(TAG, "立即执行结束: ${task.id} status=$status")
            } catch (e: Exception) {
                FileLogger.w(TAG, "立即执行异常: ${task.id} ${e.message}", e)
            } finally {
                clearRunning(task.id)
            }
        }
        return true
    }

    private suspend fun executeTask(task: SelfDevScheduledTask, depth: Int, promptOverride: String?): String {
        val startedAt = System.currentTimeMillis()
        val claimedNext = SelfDevScheduledTaskClaimPolicy.claimedNextRunAt(task, startedAt)
        if (task.triggerKind == SelfDevScheduledTask.TRIGGER_SCHEDULE && claimedNext != task.nextRunAt) {
            repository.updateExisting(task.id) { it.copy(nextRunAt = claimedNext) }
        }
        val session = sessionUseCase.getSessionById(task.sessionId)
        if (session == null) {
            return finish(task, "failed", "绑定的会话不存在，任务已停止", depth)
        }
        val runtimePrompt = promptOverride ?: task.prompt
        val basePrompt = applyPrefillTool(task, runtimePrompt, session.workspacePath, session.id)
            ?: return finish(task, "failed", "预填工具不可用或不是只读工具", depth)
        val prompt = if (task.useTodoContext) {
            val todos = runCatching { todoRepository.getBySessionOnce(task.sessionId) }
                .getOrDefault(emptyList())
            SelfDevScheduledTaskLinkage.appendTodoContext(basePrompt, todos)
        } else basePrompt
        try {
            agentRunPort.enqueueScheduledTask(prompt, session.workspacePath, session.id)
        } catch (e: Exception) {
            FileLogger.w(TAG, "定时任务入队失败: ${task.id} ${e.message}", e)
            return finish(task, "failed", "入队失败：${e.message}", depth)
        }
        val status = awaitCompletion(session.id, startedAt)
        if (status == "timeout") {
            runCatching { agentRunPort.stopSession(session.id) }
        }
        val result = latestAssistantText(session.id, startedAt)
        if (task.triggerHandoffCheck) {
            runCatching { agentRunPort.checkHandoffCandidate(session.id) }
                .onFailure { FileLogger.w(TAG, "定时任务触发交接检查失败: ${task.id} ${it.message}") }
        }
        return finish(task, status, result, depth)
    }

    /** 预填工具调用：触发前先执行指定的只读工具，把真实结果拼到指令前，省一轮工具决策。 */
    private suspend fun applyPrefillTool(
        task: SelfDevScheduledTask,
        prompt: String,
        workspacePath: String,
        sessionId: String
    ): String? {
        val toolName = task.prefillToolName.trim()
        if (toolName.isBlank()) return prompt
        val tool = toolRegistry.getTool(toolName) ?: run {
            FileLogger.w(TAG, "预填工具不存在: ${task.id} $toolName")
            return null
        }
        val args = runCatching {
            if (task.prefillToolArgs.isBlank()) JsonObject(emptyMap())
            else json.parseToJsonElement(task.prefillToolArgs).jsonObject
        }.getOrElse { error ->
            FileLogger.w(TAG, "预填工具参数无效: ${task.id} $toolName ${error.message}")
            return null
        }
        if (!SelfDevPrefillPolicy.isReadOnly(tool, args)) {
            FileLogger.w(TAG, "预填工具不是只读能力，已拒绝: ${task.id} $toolName")
            return null
        }
        val context = AgentContext(
            currentFile = null,
            selectedCode = null,
            projectRoot = workspacePath,
            language = null,
            sessionId = sessionId
        )
        val output = runCatching { tool.executeWithContext(args, context) }.getOrElse { error ->
            FileLogger.w(TAG, "预填工具执行失败: ${task.id} $toolName ${error.message}")
            return null
        }
        val text = when (output) {
            is com.aicode.feature.agent.domain.tool.ToolResult.Success -> output.data.toString()
            else -> {
                FileLogger.w(TAG, "预填工具返回失败: ${task.id} $toolName")
                return null
            }
        }
        return "工具 $toolName 已预先执行返回：\n$text\n\n任务：$prompt"
    }

    private suspend fun finish(task: SelfDevScheduledTask, status: String, result: String, depth: Int = 0): String {
        val now = System.currentTimeMillis()
        var shouldNotify = false
        val updated = repository.updateExisting(task.id) { latest ->
            val isCompletion = latest.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION
            val oneShot = isCompletion || SelfDevScheduleParser.isOneShot(latest.schedule)
            val retryAt = SelfDevScheduledTaskRetryPolicy.nextRetryAt(latest, status, now)
            val next = when {
                retryAt != null -> retryAt
                oneShot -> null
                else -> SelfDevScheduleParser.nextRunAt(latest.schedule, now)
            }
            val failed = status != "success"
            val changed = result.trim() != latest.lastResult.trim()
            shouldNotify = when (latest.notifyMode) {
                SelfDevScheduledTask.NOTIFY_SILENT -> false
                SelfDevScheduledTask.NOTIFY_ON_CHANGE -> changed || failed
                else -> true
            }
            val history = (latest.history + SelfDevScheduledRun(now, status, result.take(300))).takeLast(MAX_HISTORY)
            latest.copy(
                lastRunAt = now,
                lastStatus = status,
                lastResult = result.take(600),
                nextRunAt = next ?: 0L,
                enabled = if (retryAt != null) true else latest.enabled && !oneShot && next != null,
                retryAttempt = if (retryAt != null) latest.retryAttempt + 1 else 0,
                failureCount = latest.failureCount + if (failed) 1 else 0,
                consecutiveFailures = if (failed) latest.consecutiveFailures + 1 else 0,
                history = history
            )
        } ?: run {
            if (repository.lastError != null) {
                FileLogger.w(TAG, "保存定时任务失败，取消后续调度: ${task.id} ${repository.lastError}")
            }
            scheduler.reconcile(task.id)
            return "failed"
        }
        scheduler.reconcile(updated.id)
        _lastFinishedTask.value = SelfDevFinishedTask(
            id = updated.id,
            title = updated.title,
            status = status,
            result = result,
            finishedAt = now
        )
        if (shouldNotify) notifier.notifyResult(updated, status, result)
        if (status == "success") triggerCompletionDependents(updated, result, depth)
        return status
    }

    /** ON_COMPLETION：任务成功结束后，触发等待它完成的下游任务，并替换 prompt 中的 {{result}}。 */
    private suspend fun triggerCompletionDependents(finished: SelfDevScheduledTask, result: String, depth: Int) {
        if (depth >= MAX_COMPLETION_DEPTH) return
        val dependents = repository.load().filter {
            it.enabled &&
                it.sessionId == finished.sessionId &&
                it.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION &&
                it.completionSourceTaskId == finished.id
        }
        dependents.forEach { dependent ->
            val runtimePrompt = dependent.prompt.replace("{{result}}", result.take(MAX_RESULT_FOR_PROMPT))
            runCatching { runTask(dependent, depth + 1, promptOverride = runtimePrompt) }
                .onFailure { FileLogger.w(TAG, "完成触发下游任务失败: ${dependent.id} ${it.message}", it) }
        }
    }

    private suspend fun awaitCompletion(sessionId: String, startedAt: Long, timeoutMs: Long = 8 * 60_000L): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        val startGraceDeadline = startedAt + 30_000L
        while (System.currentTimeMillis() < deadline) {
            val snapshot = runStateStore.snapshot(sessionId)
            val running = snapshot?.running == true || agentRunPort.isSessionRunning(sessionId)
            if (!running && snapshot?.finishedAt != null && snapshot.finishedAt >= startedAt) {
                return snapshot.status.ifBlank { "success" }
            }
            if (!running && System.currentTimeMillis() > startGraceDeadline) {
                return "failed"
            }
            delay(500)
        }
        return "timeout"
    }

    private suspend fun latestAssistantText(sessionId: String, startedAt: Long): String {
        val messages = runCatching { messageRepository.getMessagesBySessionOnce(sessionId) }.getOrDefault(emptyList())
        return messages.asReversed().firstOrNull {
            it.role == MessageRole.ASSISTANT &&
                it.content.isNotBlank() &&
                it.timestamp >= startedAt &&
                !it.isContextSummary &&
                !it.isCompactionMarker
        }?.content?.trim().orEmpty()
    }

    companion object {
        private const val TAG = "SelfDevScheduledRunner"
        private const val MAX_HISTORY = 10
        private const val MAX_COMPLETION_DEPTH = 3
        private const val MAX_RESULT_FOR_PROMPT = 4000
    }
}
