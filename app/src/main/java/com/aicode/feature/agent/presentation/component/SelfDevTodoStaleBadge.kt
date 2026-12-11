package com.aicode.feature.agent.presentation.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.theme.semanticColors
import com.aicode.feature.agent.domain.model.TodoItem
import com.aicode.feature.agent.domain.model.TodoStatus

/** 待办停滞标记：有未完成项且最早一项超过 8 分钟没更新。 */
@Composable
internal fun SelfDevTodoStaleBadge(items: List<TodoItem>) {
    val pending = items.filter {
        it.status == TodoStatus.PENDING || it.status == TodoStatus.IN_PROGRESS
    }
    val stale = pending.isNotEmpty() &&
        pending.minOf { it.updatedAt } < System.currentTimeMillis() - 8 * 60 * 1000
    if (!stale) return
    Text(
        text = stringResource(R.string.todo_stale_badge),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.semanticColors.warning
    )
}
