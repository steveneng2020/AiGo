package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 子代理预算监控（自研）：token 累计预算 + 时间预算。
 *
 * - token 预算：观察子会话用量流，累计 input+output 超过上限发出 STOPPED；
 * - 时间预算：到 80% 时向父会话发出到期提醒，到期发出 STOPPED 停止子代理；
 * - `resumeBudget` 可给已结束/超时的子代理续一段时间预算（原有预算总时长仍被记录，
 *   续跑需要显式传 minutes，避免无限续期）。
 */
@Singleton
class SelfDevSubAgentBudgetMonitor @Inject constructor(
    private val llmCallRecordDao: LlmCallRecordDao,
    private val eventBus: SubAgentEventBus
) {
    private data class Budget(
        val parentSessionId: String,
        val tokenLimit: Long = 0L,
        val deadlineAt: Long = 0L
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val budgets = ConcurrentHashMap<String, Budget>()
    private val tokenJobs = ConcurrentHashMap<String, Job>()
    private val timeJobs = ConcurrentHashMap<String, Job>()

    init {
        scope.launch {
            var previous = emptySet<String>()
            eventBus.activeSubSessionIds.collect { active ->
                (previous - active).forEach { finishedId ->
                    synchronized(lock) { cancelJobs(finishedId) }
                }
                previous = active
            }
        }
    }

    fun register(
        subSessionId: String,
        parentSessionId: String,
        limitTokens: Long,
        limitMinutes: Int = 0
    ) {
        if (limitTokens <= 0 && limitMinutes <= 0) return
        synchronized(lock) {
            cancelJobs(subSessionId)
            val deadline = if (limitMinutes > 0) System.currentTimeMillis() + limitMinutes * 60_000L else 0L
            budgets[subSessionId] = Budget(parentSessionId, limitTokens.coerceAtLeast(0L), deadline)
            if (limitTokens > 0) startTokenWatcher(subSessionId, parentSessionId, limitTokens)
            if (limitMinutes > 0) startTimeWatcher(subSessionId, parentSessionId, limitMinutes, deadline)
        }
    }

    /** 给已结束/超时的子代理续跑预算；只续时间，token 预算保持原值。 */
    fun resumeBudget(subSessionId: String, parentSessionId: String, minutes: Int) {
        if (minutes <= 0) return
        synchronized(lock) {
            val existing = budgets[subSessionId]
            val resolvedParent = existing?.parentSessionId ?: parentSessionId
            val tokenLimit = existing?.tokenLimit ?: 0L
            cancelJobs(subSessionId)
            val deadline = System.currentTimeMillis() + minutes * 60_000L
            budgets[subSessionId] = Budget(
                parentSessionId = resolvedParent,
                tokenLimit = tokenLimit,
                deadlineAt = deadline
            )
            if (tokenLimit > 0) startTokenWatcher(subSessionId, resolvedParent, tokenLimit)
            startTimeWatcher(subSessionId, resolvedParent, minutes, deadline)
        }
    }

    private fun cancelJobs(subSessionId: String) {
        tokenJobs.remove(subSessionId)?.cancel()
        timeJobs.remove(subSessionId)?.cancel()
    }

    private fun startTokenWatcher(subSessionId: String, parentSessionId: String, limitTokens: Long) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val used = llmCallRecordDao.getSessionSummary(subSessionId)
                    .map { it.inputTokens + it.outputTokens }
                    .first { it >= limitTokens }
                FileLogger.w(TAG, "子代理 token 预算超限: session=$subSessionId used=$used limit=$limitTokens")
                eventBus.emit(
                    SubAgentEvent(
                        subSessionId = subSessionId,
                        parentSessionId = parentSessionId,
                        type = SubAgentEventType.STOPPED,
                        detail = "token budget exceeded: $used/$limitTokens"
                    )
                )
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    FileLogger.w(TAG, "子代理预算监控失败: $subSessionId ${e.message}", e)
                }
            } finally {
                val self = coroutineContext[Job]
                if (self != null) tokenJobs.remove(subSessionId, self)
            }
        }
        tokenJobs[subSessionId] = job
        job.start()
    }

    private fun startTimeWatcher(
        subSessionId: String,
        parentSessionId: String,
        minutes: Int,
        deadlineAt: Long
    ) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val totalMs = minutes * 60_000L
                val warnDelay = (totalMs * 4 / 5).coerceAtLeast(1_000L)
                delay(warnDelay)
                val remainMin = ((deadlineAt - System.currentTimeMillis()).coerceAtLeast(0L) + 59_999L) / 60_000L
                eventBus.emit(
                    SubAgentEvent(
                        subSessionId = subSessionId,
                        parentSessionId = parentSessionId,
                        type = SubAgentEventType.MESSAGE_FROM_SUB,
                        detail = "⏳ 子代理时间预算即将用完（剩余约 ${remainMin} 分钟），必要时请用 task(action=\"resume\", minutes=...) 续期。"
                    )
                )
                val remain = deadlineAt - System.currentTimeMillis()
                if (remain > 0) delay(remain)
                FileLogger.w(TAG, "子代理时间预算耗尽: session=$subSessionId minutes=$minutes")
                eventBus.emit(
                    SubAgentEvent(
                        subSessionId = subSessionId,
                        parentSessionId = parentSessionId,
                        type = SubAgentEventType.STOPPED,
                        detail = "time budget exceeded: $minutes min"
                    )
                )
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    FileLogger.w(TAG, "子代理时间预算监控失败: $subSessionId ${e.message}", e)
                }
            } finally {
                val self = coroutineContext[Job]
                if (self != null) timeJobs.remove(subSessionId, self)
            }
        }
        timeJobs[subSessionId] = job
        job.start()
    }

    internal fun hasBudget(subSessionId: String): Boolean = budgets.containsKey(subSessionId)

    companion object {
        private const val TAG = "SelfDevSubAgentBudget"
    }
}
