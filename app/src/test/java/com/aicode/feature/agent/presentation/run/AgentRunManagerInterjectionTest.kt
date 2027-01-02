package com.aicode.feature.agent.presentation.run

import android.content.Context
import android.os.PowerManager
import com.aicode.R
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.execution.domain.ExecutionBackend
import com.aicode.feature.execution.domain.ExecutionBackendRegistry
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.notification.AgentNotificationCenter
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.MessagePersistenceUseCase
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.workflow.AgentEvent
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.agent.domain.workflow.AgentWorkflow
import com.aicode.feature.agent.domain.workflow.AgentWorkflowRegistry
import com.aicode.feature.agent.domain.workflow.SessionRef
import com.aicode.feature.agent.domain.workflow.TurnPersistence
import com.aicode.feature.agent.domain.workflow.TurnAttachment
import com.aicode.feature.agent.domain.workflow.WorkflowTurnContext
import com.aicode.feature.agent.domain.model.AgentAttachment
import com.aicode.feature.agent.domain.model.MessageRole
import com.aicode.core.workspace.model.Workspace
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
        coEvery {
            persistence.persist(sid, MessageRole.ASSISTANT, partial, id = "reply", isError = true)
        } coAnswers {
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
        val session = ChatSession(
            id = sid, title = "测试", workspacePath = workspace.path, createdAt = 1L, updatedAt = 1L,
            providerId = "provider", model = "model"
        )
        val power = mockk<PowerManager>(relaxed = true)
        coEvery { persistence.buildHistory(sid, any()) } returns emptyList()
        val workflowRegistry = AgentWorkflowRegistry(workflow)
        val sessionUseCase = mockk<SessionUseCase>(relaxed = true) {
            coEvery { getSessionById(sid) } returns session
            coEvery { deriveTitle(any()) } returns "测试"
        }
        val runContext = RunContext(backend, workspace, null)
        val runContextResolver = mockk<RunContextResolver>(relaxed = true) {
            coEvery { resolve(sid) } returns runContext
        }
        val turnContextFactory = mockk<TurnContextFactory> {
            every { roomPersistence(any()) } returns mockk(relaxed = true)
            every { forTitle(any(), any(), any(), any()) } returns AgentContext(
                currentFile = null,
                selectedCode = null,
                projectRoot = workspace.path,
                language = null
            )
            coEvery {
                forRoomTurn(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } coAnswers {
                val sessionId = arg<String>(0)
                val runId = arg<String>(1)
                val history = arg<List<AgentMessage>>(4)
                val request = arg<String>(5)
                val initialRequestId = arg<String?>(7)
                val currentFile = arg<String?>(8)
                val selectedCode = arg<String?>(9)
                val workspacePath = arg<String>(10)
                val inputImages = arg<List<AgentImage>>(12)
                val inputAttachments = arg<List<AgentAttachment>>(13)
                val persistencePort = arg<TurnPersistence>(14)
                PreparedTurnContext(
                    context = AgentContext(
                        currentFile = currentFile,
                        selectedCode = selectedCode,
                        projectRoot = workspacePath,
                        language = null,
                        history = history,
                        inputImages = inputImages,
                        sessionId = sessionId,
                        initialRequestId = initialRequestId,
                        turn = WorkflowTurnContext(
                            runId = runId,
                            sessionRef = SessionRef.Room(sessionId),
                            providerId = session.providerId,
                            model = session.model,
                            workflowState = session.workflowState,
                            permissionMode = AgentMode.BUILD,
                            persistence = persistencePort,
                            backend = backend,
                            rawUserRequest = request,
                            attachments = inputAttachments.map {
                                TurnAttachment(it.fileName, it.containerPath, it.localPath, it.mimeType, it.sizeBytes, it.isImage)
                            }
                        )
                    ),
                    tools = emptyList()
                )
            }
        }
        val roomTurnPreparer = RoomTurnPreparer(
            sessionUseCase = sessionUseCase,
            messagePersistenceUseCase = persistence,
            checkpointManager = mockk(relaxed = true),
            agentNotificationCenter = AgentNotificationCenter(),
            workflowRegistry = workflowRegistry,
            turnContextFactory = turnContextFactory
        )
        return AgentRunManager(
            workflowRegistry = workflowRegistry,
            messageRepository = mockk(relaxed = true),
            chatSessionRepository = mockk(relaxed = true),
            toolPermissionManager = mockk { every { pendingChatForSession(sid) } returns null },
            sessionUseCase = sessionUseCase,
            messagePersistenceUseCase = persistence,
            slashCommandRegistry = mockk(relaxed = true),
            agentChatRequestBus = mockk(relaxed = true),
            agentRunStateStore = AgentRunStateStore(),
            terminalSessionProvider = mockk(relaxed = true),
            generalSettingsRepository = mockk(relaxed = true),
            subAgentEventBus = mockk(relaxed = true) {
                every { activeSubSessionIds } returns MutableStateFlow(emptySet())
            },
            agentNotificationCenter = AgentNotificationCenter(),
            observationEvents = mockk(relaxed = true),
            runNotifier = mockk(relaxed = true),
            runKeepalive = mockk(relaxed = true),
            runContextResolver = runContextResolver,
            turnContextFactory = turnContextFactory,
            llmCallUsageStore = mockk(relaxed = true),
            roomTurnPreparer = roomTurnPreparer,
            stoppedRunPersistence = StoppedRunPersistence(persistence),
            chatSessionDao = mockk(relaxed = true),
            todoReminderStore = mockk(relaxed = true),
            handoffTrigger = mockk(relaxed = true),
            handoffSettings = mockk(relaxed = true),
            selfDevSubAgentFailover = mockk(relaxed = true),
            selfDevQueuedRequestStore = mockk(relaxed = true),
            selfDevProviderReadiness = mockk(relaxed = true),
            context = mockk(relaxed = true) {
                every { getSystemService(Context.POWER_SERVICE) } returns power
                every { getString(R.string.agent_interrupted_by_interjection) } returns "插话中断"
            }
        )
    }
}
