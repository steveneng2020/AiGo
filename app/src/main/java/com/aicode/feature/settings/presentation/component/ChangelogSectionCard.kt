package com.aicode.feature.settings.presentation.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.ExpandableChevronIcon
import com.aicode.feature.settings.domain.changelog.ChangelogRelease
import com.aicode.feature.settings.domain.changelog.ChangelogSection
import com.aicode.feature.settings.domain.changelog.ChangelogWindowPolicy
import com.aicode.feature.settings.selfdev.SelfDevInternalChangelogBadge
import com.aicode.core.ui.SettingsGroup


/**
 * 把更新日记正文里的 `**粗体**` 与 `` `行内代码` `` 转成带样式的 [AnnotatedString]。
 *
 * 不解析就会在界面上原样显示星号和反引号；行内代码用等宽字体区分。
 * 标题的粗体由解析器拆成单独字段，不走这里。
 */
private fun markdownInline(text: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        val boldStart = text.indexOf("**", i).let { if (it < 0) Int.MAX_VALUE else it }
        val codeStart = text.indexOf('`', i).let { if (it < 0) Int.MAX_VALUE else it }
        if (boldStart == Int.MAX_VALUE && codeStart == Int.MAX_VALUE) {
            append(text.substring(i))
            break
        }
        if (boldStart <= codeStart) {
            val end = text.indexOf("**", boldStart + 2)
            if (end < 0) {
                // 落单的星号：原样保留，不要吃掉后面的正文。
                append(text.substring(i))
                break
            }
            append(text.substring(i, boldStart))
            if (end > boldStart + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(text.substring(boldStart + 2, end))
                }
            }
            i = end + 2
        } else {
            val end = text.indexOf('`', codeStart + 1)
            if (end < 0) {
                append(text.substring(i))
                break
            }
            append(text.substring(i, codeStart))
            if (end > codeStart + 1) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                    append(text.substring(codeStart + 1, end))
                }
            }
            i = end + 1
        }
    }
}

/** 日期 `2026-12-06` → `2026.12.06`，与版本号点分写法保持一致。 */
private fun dottedDate(date: String): String = date.replace('-', '.')

/**
 * 版本卡片的虚线描边。
 *
 * 用虚线而不是实线：卡片本身有淡淡的底色，实线描边会把版面切得很碎；
 * 虚线只暗示边界、不抢正文的注意力。
 */
private fun Modifier.dashedBorder(color: androidx.compose.ui.graphics.Color, radiusDp: Float) =
    drawBehind {
        drawRoundRect(
            color = color,
            topLeft = Offset(1f, 1f),
            size = Size(size.width - 2f, size.height - 2f),
            cornerRadius = CornerRadius(radiusDp * density, radiusDp * density),
            style = Stroke(
                width = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f)
            )
        )
    }

/**
 * 关于页的「更新内容」区块。
 *
 * 数据来自 APK 内置的 `CHANGELOG.md`（构建期从仓库根复制），与 GitHub Release 页同源。
 * 最近 [ChangelogWindowPolicy.LATEST_EXPANDED_COUNT] 个版本完整展开，其余版本最多再展示
 * [ChangelogWindowPolicy.RECENT_WINDOW] - [ChangelogWindowPolicy.LATEST_EXPANDED_COUNT] 个，由底部
 * 「更多更新日记（只展示最新 N 个版本）」一次性展开——翻旧版本是低频动作，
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
    val (initial, rest) = remember(releases) { ChangelogWindowPolicy.split(releases) }
    val visibleVersionCount = initial.size + rest.size

    SettingsGroup(modifier = modifier) {
        // 「更新内容」放在卡片内部顶端加横线，与参考实现的版式一致：
        // 它本是这一整块内容的标题，跑到卡片外面就成了另一行正文。
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.about_changelog_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md)
                .padding(top = Spacing.md)
                .padding(bottom = if (rest.isEmpty()) Spacing.md else 0.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            initial.forEach { release ->
                ChangelogReleaseBlock(release)
            }
            AnimatedVisibility(
                visible = showAll,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    rest.forEach { release ->
                        ChangelogReleaseBlock(release)
                    }
                }
            }
        }

        if (rest.isNotEmpty()) {
            ChangelogMoreRow(
                expanded = showAll,
                versionCount = visibleVersionCount,
                onClick = { showAll = !showAll }
            )
        }
    }
}

@Composable
private fun ChangelogReleaseBlock(release: ChangelogRelease) {
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 每个版本一张虚线卡片：版本之间边界清楚，长列表也不会糊成一片。
            .dashedBorder(color = borderColor, radiusDp = 12f)
            .padding(horizontal = Spacing.md, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val appName = stringResource(R.string.app_name)
            val versionTitle = buildString {
                append(appName)
                append(' ')
                append(release.version)
                release.versionCode?.let {
                    append(" vc")
                    append(it)
                }
            }
            Text(
                text = versionTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (release.date.isNotBlank()) {
                Spacer(Modifier.size(Spacing.sm))
                // 日期与版本号必须同字号、同字重：它们在同一行上是一个整体标题，
                // 字号差一级时日期看着像后面附注的小字，与版本号不成比例。
                // 颜色仍淡一级，用来区分「哪个是版本、哪个是日期」。
                Text(
                    text = dottedDate(release.date),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        release.summary.forEach { paragraph ->
            Text(
                text = markdownInline(paragraph),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        release.sections.forEach { section ->
            if (section.entries.isEmpty()) return@forEach
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (section.title.isNotBlank()) {
                    // 分类标题带冒号，与参考实现一致：它是一组条目的引导语，
                    // 不带冒号时读起来像又一条被截断的条目。
                    // 字号比条目标题再大一档（16sp / 14sp / 12sp 三层）：
                    // 三层字号都相近时，扫一眼分不出「分类、条目、正文」的层级。
                    Text(
                        text = section.title.trimEnd('：', ':') + "：",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = Spacing.sm)
                    )
                }
                section.entries.forEach { entry ->
                    // 条目用「· 」开头 + 悬挂缩进：换行后文字对齐到正文起始位，
                    // 不缩进的话第二行会顶到行首，多个条目糊成一堆。
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "· ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (entry.title.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                                ) {
                                    Text(
                                        text = markdownInline(entry.title),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (entry.internal) SelfDevInternalChangelogBadge(modifier = Modifier)
                                }
                            }
                            if (entry.detail.isNotBlank()) {
                                Text(
                                    text = markdownInline(entry.detail),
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
