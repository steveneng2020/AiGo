package com.aicode.feature.agent.domain.container

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevCommandOutputSpoolTest {

    @Test
    fun `complete output is discarded when nothing was truncated`() {
        val dir = createTempDir()
        val spool = SelfDevCommandOutputSpool.create(dir, "bash")!!
        spool.writeLine("line one")
        spool.writeLine("line two")

        assertNull(spool.finish(truncated = false))
        assertFalse(File(dir, "tool-output").listFiles().orEmpty().any { it.name.endsWith(".log") })
        dir.deleteRecursively()
    }

    @Test
    fun `truncated output keeps the full log and returns a readable path`() {
        val dir = createTempDir()
        val spool = SelfDevCommandOutputSpool.create(dir, "bash")!!
        spool.writeLine("line one")
        spool.writeLine("line two")

        val path = spool.finish(truncated = true)

        assertTrue(path != null && path!!.startsWith("~/.aicode/tool-output/"))
        val saved = File(dir, "tool-output").listFiles().orEmpty().filter { it.name.endsWith(".log") }
        assertTrue(saved.size == 1)
        assertTrue(saved.single().readText().contains("line two"))
        dir.deleteRecursively()
    }

    private fun createTempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "spool-test-${System.nanoTime()}").apply { mkdirs() }
}