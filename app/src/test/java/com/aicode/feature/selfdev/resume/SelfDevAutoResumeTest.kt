package com.aicode.feature.selfdev.resume

import android.content.Context
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.session.SessionSelectionStore
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.presentation.run.AgentRunManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfDevAutoResumeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context = mockk<Context>()
    private val sessionUseCase = mockk<SessionUseCase>()
    private val sessionSelectionStore = mockk<SessionSelectionStore>()
    private val agentRunManager = mockk<AgentRunManager>(relaxed = true)
    private val providerReadiness = mockk<SelfDevProviderReadiness>()

    private fun store(): SelfDevResumeStore {
        every { context.filesDir } returns tempFolder.root
        return SelfDevResumeStore(context)
    }

    private fun coordinator(store: SelfDevResumeStore): SelfDevAutoResume {
        coEvery { providerReadiness.resolveProviderId(any()) } returns null
        coEvery { providerReadiness.awaitReady(any(), any()) } returns true
        coEvery { sessionSelectionStore.load() } returns (null to null)
        return SelfDevAutoResume(context, store, sessionUseCase, sessionSelectionStore, agentRunManager, providerReadiness)
    }

    private fun checkpoint(
        sessionId: String = "s1",
        expected: Long = 100L,
        expiresAt: Long = Long.MAX_VALUE,
        attempts: Int = 0
    ) = SelfDevResumeCheckpoint(
        sessionId = sessionId,
        prompt = "继续验收新包",
        expectedVersionCode = expected,
        createdAt = 1_000L,
        expiresAt = expiresAt,
        attempts = attempts
    )

    @Test
    fun consumesAndEnqueuesWhenVersionReached() = runBlocking {
        val store = store()
        store.arm(checkpoint())
        every { agentRunManager.enqueueAgentRequest(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Unit
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSession(
            id = "s1", title = "AiGo会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        resume.versionCodeProvider = { 100L }

        assertTrue(resume.tryResume(now = 2_000L))
        assertNull(store.peek())
        verify(exactly = 1) {
            agentRunManager.enqueueAgentRequest(
                request = "继续验收新包",
                projectRoot = "~/workspace",
                targetSessionId = "s1",
                isAutoTrigger = true,
                persistUserMessage = true
            )
        }
    }

    @Test
    fun keepsCheckpointWhenVersionNotYetUpdated() = runBlocking {
        val store = store()
        store.arm(checkpoint(expected = 101L))
        val resume = coordinator(store)
        resume.versionCodeProvider = { 100L }

        assertFalse(resume.tryResume(now = 2_000L))
        assertEquals(101L, store.peek()?.expectedVersionCode)
    }

    @Test
    fun clearsExpiredCheckpoint() = runBlocking {
        val store = store()
        store.arm(checkpoint(expiresAt = 5_000L))
        val resume = coordinator(store)
        resume.versionCodeProvider = { 100L }

        assertFalse(resume.tryResume(now = 6_000L))
        assertNull(store.peek())
    }

    @Test
    fun waitsForProviderReadinessBeforeEnqueue() = runBlocking {
        val store = store()
        store.arm(checkpoint())
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSession(
            id = "s1", title = "AiGo会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace",
            providerId = "plugin:jieapi.magpie-gateway:magpie"
        )
        val resume = coordinator(store)
        resume.versionCodeProvider = { 100L }
        coEvery { providerReadiness.resolveProviderId(any()) } returns "plugin:jieapi.magpie-gateway:magpie"
        coEvery { providerReadiness.awaitReady(any(), any()) } returns false

        assertFalse(resume.tryResume(now = 2_000L, providerWaitMs = 0L))
        assertEquals(100L, store.peek()?.expectedVersionCode)
        verify(exactly = 0) { agentRunManager.enqueueAgentRequest(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun prefersLaunchSnapshotOverCheckpointAndLiveSelection() = runBlocking {
        val store = store()
        store.arm(checkpoint(sessionId = "s1"))
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSession(
            id = "s1", title = "AiGo原会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
        )
        coEvery { sessionUseCase.getSessionById("s2") } returns ChatSession(
            id = "s2", title = "AiGo最近选中", createdAt = 1, updatedAt = 2, workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        coEvery { sessionSelectionStore.load() } returns ("s1" to "~/workspace")
        resume.launchSelectionLoader = { "s2" }
        resume.versionCodeProvider = { 100L }

        assertTrue(resume.tryResume(now = 2_000L))
        assertNull(store.peek())
        verify(exactly = 1) {
            agentRunManager.enqueueAgentRequest(
                request = "继续验收新包",
                projectRoot = "~/workspace",
                targetSessionId = "s2",
                isAutoTrigger = true,
                persistUserMessage = true
            )
        }
    }

    @Test
    fun fallsBackToCheckpointWhenLaunchSnapshotUnavailable() = runBlocking {
        val store = store()
        store.arm(checkpoint(sessionId = "s1"))
        coEvery { sessionUseCase.getSessionById("s2") } returns null
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSession(
            id = "s1", title = "AiGo原会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        coEvery { sessionSelectionStore.load() } returns ("s2" to "~/workspace")
        resume.launchSelectionLoader = { "s2" }
        resume.versionCodeProvider = { 100L }

        assertTrue(resume.tryResume(now = 2_000L))
        assertNull(store.peek())
        verify(exactly = 1) {
            agentRunManager.enqueueAgentRequest(
                request = "继续验收新包",
                projectRoot = "~/workspace",
                targetSessionId = "s1",
                isAutoTrigger = true,
                persistUserMessage = true
            )
        }
    }

    @Test
    fun fallsBackToCheckpointWhenLaunchSnapshotArchived() = runBlocking {
        val store = store()
        store.arm(checkpoint(sessionId = "s1"))
        coEvery { sessionUseCase.getSessionById("s2") } returns ChatSession(
            id = "s2", title = "AiGo已归档", createdAt = 1, updatedAt = 1,
            workspacePath = "~/workspace", archivedAt = 123L
        )
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSession(
            id = "s1", title = "AiGo原会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        resume.launchSelectionLoader = { "s2" }
        resume.versionCodeProvider = { 100L }

        assertTrue(resume.tryResume(now = 2_000L))
        assertNull(store.peek())
        verify(exactly = 1) {
            agentRunManager.enqueueAgentRequest(
                request = "继续验收新包",
                projectRoot = "~/workspace",
                targetSessionId = "s1",
                isAutoTrigger = true,
                persistUserMessage = true
            )
        }
    }

    @Test
    fun fallsBackToCheckpointWhenLaunchSnapshotNotDevRelated() = runBlocking {
        val store = store()
        store.arm(checkpoint(sessionId = "s1"))
        coEvery { sessionUseCase.getSessionById("s2") } returns ChatSession(
            id = "s2", title = "普通会话", createdAt = 1, updatedAt = 1, workspacePath = "/tmp/other"
        )
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSession(
            id = "s1", title = "AiGo原会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        resume.launchSelectionLoader = { "s2" }
        resume.versionCodeProvider = { 100L }

        assertTrue(resume.tryResume(now = 2_000L))
        assertNull(store.peek())
        verify(exactly = 1) {
            agentRunManager.enqueueAgentRequest(
                request = "继续验收新包",
                projectRoot = "~/workspace",
                targetSessionId = "s1",
                isAutoTrigger = true,
                persistUserMessage = true
            )
        }
    }

    @Test
    fun launchSnapshotIsReadOnlyOnceAcrossPolls() = runBlocking {
        val store = store()
        store.arm(checkpoint(sessionId = "s1"))
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSession(
            id = "s1", title = "AiGo会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        var reads = 0
        resume.launchSelectionLoader = {
            reads++
            "s1"
        }
        resume.versionCodeProvider = { 100L }
        coEvery { providerReadiness.awaitReady(any(), any()) } returns false

        assertFalse(resume.tryResume(now = 2_000L, providerWaitMs = 0L))
        coEvery { providerReadiness.awaitReady(any(), any()) } returns true

        assertTrue(resume.tryResume(now = 4_000L))
        assertEquals(1, reads)
    }

    @Test
    fun devRelatedWhenTitleStartsWithAiGoEvenWithOrdinaryWorkspace() {
        val session = ChatSession(
            id = "s1", title = "AiGo测试", createdAt = 1, updatedAt = 1, workspacePath = "/tmp/other"
        )
        assertTrue(coordinator(store()).isDevRelatedSession(session))
    }

    @Test
    fun devRelatedWhenWorkspaceContainsAiGoDevEvenWithOrdinaryTitle() {
        val session = ChatSession(
            id = "s1", title = "普通会话", createdAt = 1, updatedAt = 1, workspacePath = "/data/AiGo开发/app"
        )
        assertTrue(coordinator(store()).isDevRelatedSession(session))
    }

    @Test
    fun devRelatedWhenWorkspaceContainsCodeRepo() {
        val session = ChatSession(
            id = "s1", title = "普通会话", createdAt = 1, updatedAt = 1, workspacePath = "/root/workspace/代码仓库"
        )
        assertTrue(coordinator(store()).isDevRelatedSession(session))
    }

    @Test
    fun notDevRelatedWhenNeitherTitleNorWorkspaceMatches() {
        val session = ChatSession(
            id = "s1", title = "普通会话", createdAt = 1, updatedAt = 1, workspacePath = "/tmp/other"
        )
        assertFalse(coordinator(store()).isDevRelatedSession(session))
    }

    @Test
    fun fallsBackToSelectedActiveSessionWhenCheckpointSessionArchived() = runBlocking {
        val store = store()
        store.arm(checkpoint(sessionId = "archived"))
        coEvery { sessionUseCase.getSessionById("archived") } returns ChatSession(
            id = "archived", title = "AiGo已归档旧会话", createdAt = 1, updatedAt = 1,
            workspacePath = "~/workspace", archivedAt = 123L
        )
        coEvery { sessionUseCase.getSessionById("s2") } returns ChatSession(
            id = "s2", title = "AiGo当前会话", createdAt = 1, updatedAt = 2,
            workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        coEvery { sessionSelectionStore.load() } returns ("s2" to "~/workspace")
        resume.launchSelectionLoader = { null }
        resume.versionCodeProvider = { 100L }

        assertTrue(resume.tryResume(now = 2_000L))
        assertNull(store.peek())
        verify(exactly = 1) {
            agentRunManager.enqueueAgentRequest(
                request = "继续验收新包",
                projectRoot = "~/workspace",
                targetSessionId = "s2",
                isAutoTrigger = true,
                persistUserMessage = true
            )
        }
    }

    @Test
    fun fallsBackToLastSelectedSessionWhenCheckpointSessionMissing() = runBlocking {
        val store = store()
        store.arm(checkpoint(sessionId = "deleted-session"))
        coEvery { sessionUseCase.getSessionById("deleted-session") } returns null
        coEvery { sessionUseCase.getSessionById("s2") } returns ChatSession(
            id = "s2", title = "AiGo当前会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
        )
        val resume = coordinator(store)
        coEvery { sessionSelectionStore.load() } returns ("s2" to "~/workspace")
        resume.launchSelectionLoader = { null }
        resume.versionCodeProvider = { 100L }

        assertTrue(resume.tryResume(now = 2_000L))
        assertNull(store.peek())
        verify(exactly = 1) {
            agentRunManager.enqueueAgentRequest(
                request = "继续验收新包",
                projectRoot = "~/workspace",
                targetSessionId = "s2",
                isAutoTrigger = true,
                persistUserMessage = true
            )
        }
    }

    @Test
    fun consumeIsAtomicAndClearsFile() {
        val store = store()
        store.arm(checkpoint())
        val first = store.consume()
        assertEquals("s1", first?.sessionId)
        assertNull(store.consume())
    }
}
