package com.aicode.feature.settings.selfdev.skillmarket

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.feature.settings.presentation.component.SettingsDivider
import com.aicode.feature.settings.presentation.component.SettingsGroup
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertCircle
import compose.icons.feathericons.Download
import compose.icons.feathericons.Globe
import compose.icons.feathericons.Star

@Composable
internal fun OnlineSearchStatusRow(
    state: SelfDevOnlineSearchUiState,
    query: String,
    onRetry: () -> Unit
) {
    if (query.trim().length < 2) return
    when {
        state.loading -> Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(Spacing.xs))
            Text(
                text = "正在搜索外部在线技能…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText
            )
        }
        state.error != null -> Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = state.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRetry) { Text("重试") }
        }
        state.provider.isNotBlank() -> Text(
            text = buildString {
                append("外部在线搜索")
                if (state.fromCache) append("（缓存）")
                append(" · ${state.provider}")
                append(" · ${state.results.size} 条")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(top = Spacing.sm, bottom = Spacing.xs)
        )
    }
}

@Composable
internal fun OnlineSkillCard(
    candidate: SelfDevOnlineSkillResult,
    installed: Boolean,
    installing: Boolean,
    expanded: Boolean,
    preview: String?,
    previewLoading: Boolean,
    onToggleExpand: () -> Unit,
    onPreview: () -> Unit,
    onInstall: () -> Unit,
    onOpenRepository: () -> Unit
) {
    SettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleExpand() }
                .padding(horizontal = Spacing.lg, vertical = Spacing.md)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .padding(top = 2.dp),
                    contentAlignment = Alignment.TopStart
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = FeatherIcons.Globe,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = candidate.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (installed) {
                            Text(
                                text = "已安装",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                modifier = Modifier.padding(start = Spacing.xs)
                            )
                        }
                    }
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = candidate.description.ifBlank { "在线技能来源：${candidate.repoUrl}" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = buildString {
                            append("在线 · 未审核")
                            append(" · ${candidate.author.ifBlank { candidate.owner }}")
                            append(" · ★ ${candidate.stars}")
                            if (candidate.updatedAt.isNotBlank()) append(" · ${candidate.updatedAt}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onInstall, enabled = !installing) {
                    Text(
                        when {
                            installing -> "安装中…"
                            installed -> "重新安装"
                            else -> "安装"
                        }
                    )
                }
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = if (expanded) "收起详情" else "点击展开详情与预览",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText
            )
            if (expanded) {
                Spacer(Modifier.height(Spacing.xs))
                SettingsDivider()
                Spacer(Modifier.height(Spacing.xs))
                OnlineDetailLine("来源仓库", candidate.repoUrl, selectable = true)
                OnlineDetailLine("技能目录", candidate.skillPath?.takeIf { it.isNotBlank() } ?: "仓库根目录")
                OnlineDetailLine(
                    "目录提供方",
                    when (candidate.provider) {
                        "github" -> "GitHub 仓库搜索"
                        "skillsmp" -> "SkillsMP 技能目录"
                        else -> candidate.provider
                    }
                )
                OnlineDetailLine("许可证", candidate.license.ifBlank { "以来源仓库为准" })
                Spacer(Modifier.height(Spacing.xs))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = FeatherIcons.AlertCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(
                        text = "在线搜索结果未经过自动精选校验，安装前请预览 SKILL.md 并确认来源可信。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.height(Spacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onPreview, enabled = !previewLoading) {
                        Text(if (previewLoading) "正在下载预览…" else "预览 SKILL.md")
                    }
                    TextButton(onClick = onOpenRepository) { Text("打开来源仓库") }
                }
                preview?.let { text ->
                    Spacer(Modifier.height(Spacing.xs))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(Radius.md))
                            .padding(Spacing.sm)
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 20,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineDetailLine(label: String, value: String, selectable: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            text = "$label：",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText
        )
        if (selectable) {
            SelectionContainer {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
