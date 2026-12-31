package com.aicode.feature.backup.selfdev

import com.aicode.feature.backup.domain.BackupMetadata
import com.aicode.feature.backup.domain.BackupSnapshot
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream

/** 备份归档头的读取与校验：限制整段 JSON 大小，并在写库/写文件前完成格式与版本检查。 */
internal object SelfDevBackupArchiveValidator {
    sealed interface Header {
        data class Streaming(val metadata: BackupMetadata) : Header
        data object Legacy : Header
    }

    fun readMetadata(
        tar: TarArchiveInputStream,
        json: Json,
        checkSchemaVersion: (Int) -> Unit
    ): BackupMetadata {
        val bytes = SelfDevBackupLimits.readBounded(
            tar,
            SelfDevBackupLimits.MAX_METADATA_BYTES,
            SelfDevImportPreviewScanner.FILE_METADATA
        )
        return parseMetadata(bytes, json, checkSchemaVersion)
    }

    fun readLegacySnapshot(
        tar: TarArchiveInputStream,
        json: Json,
        checkSchemaVersion: (Int) -> Unit
    ): BackupSnapshot {
        val bytes = SelfDevBackupLimits.readBounded(
            tar,
            SelfDevBackupLimits.MAX_LEGACY_SNAPSHOT_BYTES,
            SelfDevImportPreviewScanner.FILE_LEGACY_SNAPSHOT
        )
        return parseLegacySnapshot(bytes, json, checkSchemaVersion)
    }

    fun parseMetadata(
        bytes: ByteArray,
        json: Json,
        checkSchemaVersion: (Int) -> Unit
    ): BackupMetadata {
        val metadata = decodeOrFail("metadata.json") {
            json.decodeFromString(BackupMetadata.serializer(), String(bytes, Charsets.UTF_8))
        }
        checkSchemaVersion(metadata.schemaVersion)
        SelfDevBackupPreflight.validateBackupFormat(metadata.formatVersion)
        SelfDevBackupPreflight.validateWorkspaceMetas(metadata.workspaces)
        return metadata
    }

    fun parseLegacySnapshot(
        bytes: ByteArray,
        json: Json,
        checkSchemaVersion: (Int) -> Unit
    ): BackupSnapshot {
        val snapshot = decodeOrFail("snapshot.json") {
            json.decodeFromString(BackupSnapshot.serializer(), String(bytes, Charsets.UTF_8))
        }
        checkSchemaVersion(snapshot.schemaVersion)
        SelfDevBackupPreflight.validateBackupFormat(SelfDevBackupPreflight.CURRENT_FORMAT_VERSION)
        return snapshot
    }

    /** 只读到首个 metadata.json / snapshot.json 即返回，确保还原开始前格式与版本已校验。 */
    fun validateHeader(
        tar: TarArchiveInputStream,
        json: Json,
        checkSchemaVersion: (Int) -> Unit
    ): Header {
        var entry = tar.nextEntry
        while (entry != null) {
            when (entry.name) {
                SelfDevImportPreviewScanner.FILE_LEGACY_SNAPSHOT -> {
                    readLegacySnapshot(tar, json, checkSchemaVersion)
                    return Header.Legacy
                }
                SelfDevImportPreviewScanner.FILE_METADATA -> {
                    return Header.Streaming(readMetadata(tar, json, checkSchemaVersion))
                }
            }
            entry = tar.nextEntry
        }
        error("不是有效的 AiGo 备份文件：缺少 metadata.json")
    }

    private inline fun <T> decodeOrFail(what: String, block: () -> T): T =
        try {
            block()
        } catch (e: SerializationException) {
            throw IllegalStateException("备份 $what 格式无效", e)
        }
}
