package com.aicode.feature.selfdev.resume

import com.aicode.feature.agent.data.repository.DefaultModelSettingsRepository
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ProviderType
import com.aicode.feature.agent.domain.repository.AIProviderRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevProviderReadinessTest {

    private val repository = mockk<AIProviderRepository>()
    private val defaultModel = mockk<DefaultModelSettingsRepository>()
    private val readiness = SelfDevProviderReadiness(repository, defaultModel)

    private fun config(baseUrl: String) = AIProviderConfig(
        id = "p", name = "p", type = ProviderType.OPENAI, apiKey = "k",
        baseUrl = baseUrl, defaultModel = "m"
    )

    @Test
    fun localEndpointIsProbedAndWaitsUntilOpen() = runBlocking {
        coEvery { repository.getProviderById("p") } returns config("http://127.0.0.1:3425/v1")
        var probed: Pair<String, Int>? = null
        readiness.probe = { host, port -> probed = host to port; true }
        assertTrue(readiness.awaitReady("p", timeoutMs = 0L))
        assertTrue(probed == ("127.0.0.1" to 3425))
    }

    @Test
    fun localEndpointNotOpenReturnsFalseAtDeadline() = runBlocking {
        coEvery { repository.getProviderById("p") } returns config("http://127.0.0.1:3425/v1")
        readiness.probe = { _, _ -> false }
        readiness.nowMillis = { 1_000L }
        assertFalse(readiness.awaitReady("p", timeoutMs = 0L))
    }

    @Test
    fun remoteEndpointNeedsNoWait() = runBlocking {
        coEvery { repository.getProviderById("p") } returns config("https://api.example.com/v1")
        readiness.probe = { _, _ -> error("remote endpoint must not be probed") }
        assertTrue(readiness.awaitReady("p", timeoutMs = 0L))
    }

    @Test
    fun missingProviderOrIdIsNotBlocked() = runBlocking {
        coEvery { repository.getProviderById("p") } returns null
        assertTrue(readiness.awaitReady("p", timeoutMs = 0L))
        assertTrue(readiness.awaitReady(null, timeoutMs = 0L))
    }

    @Test
    fun providerIdFallsBackToDefaultModel() = runBlocking {
        coEvery { defaultModel.getDefaultProviderId() } returns "default-p"
        assertTrue(readiness.resolveProviderId(null) == "default-p")
        assertTrue(readiness.resolveProviderId("bound") == "bound")
    }
}
