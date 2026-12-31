package com.aicode.feature.agent.domain.mcp.selfdev

import android.content.Context
import android.content.SharedPreferences
import com.aicode.feature.agent.domain.tool.ToolRegistry
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Socket

class SelfDevLocalMcpServerLifecycleTest {
    private lateinit var prefs: SharedPreferences
    private lateinit var registry: ToolRegistry
    private lateinit var workspace: WorkspaceRepository
    private lateinit var server: SelfDevLocalMcpServer

    @Before
    fun setUp() {
        val context = mockk<Context>()
        prefs = mockk(relaxed = true)
        every { context.getSharedPreferences("selfdev_local_mcp", Context.MODE_PRIVATE) } returns prefs
        every { prefs.getString("token", "") } returns "test-token"
        registry = mockk(relaxed = true)
        workspace = mockk(relaxed = true)
        server = SelfDevLocalMcpServer(context, registry, workspace)
    }

    @After
    fun tearDown() {
        runCatching { server.stop() }
    }

    @Test
    fun startBindsLoopbackAndStopClosesListener() {
        server.start()
        val state = server.state.value
        assertTrue(state.running)
        assertTrue(state.port > 0)
        assertTrue(canConnect(state.port))

        server.stop()
        assertFalse(server.state.value.running)
        assertFalse(canConnect(state.port))
    }

    @Test
    fun secondInstanceReplacesOldListenerInsteadOfLeakingOrphanPort() {
        server.start()
        val oldPort = server.state.value.port
        val replacement = SelfDevLocalMcpServer(
            mockk<Context>().also { context ->
                every { context.getSharedPreferences("selfdev_local_mcp", Context.MODE_PRIVATE) } returns prefs
            },
            registry,
            workspace
        )
        try {
            replacement.start()
            val newState = replacement.state.value
            assertTrue(newState.running)
            assertEquals(oldPort, newState.port)
            assertTrue(canConnect(newState.port))
        } finally {
            replacement.stop()
        }
        assertFalse(server.state.value.running)
        assertFalse(canConnect(oldPort))
    }

    private fun canConnect(port: Int): Boolean = runCatching {
        Socket("127.0.0.1", port).close()
        true
    }.getOrDefault(false)
}
