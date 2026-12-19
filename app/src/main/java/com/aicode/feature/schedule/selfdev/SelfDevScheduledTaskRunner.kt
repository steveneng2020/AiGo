package com.aicode.feature.schedule.selfdev

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.TodoItemDao
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.tool.ToolRegistry
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.agent.presentation.run.AgentRunManager
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** 触发已到点的定时任务：把 prompt 发到绑定会话，等这一轮结束后记录结果并排下一次。 */
@Singleton
class SelfDevScheduledTaskRunner @Inject constructor(
    private val repository: SelfDevScheduledTaskRepository,
    val scheduler: SelfDevScheduledTaskScheduler,
    private val sessionUseCase: SessionUseCase,
    private val agentRunManager: AgentRunManager,
    private val runStateStore: AgentRunStateStore,
    private val agentMessageDao: AgentMessageDao,
    private val notifier: SelfDevScheduledTaskNotifier,
    private val toolRegistry: ToolRegistry,
    private val todoItemDao: TodoItemDao
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val runningTaskIds = ConcurrentHashMap.newKeySet<String>()

    suspend fun runTask(task: SelfDevScheduledTask, depth: Int = 0): String {
        // 同一任务可能同时被 Alarm、WorkManager 与立即执行触发；进程内只允许一个在跑。
        if (!runningTaskIds.add(task.id)) return "skipped"
        try {
            return executeTask(task, depth)
        } finally {
            runningTaskIds.remove(task.id)
        }
    }

    private suspend fun executeTask(task: SelfDevScheduledTask, depth: Int): String {
        val startedAt = System.currentTimeMillis()
        val session = sessionUseCase.getSessionById(task.sessionId)
        if (session == null) {
            return finish(task, "failed", "绑定的会话不存在，任务已停止", depth)
        }
        val basePrompt = applyPrefillTool(task, session.workspacePath, session.id)
        val prompt = if (task.useTodoContext) {
            val todos = runCatching { todoItemDao.getBySessionOnce(task.sessionId) }
                .getOrDefault(emptyList())
                .map { it.toDomain() }
            SelfDevScheduledTaskLinkage.appendTodoContext(basePrompt, todos)
        } else basePrompt
        try {
            agentRunManager.enqueueAgentRequest(
                request = prompt,
                projectRoot = session.workspacePath,
                targetSessionId = session.id,
                isAutoTrigger = true,
                persistUserMessage = true
            )
        } catch (e: Exception) {
            FileLogger.w(TAG, "定时任务入队失败: ${task.id} ${e.message}", e)
            return finish(task, "failed", "入队失败：${e.message}", depth)
        }
        val status = awaitCompletion(session.id, startedAt)
        if (status == "timeout") {
            runCatching { agentRunManager.stopAgentSession(session.id) }
        }
        val result = latestAssistantText(session.id, startedAt)
        if (task.triggerHandoffCheck) {
            runCatching { agentRunManager.checkHandoffCandidate(session.id) }
                .onFailure { FileLogger.w(TAG, "定时任务触发交接检查失败: ${task.id} ${it.message}") }
        }
        return finish(task, status, result, depth)
    }

    /** 预填工具调用：触发前先执行指定的只读工具，把真实结果拼到指令前，省一轮工具决策。 */
    private suspend fun applyPrefillTool(task: SelfDevScheduledTask, workspacePath: String, sessionId: String): String {
        val toolName = task.prefillToolName.trim()
        if (toolName.isBlank()) return task.prompt
        val tool = toolRegistry.getTool(toolName) ?: return task.prompt
        val args = runCatching {
            if (task.prefillToolArgs.isBlank()) emptyMap() else
                json.parseToJsonElement(task.prefillToolArgs).jsonObject
                    .mapValues { it.value.jsonPrimitive }
        }.getOrDefault(emptyMap())
        val context = AgentContext(
            currentFile = null,
            selectedCode = null,
            projectRoot = workspacePath,
            language = null,
            sessionId = sessionId
        )
        val output = runCatching { tool.executeWithContext(args, context) }.getOrNull()
            ?: return task.prompt
        val text = when (output) {
            is com.aicode.feature.agent.domain.tool.ToolResult.Success -> output.data.toString()
            else -> return task.prompt
        }
        return "工具 $toolName 已预先执行返回：\n$text\n\n任务：${task.prompt}"
    }

    private suspend fun finish(task: SelfDevScheduledTask, status: String, result: String, depth: Int = 0): String {
        val now = System.currentTimeMillis()
        val isCompletion = task.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION
        val oneShot = isCompletion || SelfDevScheduleParser.isOneShot(task.schedule)
        val next = if (oneShot) null else SelfDevScheduleParser.nextRunAt(task.schedule, now)
        val keepEnabled = task.enabled && !oneShot && next != null
        val failed = status != "success"
        val changed = result.trim() != task.lastResult.trim()
        val shouldNotify = when (task.notifyMode) {
            SelfDevScheduledTask.NOTIFY_SILENT -> false
            SelfDevScheduledTask.NOTIFY_ON_CHANGE -> changed || failed
            else -> true
        }
        val history = (task.history + SelfDevScheduledRun(now, status, result.take(300))).takeLast(MAX_HISTORY)
        val updated = task.copy(
            lastRunAt = now,
            lastStatus = status,
            lastResult = result.take(600),
            nextRunAt = next ?: 0L,
            enabled = keepEnabled,
            failureCount = task.failureCount + if (failed) 1 else 0,
            consecutiveFailures = if (failed) task.consecutiveFailures + 1 else 0,
            history = history
        )
        repository.save(updated)
        if (keepEnabled) scheduler.schedule(updated) else scheduler.cancel(updated.id)
        if (shouldNotify) notifier.notifyResult(updated, status, result)
        if (status == "success") triggerCompletionDependents(updated, result, depth)
        return status
    }

    /** ON_COMPLETION：任务成功结束后，触发等待它完成的下游任务，并替换 prompt 中的 {{result}}。 */
    private suspend fun triggerCompletionDependents(finished: SelfDevScheduledTask, result: String, depth: Int) {
        if (depth >= MAX_COMPLETION_DEPTH) return
        val dependents = repository.load().filter {
            it.enabled &&
                it.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION &&
                it.completionSourceTaskId == finished.id
        }
        dependents.forEach { dependent ->
            val prompt = dependent.prompt.replace("{{result}}", result.take(MAX_RESULT_FOR_PROMPT))
            val prepared = dependent.copy(prompt = prompt)
            runCatching { runTask(prepared, depth + 1) }
                .onFailure { FileLogger.w(TAG, "完成触发下游任务失败: ${dependent.id} ${it.message}", it) }
        }
    }

    private suspend fun awaitCompletion(sessionId: String, startedAt: Long, timeoutMs: Long = 8 * 60_000L): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        val startGraceDeadline = startedAt + 30_000L
        while (System.currentTimeMillis() < deadline) {
            val snapshot = runStateStore.snapshot(sessionId)
            val running = snapshot?.running == true || agentRunManager.isSessionRunning(sessionId)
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
        val messages = runCatching { agentMessageDao.getMessagesBySessionOnce(sessionId) }.getOrDefault(emptyList())
        return messages.asReversed().firstOrNull {
            it.role == MessageRole.ASSISTANT.name &&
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
