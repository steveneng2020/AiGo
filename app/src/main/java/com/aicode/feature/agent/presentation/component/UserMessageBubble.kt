package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import com.aicode.R
import com.aicode.core.theme.Spacing

/**
 * 用户消息气泡。
 *
 * 独立成 Composable 而不是写在消息列表里，是因为它有两个调用方：
 * 1. 消息列表本体；
 * 2. 设置页的样式选择器预览——预览必须与真实气泡**完全同源**，
 *    否则选择器里看着好看、实际聊天里是另一个样子。
 *
 * 外观（底色 / 描边 / 圆角 / 投影 / 文字色）全部由 [LocalChatBubbleStyle]
 * 决定，本组件不含任何样式判断逻辑。
 */
@Composable
internal fun UserMessageBubble(
    text: String,
    maxWidth: Dp,
    modifier: Modifier = Modifier,
    /** 插话：气泡首行加一行说明，与普通提问区分。 */
    interjection: Boolean = false
) {
    val shape = RoundedCornerShape(chatUserBubbleCorner())
    val borderColor = chatUserBubbleBorderColor()
    val usesShadow = chatUserBubbleUsesShadow()

    // 描边与投影互斥：两者叠加会在气泡边缘形成一圈灰晕。
    val surfaceModifier = if (usesShadow) {
        modifier
            .widthIn(max = maxWidth)
            .shadow(
                elevation = 3.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.10f),
                spotColor = Color.Black.copy(alpha = 0.10f)
            )
    } else {
        modifier.widthIn(max = maxWidth)
    }

    Surface(
        shape = shape,
        color = chatUserBubbleColor(),
        border = if (borderColor == Color.Transparent) null else BorderStroke(1.dp, borderColor),
        modifier = surfaceModifier
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = Spacing.md,
                vertical = Spacing.sm
            )
        ) {
            if (interjection) {
                // 标识行用品牌色 + 小字号：一眼能看出这不是普通提问，但不抢正文注意力。
                Text(
                    text = stringResource(R.string.chat_interjection_header),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(Spacing.xs))
            }
            val textColor = chatUserBubbleTextColor()
            SelectionContainer {
                CompositionLocalProvider(
                    LocalTextSelectionColors provides TextSelectionColors(
                        handleColor = textColor,
                        backgroundColor = textColor.copy(alpha = 0.24f),
                    )
                ) {
                    Text(
                        text = text,
                        color = textColor,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp)
                    )
                }
            }
        }
    }
}
