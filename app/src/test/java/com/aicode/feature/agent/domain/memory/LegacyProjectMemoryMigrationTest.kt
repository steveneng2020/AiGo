package com.aicode.feature.agent.domain.memory

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacyProjectMemoryMigrationTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun migratesLegacyDirectoryWhenTargetDoesNotExist() {
        val base = tmp.newFolder("projects")
        val projectRoot = "/home/dev/workspace"
        val legacy = File(base, LegacyProjectMemoryMigration.legacyProjectKey(projectRoot))
        assertTrue(legacy.mkdir())
        val memory = File(legacy, "notes.md")
        memory.writeText("记忆")
        val target = File(base, "new-backend-key")

        LegacyProjectMemoryMigration.migrate(base, target, projectRoot)

        assertFalse(legacy.exists())
        assertEquals("记忆", File(target, "notes.md").readText())
    }

    @Test
    fun preservesExistingTargetAndLegacyDirectory() {
        val base = tmp.newFolder("projects")
        val projectRoot = "/home/dev/workspace"
        val legacy = File(base, LegacyProjectMemoryMigration.legacyProjectKey(projectRoot))
        assertTrue(legacy.mkdir())
        File(legacy, "legacy.md").writeText("旧")
        val target = File(base, "new-backend-key")
        assertTrue(target.mkdir())
        File(target, "current.md").writeText("新")

        LegacyProjectMemoryMigration.migrate(base, target, projectRoot)

        assertTrue(legacy.exists())
        assertEquals(listOf("current.md"), target.list()?.toList())
    }

    @Test
    fun legacyKeyUsesWorkspaceNameAndPaddedMd5Prefix() {
        assertEquals("default-d41d8cd9", LegacyProjectMemoryMigration.legacyProjectKey(""))
        assertEquals("workspace-05cc5c42", LegacyProjectMemoryMigration.legacyProjectKey("/home/dev/workspace"))
    }
}
