package com.aicode.feature.selfdev.provider

import com.aicode.feature.plugin.runtime.PluginHookDispatcher
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ProviderType
import com.aicode.feature.agent.domain.repository.AIProviderRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevLocalProviderGuardTest {

    private val repository = mockk<AIProviderRepository>()
    private val dispatcher = mockk<PluginHookDispatcher>()
    private val guard = SelfDevLocalProviderGuard(repository, dispatcher)

    private fun provider(
        id: String = "plugin:jieapi.magpie-gateway:magpie",
        baseUrl: String = "http://127.0.0.1:3425/v1",
        enabled: Boolean = true
    ) = AIProviderConfig(
        id = id, name = "p", type = ProviderType.OPENAI, apiKey = "k",
        baseUrl = baseUrl, defaultModel = "m", isEnabled = enabled
    )

    @Test
    fun ensureReady_skipsNonPluginProvider() = runBlocking {
        var probed = false
        guard.probe = { _, _ -> probed = true; false }
        assertTrue(guard.ensureReady("openai-official"))
        assertFalse(probed)
        coVerify(exactly = 0) { dispatcher.dispatchAppStartedTo(any(), any()) }
    }

    @Test
    fun ensureReady_returnsImmediatelyWhenPortOpen() = runBlocking {
        coEvery { repository.getProviderById(any()) } returns provider()
        guard.probe = { _, _ -> true }
        assertTrue(guard.ensureReady("plugin:jieapi.magpie-gateway:magpie"))
        coVerify(exactly = 0) { dispatcher.dispatchAppStartedTo(any(), any()) }
    }

    @Test
    fun recoverAfterFailure_doesNotReplayWhenPortIsStillOpen() = runBlocking {
        val id = "plugin:jieapi.magpie-gateway:magpie"
        coEvery { repository.getProviderById(id) } returns provider()
        guard.probe = { _, _ -> true }

        assertFalse(guard.recoverAfterFailure(id))
        coVerify(exactly = 0) { dispatcher.dispatchAppStartedTo(any(), any()) }
    }

    @Test
    fun recoverAfterFailure_restartsOnlyWhenPortIsDown() = runBlocking {
        val id = "plugin:jieapi.magpie-gateway:magpie"
        coEvery { repository.getProviderById(id) } returns provider()
        coEvery { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) } returns true
        var probes = 0
        guard.probe = { _, _ -> ++probes >= 2 }
        guard.nowMillis = { 0L }

        assertTrue(guard.recoverAfterFailure(id, timeoutMs = 1_000L))
        coVerify(exactly = 1) { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) }
        assertEquals(2, probes)
    }

    @Test
    fun ensureReady_dispatchesPluginBootAndWaitsUntilOpen() = runBlocking {
        val id = "plugin:jieapi.magpie-gateway:magpie"
        coEvery { repository.getProviderById(id) } returns provider()
        coEvery { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) } returns true
        var calls = 0
        guard.probe = { _, _ -> calls++; calls >= 3 }
        var now = 1_000L
        guard.nowMillis = { now.also { now += 500 } }

        assertTrue(guard.ensureReady(id, timeoutMs = 5_000L))
        coVerify(exactly = 1) { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) }
        assertTrue(calls >= 3)
    }

    @Test
    fun ensureReady_returnsFalseWhenDeadlinePasses() = runBlocking {
        val id = "plugin:jieapi.magpie-gateway:magpie"
        coEvery { repository.getProviderById(id) } returns provider()
        coEvery { dispatcher.dispatchAppStartedTo(any(), any()) } returns true
        guard.probe = { _, _ -> false }
        var now = 100_000L
        guard.nowMillis = { now.also { now += 600 } }
        assertFalse(guard.ensureReady(id, timeoutMs = 1_000L))
    }

    @Test
    fun ensureReady_skipsWaitingWhenPluginCannotBeRevived() = runBlocking {
        val id = "plugin:jieapi.magpie-gateway:magpie"
        coEvery { repository.getProviderById(id) } returns provider()
        coEvery { dispatcher.dispatchAppStartedTo(any(), any()) } returns false
        var probes = 0
        guard.probe = { _, _ -> probes++; false }
        assertTrue(guard.ensureReady(id, timeoutMs = 1_000L))
        assertEquals(1, probes)
    }

    @Test
    fun ensureReady_cooldownPreventsRepeatedBoot() = runBlocking {
        val id = "plugin:jieapi.magpie-gateway:magpie"
        coEvery { repository.getProviderById(id) } returns provider()
        coEvery { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) } returns true
        guard.probe = { _, _ -> false }
        var now = 10_000L
        guard.nowMillis = { now }

        guard.ensureReady(id, timeoutMs = 0L)
        guard.ensureReady(id, timeoutMs = 0L)
        coVerify(exactly = 1) { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) }

        now += 120_000L
        guard.ensureReady(id, timeoutMs = 0L)
        coVerify(exactly = 2) { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) }
    }

    @Test
    fun sweep_onlyRevivesEnabledPluginLocalProviders() = runBlocking {
        val remote = provider(id = "openai", baseUrl = "https://api.example.com/v1")
        val disabled = provider(id = "plugin:x:y", baseUrl = "http://127.0.0.1:9999/v1", enabled = false)
        val alive = provider(id = "plugin:a:b", baseUrl = "http://localhost:1111/v1")
        val dead = provider(id = "plugin:jieapi.magpie-gateway:magpie", baseUrl = "http://127.0.0.1:3425/v1")
        every { repository.getAllProviders() } returns flowOf(listOf(remote, disabled, alive, dead))
        guard.probe = { host, port -> port == 1111 }
        coEvery { dispatcher.dispatchAppStartedTo(any(), any()) } returns true
        guard.nowMillis = { 5_000L }

        val revived = guard.sweep()
        assertEquals(1, revived)
        coVerify(exactly = 1) { dispatcher.dispatchAppStartedTo("jieapi.magpie-gateway", any()) }
        coVerify(exactly = 0) { dispatcher.dispatchAppStartedTo("a", any()) }
    }

    @Test
    fun localEndpoint_parsesOnlyLoopbackHosts() {
        assertEquals("127.0.0.1" to 3425, guard.localEndpoint("http://127.0.0.1:3425/v1"))
        assertEquals("localhost" to 80, guard.localEndpoint("http://localhost/v1"))
        assertNull(guard.localEndpoint("https://api.example.com/v1"))
        assertNull(guard.localEndpoint(""))
    }
}
