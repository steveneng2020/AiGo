package com.aicode.feature.schedule.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevScheduledTaskHealthCheckerTest {

    private val now = 1_800_000_000_000L

    private fun task(
        id: String,
        title: String = id,
        enabled: Boolean = true,
        triggerKind: String = SelfDevScheduledTask.TRIGGER_SCHEDULE,
        nextRunAt: Long = now + 60_000L,
        consecutiveFailures: Int = 0,
        history: List<SelfDevScheduledRun> = emptyList()
    ) = SelfDevScheduledTask(
        id = id,
        title = title,
        prompt = "prompt",
        sessionId = "session",
        schedule = "0 8 * * *",
        createdAt = now - 100_000L,
        nextRunAt = nextRunAt,
        enabled = enabled,
        triggerKind = triggerKind,
        consecutiveFailures = consecutiveFailures,
        history = history
    )

    @Test
    fun `healthy enabled schedule task is OK`() {
        val report = SelfDevScheduledTaskHealthChecker.check(listOf(task("a")), now)
        assertEquals(SelfDevTaskHealthLevel.OK, report.levels["a"])
        assertEquals(1, report.total)
        assertEquals(1, report.enabled)
        assertEquals(1, report.ok)
        assertEquals(0, report.overdue)
        assertEquals(0, report.failing)
        assertEquals(0, report.disabled)
        assertEquals(0, report.waiting)
        assertEquals(0, report.attentionCount)
        assertTrue(report.warnings.isEmpty())
        assertEquals(now, report.checkedAt)
    }

    @Test
    fun `overdue task emits warning and level OVERDUE`() {
        val past = now - SelfDevScheduledTaskHealthChecker.DEFAULT_OVERDUE_GRACE_MS - 1L
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(task("a", title = "晨间汇总", nextRunAt = past)),
            now
        )
        assertEquals(SelfDevTaskHealthLevel.OVERDUE, report.levels["a"])
        assertEquals(1, report.overdue)
        assertEquals(listOf("「晨间汇总」已错过触发时间"), report.warnings)
        assertEquals(1, report.attentionCount)
    }

    @Test
    fun `exactly at overdue grace boundary is not overdue`() {
        val boundary = now - SelfDevScheduledTaskHealthChecker.DEFAULT_OVERDUE_GRACE_MS
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(task("a", nextRunAt = boundary)),
            now
        )
        assertEquals(SelfDevTaskHealthLevel.OK, report.levels["a"])
        assertEquals(0, report.overdue)
        assertTrue(report.warnings.isEmpty())
    }

    @Test
    fun `task with nextRunAt zero is not overdue`() {
        val report = SelfDevScheduledTaskHealthChecker.check(listOf(task("a", nextRunAt = 0L)), now)
        assertEquals(SelfDevTaskHealthLevel.OK, report.levels["a"])
        assertEquals(0, report.overdue)
    }

    @Test
    fun `consecutive failures reaching threshold is FAILING`() {
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(task("a", title = "巡检", consecutiveFailures = 3)),
            now
        )
        assertEquals(SelfDevTaskHealthLevel.FAILING, report.levels["a"])
        assertEquals(1, report.failing)
        assertEquals(listOf("「巡检」已连续失败 3 次"), report.warnings)
        assertEquals(1, report.attentionCount)
    }

    @Test
    fun `consecutive failures below threshold is OK`() {
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(task("a", consecutiveFailures = 2)),
            now
        )
        assertEquals(SelfDevTaskHealthLevel.OK, report.levels["a"])
        assertEquals(0, report.failing)
        assertTrue(report.warnings.isEmpty())
    }

    @Test
    fun `overdue and failing together keep both warnings and choose FAILING`() {
        val past = now - SelfDevScheduledTaskHealthChecker.DEFAULT_OVERDUE_GRACE_MS - 1L
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(task("a", title = "同步", nextRunAt = past, consecutiveFailures = 4)),
            now
        )
        assertEquals(SelfDevTaskHealthLevel.FAILING, report.levels["a"])
        assertEquals(0, report.overdue)
        assertEquals(1, report.failing)
        assertEquals(
            listOf("「同步」已错过触发时间", "「同步」已连续失败 4 次"),
            report.warnings
        )
    }

    @Test
    fun `disabled task is DISABLED without warning`() {
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(task("a", enabled = false, nextRunAt = now - 86_400_000L, consecutiveFailures = 9)),
            now
        )
        assertEquals(SelfDevTaskHealthLevel.DISABLED, report.levels["a"])
        assertEquals(1, report.disabled)
        assertEquals(0, report.enabled)
        assertTrue(report.warnings.isEmpty())
    }

    @Test
    fun `enabled completion trigger is WAITING_COMPLETION`() {
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(task("a", triggerKind = SelfDevScheduledTask.TRIGGER_COMPLETION, nextRunAt = 0L)),
            now
        )
        assertEquals(SelfDevTaskHealthLevel.WAITING_COMPLETION, report.levels["a"])
        assertEquals(1, report.waiting)
        assertEquals(0, report.ok)
        assertTrue(report.warnings.isEmpty())
    }

    @Test
    fun `report counts mix of levels`() {
        val past = now - SelfDevScheduledTaskHealthChecker.DEFAULT_OVERDUE_GRACE_MS - 1L
        val report = SelfDevScheduledTaskHealthChecker.check(
            listOf(
                task("ok"),
                task("overdue", nextRunAt = past),
                task("failing", consecutiveFailures = 3),
                task("disabled", enabled = false),
                task("waiting", triggerKind = SelfDevScheduledTask.TRIGGER_COMPLETION, nextRunAt = 0L)
            ),
            now
        )
        assertEquals(5, report.total)
        assertEquals(4, report.enabled)
        assertEquals(1, report.ok)
        assertEquals(1, report.overdue)
        assertEquals(1, report.failing)
        assertEquals(1, report.disabled)
        assertEquals(1, report.waiting)
        assertEquals(2, report.attentionCount)
        assertEquals(2, report.warnings.size)
    }

    @Test
    fun `run report aggregates history and timestamps`() {
        val task = task(
            "a",
            history = listOf(
                SelfDevScheduledRun(at = 100L, status = "success", result = "ok"),
                SelfDevScheduledRun(at = 200L, status = "failed", result = "err"),
                SelfDevScheduledRun(at = 300L, status = "success", result = "ok"),
                SelfDevScheduledRun(at = 400L, status = "timeout", result = "slow")
            )
        )
        val report = task.runReport()
        assertEquals(4, report.total)
        assertEquals(2, report.success)
        assertEquals(2, report.failed)
        assertEquals(300L, report.lastSuccessAt)
        assertEquals(400L, report.lastFailureAt)
        assertEquals(50, report.successRatePercent)
    }

    @Test
    fun `run report rounds success rate`() {
        val task = task(
            "a",
            history = listOf(
                SelfDevScheduledRun(at = 1L, status = "success"),
                SelfDevScheduledRun(at = 2L, status = "success"),
                SelfDevScheduledRun(at = 3L, status = "failed")
            )
        )
        val report = task.runReport()
        assertEquals(67, report.successRatePercent)
    }

    @Test
    fun `run report on empty history`() {
        val report = task("a").runReport()
        assertEquals(0, report.total)
        assertEquals(0, report.success)
        assertEquals(0, report.failed)
        assertNull(report.lastSuccessAt)
        assertNull(report.lastFailureAt)
        assertEquals(0, report.successRatePercent)
    }
}
