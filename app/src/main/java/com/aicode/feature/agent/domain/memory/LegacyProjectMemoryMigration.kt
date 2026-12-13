package com.aicode.feature.agent.domain.memory

import com.aicode.core.util.FileLogger
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest

internal object LegacyProjectMemoryMigration {
    private const val TAG = "ProjectMemorySource"

    fun migrate(base: File, target: File, projectRoot: String) {
        if (target.exists()) return
        val legacy = File(base, legacyProjectKey(projectRoot))
        if (!legacy.exists() || legacy == target) return
        if (legacy.renameTo(target)) {
            FileLogger.i(TAG, "项目记忆目录已迁移：${legacy.name} -> ${target.name}")
        } else {
            FileLogger.w(
                TAG,
                "项目记忆目录迁移失败，旧记忆仍在 ${legacy.absolutePath}，请手动改名到 ${target.name}"
            )
        }
    }

    fun legacyProjectKey(workspacePath: String): String {
        val name = workspacePath.trimEnd('/').substringAfterLast('/').ifBlank { "default" }
        val digest = MessageDigest.getInstance("MD5")
            .digest(workspacePath.toByteArray(Charsets.UTF_8))
        val hash = BigInteger(1, digest).toString(16).padStart(32, '0').take(8)
        return "$name-$hash"
    }
}
