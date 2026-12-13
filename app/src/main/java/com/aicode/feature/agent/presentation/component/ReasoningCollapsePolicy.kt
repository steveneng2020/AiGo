package com.aicode.feature.agent.presentation.component

/** 按当前状态而非 live → 完成的转换判定：落库后气泡可能直接以已完成状态重建。 */
internal fun shouldAutoCollapseReasoning(
    live: Boolean,
    defaultExpanded: Boolean,
    expandedOverride: Boolean?
): Boolean = !live && defaultExpanded && expandedOverride == null
