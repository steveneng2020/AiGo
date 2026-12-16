package com.aicode.feature.schedule.selfdev

import kotlin.math.roundToInt

data class SelfDevScheduledRunReport(
    val total: Int,
    val success: Int,
    val failed: Int,
    val lastSuccessAt: Long?,
    val lastFailureAt: Long?,
    val successRatePercent: Int
)

fun SelfDevScheduledTask.runReport(): SelfDevScheduledRunReport {
    if (history.isEmpty()) {
        return SelfDevScheduledRunReport(
            total = 0,
            success = 0,
            failed = 0,
            lastSuccessAt = null,
            lastFailureAt = null,
            successRatePercent = 0
        )
    }
    val successRuns = history.filter { it.status == "success" }
    val failureRuns = history.filter { it.status != "success" }
    return SelfDevScheduledRunReport(
        total = history.size,
        success = successRuns.size,
        failed = failureRuns.size,
        lastSuccessAt = successRuns.maxOfOrNull { it.at },
        lastFailureAt = failureRuns.maxOfOrNull { it.at },
        successRatePercent = (successRuns.size * 100.0 / history.size).roundToInt()
    )
}
