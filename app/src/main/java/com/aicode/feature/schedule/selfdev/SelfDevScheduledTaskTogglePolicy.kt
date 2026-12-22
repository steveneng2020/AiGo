package com.aicode.feature.schedule.selfdev

/**
 * 定时任务启停的统一规则。
 *
 * completion 任务没有日历计划，启用时不能走 `nextRunAt(schedule)`：否则空计划会永远
 * 无法启用，残留的旧计划还会被误排成闹钟。schedule 任务才计算下一次时间。
 */
internal object SelfDevScheduledTaskTogglePolicy {

    sealed interface Result {
        data class Updated(val task: SelfDevScheduledTask) : Result
        data class Error(val message: String) : Result
    }

    fun apply(task: SelfDevScheduledTask, enabled: Boolean, now: Long): Result {
        if (task.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) {
            return Result.Updated(task.copy(enabled = enabled, nextRunAt = 0L))
        }
        val next = if (enabled) SelfDevScheduleParser.nextRunAt(task.schedule, now) else task.nextRunAt
        if (enabled && next == null) {
            return Result.Error("计划已过期或无法解析，无法启用：${task.schedule}")
        }
        return Result.Updated(task.copy(enabled = enabled, nextRunAt = next ?: 0L))
    }

    fun shouldSchedule(task: SelfDevScheduledTask, enabled: Boolean): Boolean =
        enabled && task.triggerKind == SelfDevScheduledTask.TRIGGER_SCHEDULE
}