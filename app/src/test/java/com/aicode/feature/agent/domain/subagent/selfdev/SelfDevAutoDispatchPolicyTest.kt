package com.aicode.feature.agent.domain.subagent.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevAutoDispatchPolicyTest {

    @Test
    fun `effective limit is minimum of subagent cap and provider cap`() {
        assertEquals(20, SelfDevAutoDispatchPolicy.effectiveLimit(20, null))
        assertEquals(20, SelfDevAutoDispatchPolicy.effectiveLimit(20, 0))
        assertEquals(4, SelfDevAutoDispatchPolicy.effectiveLimit(20, 4))
        assertEquals(8, SelfDevAutoDispatchPolicy.effectiveLimit(8, 20))
        assertEquals(1, SelfDevAutoDispatchPolicy.effectiveLimit(0, null))
    }

    @Test
    fun `batch limit never exceeds independent task count`() {
        assertEquals(0, SelfDevAutoDispatchPolicy.batchLimit(0, 20, 8))
        assertEquals(2, SelfDevAutoDispatchPolicy.batchLimit(2, 20, 8))
        assertEquals(4, SelfDevAutoDispatchPolicy.batchLimit(10, 20, 4))
        assertEquals(8, SelfDevAutoDispatchPolicy.batchLimit(10, 8, null))
    }

    @Test
    fun `status is shown only while subagents run or queue`() {
        assertFalse(SelfDevAutoDispatchPolicy.shouldShowStatus(0, 0))
        assertTrue(SelfDevAutoDispatchPolicy.shouldShowStatus(1, 0))
        assertTrue(SelfDevAutoDispatchPolicy.shouldShowStatus(0, 1))
    }

    @Test
    fun `state reports capacity separately from real active and queued work`() {
        val state = SelfDevAutoDispatchPolicy.state(1, 2, 0, 20, null)
        assertEquals(20, state.effectiveConcurrency)
        assertEquals(1, state.activeSubagents)
        assertEquals(2, state.pendingTasks)
        assertEquals(0, state.queuedTasks)
        assertEquals(20, state.configuredLimit)
        assertEquals(null, state.providerLimit)
    }
}
