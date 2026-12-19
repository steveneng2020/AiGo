package com.aicode.feature.schedule.selfdev

import com.aicode.feature.agent.domain.model.TodoItem
import com.aicode.feature.agent.domain.model.TodoStatus

/** 定时任务与待办的联动（自研）：把未完成待办拼成指令附加上下文，由 AI 用 todo 工具继续维护。 */
internal object SelfDevScheduledTaskLinkage {
    private const val MAX_TODOS = 12
    private const val MAX_DESCRIPTION = 120

    fun appendTodoContext(prompt: String, todos: List<TodoItem>): String {
        val open = todos.filter { it.status != TodoStatus.COMPLETED }.take(MAX_TODOS)
        if (open.isEmpty()) return prompt
        return buildString {
            appendLine(prompt.trim())
            appendLine()
            appendLine("【当前会话待办（${open.size} 条未完成；触发后请继续处理并用 todo 工具更新状态）】")
            open.forEachIndexed { index, item ->
                val mark = if (item.status == TodoStatus.IN_PROGRESS) "[进行中]" else "[待办]"
                val desc = item.description.trim().take(MAX_DESCRIPTION)
                appendLine("${index + 1}. $mark ${item.subject}${if (desc.isNotEmpty()) " — $desc" else ""}")
            }
        }.trimEnd()
    }
}
