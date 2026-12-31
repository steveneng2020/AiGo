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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** 子代理预算的只读快照：供卡片或状态栏展示，不暴露内部可写结构。 */
data class SelfDevSubAgentBudgetSnapshot(
    val subSessionId: String,
    val parentSessionId: String,
    val usedTokens: Long,
    val tokenLimit: Long,
    val timeLimitSeconds: Long,
    val remainingSeconds: Long,
    val nearExhausted: Boolean,
    val exhausted: Boolean
) {
    val hasTokenBudget: Boolean get() = tokenLimit > 0
    val hasTimeBudget: Boolean get() = timeLimitSeconds > 0
    val hasBudget: Boolean get() = hasTokenBudget || hasTimeBudget
}

internal fun buildSelfDevSubAgentBudgetSnapshot(
    subSessionId: String,
    parentSessionId: String,
    usedTokens: Long,
    tokenLimit: Long,
    timeLimitSeconds: Long,
    deadlineAt: Long,
    now: Long
): SelfDevSubAgentBudgetSnapshot {
    val used = usedTokens.coerceAtLeast(0L)
    val tokenCap = tokenLimit.coerceAtLeast(0L)
    val totalSeconds = timeLimitSeconds.coerceAtLeast(0L)
    val remainingSeconds = if (totalSeconds > 0L) {
        ((deadlineAt - now).coerceAtLeast(0L) + 999L) / 1_000L
    } else {
        0L
    }
    val tokenExhausted = tokenCap > 0L && used >= tokenCap
    val timeExhausted = totalSeconds > 0L && remainingSeconds <= 0L
    val exhausted = tokenExhausted || timeExhausted
    val tokenNear = tokenCap > 0L && used * 5L >= tokenCap * 4L
    val timeNear = totalSeconds > 0L && remainingSeconds * 5L <= totalSeconds
    return SelfDevSubAgentBudgetSnapshot(
        subSessionId = subSessionId,
        parentSessionId = parentSessionId,
        usedTokens = used,
        tokenLimit = tokenCap,
        timeLimitSeconds = totalSeconds,
        remainingSeconds = remainingSeconds,
        nearExhausted = !exhausted && (tokenNear || timeNear),
        exhausted = exhausted
    )
}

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
        val deadlineAt: Long = 0L,
        val timeLimitSeconds: Long = 0L
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val budgets = ConcurrentHashMap<String, Budget>()
    private val tokenJobs = ConcurrentHashMap<String, Job>()
    private val timeJobs = ConcurrentHashMap<String, Job>()
    private val snapshotJobs = ConcurrentHashMap<String, Job>()
    private val usedTokens = ConcurrentHashMap<String, Long>()
    private val _snapshots = MutableStateFlow<Map<String, SelfDevSubAgentBudgetSnapshot>>(emptyMap())

    /** 子会话 id -> 预算只读快照；随 token 用量与时间刷新。 */
    val snapshots: StateFlow<Map<String, SelfDevSubAgentBudgetSnapshot>> = _snapshots.asStateFlow()

    fun snapshot(subSessionId: String): SelfDevSubAgentBudgetSnapshot? = _snapshots.value[subSessionId]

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
            val now = System.currentTimeMillis()
            val timeLimitSeconds = if (limitMinutes > 0) limitMinutes * 60L else 0L
            val deadline = if (timeLimitSeconds > 0L) now + timeLimitSeconds * 1_000L else 0L
            val budget = Budget(
                parentSessionId = parentSessionId,
                tokenLimit = limitTokens.coerceAtLeast(0L),
                deadlineAt = deadline,
                timeLimitSeconds = timeLimitSeconds
            )
            budgets[subSessionId] = budget
            publishSnapshot(subSessionId, budget, usedTokens[subSessionId] ?: 0L, now)
            if (limitTokens > 0) startTokenWatcher(subSessionId, parentSessionId, limitTokens)
            if (limitMinutes > 0) startTimeWatcher(subSessionId, parentSessionId, limitMinutes, deadline)
            startSnapshotWatcher(subSessionId, budget)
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
            val now = System.currentTimeMillis()
            val addedSeconds = minutes * 60L
            val deadline = now + addedSeconds * 1_000L
            val budget = Budget(
                parentSessionId = resolvedParent,
                tokenLimit = tokenLimit,
                deadlineAt = deadline,
                timeLimitSeconds = (existing?.timeLimitSeconds ?: 0L) + addedSeconds
            )
            budgets[subSessionId] = budget
            publishSnapshot(subSessionId, budget, usedTokens[subSessionId] ?: 0L, now)
            if (tokenLimit > 0) startTokenWatcher(subSessionId, resolvedParent, tokenLimit)
            startTimeWatcher(subSessionId, resolvedParent, minutes, deadline)
            startSnapshotWatcher(subSessionId, budget)
        }
    }

    private fun cancelJobs(subSessionId: String) {
        tokenJobs.remove(subSessionId)?.cancel()
        timeJobs.remove(subSessionId)?.cancel()
        snapshotJobs.remove(subSessionId)?.cancel()
    }

    private fun publishSnapshot(
        subSessionId: String,
        budget: Budget,
        used: Long,
        now: Long
    ) {
        val snapshot = buildSelfDevSubAgentBudgetSnapshot(
            subSessionId = subSessionId,
            parentSessionId = budget.parentSessionId,
            usedTokens = used,
            tokenLimit = budget.tokenLimit,
            timeLimitSeconds = budget.timeLimitSeconds,
            deadlineAt = budget.deadlineAt,
            now = now
        )
        _snapshots.update { it + (subSessionId to snapshot) }
    }

    private fun tickerFlow(): Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(TICK_INTERVAL_MS)
        }
    }

    private fun startSnapshotWatcher(subSessionId: String, budget: Budget) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val usageFlow = llmCallRecordDao.getSessionSummary(subSessionId)
                    .map { it.inputTokens + it.outputTokens }
                val updates: Flow<Pair<Long, Long>> = if (budget.timeLimitSeconds > 0L) {
                    combine(usageFlow, tickerFlow()) { used, now -> used to now }
                } else {
                    usageFlow.map { used -> used to System.currentTimeMillis() }
                }
                updates.collect { (used, now) ->
                    if (budgets[subSessionId] == budget) {
                        usedTokens[subSessionId] = used.coerceAtLeast(0L)
                        publishSnapshot(subSessionId, budget, used, now)
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    FileLogger.w(TAG, "子代理预算快照监控失败: $subSessionId ${e.message}", e)
                }
            } finally {
                val self = coroutineContext[Job]
                if (self != null) snapshotJobs.remove(subSessionId, self)
            }
        }
        snapshotJobs[subSessionId] = job
        job.start()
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
        private const val TICK_INTERVAL_MS = 1_000L
    }
}
