package com.aicode.feature.agent.domain.prompt

/** 每次子代理构建只读一份规范。首个显式插槽决定位置；所有模板都没有插槽时在末尾补全文。 */
internal class SubAgentStandards(private val content: String?) {
    private var placed = false

    fun render(template: String, renderPart: (String) -> String = { it }): String =
        template.split(PLACEHOLDER).mapIndexed { index, part ->
            val prefix = if (index > 0 && !placed) {
                placed = true
                content.orEmpty()
            } else ""
            prefix + renderPart(part)
        }.joinToString("")

    fun fallback(): String? = content?.takeUnless { placed || it.isBlank() }

    companion object {
        const val PLACEHOLDER = "{{AICODE_STANDARDS}}"
    }
}
