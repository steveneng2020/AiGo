package com.aicode.feature.settings.presentation.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.ExpandableChevronIcon
import com.aicode.feature.settings.domain.changelog.ChangelogRelease
import com.aicode.feature.settings.domain.changelog.ChangelogSection

/** 默认完全展开的版本数：与发版说明的习惯一致，最近三个版本最常被回看。 */
private const val DEFAULT_EXPANDED_RELEASES = 3

/**
 * 关于页的「更新内容」区块。
 *
 * 数据来自 APK 内置的 `CHANGELOG.md`（构建期从仓库根复制），与 GitHub Release 页同源。
 * 最近 [DEFAULT_EXPANDED_RELEASES] 个版本各自完整展开、平铺展示，剩下的默认收起，
 * 由底部「更多更新日记（共 N 个版本）」一次性展开——翻旧版本是低频动作，
 * 不该让它在首屏占掉大半屏。
 *
 * 每个版本一个小节标题（新增 / 优化 / 修复 / 上游同步），条目内粗体短语单独成行加粗，
 * 说明跟在下面：原文一条就是「短语 + 一整段说明」，挤成一段可读性很差。
 */
@Composable
internal fun ChangelogSectionCard(
    releases: List<ChangelogRelease>,
    modifier: Modifier = Modifier
) {
    if (releases.isEmpty()) return

    var showAll by remember { mutableStateOf(false) }
    val initial = releases.take(DEFAULT_EXPANDED_RELEASES)
    val rest = releases.drop(DEFAULT_EXPANDED_RELEASES)

    SettingsGroup(modifier = modifier) {
        SettingsGroupHeader(text = stringResource(R.string.about_changelog_title))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md)
                .padding(bottom = if (rest.isEmpty()) Spacing.md else 0.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg)
        ) {
            initial.forEach { release ->
                ChangelogReleaseBlock(release)
            }
            AnimatedVisibility(
                visible = showAll,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                    rest.forEach { release ->
                        ChangelogReleaseBlock(release)
                    }
                }
            }
        }

        if (rest.isNotEmpty()) {
            ChangelogMoreRow(
                expanded = showAll,
                versionCount = releases.size,
                onClick = { showAll = !showAll }
            )
        }
    }
}

@Composable
private fun ChangelogReleaseBlock(release: ChangelogRelease) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 每个版本一张虚线卡片：版本之间边界清楚，长列表也不会糊成一片。
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f),
                shape = RoundedCornerShape(12.dp)
            )
            .padding(horizontal = Spacing.md, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.app_name) + " " + release.version,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (release.date.isNotBlank()) {
                Spacer(Modifier.size(Spacing.sm))
                Text(
                    text = release.date,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        release.summary.forEach { paragraph ->
            Text(
                text = paragraph,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        release.sections.forEach { section ->
            if (section.entries.isEmpty()) return@forEach
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (section.title.isNotBlank()) {
                    Text(
                        text = section.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = Spacing.xs)
                    )
                }
                section.entries.forEach { entry ->
                    // 上游同步的条目自带「新增 · / 改进 · / 修复 ·」类型前缀，
                    // 而这一整节又统一归在「上游同步」标题下——前缀保留：
                    // 它说明的是一条上游改动本身属于哪类，与本节的「来源」是两回事。
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (entry.title.isNotBlank()) {
                            Text(
                                text = "· " + entry.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (entry.detail.isNotBlank()) {
                            Text(
                                text = if (entry.title.isBlank()) "· " + entry.detail else entry.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangelogMoreRow(
    expanded: Boolean,
    versionCount: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (expanded) {
                stringResource(R.string.about_changelog_collapse)
            } else {
                stringResource(R.string.about_changelog_more_with_count, versionCount)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
        )
        ExpandableChevronIcon(
            expanded = expanded,
            tint = MaterialTheme.colorScheme.primary
        )
    }
}
