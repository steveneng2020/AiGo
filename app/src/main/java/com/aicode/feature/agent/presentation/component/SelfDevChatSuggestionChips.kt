package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.theme.Spacing

/**
 * 聊天快捷建议：解释 / 修复 / 测试。
 *
 * 独立成块：上游按上下文生成建议，这里先提供固定入口（点一下把提示词填进输入框），
 * 不依赖模型额外请求；以后接入上下文生成时替换本文件即可。
 */
@Composable
@Composable
internal fun SelfDevGeneratedSuggestionChips(
    suggestions: List<String>,
    onSend: (String) -> Unit
) {
    if (suggestions.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        suggestions.take(3).forEach { text ->
            AssistChip(onClick = { onSend(text) }, label = { Text(text) })
        }
    }
}

internal fun SelfDevChatSuggestionChips(
    contextText: String = "",
    onPick: (String) -> Unit
) {
    val explain = stringResource(R.string.selfdev_suggestion_explain) to stringResource(R.string.selfdev_suggestion_explain_prompt)
    val fix = stringResource(R.string.selfdev_suggestion_fix) to stringResource(R.string.selfdev_suggestion_fix_prompt)
    val test = stringResource(R.string.selfdev_suggestion_test) to stringResource(R.string.selfdev_suggestion_test_prompt)
    // 只按上下文重排/取舍，不额外发请求：报错优先修复，代码优先解释与测试。
    val hasError = Regex("(?i)error|exception|failed|traceback|错误|报错|异常").containsMatchIn(contextText)
    val hasCode = contextText.contains("```")
    val suggestions = when {
        hasError -> listOf(fix, explain, test)
        hasCode -> listOf(explain, test, fix)
        else -> listOf(explain, fix, test)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        suggestions.forEach { (label, prompt) ->
            AssistChip(onClick = { onPick(prompt) }, label = { Text(label) })
        }
    }
}
