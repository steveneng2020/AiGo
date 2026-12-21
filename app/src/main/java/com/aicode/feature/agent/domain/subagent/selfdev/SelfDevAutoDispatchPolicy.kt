package com.aicode.feature.agent.domain.subagent.selfdev

/** 自动派工在聊天输入区的只读状态快照（无手动并发选择项）。 */
data class SelfDevAutoDispatchState(
    val effectiveConcurrency: Int,
    val activeSubagents: Int,
    val pendingTasks: Int,
    val queuedTasks: Int,
    val configuredLimit: Int,
    val providerLimit: Int?
)

/**
 * 自动派工并发策略：不固定常数、不要求用户选择并发数，并随运行中状态动态调整。
 *
 * 并发上限 = min(子代理并发上限, 供应商并发上限)；供应商上限为 null / <=0（未限制）时只采用子代理硬上限。
 * 主行显示真实运行中子代理数与并发上限；待办任务只是计划，不直接计作并行子代理。
 * 有运行中或排队子代理时显示状态条，全部归零后隐藏；子代理完成/停止、设置或供应商并发变化后重新计算。
 */
object SelfDevAutoDispatchPolicy {
    fun effectiveLimit(configuredLimit: Int, providerLimit: Int?): Int {
        val configured = configuredLimit.coerceAtLeast(1)
        val provider = providerLimit?.takeIf { it > 0 } ?: configured
        return minOf(configured, provider).coerceAtLeast(1)
    }

    fun batchLimit(independentTasks: Int, configuredLimit: Int, providerLimit: Int?): Int {
        if (independentTasks <= 0) return 0
        return minOf(independentTasks, effectiveLimit(configuredLimit, providerLimit)).coerceAtLeast(0)
    }

    fun shouldShowStatus(activeSubagents: Int, queuedTasks: Int): Boolean =
        activeSubagents.coerceAtLeast(0) > 0 || queuedTasks.coerceAtLeast(0) > 0

    fun state(
        activeSubagents: Int,
        pendingTasks: Int,
        queuedTasks: Int,
        configuredLimit: Int,
        providerLimit: Int?
    ): SelfDevAutoDispatchState = SelfDevAutoDispatchState(
        effectiveConcurrency = effectiveLimit(configuredLimit, providerLimit),
        activeSubagents = activeSubagents.coerceAtLeast(0),
        pendingTasks = pendingTasks.coerceAtLeast(0),
        queuedTasks = queuedTasks.coerceAtLeast(0),
        configuredLimit = configuredLimit.coerceAtLeast(1),
        providerLimit = providerLimit
    )
}
