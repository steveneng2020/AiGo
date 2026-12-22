package com.aicode.feature.schedule.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevScheduledTaskTogglePolicyTest {

    private fun task(
        triggerKind: String = SelfDevScheduledTask.TRIGGER_SCHEDULE,
        schedule: String = "0 8 * * *",
        nextRunAt: Long = 123L
    ) = SelfDevScheduledTask(
        id = "t1",
        title = "定时任务",
        prompt = "继续",
        sessionId = "s1",
        schedule = schedule,
        createdAt = 1L,
        nextRunAt = nextRunAt,
        enabled = false,
        triggerKind = triggerKind
    )

    @Test
    fun `completion task enables without parsing empty schedule`() {
        val result = SelfDevScheduledTaskTogglePolicy.apply(
            task(triggerKind = SelfDevScheduledTask.TRIGGER_COMPLETION, schedule = ""),
            enabled = true,
            now = 1_000L
        )
        assertTrue(result is SelfDevScheduledTaskTogglePolicy.Result.Updated)
        val updated = (result as SelfDevScheduledTaskTogglePolicy.Result.Updated).task
        assertTrue(updated.enabled)
        assertEquals(0L, updated.nextRunAt)
        assertFalse(SelfDevScheduledTaskTogglePolicy.shouldSchedule(updated, true))
    }

    @Test
    fun `schedule task rejects expired plan on enable`() {
        val result = SelfDevScheduledTaskTogglePolicy.apply(
            task(schedule = "at 2000-01-01 00:00"),
            enabled = true,
            now = 1_700_000_000_000L
        )
        assertTrue(result is SelfDevScheduledTaskTogglePolicy.Result.Error)
    }

    @Test
    fun `schedule task computes next run and schedules`() {
        val result = SelfDevScheduledTaskTogglePolicy.apply(
            task(schedule = "0 8 * * *"),
            enabled = true,
            now = 1_000L
        )
        val updated = (result as SelfDevScheduledTaskTogglePolicy.Result.Updated).task
        assertTrue(updated.enabled)
        assertTrue(updated.nextRunAt > 1_000L)
        assertTrue(SelfDevScheduledTaskTogglePolicy.shouldSchedule(updated, true))
    }

    @Test
    fun `disable keeps last next run and never schedules`() {
        val result = SelfDevScheduledTaskTogglePolicy.apply(
            task(nextRunAt = 9_999L),
            enabled = false,
            now = 1_000L
        )
        val updated = (result as SelfDevScheduledTaskTogglePolicy.Result.Updated).task
        assertFalse(updated.enabled)
        assertEquals(9_999L, updated.nextRunAt)
        assertFalse(SelfDevScheduledTaskTogglePolicy.shouldSchedule(updated, false))
    }
}