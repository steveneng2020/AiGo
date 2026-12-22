package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 子代理续跑的生命周期入口。
 *
 * 续跑不能只投递一条 MESSAGE_FROM_PARENT：事件总线只有 SPAWNED 会把会话重新放回
 * activeSubSessionIds 并计入父会话并发，顶部胶囊和预算 watcher 也都依赖这个状态。
 * 这里把“检查是否仍在运行 → 占名额 → 续预算 → 发 SPAWNED”收在一处，避免再次漏接。
 */
@Singleton
class SelfDevSubAgentResumeLifecycle @Inject constructor(
    private val eventBus: SubAgentEventBus,
    private val budgetMonitor: SelfDevSubAgentBudgetMonitor
) {

    enum class Result {
        STARTED,
        ALREADY_RUNNING,
        NO_SLOT
    }

    fun resume(
        parentSessionId: String,
        subSessionId: String,
        detail: String,
        minutes: Int,
        limit: Int
    ): Result {
        if (subSessionId in eventBus.activeSubSessionIds.value) return Result.ALREADY_RUNNING
        if (!eventBus.tryReserveSlots(parentSessionId, 1, limit)) return Result.NO_SLOT
        try {
            if (minutes > 0) budgetMonitor.resumeBudget(subSessionId, parentSessionId, minutes)
            eventBus.emit(
                SubAgentEvent(
                    subSessionId = subSessionId,
                    parentSessionId = parentSessionId,
                    type = SubAgentEventType.SPAWNED,
                    detail = detail
                )
            )
            return Result.STARTED
        } catch (error: Throwable) {
            eventBus.releaseSlots(parentSessionId, 1)
            throw error
        }
    }
}