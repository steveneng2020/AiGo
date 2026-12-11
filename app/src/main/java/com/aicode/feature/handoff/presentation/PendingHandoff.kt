package com.aicode.feature.handoff.presentation

import com.aicode.feature.handoff.domain.HandoffDocument

/** 已生成、等待用户预览/编辑的交接文档。 */
data class PendingHandoff(
    val sourceSessionId: String,
    val document: HandoffDocument,
    val text: String
)
