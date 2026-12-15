package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSubAgentWriteLeaseTest {

    private fun spawn(bus: SubAgentEventBus, id: String, parent: String = "parent") {
        bus.emit(SubAgentEvent(subSessionId = id, parentSessionId = parent, type = SubAgentEventType.SPAWNED))
    }

    @Test
    fun secondSubagentIsBlockedUntilLeaseReleased() {
        val bus = SubAgentEventBus()
        val lease = SelfDevSubAgentWriteLease(bus)
        spawn(bus, "a")
        spawn(bus, "b")
        val path = "~/workspace/shared.txt"

        assertTrue(lease.acquire("a", path, now = 1_000).granted)
        val conflict = lease.acquire("b", path, now = 1_000)
        assertFalse(conflict.granted)
        assertEquals("a", conflict.holderSessionId)

        assertTrue(lease.acquire("a", path, now = 2_000).granted)
        lease.release("a")
        assertTrue(lease.acquire("b", path, now = 2_000).granted)
    }

    @Test
    fun mainSessionIsNotBlockedAndDoesNotOverwriteLease() {
        val bus = SubAgentEventBus()
        val lease = SelfDevSubAgentWriteLease(bus)
        spawn(bus, "a")
        spawn(bus, "b")
        val path = "~/workspace/main.txt"

        assertTrue(lease.acquire("a", path, now = 1_000).granted)
        assertTrue(lease.acquire("main-session", path, now = 1_000).granted)
        assertEquals("a", lease.holderOf(path, now = 1_000))
        assertFalse(lease.acquire("b", path, now = 1_000).granted)
    }

    @Test
    fun expiredLeaseCanBeTakenByAnotherSubagent() {
        val bus = SubAgentEventBus()
        val lease = SelfDevSubAgentWriteLease(bus)
        spawn(bus, "a")
        spawn(bus, "b")
        val path = "~/workspace/expired.txt"

        assertTrue(lease.acquire("a", path, now = 1_000).granted)
        assertFalse(lease.acquire("b", path, now = 1_000 + SelfDevSubAgentWriteLease.LEASE_TTL_MS - 1).granted)
        assertTrue(lease.acquire("b", path, now = 1_000 + SelfDevSubAgentWriteLease.LEASE_TTL_MS + 1).granted)
        assertEquals("b", lease.holderOf(path, now = 1_000 + SelfDevSubAgentWriteLease.LEASE_TTL_MS + 2))
    }

    @Test
    fun differentPathsAreIndependent() {
        val bus = SubAgentEventBus()
        val lease = SelfDevSubAgentWriteLease(bus)
        spawn(bus, "a")
        spawn(bus, "b")
        assertTrue(lease.acquire("a", "~/workspace/a.txt", now = 1_000).granted)
        assertTrue(lease.acquire("b", "~/workspace/b.txt", now = 1_000).granted)
        assertNull(lease.holderOf("~/workspace/c.txt", now = 1_000))
    }
}
