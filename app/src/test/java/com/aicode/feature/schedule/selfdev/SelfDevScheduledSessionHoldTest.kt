package com.aicode.feature.schedule.selfdev

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevScheduledSessionHoldTest {

    private fun task(sessionId: String) = SelfDevScheduledTask(
        id = "task-$sessionId",
        title = "定时任务",
        prompt = "继续",
        sessionId = sessionId,
        schedule = "0 8 * * *",
        createdAt = 1L,
        keepSessionActive = true
    )

    @Test
    fun ensureLoadedCallsBoundLoaderOnce() = runTest {
        val hold = SelfDevScheduledSessionHold()
        var loads = 0
        hold.bindLoader {
            loads++
            hold.update(listOf(task("s1")))
            true
        }

        hold.ensureLoaded()
        hold.ensureLoaded()

        assertEquals(1, loads)
        assertTrue(hold.isHeld("s1"))
    }

    @Test
    fun ensureLoadedWithoutLoaderDoesNotBlockQueries() = runTest {
        val hold = SelfDevScheduledSessionHold()
        hold.bindLoader { false }
        assertFalse(hold.ensureLoaded())
        assertEquals(false, hold.isHeld("s1"))
    }
}