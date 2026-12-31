package com.aicode.feature.backup.selfdev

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
}
