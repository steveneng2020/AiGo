package com.aicode.feature.settings.selfdev

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.core.ui.FloatingTabBar
import com.aicode.core.ui.FloatingTabItem
import com.aicode.feature.settings.presentation.component.settingsPageBackground
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketScreen
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.Book
import compose.icons.feathericons.ShoppingBag

const val SKILLS_HUB_TAB_SKILLS = "skills"
const val SKILLS_HUB_TAB_MARKET = "market"

/** 技能与技能市场共用一个入口（类似插件/插件商店），底部悬浮页签切换。 */
@Composable
internal fun SelfDevSkillsHub(
    selectedTab: String,
    onSelectTab: (String) -> Unit,
    marketViewModel: SelfDevSkillMarketViewModel,
    onTrialSkill: (String) -> Unit = {},
    skillsSelectionActive: Boolean = false,
    skillsContent: @Composable () -> Unit
) {
    val unseenUpdates by marketViewModel.unseenUpdateIds.collectAsStateWithLifecycle()
    val marketLabel = if (unseenUpdates.isNotEmpty()) "技能市场 (${unseenUpdates.size})" else "技能市场"
    val initialPage = if (selectedTab == SKILLS_HUB_TAB_MARKET) 1 else 0
    val pagerState = rememberPagerState(initialPage = initialPage) { 2 }

    LaunchedEffect(pagerState.currentPage) {
        onSelectTab(
            if (pagerState.currentPage == 1) SKILLS_HUB_TAB_MARKET else SKILLS_HUB_TAB_SKILLS
        )
    }
    LaunchedEffect(selectedTab) {
        val page = if (selectedTab == SKILLS_HUB_TAB_MARKET) 1 else 0
        if (pagerState.currentPage != page) pagerState.animateScrollToPage(page)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            if (page == 1) {
                SelfDevSkillMarketScreen(marketViewModel, onTrialSkill = onTrialSkill)
            } else {
                skillsContent()
            }
        }
        val hideTabBar = skillsSelectionActive && selectedTab == SKILLS_HUB_TAB_SKILLS
        if (!hideTabBar) {
            FloatingTabBar(
                pagerState = pagerState,
                items = listOf(
                    FloatingTabItem(FeatherIcons.Book, "技能"),
                    FloatingTabItem(FeatherIcons.ShoppingBag, marketLabel)
                ),
                maskColor = settingsPageBackground(),
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}
