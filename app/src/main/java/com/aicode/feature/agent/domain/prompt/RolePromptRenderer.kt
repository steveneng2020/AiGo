package com.aicode.feature.agent.domain.prompt

/** 角色身份替换 00；只有纯自定义模式才在缺少该编号时补上身份。 */
internal object RolePromptRenderer {
    fun render(fragments: List<PromptFragment>, identity: String, customOnly: Boolean): String {
        val selected = if (customOnly) fragments.filter { it.editable } else fragments
        val bodies = buildList {
            if (customOnly && identity.isNotBlank() && selected.none { it.number == 0 }) add(identity.trim())
            for (fragment in selected) {
                val body = if (fragment.number == 0 && identity.isNotBlank()) {
                    PromptFragment.stripDescription(identity)
                } else fragment.body
                body.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
        return bodies.joinToString("\n\n")
    }
}
