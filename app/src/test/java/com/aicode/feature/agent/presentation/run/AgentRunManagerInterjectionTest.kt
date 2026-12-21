package com.aicode.feature.agent.presentation.run

import android.content.Context
import android.os.PowerManager
import com.aicode.R
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.agent.domain.container.ExecutionBackend
import com.aicode.feature.agent.domain.container.ExecutionBackendRegistry
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.notification.AgentNotificationCenter
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.MessagePersistenceUseCase
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.workflow.AgentEvent
import com.aicode.feature.agent.domain.workflow.AgentWorkflow
import com.aicode.feature.agent.domain.workflow.AgentWorkflowRegistry
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.workspace.domain.model.Workspace
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class AgentRunManagerInterjectionTest {
    private val sid = "chat"
    private val workflow = mockk<AgentWorkflow>(relaxed = true)
    private val persistence = mockk<MessagePersistenceUseCase>(relaxed = true)
    private val images = listOf(AgentImage("image/png", "YWJj"))
    private val files = listOf(
        AgentAttachment("a.png", "/a.png", "a.png", "image/png", 3, true),
        AgentAttachment("b.txt", "/b.txt", "b.txt", "text/plain", 4, false)
    )

    @Test
    fun `旧轮退出和部分回复落库后优先执行插话 再消费普通队列`() = runBlocking {
        val manager = createManager()
        val partial = "写到一半\n\n插话中断"
        val history = CopyOnWriteArrayList<AgentMessage>()
        val ready = CompletableDeferred<Unit>()
        val allowPersist = CompletableDeferred<Unit>()
        val turns = Channel<Pair<String, AgentContext>>(Channel.UNLIMITED)
        coEvery { persistence.buildHistory(sid, any()) } coAnswers { history.toList() }
        coEvery { persistence.persist(sid, MessageRole.ASSISTANT, partial, id = "reply") } coAnswers {
            allowPersist.await()
            history.add(AgentMessage.AssistantMessage(content = partial))
            Unit
        }
        coEvery {
            persistence.persist(sid, MessageRole.USER, "看图", id = any(), attachments = files, isUserInterjection = any())
        } coAnswers {
            history.add(AgentMessage.UserMessage(content = "看图"))
            Unit
        }
        every { workflow.executeEvents(any(), any(), any()) } answers {
            val request = firstArg<String>()
            val input = secondArg<AgentContext>()
            flow {
                if (request == "旧轮") {
                    emit(AgentEvent.AssistantDelta("写到一半", "reply"))
                    ready.complete(Unit)
                    awaitCancellation()
                } else {
                    turns.send(request to input)
                }
            }
        }
        try {
            withTimeout(8_000) {
                val old = requireNotNull(manager.executeAgentRequestStream("旧轮", targetSessionId = sid))
                ready.await()
                manager.enqueueAgentRequest("普通", targetSessionId = sid)
                val id = queueWithAttachments(manager)
                manager.interjectQueuedRequest(sid, id)
                manager.interjectQueuedRequest(sid, id)
                old.join()
                allowPersist.complete(Unit)
                val (request, input) = turns.receive()
                assertEquals("看图\n/b.txt", request)
                assertEquals(listOf(partial), input.history.map { (it as AgentMessage.AssistantMessage).content })
                assertEquals(images, input.inputImages)
                assertEquals("Main.kt", input.currentFile)
                assertEquals("selected", input.selectedCode)
                assertEquals("看图", input.turn?.rawUserRequest)
                assertEquals(files.map { it.fileName }, input.turn?.attachments?.map { it.fileName })
                val (next, nextInput) = turns.receive()
                assertEquals("普通", next)
                assertEquals(listOf("看图"), nextInput.history.filterIsInstance<AgentMessage.UserMessage>().map { it.content })
                withTimeout(1_000) {
                    manager.queuedRequests.first { it[sid].isNullOrEmpty() }
                }
                coVerify(exactly = 1) {
                    persistence.persist(sid, MessageRole.USER, "看图", id = any(), attachments = files, isUserInterjection = true)
                }
            }
        } finally {
            allowPersist.complete(Unit)
            manager.stopAllAgentsAndJoin()
        }
    }

    @Test
    fun `旧轮已取消尚未退出时插话仍能带附件重试`() = runBlocking {
        val manager = createManager()
        val ready = CompletableDeferred<Unit>()
        val exit = CompletableDeferred<Unit>()
        val started = CompletableDeferred<AgentContext>()
        every { workflow.executeEvents(any(), any(), any()) } answers {
            val request = firstArg<String>()
            val input = secondArg<AgentContext>()
            flow<AgentEvent> {
                if (request == "旧轮") {
                    ready.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { exit.await() }
                    }
                } else {
                    started.complete(input)
                }
            }
        }
        try {
            withTimeout(8_000) {
                manager.enqueueAgentRequest("旧轮", targetSessionId = sid)
                ready.await()
                manager.stopAgentSession(sid)
                manager.interjectQueuedRequest(sid, queueWithAttachments(manager))
                exit.complete(Unit)
                assertEquals(images, started.await().inputImages)
                coVerify(exactly = 1) {
                    persistence.persist(sid, MessageRole.USER, "看图", id = any(), attachments = files, isUserInterjection = true)
                }
            }
        } finally {
            exit.complete(Unit)
            manager.stopAllAgentsAndJoin()
        }
    }

    private fun queueWithAttachments(manager: AgentRunManager): String {
        manager.enqueueAgentRequest(
            request = "看图", modelRequest = "看图\n/b.txt", currentFile = "Main.kt", selectedCode = "selected",
            inputImages = images, inputAttachments = files, targetSessionId = sid
        )
        return manager.queuedRequests.value.getValue(sid).last().id
    }

    private fun createManager(): AgentRunManager {
        val backend = mockk<ExecutionBackend>(relaxed = true) {
            every { id } returns ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID
            every { instanceId } returns ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID
        }
        val workspace = Workspace("test", "/test", id = "test", backendId = backend.id, instanceId = backend.instanceId)
        val session = ChatSessionEntity(
            id = sid, title = "测试", workspacePath = workspace.path, createdAt = 1L, updatedAt = 1L,
            providerId = "provider", model = "model"
        )
        val power = mockk<PowerManager>(relaxed = true)
        coEvery { persistence.buildHistory(sid, any()) } returns emptyList()
        return AgentRunManager(
            workflowRegistry = AgentWorkflowRegistry(workflow),
            toolRegistry = mockk { every { getAvailableTools() } returns emptyList() },
            agentMessageDao = mockk(relaxed = true), chatSessionDao = mockk(relaxed = true),
            todoReminderStore = mockk(relaxed = true), handoffTrigger = mockk(relaxed = true),
            handoffSettings = mockk(relaxed = true), llmCallRecordDao = mockk(relaxed = true),
            aiProviderRepository = mockk(relaxed = true), modelCostCalculator = mockk(relaxed = true),
            toolPermissionManager = mockk { every { pendingChatForSession(sid) } returns null },
            askUserQuestionManager = mockk(relaxed = true), containerEngine = mockk(relaxed = true),
            executionBackendRegistry = mockk(relaxed = true) { every { currentBackend() } returns backend },
            sessionUseCase = mockk(relaxed = true) { coEvery { getSessionById(sid) } returns session },
            messagePersistenceUseCase = persistence, checkpointManager = mockk(relaxed = true),
            slashCommandRegistry = mockk(relaxed = true), defaultModelSettingsRepository = mockk(relaxed = true),
            agentChatRequestBus = mockk(relaxed = true), agentRunStateStore = AgentRunStateStore(),
            planApprovalManager = mockk(relaxed = true), terminalSessionManager = mockk(relaxed = true),
            terminalSessionProvider = mockk(relaxed = true), agentSoundSettings = mockk(relaxed = true),
            generalSettingsRepository = mockk(relaxed = true), keepaliveSettings = mockk(relaxed = true),
            liveNotificationSettings = mockk(relaxed = true), agentLiveNotificationManager = mockk(relaxed = true),
            approvalNotificationSettings = mockk(relaxed = true), agentApprovalNotificationManager = mockk(relaxed = true),
            subAgentEventBus = mockk(relaxed = true) {
                every { activeSubSessionIds } returns MutableStateFlow(emptySet())
            }, selfDevSubAgentFailover = mockk(relaxed = true), agentNotificationCenter = AgentNotificationCenter(),
            agentDefinitionRepository = mockk(relaxed = true), pluginObservations = mockk(relaxed = true),
            workspaceRepository = mockk {
                coEvery { resolveLegacyRunWorkspace(workspace.path) } returns workspace
                every { bindBrowserWorkspace(any()) } returns null
            },
            rootSettings = mockk(relaxed = true),
            selfDevQueuedRequestStore = mockk(relaxed = true),
            selfDevProviderReadiness = mockk(relaxed = true),
            context = mockk(relaxed = true) {
                every { getSystemService(Context.POWER_SERVICE) } returns power
                every { getString(R.string.agent_interrupted_by_interjection) } returns "插话中断"
            }
        )
    }
}
