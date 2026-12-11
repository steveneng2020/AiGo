package com.aicode.feature.agent.domain.tool.todo

/** 待办清空策略：全部完成时自动清空，避免残留“7/7 完成”。 */
internal object SelfDevTodoPolicy {
    fun shouldAutoClear(statuses: List<String>): Boolean =
        statuses.isNotEmpty() && statuses.all { it == "COMPLETED" }
}
