package com.aicode.core.lsp

import kotlinx.serialization.json.JsonObject

/**
 * 一个本地 LSP server 的静态描述。
 *
 * 位置说明（2026-12-08 审计 B 的问题 1.3）：本类原在
 * `feature/editor/domain/lsp/LspModels.kt`，但 `feature/plugin/domain/LspPluginRegistry`
 * 也要用它贡献 server 描述，形成 plugin → editor 的依赖。移到 core/lsp 后
 * 两侧都只依赖 core，断掉双向依赖的一条边。
 *
 * 插件贡献的全局 id 为 `<pluginId>:<id>`，内置 server 为 `builtin:<id>`；
 * [extensions] 为不带点的小写扩展名，[filenames] 按文件名精确匹配。
 */
data class LspServerSpec(
    val id: String,
    val name: String,
    val languageId: String,
    val extensions: Set<String>,
    val filenames: Set<String> = emptySet(),
    val command: List<String>,
    val initializationOptions: JsonObject? = null,
    val settings: JsonObject = JsonObject(emptyMap()),
    val pluginRevision: String? = null,
    /** 用户点按安装按钮时才执行的容器内命令；null 表示插件未声明。 */
    val install: List<String>? = null
) {

    fun matches(path: String): Boolean {
        val fileName = path.substringAfterLast('/').substringAfterLast('\\')
        if (fileName.isEmpty()) return false
        if (fileName in filenames) return true
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot == fileName.lastIndex) return false
        val extension = fileName.substring(dot + 1)
        return extensions.any { it.trimStart('.').equals(extension, ignoreCase = true) }
    }
}
