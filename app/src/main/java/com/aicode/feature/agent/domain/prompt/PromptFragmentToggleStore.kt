package com.aicode.feature.agent.domain.prompt

import com.aicode.core.util.FileLogger
import java.io.File
import java.io.IOException

/** 逐条开关归属于片段文件；全局禁用内置的标记独立于片段的清理周期。 */
internal object PromptFragmentToggleStore {
    const val DISABLE_BUILTIN_FILE = ".no-builtin"
    private const val SUFFIX = ".disabled"

    private fun marker(file: File) = File(file.parentFile, file.name + SUFFIX)

    fun isDisabled(file: File): Boolean = marker(file).isFile

    fun setEnabled(file: File, enabled: Boolean): Boolean =
        file.isFile && setMarker(marker(file), !enabled)

    fun isBuiltinDisabled(dir: File): Boolean = File(dir, DISABLE_BUILTIN_FILE).isFile

    fun setBuiltinDisabled(dir: File, disabled: Boolean): Boolean =
        setMarker(File(dir, DISABLE_BUILTIN_FILE), disabled)

    private fun setMarker(marker: File, present: Boolean): Boolean = try {
        if (present) {
            marker.parentFile?.mkdirs()
            marker.isFile || marker.createNewFile()
        } else {
            removeMarker(marker)
        }
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun removeMarker(marker: File): Boolean =
        !marker.exists() || (marker.isFile && marker.delete())

    fun deleteFragment(file: File): Boolean = file.delete() && removeMarker(marker(file))

    private fun sidecarNumber(file: File): Int? = if (file.name.endsWith(SUFFIX)) {
        PromptFragmentResolver.parseNumber(file.name.removeSuffix(SUFFIX))
    } else null

    fun removeNumber(dir: File?, number: Int) {
        if (dir == null || !dir.exists()) return
        val entries = dir.listFiles() ?: throw IOException("无法列出片段目录: $dir")
        for (entry in entries) {
            val ok = when {
                entry.isFile && PromptFragmentResolver.parseNumber(entry.name) == number -> deleteFragment(entry)
                sidecarNumber(entry) == number -> removeMarker(entry)
                else -> true
            }
            if (!ok) throw IOException("无法清理片段或标记: $entry")
        }
    }

    /** 仅计数删除的片段；清理孤立标记，但不碰其他文件的 .disabled。 */
    fun clearCustom(dir: File): Int {
        val entries = dir.listFiles().orEmpty()
        val deleted = entries.count { it.isFile && PromptFragmentResolver.parseNumber(it.name) != null && it.delete() }
        entries.filter { sidecarNumber(it) != null && !File(dir, it.name.removeSuffix(SUFFIX)).exists() }
            .forEach { if (!removeMarker(it)) FileLogger.w("PromptFragmentToggleStore", "无法清理片段标记: $it") }
        return deleted
    }
}
