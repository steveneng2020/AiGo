package com.aicode.feature.backup.selfdev

import java.io.File

/** 备份导入前的轻量预检：空间不足或格式版本过新时提前失败，避免写入半成品。 */
internal object SelfDevBackupPreflight {
    const val MIN_TEMP_BYTES = 8L * 1024 * 1024

    fun validateBackupSchema(schemaVersion: Int, currentVersion: Int) {
        if (schemaVersion > currentVersion) {
            error("备份的数据库版本 v$schemaVersion 高于本应用 v$currentVersion，请升级应用")
        }
        if (schemaVersion <= 0) error("备份缺少有效的数据库版本")
    }

    fun requireUsableSpace(dir: File, requiredBytes: Long = MIN_TEMP_BYTES) {
        val usable = dir.usableSpace
        if (usable in 1 until requiredBytes) {
            error("可用存储空间不足：需要至少 ${requiredBytes / 1024 / 1024} MB，当前可用 ${usable / 1024 / 1024} MB")
        }
    }
}
