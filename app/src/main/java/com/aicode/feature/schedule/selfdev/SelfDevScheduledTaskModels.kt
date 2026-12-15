package com.aicode.feature.schedule.selfdev

import kotlinx.serialization.Serializable

/** 定时任务记录，持久化在应用私有 scheduled_tasks.json 中。 */
@Serializable
data class SelfDevScheduledTask(
    val id: String,
    val title: String,
    val prompt: String,
    val sessionId: String,
    /** 原始计划表达式：5 字段 cron / in 30m / at 2026-12-16 08:00 / tomorrow 08:00 */
    val schedule: String,
    val createdAt: Long,
    val nextRunAt: Long = 0L,
    val lastRunAt: Long = 0L,
    val lastStatus: String = "",
    val lastResult: String = "",
    val enabled: Boolean = true
)
