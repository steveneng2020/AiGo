package com.aicode.feature.agent.presentation.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import com.aicode.feature.agent.domain.model.AgentAttachment

@Composable
internal fun ExternalImageAttachmentBlock(attachment: AgentAttachment, topPadding: Dp) {
    SelfDevExternalImageAttachmentBlock(attachment = attachment, topPadding = topPadding)
}
