package com.aicode.feature.schedule.selfdev

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.agent.presentation.run.AgentRunManager
import kotlinx.coroutines.delay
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
    private val notifier: SelfDevScheduledTaskNotifier
) {
    suspend fun runTask(task: SelfDevScheduledTask): String {
        val startedAt = System.currentTimeMillis()
        val session = sessionUseCase.getSessionById(task.sessionId)
        if (session == null) {
            return finish(task, "failed", "绑定的会话不存在，任务已停止")
        }
        try {
            agentRunManager.enqueueAgentRequest(
                request = task.prompt,
                projectRoot = session.workspacePath,
                targetSessionId = session.id,
                isAutoTrigger = true,
                persistUserMessage = true
            )
        } catch (e: Exception) {
            FileLogger.w(TAG, "定时任务入队失败: ${task.id} ${e.message}", e)
            return finish(task, "failed", "入队失败：${e.message}")
        }
        val status = awaitCompletion(session.id, startedAt)
        if (status == "timeout") {
            runCatching { agentRunManager.stopAgentSession(session.id) }
        }
        val result = latestAssistantText(session.id, startedAt)
        return finish(task, status, result)
    }

    private suspend fun finish(task: SelfDevScheduledTask, status: String, result: String): String {
        val now = System.currentTimeMillis()
        val oneShot = SelfDevScheduleParser.isOneShot(task.schedule)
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
        return status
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
    }
}
