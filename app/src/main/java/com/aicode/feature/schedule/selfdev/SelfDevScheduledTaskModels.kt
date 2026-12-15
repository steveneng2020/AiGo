package com.aicode.feature.schedule.selfdev

import kotlinx.serialization.Serializable

/** 一次定时任务执行记录。 */
@Serializable
data class SelfDevScheduledRun(
    val at: Long,
    val status: String,
    val result: String = ""
)

/** 定时任务记录，持久化在应用私有 scheduled_tasks.json 中。 */
@Serializable
data class SelfDevScheduledTask(
    val id: String,
    val title: String,
    val prompt: String,
    val sessionId: String,
    /** 原始计划表达式：cron / in / at / tomorrow / 中文自然语言（每天 08:00 等） */
    val schedule: String,
    val createdAt: Long,
    val nextRunAt: Long = 0L,
    val lastRunAt: Long = 0L,
    val lastStatus: String = "",
    val lastResult: String = "",
    val enabled: Boolean = true,
    /** always / on_change / silent */
    val notifyMode: String = "always",
    val failureCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val history: List<SelfDevScheduledRun> = emptyList()
) {
    companion object {
        const val NOTIFY_ALWAYS = "always"
        const val NOTIFY_ON_CHANGE = "on_change"
        const val NOTIFY_SILENT = "silent"

        fun notifyLabel(mode: String): String = when (mode) {
            NOTIFY_ON_CHANGE -> "仅变化时提醒"
            NOTIFY_SILENT -> "静默执行"
            else -> "总是通知"
        }
    }
}
