package com.aicode.feature.backup.data

import com.aicode.feature.backup.domain.BackupOptions
import com.aicode.feature.backup.domain.RestoreStats
import java.io.File
import java.io.InputStream

/** filesDir/aicode 绑定到容器的 /root/.aicode；归档中只存相对路径，以便跨设备还原。 */
internal class UserDirectoryBackupArchive(
    private val filesDir: () -> File,
    private val warn: (String) -> Unit
) {
    fun writeEntries(options: BackupOptions, writeEntry: (String, ByteArray) -> Unit) {
        if (options.memories) {
            writeUserDirEntries(MEMORY_PREFIX, "memory", writeEntry) { it.isFile && it.extension.equals("md", ignoreCase = true) }
        }
        if (options.skills) {
            writeUserDirEntries(SKILLS_PREFIX, "skills", writeEntry) { it.isFile }
        }
        if (options.plugins) {
            // 仅已安装的插件本体；插件私有数据与密钥走宿主的 pluginIds 通道。
            writeUserDirEntries("plugins/", "plugins", writeEntry) { it.isFile }
        }
    }

    private fun writeUserDirEntries(
        prefix: String,
        dirName: String,
        writeEntry: (String, ByteArray) -> Unit,
        accept: (File) -> Boolean
    ) {
        val root = File(File(filesDir(), "aicode"), dirName)
        if (!root.isDirectory) return
        root.walkTopDown().forEach { file ->
            if (!file.isFile || !accept(file)) return@forEach
            if (java.nio.file.Files.isSymbolicLink(file.toPath())) return@forEach
            val rel = file.relativeTo(root).invariantSeparatorsPath
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
            writeEntry(prefix + rel, bytes)
        }
    }

    /** 仅处理记忆和技能；plugins/ 导入仍由宿主的插件权限通道处理。 */
    fun restoreEntry(tar: InputStream, entryName: String): RestoreStats? = when {
        entryName.startsWith(MEMORY_PREFIX) && restoreUserDirEntry(tar, entryName, MEMORY_PREFIX, "memory") ->
            RestoreStats(memories = 1)
        entryName.startsWith(SKILLS_PREFIX) && restoreUserDirEntry(tar, entryName, SKILLS_PREFIX, "skills") ->
            RestoreStats(skills = 1)
        else -> null
    }

    private fun restoreUserDirEntry(tar: InputStream, entryName: String, prefix: String, dirName: String): Boolean {
        val root = File(File(filesDir(), "aicode"), dirName)
        val rel = entryName.removePrefix(prefix)
        if (rel.isBlank()) return false
        val target = File(root, rel)
        if (!isInside(root, target)) {
            warn("跳过越界路径：$entryName")
            return false
        }
        return runCatching {
            target.parentFile?.mkdirs()
            target.outputStream().use { out -> tar.copyTo(out) }
            true
        }.getOrElse {
            warn("还原 $entryName 失败：${it.message}")
            false
        }
    }

    private fun isInside(root: File, target: File): Boolean = runCatching {
        val r = root.canonicalFile
        val t = target.canonicalFile
        t == r || t.path.startsWith(r.path + File.separator)
    }.getOrDefault(false)

    private companion object {
        const val MEMORY_PREFIX = "memory/"
        const val SKILLS_PREFIX = "skills/"
    }
}
