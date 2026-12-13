package com.aicode.feature.backup.data

import com.aicode.feature.backup.domain.BackupOptions
import com.aicode.feature.backup.domain.RestoreStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class UserDirectoryBackupArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val warnings = mutableListOf<String>()
    private val archive = UserDirectoryBackupArchive({ temp.root }) { warnings += it }

    private fun file(name: String) = File(temp.root, "aicode/$name")

    private fun seed(name: String, value: String) = file(name).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    private fun export(options: BackupOptions) = buildList {
        archive.writeEntries(options) { name, bytes -> add(name to bytes.decodeToString()) }
    }

    private fun restore(name: String) = archive.restoreEntry("new".byteInputStream(), name)

    @Test fun exportRespectsSectionOrderRelativeNamesFiltersAndSwitches() {
        val note = seed("memory/topic/NOTE.MD", "note")
        seed("memory/topic/cache.txt", "ignored")
        Files.createSymbolicLink(file("memory/link.md").toPath(), note.toPath())
        seed("skills/tools/run.sh", "script")
        seed("plugins/demo/manifest.json", "manifest")
        val expected = listOf(
            "memory/topic/NOTE.MD" to "note",
            "skills/tools/run.sh" to "script",
            "plugins/demo/manifest.json" to "manifest"
        )
        val none = BackupOptions(memories = false, skills = false, plugins = false)
        assertEquals(expected, export(BackupOptions()))
        assertEquals(emptyList<Pair<String, String>>(), export(none))
        assertEquals(listOf(expected[0]), export(none.copy(memories = true)))
        assertEquals(listOf(expected[1]), export(none.copy(skills = true)))
        assertEquals(listOf(expected[2]), export(none.copy(plugins = true)))
    }

    @Test fun restoreOverwritesMemoryAndCreatesSkillsButDoesNotConsumePluginEntries() {
        val note = seed("memory/note.txt", "old") // Only export filters on extension.
        assertEquals(RestoreStats(memories = 1), restore("memory/note.txt"))
        assertEquals("new", note.readText())
        assertEquals(RestoreStats(skills = 1), restore("skills/demo/assets/data"))
        assertEquals("new", file("skills/demo/assets/data").readText())
        val input = "abc".byteInputStream()
        assertNull(archive.restoreEntry(input, "plugins/demo/manifest.json"))
        assertEquals(3, input.available())
        assertFalse(file("plugins").exists())
        assertTrue(warnings.isEmpty())
    }

    @Test fun restoreRejectsEscapesAndDoesNotCountWriteFailures() {
        assertNull(restore("memory/"))
        assertTrue(warnings.isEmpty())
        assertNull(restore("memory/../memory-other/file"))
        assertFalse(file("memory-other/file").exists())
        val outside = seed("outside", "keep")
        file("skills").mkdirs()
        Files.createSymbolicLink(file("skills/link").toPath(), outside.toPath())
        assertNull(restore("skills/link"))
        assertEquals("keep", outside.readText())
        seed("skills/not-a-dir", "keep")
        assertNull(restore("skills/not-a-dir/file"))
        assertEquals(3, warnings.size)
        assertEquals("跳过越界路径：memory/../memory-other/file", warnings[0])
        assertEquals("跳过越界路径：skills/link", warnings[1])
        assertTrue(warnings[2].startsWith("还原 skills/not-a-dir/file 失败："))
    }
}
