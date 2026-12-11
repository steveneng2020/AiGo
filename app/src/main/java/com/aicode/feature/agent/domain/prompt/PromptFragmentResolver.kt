package com.aicode.feature.agent.domain.prompt

import java.io.File

/**
 * `prompts.custom/` 的片段解析规则（纯文件系统逻辑，便于单测）。
 *
 * 目录里分两类片段：
 * - 顶层 `<两位数字>-<名称>.md`：数字即身份。数字命中内置静态片段即为覆盖，否则作为新增片段并入静态基线按数字排序。
 * - 其它文件（含 `agent/` 子目录）：按精确同名覆盖，无数字身份。
 */
internal object PromptFragmentResolver {

    /** 存在该文件即完全禁用内置提示词（仅主代理生效）。 */
    const val DISABLE_BUILTIN_FILE = ".no-builtin"

    /** 片段文件旁的禁用标记：`<片段文件名>.disabled`。 */
    const val DISABLED_SUFFIX = ".disabled"

    fun disabledMarker(file: File): File = File(file.parentFile, file.name + DISABLED_SUFFIX)

    fun isDisabled(file: File): Boolean = disabledMarker(file).isFile

    fun setDisabled(file: File, disabled: Boolean): Boolean = try {
        val marker = disabledMarker(file)
        if (disabled) marker.writeText("") else if (marker.isFile) marker.delete()
        true
    } catch (_: Exception) {
        false
    }

    private val NUMBERED = Regex("""^(\d{2})-(.+)\.md$""")

    /** 顶层数字片段的数字值；非两位数字前缀返回 null。 */
    fun parseNumber(fileName: String): Int? =
        NUMBERED.matchEntire(fileName)?.groupValues?.get(1)?.toInt()

    /**
     * 目录顶层 `<两位数字>-<名称>.md` 文件，按数字升序。
     * 同一数字有多个文件时只保留字典序首个，避免排序不稳定。
     */
    fun numberedFragments(dir: File): List<Pair<Int, File>> {
        val files = dir.listFiles() ?: return emptyList()
        val byNumber = LinkedHashMap<Int, File>()
        files.filter { it.isFile && !it.name.endsWith(DISABLED_SUFFIX) }
            .sortedBy { it.name }
            .forEach { file ->
                val number = parseNumber(file.name) ?: return@forEach
                byNumber.putIfAbsent(number, file)
            }
        return byNumber.entries.sortedBy { it.key }.map { it.key to it.value }
    }

    /** `.no-builtin` 是否存在。 */
    fun isBuiltinDisabled(dir: File): Boolean = File(dir, DISABLE_BUILTIN_FILE).isFile
}