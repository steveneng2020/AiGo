package com.aicode.feature.agent.presentation

import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.data.local.dao.SessionCallSummary
import com.aicode.feature.agent.data.local.dao.SubagentCallSummary
import com.aicode.feature.agent.data.local.dao.ToolExecutionRecordDao
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SessionStatsStateHolderTest {
    private val messages = mockk<AgentMessageDao>()
    private val llm = mockk<LlmCallRecordDao>()
    private val tools = mockk<ToolExecutionRecordDao>()
    private val warnings = mutableListOf<String>()
    private val holder = SessionStatsStateHolder(messages, llm, tools) { message, _ -> warnings += message }
    private val summary = SessionCallSummary(
        calls = 8,
        chatCalls = 6,
        compactionCalls = 2,
        inputTokens = 1_000L,
        outputTokens = 250L,
        cachedInputTokens = 400L,
        cacheCreationTokens = 50L,
        errors = 1,
        cancelledCalls = 1,
        avgTtfbMillis = 125.0,
        avgDurationMillis = 800.0,
        retryCount = 2L,
        totalDurationMillis = 6_400L
    )

    @Before
    fun setUp() {
        every { llm.getSessionSummary(any()) } returns flowOf(summary)
        every { llm.getSessionTtfbSamples(any()) } returns flowOf(4)
        every { llm.getSubagentSummary(any()) } returns flowOf(
            SubagentCallSummary(subagentCount = 2, promptTokens = 30, cachedTokens = 12, outputTokens = 8)
        )
        every { llm.getNonIncrementalMissTokens(any()) } returns flowOf(17L)
        coEvery { tools.getSessionToolMillis(any()) } returns 500L
        coEvery { messages.getUserTurnCount(any()) } returns 3
    }

    @Test
    fun `one shot aggregate prefers exact tool duration and counts turns separately`() = runTest {
        every { llm.getSessionSummary("session") } returns flowOf(summary, summary.copy(calls = 9))
        holder.refreshSessionStats("session")

        val stats = holder.sessionStats.value.getValue("session")
        assertEquals(8, stats.calls)
        assertEquals(6, stats.chatCalls)
        assertEquals(2, stats.compactionCalls)
        assertEquals(1_000L, stats.inputTokens)
        assertEquals(250L, stats.outputTokens)
        assertEquals(3, stats.turns)
        assertEquals(4, stats.ttfbSamples)
        assertEquals(500L, stats.toolMillis)
        assertEquals(2, stats.subagentCount)
        assertEquals(30L, stats.subagentPromptTokens)
        assertEquals(12L, stats.subagentCachedTokens)
        assertEquals(8L, stats.subagentOutputTokens)
        assertEquals(17L, stats.nonIncrementalMissTokens)
        verify(exactly = 0) { llm.getSessionToolMillis(any()) }
        assertTrue(warnings.isEmpty())
        assertTrue(holder.sessionStatsLoading.value.isEmpty())
    }

    @Test
    fun `loading tracks concurrent sessions independently through suspended queries`() = runTest {
        val releaseFirst = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        every { llm.getSessionSummary("first") } returns flow {
            releaseFirst.await()
            emit(summary)
        }
        coEvery { tools.getSessionToolMillis("second") } coAnswers {
            releaseSecond.await()
            0L
        }
        every { llm.getSessionToolMillis("second") } returns flowOf(900L)

        val first = launch(start = CoroutineStart.UNDISPATCHED) { holder.refreshSessionStats("first") }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { holder.refreshSessionStats("second") }
        assertEquals(setOf("first", "second"), holder.sessionStatsLoading.value)
        assertTrue(holder.sessionStats.value.isEmpty())

        releaseFirst.complete(Unit)
        first.join()
        assertEquals(setOf("second"), holder.sessionStatsLoading.value)
        assertEquals(setOf("first"), holder.sessionStats.value.keys)

        releaseSecond.complete(Unit)
        second.join()
        assertTrue(holder.sessionStatsLoading.value.isEmpty())
        assertEquals(setOf("first", "second"), holder.sessionStats.value.keys)
        assertEquals(900L, holder.sessionStats.value.getValue("second").toolMillis)
    }

    @Test
    fun `overlapping refreshes for one session stay loading and publish in request order`() = runTest {
        val releaseFirst = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        var summaryCalls = 0
        every { llm.getSessionSummary("session") } answers {
            when (++summaryCalls) {
                1 -> flow {
                    firstStarted.complete(Unit)
                    releaseFirst.await()
                    emit(summary.copy(calls = 8))
                }
                2 -> flow {
                    secondStarted.complete(Unit)
                    releaseSecond.await()
                    emit(summary.copy(calls = 9))
                }
                else -> error("unexpected extra summary query")
            }
        }

        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.refreshSessionStats("session")
        }
        assertTrue(firstStarted.isCompleted)
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.refreshSessionStats("session")
        }
        assertFalse("second query must wait for the session mutex", secondStarted.isCompleted)
        assertEquals(setOf("session"), holder.sessionStatsLoading.value)

        releaseFirst.complete(Unit)
        first.join()
        runCurrent()
        assertTrue(secondStarted.isCompleted)
        assertEquals("first result is published before the queued refresh", 8,
            holder.sessionStats.value.getValue("session").calls)
        assertEquals("first completion must not clear loading for the queued refresh",
            setOf("session"), holder.sessionStatsLoading.value)

        releaseSecond.complete(Unit)
        second.join()
        assertEquals(9, holder.sessionStats.value.getValue("session").calls)
        assertTrue(holder.sessionStatsLoading.value.isEmpty())
    }

    @Test
    fun `cancelling a queued same-session refresh keeps loading until active refresh finishes`() = runTest {
        val releaseFirst = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        every { llm.getSessionSummary("session") } returns flow {
            firstStarted.complete(Unit)
            releaseFirst.await()
            emit(summary)
        }

        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.refreshSessionStats("session")
        }
        assertTrue(firstStarted.isCompleted)
        val queued = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.refreshSessionStats("session")
        }
        assertEquals(setOf("session"), holder.sessionStatsLoading.value)

        queued.cancelAndJoin()
        assertEquals("cancelling one waiter must not clear another refresh's loading",
            setOf("session"), holder.sessionStatsLoading.value)
        assertTrue(holder.sessionStats.value.isEmpty())

        releaseFirst.complete(Unit)
        first.join()
        assertTrue(holder.sessionStatsLoading.value.isEmpty())
        assertEquals(8, holder.sessionStats.value.getValue("session").calls)
    }

    @Test
    fun `auxiliary failures degrade individual fields and tool fallback failure stays silent`() = runTest {
        every { llm.getSessionTtfbSamples("session") } returns flow { error("ttfb unavailable") }
        every { llm.getSubagentSummary("session") } returns flow { error("subagent unavailable") }
        every { llm.getNonIncrementalMissTokens("session") } returns flow { error("miss unavailable") }
        coEvery { tools.getSessionToolMillis("session") } throws IllegalStateException("tool unavailable")
        every { llm.getSessionToolMillis("session") } returns flow { error("fallback unavailable") }
        coEvery { messages.getUserTurnCount("session") } throws IllegalStateException("turns unavailable")

        holder.refreshSessionStats("session")

        val stats = holder.sessionStats.value.getValue("session")
        assertEquals(8, stats.calls)
        assertEquals(0, stats.ttfbSamples)
        assertEquals(0, stats.subagentCount)
        assertEquals(0L, stats.subagentPromptTokens)
        assertEquals(0L, stats.nonIncrementalMissTokens)
        assertEquals(0L, stats.toolMillis)
        assertEquals(0, stats.turns)
        verify(exactly = 1) { llm.getSessionToolMillis("session") }
        assertEquals(5, warnings.size)
        assertTrue(holder.sessionStatsLoading.value.isEmpty())
    }

    @Test
    fun `delayed summary failure preserves prior value and clears loading`() = runTest {
        holder.refreshSessionStats("session")
        val previous = holder.sessionStats.value.getValue("session")
        val release = CompletableDeferred<Unit>()
        every { llm.getSessionSummary("session") } returns flow {
            release.await()
            error("summary unavailable")
        }
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) { holder.refreshSessionStats("session") }
        assertEquals(setOf("session"), holder.sessionStatsLoading.value)
        assertEquals(previous, holder.sessionStats.value["session"])
        release.complete(Unit)
        refresh.join()

        assertEquals(previous, holder.sessionStats.value["session"])
        assertTrue(holder.sessionStatsLoading.value.isEmpty())
        assertEquals(listOf("会话统计 summary 查询失败: session"), warnings)
        verify(exactly = 1) { llm.getSessionTtfbSamples("session") }
    }

    @Test
    fun `cancelling a pending summary clears loading without publishing zeros`() = runTest {
        every { llm.getSessionSummary("session") } returns flow { awaitCancellation() }
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) { holder.refreshSessionStats("session") }
        assertEquals(setOf("session"), holder.sessionStatsLoading.value)
        refresh.cancelAndJoin()
        assertTrue(holder.sessionStatsLoading.value.isEmpty())
        assertTrue(holder.sessionStats.value.isEmpty())
    }
}
