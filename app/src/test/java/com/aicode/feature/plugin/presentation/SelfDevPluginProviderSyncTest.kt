package com.aicode.feature.plugin.presentation

import com.aicode.feature.plugin.runtime.PluginProviderRegistrar
import com.aicode.feature.plugin.selfdev.SelfDevPluginProviderSync
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevPluginProviderSyncTest {

    private val registrar = mockk<PluginProviderRegistrar>()
    private val warnings = mutableListOf<Pair<String, Exception>>()
    private val sync = SelfDevPluginProviderSync(registrar) { message, cause ->
        warnings += message to cause
    }

    @Test
    fun sync_delegatesToRegistrar() = runTest {
        coEvery { registrar.sync("demo.plugin") } returns Unit

        sync.sync("demo.plugin")

        coVerify(exactly = 1) { registrar.sync("demo.plugin") }
        assertEquals(emptyList<Pair<String, Exception>>(), warnings)
    }

    @Test
    fun sync_logsFailureWithoutPropagatingIt() = runTest {
        val failure = IllegalStateException("provider store unavailable")
        coEvery { registrar.sync("demo.plugin") } throws failure

        sync.sync("demo.plugin")

        coVerify(exactly = 1) { registrar.sync("demo.plugin") }
        assertEquals(listOf("同步插件提供商失败: demo.plugin" to failure), warnings)
    }

    @Test
    fun removeAll_delegatesAndIsolatesFailure() = runTest {
        val failure = IllegalStateException("provider store unavailable")
        coEvery { registrar.removeAll("demo.plugin") } throws failure

        sync.removeAll("demo.plugin")

        coVerify(exactly = 1) { registrar.removeAll("demo.plugin") }
        assertEquals(listOf("移除插件提供商失败: demo.plugin" to failure), warnings)
    }
}
