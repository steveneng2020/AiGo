package com.aicode.feature.fileguard.selfdev

import android.content.Context
import com.aicode.testutil.TestFileAccessProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SelfDevDeleteFileToolTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun store(): SelfDevTrashStore {
        val context = mockk<Context>()
        every { context.filesDir } returns temp.newFolder("files")
        return SelfDevTrashStore(context)
    }

    @Test
    fun `protected file deletion goes to trash and can be restored without silent overwrite`() = runBlocking {
        val fileAccess = TestFileAccessProvider()
        val trash = store()
        val target = File(temp.root, ".aicode/mcp.json")
        target.parentFile?.mkdirs()
        target.writeText("old")
        val tool = SelfDevDeleteFileTool(fileAccess, trash)

        val result = tool.execute(mapOf("path" to JsonPrimitive(target.absolutePath)))
        assertTrue(result is com.aicode.feature.agent.domain.tool.ToolResult.Success)
        assertFalse(target.exists())
        val entries = trash.list()
        assertEquals(1, entries.size)

        target.writeText("new")
        assertEquals(SelfDevTrashRestoreResult.CONFLICT, trash.restore(entries.first().id, fileAccess))
        assertEquals("new", target.readText())
        assertEquals(
            SelfDevTrashRestoreResult.RESTORED,
            trash.restore(entries.first().id, fileAccess, overwriteExisting = true)
        )
        assertEquals("old", target.readText())
        assertTrue(trash.list().isEmpty())
    }

    @Test
    fun `ordinary file deletion does not create trash entry`() = runBlocking {
        val fileAccess = TestFileAccessProvider()
        val trash = store()
        val target = File(temp.root, "ordinary.txt").apply { writeText("x") }
        val tool = SelfDevDeleteFileTool(fileAccess, trash)

        val result = tool.execute(mapOf("path" to JsonPrimitive(target.absolutePath)))
        assertTrue(result is com.aicode.feature.agent.domain.tool.ToolResult.Success)
        assertFalse(target.exists())
        assertTrue(trash.list().isEmpty())
    }
}
