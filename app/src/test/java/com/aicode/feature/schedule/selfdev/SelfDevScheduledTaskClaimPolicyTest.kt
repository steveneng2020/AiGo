package com.aicode.feature.schedule.selfdev

import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevScheduledTaskClaimPolicyTest {
    @Test
    fun scheduleTaskAdvancesNextRunWhenClaimed() {
        val task = SelfDevScheduledTask(
            id = "t1", title = "t", prompt = "p", sessionId = "s",
            schedule = "in 30m", createdAt = 0L, nextRunAt = 1000L
        )
        val claimed = SelfDevScheduledTaskClaimPolicy.claimedNextRunAt(task, 1000L)
        assertEquals(1000L + 30 * 60_000L, claimed)
    }

    @Test
    fun completionTaskKeepsNextRun() {
        val task = SelfDevScheduledTask(
            id = "t2", title = "t", prompt = "p", sessionId = "s",
            schedule = "", createdAt = 0L, nextRunAt = 42L,
            triggerKind = SelfDevScheduledTask.TRIGGER_COMPLETION, completionSourceTaskId = "src"
        )
        assertEquals(42L, SelfDevScheduledTaskClaimPolicy.claimedNextRunAt(task, 1000L))
    }
}
