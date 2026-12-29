package com.aicode.feature.agent.domain.mcp

import com.aicode.feature.execution.domain.ContainerInstaller
import com.aicode.feature.execution.domain.ProjectAicodeRoot
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import com.aicode.feature.workspace.watch.FileChangeHub
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * MCP 配置解析与写回保护。
 *
 * 回归点：mcp.json 被手编坏后解析成空列表，设置页以它为基底新增一个 server 再整体写回，
 * 磁盘上其余 server 全部丢失。现在根级解析失败返回 null，setter 据此拒绝写入。
 */
class McpConfigRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `parseOrNull 区分合法空配置与读不出来`() {
        assertEquals(emptyList<McpServerConfig>(), McpConfigParser.parseOrNull("""{"mcpServers":{}}"""))
        assertEquals(emptyList<McpServerConfig>(), McpConfigParser.parseOrNull("{}"))
        assertNull(McpConfigParser.parseOrNull("{not json"))
        assertNull(McpConfigParser.parseOrNull("""{"mcpServers":[]}"""))
        assertEquals(emptyList<McpServerConfig>(), McpConfigParser.parse("{not json"))
    }

    @Test
    fun `配置文件解析失败时拒绝整体覆盖，正常配置照常写入`() = runTest {
        val globalDir = tmp.newFolder("aicode")
        val workspaceDir = tmp.newFolder("ws")
        val workspace = mockk<WorkspaceRepository>(relaxed = true)
        every { workspace.currentPath() } returns workspaceDir.absolutePath
        val installer = mockk<ContainerInstaller>(relaxed = true)
        every { installer.aicodeDir } returns globalDir
        val root = mockk<ProjectAicodeRoot>()
        every { root.forPath(any()) } answers { File(firstArg<String>(), ".aicode") }
        val hub = mockk<FileChangeHub>(relaxed = true)
        val repo = McpConfigRepository(installer, workspace, root, hub)

        val globalFile = File(globalDir, "mcp.json")
        val projectFile = File(workspaceDir, ".aicode/mcp.json").apply { parentFile!!.mkdirs() }
        val broken = "{not json"
        globalFile.writeText(broken)
        projectFile.writeText(broken)

        repo.setGlobalServers(listOf(McpServerConfig(name = "new", command = "echo")))
        repo.setProjectServers(listOf(McpServerConfig(name = "new", command = "echo")))
        assertEquals(broken, globalFile.readText())
        assertEquals(broken, projectFile.readText())

        val valid = """{"mcpServers":{"old":{"command":"true"}}}"""
        globalFile.writeText(valid)
        projectFile.writeText(valid)
        val fresh = McpConfigRepository(installer, workspace, root, hub)
        assertEquals(listOf("old"), fresh.getGlobalServers().map { it.name })
        assertEquals(listOf("old"), fresh.getProjectServers().map { it.name })

        fresh.setGlobalServers(fresh.getGlobalServers() + McpServerConfig(name = "added", url = "http://127.0.0.1/mcp"))
        assertEquals(setOf("old", "added"), McpConfigRepository(installer, workspace, root, hub).getGlobalServers().map { it.name }.toSet())
    }

    @Test
    fun `配置写入失败时返回失败且不留下临时文件`() = runTest {
        val notADirectory = tmp.newFile("aicode-is-file")
        val workspaceDir = tmp.newFolder("ws-write-fail")
        val workspace = mockk<WorkspaceRepository>(relaxed = true)
        every { workspace.currentPath() } returns workspaceDir.absolutePath
        val installer = mockk<ContainerInstaller>(relaxed = true)
        every { installer.aicodeDir } returns notADirectory
        val root = mockk<ProjectAicodeRoot>()
        every { root.forPath(any()) } answers { File(firstArg<String>(), ".aicode") }
        val hub = mockk<FileChangeHub>(relaxed = true)
        val repo = McpConfigRepository(installer, workspace, root, hub)

        val result = repo.setGlobalServers(listOf(McpServerConfig(name = "new", command = "echo")))
        assertTrue(result.isFailure)
        assertFalse(File(notADirectory, "mcp.json").exists())
        assertFalse(File(notADirectory, "mcp.json.tmp").exists())
    }

    @Test
    fun `headers 含 Authorization 原样读写，不走 KeystoreCipher`() = runTest {
        val globalDir = tmp.newFolder("aicode-headers")
        val workspaceDir = tmp.newFolder("ws-headers")
        val workspace = mockk<WorkspaceRepository>(relaxed = true)
        every { workspace.currentPath() } returns workspaceDir.absolutePath
        val installer = mockk<ContainerInstaller>(relaxed = true)
        every { installer.aicodeDir } returns globalDir
        val root = mockk<ProjectAicodeRoot>()
        every { root.forPath(any()) } answers { File(firstArg<String>(), ".aicode") }
        val hub = mockk<FileChangeHub>(relaxed = true)
        val repo = McpConfigRepository(installer, workspace, root, hub)
        val token = "Bearer " + listOf("raw", "token").joinToString("-")
        val authKey = "Authorization"
        val expected = mapOf(authKey to token, "X-Custom" to "value")

        repo.setGlobalServers(
            listOf(McpServerConfig(name = "remote", url = "https://example.com/mcp", headers = expected))
        )
        val rawJson = File(globalDir, "mcp.json").readText()
        assertFalse(rawJson.contains("AICODEENC1:"))
        assertEquals(expected, repo.getGlobalServers().single().headers)

        val reloaded = McpConfigRepository(installer, workspace, root, hub).getGlobalServers().single()
        assertEquals(authKey, reloaded.headers.keys.first { it == authKey })
        assertEquals(token, reloaded.headers[authKey])
        assertEquals("value", reloaded.headers["X-Custom"])
    }
}
