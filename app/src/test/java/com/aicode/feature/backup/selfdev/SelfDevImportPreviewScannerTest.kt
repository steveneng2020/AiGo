package com.aicode.feature.backup.selfdev

import com.aicode.feature.backup.domain.BackupMetadata
import com.aicode.feature.backup.domain.BackupSnapshot
import com.aicode.feature.backup.domain.ChatSessionDto
import com.aicode.feature.backup.domain.ImportPreview
import com.aicode.feature.backup.domain.WorkspaceBackupMeta
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class SelfDevImportPreviewScannerTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun tarGz(entries: List<Pair<String, String>>): ByteArray {
        val bos = ByteArrayOutputStream()
        GzipCompressorOutputStream(bos).use { gz ->
            TarArchiveOutputStream(gz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_GNU)
                entries.forEach { (name, text) ->
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return bos.toByteArray()
    }

    private fun scan(entries: List<Pair<String, String>>): Result<ImportPreview> {
        val archive = tarGz(entries)
        return runCatching {
            GzipCompressorInputStream(ByteArrayInputStream(archive)).use { gz ->
                TarArchiveInputStream(gz).use { tar ->
                    SelfDevImportPreviewScanner.scan(tar, json, emptySet()) { schema ->
                        SelfDevBackupPreflight.validateBackupSchema(schema, 100)
                    }
                }
            }
        }
    }

    private fun metadataText(metadata: BackupMetadata): String =
        json.encodeToString(BackupMetadata.serializer(), metadata)

    @Test
    fun rejectsMissingMetadata() {
        val session = ChatSessionDto(id = "s1", title = "t", createdAt = 1, updatedAt = 2)
        val error = scan(
            listOf(SelfDevImportPreviewScanner.FILE_SESSIONS to json.encodeToString(ChatSessionDto.serializer(), session))
        ).exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error?.message?.contains("metadata.json") == true)
    }

    @Test
    fun rejectsUnsupportedFormatVersion() {
        val future = metadataText(BackupMetadata(schemaVersion = 55, formatVersion = 2, createdAt = 0))
        val nonPositive = metadataText(BackupMetadata(schemaVersion = 55, formatVersion = 0, createdAt = 0))
        assertTrue(scan(listOf(SelfDevImportPreviewScanner.FILE_METADATA to future)).isFailure)
        assertTrue(scan(listOf(SelfDevImportPreviewScanner.FILE_METADATA to nonPositive)).isFailure)
    }

    @Test
    fun acceptsLegacyMetadataWithoutFormatVersionAndReportsWorkspaces() {
        val legacyJson = """{"schemaVersion":55,"createdAt":0,"workspaces":[{"name":"demo","fileCount":2}]}"""
        val preview = scan(listOf(SelfDevImportPreviewScanner.FILE_METADATA to legacyJson)).getOrThrow()
        assertEquals(listOf(WorkspaceBackupMeta("demo", 2)), preview.workspaces)
    }

    @Test
    fun rejectsInvalidDeclaredWorkspaceName() {
        val metadata = metadataText(
            BackupMetadata(
                schemaVersion = 55,
                createdAt = 0,
                workspaces = listOf(WorkspaceBackupMeta("../escape", 1))
            )
        )
        assertTrue(scan(listOf(SelfDevImportPreviewScanner.FILE_METADATA to metadata)).isFailure)
    }

    @Test
    fun rejectsOversizedMetadata() {
        val padding = "a".repeat((SelfDevBackupLimits.MAX_METADATA_BYTES + 1).toInt())
        val metadata = """{"schemaVersion":55,"createdAt":0,"padding":"$padding"}"""
        val error = scan(listOf(SelfDevImportPreviewScanner.FILE_METADATA to metadata)).exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error?.message?.contains("读取上限") == true)
    }

    @Test
    fun rejectsOversizedJsonlLine() {
        val metadata = metadataText(BackupMetadata(schemaVersion = 55, createdAt = 0))
        val hugeLine = "a".repeat((SelfDevBackupLimits.MAX_JSONL_LINE_BYTES + 1).toInt())
        val error = scan(
            listOf(
                SelfDevImportPreviewScanner.FILE_METADATA to metadata,
                SelfDevImportPreviewScanner.FILE_SESSIONS to hugeLine
            )
        ).exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error?.message?.contains("单行读取上限") == true)
    }

    @Test
    fun scansLegacySnapshot() {
        val snapshot = json.encodeToString(
            BackupSnapshot.serializer(),
            BackupSnapshot(schemaVersion = 55, createdAt = 0)
        )
        val preview = scan(listOf(SelfDevImportPreviewScanner.FILE_LEGACY_SNAPSHOT to snapshot)).getOrThrow()
        assertEquals(0, preview.chatSessions)
    }
}
