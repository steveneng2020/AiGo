package com.aicode.feature.schedule.selfdev

/**
 * completion 任务源任务的静态约束。
 *
 * 源任务必须真实存在且与当前任务属于同一会话：跨会话引用会让 A 会话的完成事件
 * 自动执行 B 会话的指令，既难排查也会把结果写进错误上下文。环路同样必须拒绝，
 * 否则完成事件会在两个任务之间递归触发（Runner 的深度限制只是最后一道兜底）。
 */
internal object SelfDevCompletionSourceValidator {

    fun validate(
        tasks: List<SelfDevScheduledTask>,
        sourceId: String,
        sessionId: String,
        selfId: String? = null
    ): String? {
        if (sourceId.isBlank()) return "完成触发任务必须指定源任务"
        val source = tasks.firstOrNull { it.id == sourceId } ?: return "源任务不存在：$sourceId"
        if (selfId != null && source.id == selfId) return "源任务不能是自身"
        if (source.sessionId != sessionId) return "源任务必须与当前任务属于同一会话"

        val visited = mutableSetOf(source.id)
        var cursor = source.completionSourceTaskId.takeIf { it.isNotBlank() }
        while (cursor != null) {
            if (selfId != null && cursor == selfId) return "源任务存在循环依赖"
            if (!visited.add(cursor)) return "源任务存在循环依赖"
            val next = tasks.firstOrNull { it.id == cursor } ?: break
            cursor = next.completionSourceTaskId.takeIf { it.isNotBlank() }
        }
        return null
    }
}