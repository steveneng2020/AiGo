package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSubAgentResumeLifecycleTest {

    private val bus = SubAgentEventBus()
    private val budgetMonitor = mockk<SelfDevSubAgentBudgetMonitor>(relaxed = true)
    private val lifecycle = SelfDevSubAgentResumeLifecycle(bus, budgetMonitor)

    @Test
    fun `resume registers active state and consumes reserved slot`() {
        assertEquals(
            SelfDevSubAgentResumeLifecycle.Result.STARTED,
            lifecycle.resume("parent", "sub", "继续", minutes = 0, limit = 1)
        )
        assertTrue(bus.activeSubSessionIds.value.contains("sub"))
        assertEquals(1, bus.activeCount("parent"))

        bus.emit(SubAgentEvent("sub", "parent", SubAgentEventType.COMPLETED))
        assertFalse(bus.activeSubSessionIds.value.contains("sub"))
        assertEquals(0, bus.activeCount("parent"))
    }

    @Test
    fun `resume rejects already running subagent`() {
        bus.emit(SubAgentEvent("sub", "parent", SubAgentEventType.SPAWNED))
        assertEquals(
            SelfDevSubAgentResumeLifecycle.Result.ALREADY_RUNNING,
            lifecycle.resume("parent", "sub", "继续", minutes = 0, limit = 1)
        )
    }

    @Test
    fun `resume rejects when parent has no free slot`() {
        bus.emit(SubAgentEvent("sub-1", "parent", SubAgentEventType.SPAWNED))
        assertEquals(
            SelfDevSubAgentResumeLifecycle.Result.NO_SLOT,
            lifecycle.resume("parent", "sub-2", "继续", minutes = 0, limit = 1)
        )
        assertFalse(bus.activeSubSessionIds.value.contains("sub-2"))
    }

    @Test
    fun `resume extends budget before spawning`() {
        lifecycle.resume("parent", "sub", "继续", minutes = 5, limit = 2)
        verify(exactly = 1) { budgetMonitor.resumeBudget("sub", "parent", 5) }
        assertTrue(bus.activeSubSessionIds.value.contains("sub"))
    }
}