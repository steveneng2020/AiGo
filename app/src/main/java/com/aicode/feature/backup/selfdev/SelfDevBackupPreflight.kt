package com.aicode.feature.backup.selfdev

import com.aicode.feature.backup.domain.WorkspaceBackupMeta
import java.io.File

/** 备份导入前的轻量预检：空间不足或格式版本过新时提前失败，避免写入半成品。 */
internal object SelfDevBackupPreflight {
    const val MIN_TEMP_BYTES = 8L * 1024 * 1024
    const val CURRENT_FORMAT_VERSION = 1

    fun validateBackupSchema(schemaVersion: Int, currentVersion: Int) {
        if (schemaVersion > currentVersion) {
            error("备份的数据库版本 v$schemaVersion 高于本应用 v$currentVersion，请升级应用")
        }
        if (schemaVersion <= 0) error("备份缺少有效的数据库版本")
    }

    fun validateBackupFormat(formatVersion: Int, supportedVersion: Int = CURRENT_FORMAT_VERSION) {
        if (formatVersion <= 0) error("备份缺少有效的格式版本")
        if (formatVersion > supportedVersion) {
            error("备份格式版本 v$formatVersion 高于本应用支持的 v$supportedVersion，请升级应用")
        }
    }

    fun validateUsableSpace(usableBytes: Long, requiredBytes: Long) {
        if (usableBytes <= 0) {
            error("无法读取可用存储空间或可用空间为 ${usableBytes / 1024 / 1024} MB，需要至少 ${requiredBytes / 1024 / 1024} MB")
        }
        if (usableBytes < requiredBytes) {
            error("可用存储空间不足：需要至少 ${requiredBytes / 1024 / 1024} MB，当前可用 ${usableBytes / 1024 / 1024} MB")
        }
    }

    fun requireUsableSpace(dir: File, requiredBytes: Long = MIN_TEMP_BYTES) {
        validateUsableSpace(dir.usableSpace, requiredBytes)
    }

    fun isValidWorkspaceName(name: String): Boolean =
        name.isNotBlank() &&
            name != "." &&
            name != ".." &&
            !name.contains('/') &&
            !name.contains('\\') &&
            !name.contains('\u0000')

    fun validateWorkspaceMetas(workspaces: List<WorkspaceBackupMeta>) {
        val seen = hashSetOf<String>()
        workspaces.forEach { meta ->
            if (!isValidWorkspaceName(meta.name)) error("备份工作区名称无效：${meta.name}")
            if (!seen.add(meta.name)) error("备份工作区重复声明：${meta.name}")
            if (meta.fileCount < 0) error("备份工作区文件数无效：${meta.name}=${meta.fileCount}")
        }
    }

    fun validateWorkspaceFileCounts(workspaces: List<WorkspaceBackupMeta>, actualCounts: Map<String, Int>) {
        workspaces.forEach { meta ->
            val actual = actualCounts[meta.name] ?: 0
            if (actual != meta.fileCount) {
                error("备份工作区 ${meta.name} 文件数不一致：metadata=${meta.fileCount}，归档中=$actual")
            }
        }
    }
}
