package com.aicode.feature.agent.presentation.component

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.feature.settings.data.repository.ChatBubbleStyle

internal object ChatBubbleStyleRules {
    /** 固定底色保持预设外观；VALENTINE 和 ORIGINAL 使用主题容器色。 */
    fun background(style: ChatBubbleStyle, colors: ColorScheme): Color = when (style) {
        // 四套白底样式共用纯白，靠描边/投影区分。
        //
        // 用固定白而不是 `surface`：`surface` 在深色主题下是深灰，
        // 而这几套样式的字色是固定的深色，两者组合会变成深字压深底。
        // 白底黑字是这几套样式的定义特征，不该随主题反转。
        ChatBubbleStyle.CLASSIC,
        ChatBubbleStyle.SHADOW,
        ChatBubbleStyle.MINIMAL,
        ChatBubbleStyle.SQUARE -> Color(0xFFFFFFFF)
        ChatBubbleStyle.DARK -> Color(0xFF2B2B2E)
        ChatBubbleStyle.GREEN -> Color(0xFF95EC69)
        ChatBubbleStyle.VALENTINE -> colors.surfaceVariant
        ChatBubbleStyle.ORIGINAL -> colors.primaryContainer
    }

    /**
     * 用户气泡描边色：无描边的样式返回 [Color.Transparent]，调用方据此不画边。
     *
     * CLASSIC 在浅色底上用纯黑描边（白底黑框的「纸片感」是这套样式的全部特征），
     * 深色主题下改用 onSurface，否则黑边黑底完全看不见。
     */
    fun border(style: ChatBubbleStyle, colors: ColorScheme): Color = when (style) {
        ChatBubbleStyle.CLASSIC ->
            if (colors.background.luminance() > 0.5f) {
                Color(0xFF000000)
            } else {
                colors.onSurface
            }
        ChatBubbleStyle.SQUARE -> Color(0xFF2B2B2E)
        ChatBubbleStyle.VALENTINE -> colors.outline
        // 投影样式自带层次，再描一圈边会显得脏；绿/暗夜/极简/原版均为纯色块。
        ChatBubbleStyle.SHADOW,
        ChatBubbleStyle.MINIMAL,
        ChatBubbleStyle.DARK,
        ChatBubbleStyle.GREEN,
        ChatBubbleStyle.ORIGINAL -> Color.Transparent
    }

    /**
     * 用户消息文字。
     *
     * 只有 VALENTINE 与 ORIGINAL 的底色取自主题（surfaceVariant /
     * primaryContainer），这两套才用主题的配套文字色。
     *
     * 其余样式的底色都是**固定色**，不随主题变化，文字也必须固定：
     * - DARK 是深灰底 → 浅色字；
     * - GREEN 是微信绿、另四套是白底 → 深色字。深色主题下若用 `onSurface`
     *   （浅色），就会出现「浅字压白底 / 浅字压浅绿」，几乎不可读。
     */
    fun text(style: ChatBubbleStyle, colors: ColorScheme): Color = when (style) {
        ChatBubbleStyle.DARK -> Color(0xFFF2F2F4)
        ChatBubbleStyle.GREEN -> Color(0xFF1A1A1A)
        ChatBubbleStyle.CLASSIC,
        ChatBubbleStyle.SHADOW,
        ChatBubbleStyle.MINIMAL,
        ChatBubbleStyle.SQUARE -> Color(0xFF1A1A1A)
        ChatBubbleStyle.VALENTINE -> colors.onSurfaceVariant
        ChatBubbleStyle.ORIGINAL -> colors.onPrimaryContainer
    }

    /**
     * 气泡是否用投影而非描边。
     *
     * 投影画在容器外，与描边互斥：两者叠加会在气泡边缘形成一圈灰晕。
     */
    fun usesShadow(style: ChatBubbleStyle): Boolean =
        style == ChatBubbleStyle.SHADOW

    /** 气泡圆角：漫画方格要方正，绿色/极简要更圆。 */
    fun corner(style: ChatBubbleStyle): Dp = when (style) {
        ChatBubbleStyle.SQUARE -> 2.dp
        ChatBubbleStyle.MINIMAL, ChatBubbleStyle.GREEN -> 16.dp
        else -> ChatStyle.bubbleCorner
    }
}
