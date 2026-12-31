package com.aicode.feature.schedule.selfdev

/** 定时任务启动认领：先把排期推进到下一次，避免启动窗口内重复触发同一任务。 */
internal object SelfDevScheduledTaskClaimPolicy {
    fun claimedNextRunAt(task: SelfDevScheduledTask, now: Long): Long {
        if (task.triggerKind == SelfDevScheduledTask.TRIGGER_SCHEDULE) {
            return SelfDevScheduleParser.nextRunAt(task.schedule, now) ?: task.nextRunAt
        }
        return task.nextRunAt
    }
}
