package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 子代理 token 预算：累计 input+output 超过上限后发出 STOPPED 事件，
 * 由 AgentRunManager 现有 STOPPED 链路取消运行并收尾。
 *
 * 只观察活跃子代理的用量流，不侵入工作流内部；预算由 TaskTool 创建子代理时登记。
 */
@Singleton
class SelfDevSubAgentBudgetMonitor @Inject constructor(
    private val llmCallRecordDao: LlmCallRecordDao,
    private val eventBus: SubAgentEventBus
) {
    private data class Budget(val parentSessionId: String, val limit: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val budgets = ConcurrentHashMap<String, Budget>()
    private val jobs = ConcurrentHashMap<String, Job>()

    init {
        scope.launch {
            var previous = emptySet<String>()
            eventBus.activeSubSessionIds.collect { active ->
                (previous - active).forEach { finishedId ->
                    budgets.remove(finishedId)
                    jobs.remove(finishedId)?.cancel()
                }
                previous = active
            }
        }
    }

    fun register(subSessionId: String, parentSessionId: String, limitTokens: Long) {
        if (limitTokens <= 0) return
        jobs[subSessionId]?.cancel()
        budgets[subSessionId] = Budget(parentSessionId, limitTokens)
        jobs[subSessionId] = scope.launch {
            try {
                val used = llmCallRecordDao.getSessionSummary(subSessionId)
                    .map { it.inputTokens + it.outputTokens }
                    .first { it >= limitTokens }
                budgets.remove(subSessionId)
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
                jobs.remove(subSessionId)
                budgets.remove(subSessionId)
            }
        }
    }

    internal fun hasBudget(subSessionId: String): Boolean = budgets.containsKey(subSessionId)

    companion object {
        private const val TAG = "SelfDevSubAgentBudget"
    }
}
