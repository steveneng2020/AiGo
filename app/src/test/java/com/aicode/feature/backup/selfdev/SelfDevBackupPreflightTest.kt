package com.aicode.feature.backup.selfdev

import com.aicode.feature.backup.domain.WorkspaceBackupMeta
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevBackupPreflightTest {
    @Test
    fun rejectsFutureSchemaAndAcceptsOld() {
        SelfDevBackupPreflight.validateBackupSchema(70, 78)
        val error = runCatching { SelfDevBackupPreflight.validateBackupSchema(79, 78) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
    }

    @Test
    fun rejectsNonPositiveSchema() {
        val error = runCatching { SelfDevBackupPreflight.validateBackupSchema(0, 78) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
    }

    @Test
    fun validatesSupportedFormatVersion() {
        SelfDevBackupPreflight.validateBackupFormat(1)
        val nonPositive = runCatching { SelfDevBackupPreflight.validateBackupFormat(0) }.exceptionOrNull()
        val future = runCatching { SelfDevBackupPreflight.validateBackupFormat(2) }.exceptionOrNull()
        assertTrue(nonPositive is IllegalStateException)
        assertTrue(future is IllegalStateException)
    }

    @Test
    fun rejectsZeroAndInsufficientUsableSpace() {
        val required = SelfDevBackupPreflight.MIN_TEMP_BYTES
        SelfDevBackupPreflight.validateUsableSpace(required, required)
        SelfDevBackupPreflight.validateUsableSpace(required + 1, required)
        val zero = runCatching { SelfDevBackupPreflight.validateUsableSpace(0, required) }.exceptionOrNull()
        val below = runCatching { SelfDevBackupPreflight.validateUsableSpace(required - 1, required) }.exceptionOrNull()
        assertTrue(zero is IllegalStateException)
        assertTrue(below is IllegalStateException)
    }

    @Test
    fun validatesWorkspaceNames() {
        assertTrue(SelfDevBackupPreflight.isValidWorkspaceName("demo"))
        assertTrue(SelfDevBackupPreflight.isValidWorkspaceName("中文 工作区_1"))
        assertFalse(SelfDevBackupPreflight.isValidWorkspaceName(""))
        assertFalse(SelfDevBackupPreflight.isValidWorkspaceName("   "))
        assertFalse(SelfDevBackupPreflight.isValidWorkspaceName("."))
        assertFalse(SelfDevBackupPreflight.isValidWorkspaceName(".."))
        assertFalse(SelfDevBackupPreflight.isValidWorkspaceName("a/b"))
        assertFalse(SelfDevBackupPreflight.isValidWorkspaceName("a\\b"))
        assertFalse(SelfDevBackupPreflight.isValidWorkspaceName("a\u0000b"))
    }

    @Test
    fun validatesDeclaredWorkspaceMetas() {
        SelfDevBackupPreflight.validateWorkspaceMetas(listOf(WorkspaceBackupMeta("a", 0), WorkspaceBackupMeta("b", 2)))
        val invalidName = runCatching {
            SelfDevBackupPreflight.validateWorkspaceMetas(listOf(WorkspaceBackupMeta("../x", 1)))
        }.exceptionOrNull()
        val duplicate = runCatching {
            SelfDevBackupPreflight.validateWorkspaceMetas(listOf(WorkspaceBackupMeta("a", 1), WorkspaceBackupMeta("a", 1)))
        }.exceptionOrNull()
        val negative = runCatching {
            SelfDevBackupPreflight.validateWorkspaceMetas(listOf(WorkspaceBackupMeta("a", -1)))
        }.exceptionOrNull()
        assertTrue(invalidName is IllegalStateException)
        assertTrue(duplicate is IllegalStateException)
        assertTrue(negative is IllegalStateException)
    }

    @Test
    fun validatesWorkspaceFileCounts() {
        val metas = listOf(WorkspaceBackupMeta("a", 2), WorkspaceBackupMeta("b", 0))
        SelfDevBackupPreflight.validateWorkspaceFileCounts(metas, mapOf("a" to 2))
        val mismatch = runCatching {
            SelfDevBackupPreflight.validateWorkspaceFileCounts(metas, mapOf("a" to 1))
        }.exceptionOrNull()
        val missing = runCatching {
            SelfDevBackupPreflight.validateWorkspaceFileCounts(listOf(WorkspaceBackupMeta("a", 1)), emptyMap())
        }.exceptionOrNull()
        assertTrue(mismatch is IllegalStateException)
        assertTrue(missing is IllegalStateException)
    }
}
