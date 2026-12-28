package com.aicode.feature.agent.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FileTreeRootMountTest {

    @Test
    fun localFolderRoot_usesHostIdentityAndContainerMountLabel() {
        val root = FileTreeRoot.LocalFolder("/storage/emulated/0/Download", "/mnt/Download")

        assertEquals("Download", root.label)
        assertEquals("local:/storage/emulated/0/Download", root.key)
    }

    @Test
    fun containerFolderRoot_keyIsScopedToBackendInstance() {
        val first = FileTreeRoot.ContainerFolder("/data/projects/repo", "backend-a")
        val otherBackend = FileTreeRoot.ContainerFolder("/data/projects/repo", "backend-b")
        val unscoped = FileTreeRoot.ContainerFolder("/data/projects/repo")

        assertEquals("repo", first.label)
        assertEquals("containerFolder:backend-a:/data/projects/repo", first.key)
        assertNotEquals(first.key, otherBackend.key)
        assertNotEquals(first.key, unscoped.key)
    }

    @Test
    fun safFolderRoot_usesVirtualPathIdentity() {
        val root = FileTreeRoot.SafFolder(
            path = "/.aicode-saf/Download",
            uri = "content://docs/tree/primary%3ADownload"
        )

        assertEquals("Download", root.label)
        assertEquals("saf:/.aicode-saf/Download", root.key)
    }
}
