package com.aicode.feature.agent.domain.subagent.selfdev

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSubAgentResultSpillTest {

    @Test
    fun `pages large result and writes page files`() {
        val root = Files.createTempDirectory("aigo-spill").toFile()
        try {
            val text = (1..17_000).map { ('a' + (it % 26)) }.joinToString("")
            assertTrue(SelfDevSubAgentResultSpill.needsSpill(text))
            assertEquals(3, SelfDevSubAgentResultSpill.pageCount(text))
            assertEquals(text.substring(0, 8000), SelfDevSubAgentResultSpill.page(text, 1))
            assertEquals(text.substring(16000), SelfDevSubAgentResultSpill.page(text, 3))
            assertEquals("", SelfDevSubAgentResultSpill.page(text, 9))

            val info = SelfDevSubAgentResultSpill.spill(root.absolutePath, "sub/1", text)
            assertEquals(3, info.pages)
            assertFalse(info.truncated)
            val dir = File(root, info.relativeDir)
            assertTrue(File(dir, "page-001.txt").isFile)
            assertTrue(File(dir, "page-003.txt").isFile)
            assertEquals(text.substring(0, 8000), File(dir, "page-001.txt").readText())
            assertTrue(File(dir, "index.txt").readText().contains("pages=3"))
        } finally {
            root.deleteRecursively()
        }
    }
}
