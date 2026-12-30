package com.aicode.feature.settings.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SelfDevStorageCleanupTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun file(dir: File, name: String) = File(dir, name).apply {
        parentFile?.mkdirs()
        writeText("x")
    }

    @Test
    fun findsOnlyUnreferencedImageFiles() {
        val images = temp.newFolder("rootfs_images")
        val kept = file(images, "kept.tar.gz")
        val orphan = file(images, "orphan.tar.gz")
        val refs = setOf(kept.canonicalPath)
        val found = SelfDevStorageCleanup.findUnreferencedImages(images, refs)
        assertEquals(listOf(orphan.name), found.map { it.name })
    }

    @Test
    fun findsUnreferencedCheckpointEntriesButSkipsUnknownSessions() {
        val root = temp.newFolder("checkpoints")
        val knownSession = File(root, "session-a").apply { mkdirs() }
        val kept = File(knownSession, "cp-1").apply { mkdirs() }
        file(kept, "snapshot.bin")
        val orphan = File(knownSession, "cp-2").apply { mkdirs() }
        file(orphan, "snapshot.bin")
        val unknownSession = File(root, "session-fetch-failed").apply { mkdirs() }
        val unknownDir = File(unknownSession, "cp-3").apply { mkdirs() }
        file(unknownDir, "snapshot.bin")

        val found = SelfDevStorageCleanup.findUnreferencedCheckpoints(
            root,
            mapOf("session-a" to setOf("cp-1"))
        )
        assertEquals(listOf(orphan.canonicalPath), found.map { it.canonicalPath })
        assertFalse(found.any { it == unknownDir })
    }

    @Test
    fun deleteWithinRefusesPathOutsideRoot() {
        val root = temp.newFolder("root")
        val inside = file(root, "orphan.bin")
        val outside = file(temp.root, "keep.bin")
        val deleted = SelfDevStorageCleanup.deleteWithin(root, listOf(inside, outside))
        assertEquals(1, deleted)
        assertFalse(inside.exists())
        assertTrue(outside.exists())
    }

    @Test
    fun deleteWithinResultCountsDeletedAndFailedTargets() {
        val root = temp.newFolder("root")
        val inside = file(root, "orphan.bin")
        val outside = file(temp.root, "keep.bin")
        val result = SelfDevStorageCleanup.deleteWithinResult(root, listOf(inside, outside))
        assertEquals(1, result.deleted)
        assertEquals(1, result.failed)
        assertFalse(inside.exists())
        assertTrue(outside.exists())
    }
}
