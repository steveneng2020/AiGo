package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.domain.model.AgentUIMessage
import com.aicode.feature.agent.domain.model.MessageRole

/**
 * 插话消息在气泡**外侧**的两层视觉标识与附件间距策略。
 *
 * ## 为什么独立成文件（自研成块审计，参照 HandoffDialogs.kt 样板）
 *
 * 插话（用户在 Agent 运行时打断塞进来的消息）是本方自研功能，上游没有。
 * 它的完整视觉标识共三层：气泡上方说明「怎么来的」、气泡内首行说明「是什么内容」、
 * 末行确认「AI 已收到并优先处理」。中间一层随气泡主体住在 [UserMessageBubble]；
 * 上方说明行与末行确认原先直接写在 `MessageBubbles.AgentMessageItem` 的组合函数体内，
 * 与上游消息渲染逻辑混在一起。抽出来后 `MessageBubbles` 只留一行调用，
 * 上游高频文件里的自研占位收敛到本文件。
 *
 * 三层缺一不可：2026-12-12 真机验收曾发现只剩中间一层——上方行在重写用户气泡时漏搬、
 * 确认文案在上游合并时被覆盖。接线存活由 SelfDevelopedWiringTest 锁定。
 */

/**
 * 气泡上方说明行：仅用户插话消息渲染。
 *
 * 必须作为气泡上方的**独立行**存在：若放进正文那个 Row，[fillMaxWidth] 会占满横向空间，
 * 气泡被挤到零宽而看不见，只留正文溢出叠在附件上。
 */
@Composable
internal fun SelfDevInterjectionHeader(message: AgentUIMessage) {
    if (message.role != MessageRole.USER || !message.isUserInterjection) return
    Text(
        text = stringResource(R.string.chat_bg_user_interjection),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.xs)
    )
}

/**
 * 末行确认文案：仅用户插话消息渲染，统一排在最后。
 *
 * 带附件时排在文件/图片下方，不带附件就在气泡下方。放在附件之前会让
 * 「已打断…并优先处理」卡在气泡与图片中间，把两者拆开。
 */
@Composable
internal fun SelfDevInterjectionAck(message: AgentUIMessage) {
    if (message.role != MessageRole.USER || !message.isUserInterjection) return
    Text(
        text = stringResource(R.string.chat_interjection_ack),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.End,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xs)
    )
}

/**
 * 插话附件与气泡的间距：插话的图片/文件要紧贴气泡，top padding 归零；
 * 普通消息沿用默认的 [Spacing.xs]。归零是为了避免与 [ImageAttachmentBlock] 内部
 * 那道 top 叠出双倍空隙，把气泡和图片硬生生分开。
 */
internal fun selfDevInterjectionAttachmentTopPadding(message: AgentUIMessage): Dp =
    if (message.isUserInterjection) 0.dp else Spacing.xs
