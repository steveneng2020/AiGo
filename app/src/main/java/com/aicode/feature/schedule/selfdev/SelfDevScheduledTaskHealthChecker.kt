package com.aicode.feature.schedule.selfdev

enum class SelfDevTaskHealthLevel { OK, OVERDUE, FAILING, DISABLED, WAITING_COMPLETION }

data class SelfDevScheduledTaskHealthReport(
    val checkedAt: Long,
    val total: Int,
    val enabled: Int,
    val ok: Int,
    val overdue: Int,
    val failing: Int,
    val disabled: Int,
    val waiting: Int,
    val warnings: List<String>,
    val levels: Map<String, SelfDevTaskHealthLevel>
) {
    val attentionCount: Int get() = overdue + failing
}

object SelfDevScheduledTaskHealthChecker {

    const val DEFAULT_OVERDUE_GRACE_MS = 15 * 60_000L
    const val DEFAULT_FAILURE_THRESHOLD = 3

    fun check(
        tasks: List<SelfDevScheduledTask>,
        now: Long,
        overdueGraceMs: Long = DEFAULT_OVERDUE_GRACE_MS,
        failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD
    ): SelfDevScheduledTaskHealthReport {
        val warnings = mutableListOf<String>()
        val levels = LinkedHashMap<String, SelfDevTaskHealthLevel>(tasks.size)
        var enabled = 0
        var ok = 0
        var overdue = 0
        var failing = 0
        var disabled = 0
        var waiting = 0

        tasks.forEach { task ->
            if (!task.enabled) {
                disabled++
                levels[task.id] = SelfDevTaskHealthLevel.DISABLED
                return@forEach
            }
            enabled++
            if (task.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) {
                waiting++
                levels[task.id] = SelfDevTaskHealthLevel.WAITING_COMPLETION
                return@forEach
            }
            val isOverdue = task.nextRunAt > 0L && task.nextRunAt < now - overdueGraceMs
            val isFailing = task.consecutiveFailures >= failureThreshold
            if (isOverdue) warnings += "「${task.title}」已错过触发时间"
            if (isFailing) warnings += "「${task.title}」已连续失败 ${task.consecutiveFailures} 次"
            // 两条异常同时满足时两条 warning 都保留，级别取更严重的 FAILING。
            val level = when {
                isFailing -> SelfDevTaskHealthLevel.FAILING
                isOverdue -> SelfDevTaskHealthLevel.OVERDUE
                else -> SelfDevTaskHealthLevel.OK
            }
            when (level) {
                SelfDevTaskHealthLevel.OK -> ok++
                SelfDevTaskHealthLevel.OVERDUE -> overdue++
                SelfDevTaskHealthLevel.FAILING -> failing++
                else -> Unit
            }
            levels[task.id] = level
        }

        return SelfDevScheduledTaskHealthReport(
            checkedAt = now,
            total = tasks.size,
            enabled = enabled,
            ok = ok,
            overdue = overdue,
            failing = failing,
            disabled = disabled,
            waiting = waiting,
            warnings = warnings,
            levels = levels
        )
    }
}
