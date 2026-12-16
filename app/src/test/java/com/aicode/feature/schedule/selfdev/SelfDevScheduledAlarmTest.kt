package com.aicode.feature.schedule.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SelfDevScheduledAlarmTest {

    @Test
    fun `alarm request code is stable for same task id`() {
        val id = "task-6a6c2f0e"
        assertEquals(
            SelfDevScheduledTaskScheduler.alarmRequestCode(id),
            SelfDevScheduledTaskScheduler.alarmRequestCode(id)
        )
    }

    @Test
    fun `different task ids map to different request codes`() {
        assertNotEquals(
            SelfDevScheduledTaskScheduler.alarmRequestCode("task-a"),
            SelfDevScheduledTaskScheduler.alarmRequestCode("task-b")
        )
    }

    @Test
    fun `unique work name is stable and scoped to task`() {
        assertEquals("aigo-scheduled-task-task-a", SelfDevScheduledTaskScheduler.uniqueName("task-a"))
    }
}
