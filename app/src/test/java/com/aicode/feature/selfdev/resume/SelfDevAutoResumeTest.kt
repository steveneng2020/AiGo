package com.aicode.feature.selfdev.resume

import android.content.Context
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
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
    private val agentRunManager = mockk<AgentRunManager>(relaxed = true)
    private val providerReadiness = mockk<SelfDevProviderReadiness>()

    private fun store(): SelfDevResumeStore {
        every { context.filesDir } returns tempFolder.root
        return SelfDevResumeStore(context)
    }

    private fun coordinator(store: SelfDevResumeStore): SelfDevAutoResume {
        coEvery { providerReadiness.resolveProviderId(any()) } returns null
        coEvery { providerReadiness.awaitReady(any(), any()) } returns true
        return SelfDevAutoResume(context, store, sessionUseCase, agentRunManager, providerReadiness)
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
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSessionEntity(
            id = "s1", title = "会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace"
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
        coEvery { sessionUseCase.getSessionById("s1") } returns ChatSessionEntity(
            id = "s1", title = "会话", createdAt = 1, updatedAt = 1, workspacePath = "~/workspace",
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
    fun consumeIsAtomicAndClearsFile() {
        val store = store()
        store.arm(checkpoint())
        val first = store.consume()
        assertEquals("s1", first?.sessionId)
        assertNull(store.consume())
    }
}
