package com.aicode.feature.editor.domain.lsp

import com.aicode.feature.workspace.domain.model.WorkspaceRef
import com.aicode.core.lsp.LspServerSpec
import kotlinx.serialization.Serializable

/**
 * 用户明确选择的第三方 LSP server 记录。
 *
 * 只按工作区 [WorkspaceRef] + 语言保存；[pluginRevision] 是插件安装修订号，
 * 修订号变化意味着插件代码已不同，必须让用户重新确认，绝不沿用旧的第三方授权。
 */

@Serializable
data class LspServerChoice(
    val backendInstanceId: String,
    val workspaceId: String,
    val languageId: String,
    val serverId: String,
    val pluginRevision: String? = null,
    val chosenAt: Long = 0
) {
    fun matches(spec: LspServerSpec): Boolean =
        serverId == spec.id &&
            languageId == spec.languageId &&
            pluginRevision == spec.pluginRevision

    companion object {
        fun keyOf(ref: WorkspaceRef, languageId: String): String =
            "${ref.stableKey}\u0000$languageId"
    }

    val key: String get() = keyOf(WorkspaceRef(backendInstanceId, workspaceId), languageId)
}
