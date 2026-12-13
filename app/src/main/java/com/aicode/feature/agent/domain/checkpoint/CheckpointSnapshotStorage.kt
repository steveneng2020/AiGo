package com.aicode.feature.agent.domain.checkpoint

import com.aicode.feature.workspace.domain.FileAccessProvider
import com.aicode.feature.workspace.domain.sha256Fingerprint
import java.io.File

/** Checkpoint file compatibility; session ownership, conflict checks and locking stay with the manager. */
internal object CheckpointSnapshotStorage {
    const val MAX_BYTES = 8L * 1024 * 1024
    private const val FORMAT = "raw-bytes-v1"
    private fun marker(file: File) = File(file.path + ".format")

    class Original(val bytes: ByteArray, val fingerprint: String?)

    fun capture(access: FileAccessProvider, path: String, exists: Boolean): Original {
        if (!exists) return Original(ByteArray(0), null)
        val bytes = access.readBytes(path, MAX_BYTES)
        return Original(bytes, sha256Fingerprint(bytes))
    }

    fun write(file: File, bytes: ByteArray) {
        file.writeBytes(bytes)
        marker(file).writeText(FORMAT)
    }

    // Presence of the sidecar (not the source extension or marker text) selects raw bytes.
    fun read(file: File): SnapshotContent = if (marker(file).isFile) {
        SnapshotContent.Bytes(file.readBytes())
    } else {
        SnapshotContent.LegacyText(file.readText())
    }

    sealed interface SnapshotContent {
        fun restore(access: FileAccessProvider, path: String)

        class Bytes(private val bytes: ByteArray) : SnapshotContent {
            override fun restore(access: FileAccessProvider, path: String) = access.writeBytes(path, bytes, overwrite = true)
        }

        class LegacyText(private val text: String) : SnapshotContent {
            override fun restore(access: FileAccessProvider, path: String) = access.writeFile(path, text, overwrite = true)
        }
    }

    /**
     * 是否属于应用自身的数据目录（附件、记忆、规范、角色等）。
     *
     * 这些目录存的是「对话与配置」而不是「用户代码」，不应被代码回滚影响：
     * 回滚它们的 CREATE 快照会直接删文件，而删除附件正是用户看到的
     * 「恢复后图片丢了」。按路径片段判断：附件在 `<workspace>/.aicode/attachments/`，
     * 但用户也可能把工作区设到别处，所以路径分隔符两侧都匹配。
     */
    fun isAppOwnedPath(filePath: String): Boolean {
        val normalized = filePath.replace('\\', '/')
        return normalized.contains("/.aicode/attachments/") ||
            normalized.contains("/.aicode/memory/") ||
            normalized.contains("/.aicode/standards/") ||
            normalized.contains("/.aicode/roles/") ||
            normalized.contains("/.aicode/agents/")
    }
}
