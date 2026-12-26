package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.aicode.core.theme.Spacing

/**
 * 「权限与能力」合并页：AI 能力授权开关 + Root 范围与确认同页呈现。
 * 系统授权的状态与跳转统一在「权限健康」页，本页只放应用内同意开关，避免状态两处重复。
 * 原 Root 权限页入口深链重定向到本页。
 */
@Composable
internal fun SelfDevPermissionsHubSection() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        CapabilitySettingsSection()
        RootSection(embedded = true)
    }
}