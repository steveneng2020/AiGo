package com.aicode.feature.settings.selfdev

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.SegmentedTabs
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketScreen
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketViewModel

const val SKILLS_HUB_TAB_SKILLS = "skills"
const val SKILLS_HUB_TAB_MARKET = "market"

/** 技能与技能市场共用一个入口（类似插件/插件商店），顶部页签切换。 */
@Composable
internal fun SelfDevSkillsHub(
    selectedTab: String,
    onSelectTab: (String) -> Unit,
    marketViewModel: SelfDevSkillMarketViewModel,
    onTrialSkill: (String) -> Unit = {},
    skillsContent: @Composable () -> Unit
) {
    val unseenUpdates by marketViewModel.unseenUpdateIds.collectAsStateWithLifecycle()
    val marketLabel = if (unseenUpdates.isNotEmpty()) "技能市场 (${unseenUpdates.size})" else "技能市场"
    Column(modifier = Modifier.fillMaxSize()) {
        SegmentedTabs(
            selected = if (selectedTab == SKILLS_HUB_TAB_MARKET) 1 else 0,
            labels = listOf("技能", marketLabel),
            onSelect = { index ->
                onSelectTab(if (index == 1) SKILLS_HUB_TAB_MARKET else SKILLS_HUB_TAB_SKILLS)
            },
            modifier = Modifier.padding(horizontal = Spacing.lg).padding(top = Spacing.sm, bottom = Spacing.xs),
            enabled = true
        )
        Box(modifier = Modifier.weight(1f)) {
            if (selectedTab == SKILLS_HUB_TAB_MARKET) {
                SelfDevSkillMarketScreen(marketViewModel, onTrialSkill = onTrialSkill)
            } else {
                skillsContent()
            }
        }
    }
}
