package com.aicode.feature.schedule.selfdev

import android.content.Context
import com.aicode.feature.agent.domain.repository.MessageRepository
import com.aicode.feature.agent.domain.repository.TodoRepository
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.ScheduledTaskAgentPort
import com.aicode.feature.agent.domain.session.SessionSelectionStore
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.tool.ToolRegistry
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfDevScheduledTaskRetryPolicyTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun task(
        retryLimit: Int = 2,
        delay: Int = 30,
        attempt: Int = 0,
        enabled: Boolean = true
    ) = SelfDevScheduledTask(
        id = "task-retry",
        title = "retry",
        prompt = "run",
        sessionId = "session-1",
        schedule = "0 8 * * *",
        createdAt = 1L,
        retryLimit = retryLimit,
        retryDelaySeconds = delay,
        retryAttempt = attempt,
        enabled = enabled
    )

    @Test
    fun normalizeLimitAndDelay_clampsToSafeRange() {
        assertEquals(0, SelfDevScheduledTaskRetryPolicy.normalizeLimit(-1))
        assertEquals(5, SelfDevScheduledTaskRetryPolicy.normalizeLimit(99))
        assertEquals(2, SelfDevScheduledTaskRetryPolicy.normalizeLimit(2))
        assertEquals(60, SelfDevScheduledTaskRetryPolicy.normalizeDelay(0))
        assertEquals(5, SelfDevScheduledTaskRetryPolicy.normalizeDelay(1))
        assertEquals(3600, SelfDevScheduledTaskRetryPolicy.normalizeDelay(99999))
        assertEquals("不重试", SelfDevScheduledTaskRetryPolicy.describe(0, 60))
        assertEquals("最多重试 2 次 · 间隔 30 秒", SelfDevScheduledTaskRetryPolicy.describe(2, 30))
    }

    @Test
    fun nextRetryAt_schedulesOnlyOnFailureWithinLimit() {
        val now = 100_000L
        assertEquals(now + 30_000L, SelfDevScheduledTaskRetryPolicy.nextRetryAt(task(), "failed", now))
        assertEquals(now + 30_000L, SelfDevScheduledTaskRetryPolicy.nextRetryAt(task(), "timeout", now))
        assertNull(SelfDevScheduledTaskRetryPolicy.nextRetryAt(task(), "success", now))
        assertNull(SelfDevScheduledTaskRetryPolicy.nextRetryAt(task(enabled = false), "failed", now))
        assertNull(SelfDevScheduledTaskRetryPolicy.nextRetryAt(task(retryLimit = 0), "failed", now))
        assertNull(SelfDevScheduledTaskRetryPolicy.nextRetryAt(task(attempt = 2), "failed", now))
        assertTrue(SelfDevScheduledTaskRetryPolicy.nextRetryAt(task(attempt = 1), "failed", now) != null)
        assertTrue(SelfDevScheduledTaskRetryPolicy.exhausted(task(attempt = 2), "failed"))
        assertFalse(SelfDevScheduledTaskRetryPolicy.exhausted(task(attempt = 1), "failed"))
        assertFalse(SelfDevScheduledTaskRetryPolicy.exhausted(task(attempt = 2), "success"))
    }

    @Test
    fun runner_failureSchedulesRetryThenExhaustsAndReturnsToNormalSchedule() = runTest {
        val context = mockk<Context>()
        every { context.filesDir } returns tempFolder.root
        val repository = SelfDevScheduledTaskRepository(context, SelfDevScheduledSessionHold())
        val original = SelfDevScheduledTask(
            id = "task-1",
            title = "retry task",
            prompt = "run",
            sessionId = "missing-session",
            schedule = "* * * * *",
            createdAt = 1L,
            retryLimit = 1,
            retryDelaySeconds = 30
        )
        assertTrue(repository.save(original))

        val sessionUseCase = mockk<SessionUseCase>()
        coEvery { sessionUseCase.getSessionById("missing-session") } returns null
        val selectionStore = mockk<SessionSelectionStore>(relaxed = true)
        coEvery { selectionStore.load() } returns (null to null)
        val runner = SelfDevScheduledTaskRunner(
            repository = repository,
            scheduler = mockk(relaxed = true),
            sessionUseCase = sessionUseCase,
            sessionSelectionStore = selectionStore,
            sessionNavigation = mockk(relaxed = true),
            agentRunPort = mockk<ScheduledTaskAgentPort>(relaxed = true),
            runStateStore = AgentRunStateStore(),
            messageRepository = mockk<MessageRepository>(relaxed = true),
            notifier = mockk(relaxed = true),
            toolRegistry = mockk<ToolRegistry>(relaxed = true),
            todoRepository = mockk<TodoRepository>(relaxed = true)
        )

        val before = System.currentTimeMillis()
        assertEquals("failed", runner.runTask(original))
        val firstRetry = repository.get(original.id)!!
        assertTrue(firstRetry.enabled)
        assertEquals(1, firstRetry.retryAttempt)
        assertTrue(firstRetry.nextRunAt >= before + 30_000L)
        assertTrue(firstRetry.nextRunAt <= System.currentTimeMillis() + 31_000L)

        assertEquals("failed", runner.runTask(firstRetry))
        val exhausted = repository.get(original.id)!!
        assertEquals(0, exhausted.retryAttempt)
        assertTrue(exhausted.nextRunAt > System.currentTimeMillis())
        assertEquals(2, exhausted.consecutiveFailures)
    }
}
