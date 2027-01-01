package com.aicode.feature.schedule.selfdev

import android.content.Context
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.repository.MessageRepository
import com.aicode.feature.agent.domain.repository.TodoRepository
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.ScheduledTaskAgentPort
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.tool.ToolRegistry
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfDevScheduledTaskRunnerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun taskDeletedWhileRunningIsNotRecreatedByFinish() = runTest {
        val context = mockk<Context>()
        every { context.filesDir } returns tempFolder.root
        val hold = SelfDevScheduledSessionHold()
        val repository = SelfDevScheduledTaskRepository(context, hold)
        val task = SelfDevScheduledTask(
            id = "task-1",
            title = "task",
            prompt = "run",
            sessionId = "session-1",
            schedule = "0 8 * * *",
            createdAt = 1L
        )
        assertTrue(repository.save(task))

        val sessionUseCase = mockk<SessionUseCase>()
        val session = ChatSession(
            id = task.sessionId,
            title = "session",
            createdAt = 1L,
            updatedAt = 1L,
            workspacePath = "/workspace"
        )
        coEvery { sessionUseCase.getSessionById(task.sessionId) } returns session
        val agentRunStateStore = AgentRunStateStore()
        val agentRunPort = mockk<ScheduledTaskAgentPort>()
        every { agentRunPort.enqueueScheduledTask(any(), any(), any()) } answers {
            runBlocking { repository.delete(task.id) }
            agentRunStateStore.finished(task.sessionId, "success", null)
        }
        every { agentRunPort.isSessionRunning(task.sessionId) } returns false

        val scheduler = mockk<SelfDevScheduledTaskScheduler>(relaxed = true)
        val runner = SelfDevScheduledTaskRunner(
            repository = repository,
            scheduler = scheduler,
            sessionUseCase = sessionUseCase,
            sessionSelectionStore = mockk(relaxed = true),
            sessionNavigation = mockk(relaxed = true),
            agentRunPort = agentRunPort,
            runStateStore = agentRunStateStore,
            messageRepository = mockk<MessageRepository> {
                coEvery { getMessagesBySessionOnce(task.sessionId) } returns emptyList()
            },
            notifier = mockk(relaxed = true),
            toolRegistry = mockk<ToolRegistry>(),
            todoRepository = mockk<TodoRepository>()
        )

        assertEquals("failed", runner.runTask(task))
        assertEquals(emptyList<SelfDevScheduledTask>(), repository.load())
        verify(exactly = 1) { scheduler.reconcile(task.id) }
    }
}
