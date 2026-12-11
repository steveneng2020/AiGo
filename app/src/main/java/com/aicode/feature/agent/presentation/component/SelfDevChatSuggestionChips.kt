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
internal fun SelfDevChatSuggestionChips(onPick: (String) -> Unit) {
    val suggestions = listOf(
        stringResource(R.string.selfdev_suggestion_explain) to stringResource(R.string.selfdev_suggestion_explain_prompt),
        stringResource(R.string.selfdev_suggestion_fix) to stringResource(R.string.selfdev_suggestion_fix_prompt),
        stringResource(R.string.selfdev_suggestion_test) to stringResource(R.string.selfdev_suggestion_test_prompt)
    )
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
