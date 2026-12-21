package com.aicode.feature.settings.presentation.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.theme.semanticColors
import com.aicode.feature.settings.data.repository.ChatBubbleStyle
import compose.icons.FeatherIcons
import compose.icons.feathericons.MessageSquare
import com.aicode.core.ui.SettingsRow

/** 设置首页的气泡样式入口，行尾与选择弹层使用同一份已选样式。 */
@Composable
internal fun ChatBubbleStyleSettingsRow(selected: ChatBubbleStyle, onClick: () -> Unit) {
    SettingsRow(
        icon = FeatherIcons.MessageSquare,
        iconKey = "settings.chatBubble",
        title = stringResource(R.string.chat_bubble_title),
        onClick = onClick,
        trailing = {
            Text(
                text = stringResource(selected.nameRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.semanticColors.subtleText
            )
        }
    )
}
