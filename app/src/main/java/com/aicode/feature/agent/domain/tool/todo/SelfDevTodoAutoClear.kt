package com.aicode.feature.agent.domain.tool.todo

import com.aicode.feature.agent.data.local.entity.TodoItemEntity
import com.aicode.feature.agent.domain.model.TodoStatus

/**
 * 待办清单是否已全部完成。
 *
 * 全部完成即自动清空：避免「7/7 完成」的旧清单一直挂在输入框上方。
 * 未完成时保留 completed 项，计数才能显示「已完成/总数」而不是只减分母。
 */
internal fun isAllTodosCompleted(items: List<TodoItemEntity>): Boolean =
    items.isNotEmpty() && items.all { it.status == TodoStatus.COMPLETED.name }
