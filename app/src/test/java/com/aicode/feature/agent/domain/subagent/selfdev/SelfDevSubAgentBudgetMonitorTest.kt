package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.data.local.dao.SessionCallSummary
import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevSubAgentBudgetMonitorTest {

    private fun summary(input: Long, output: Long = 0L): SessionCallSummary {
        val value = mockk<SessionCallSummary>(relaxed = true)
        every { value.inputTokens } returns input
        every { value.outputTokens } returns output
        return value
    }

    @Test
    fun resumeBudgetRestartsTokenWatcherWithOriginalLimit() = runBlocking {
        val dao = mockk<LlmCallRecordDao>()
        val bus = SubAgentEventBus()
        val usage = MutableStateFlow(summary(0))
        every { dao.getSessionSummary("sub") } returns usage
        val monitor = SelfDevSubAgentBudgetMonitor(dao, bus)

        monitor.register("sub", "parent", limitTokens = 100, limitMinutes = 5)
        bus.emit(SubAgentEvent("sub", "parent", SubAgentEventType.SPAWNED))
        delay(100)
        bus.emit(SubAgentEvent("sub", "parent", SubAgentEventType.COMPLETED))
        delay(150)

        usage.value = summary(150)
        val stopped = async(start = CoroutineStart.UNDISPATCHED) {
            bus.events.first { it.subSessionId == "sub" && it.type == SubAgentEventType.STOPPED }
        }
        monitor.resumeBudget("sub", "parent", minutes = 5)
        val event = withTimeout(2_000) { stopped.await() }
        assertEquals("token budget exceeded: 150/100", event.detail)
    }
}
