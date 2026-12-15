package com.aicode.feature.settings.selfdev.skillmarket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.feature.settings.presentation.component.SettingsGroup

/** 技能市场 MVP（自研）：精选注册表、搜索、详情与确认安装。 */
@Composable
internal fun SelfDevSkillMarketScreen(viewModel: SelfDevSkillMarketViewModel) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val installed by viewModel.installed.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val installingId by viewModel.installingId.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<SelfDevSkillMarketEntry?>(null) }

    val filtered = remember(entries, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) entries else entries.filter { entry ->
            entry.name.lowercase().contains(q) ||
                entry.description.lowercase().contains(q) ||
                entry.tags.any { it.lowercase().contains(q) } ||
                entry.skills.any { it.lowercase().contains(q) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                placeholder = { Text("搜索技能、标签或作者") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = viewModel::refresh, enabled = !loading) { Text("刷新") }
        }
        Text(
            text = "共 ${entries.size} 项精选技能包；安装前会校验 SHA-256，并显示来源与许可证。内容来自第三方 GitHub 仓库，安装后请自行确认是否启用。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(vertical = Spacing.xs)
        )
        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
        }
        if (loading && entries.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.lg),
                horizontalArrangement = Arrangement.Center
            ) { CircularProgressIndicator() }
        } else if (filtered.isEmpty()) {
            Text(
                text = if (entries.isEmpty()) "暂无可用的市场条目" else "没有匹配的技能",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(vertical = Spacing.lg)
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                items(filtered, key = { it.id }) { entry ->
                    val installedCount = entry.skills.count { it.lowercase() in installed }
                    val total = entry.effectiveSkillCount.coerceAtLeast(installedCount)
                    SkillEntryCard(
                        entry = entry,
                        installedCount = installedCount,
                        totalSkills = total,
                        installing = installingId == entry.id,
                        onClick = { selected = entry }
                    )
                }
            }
        }
    }

    selected?.let { entry ->
        val installedCount = entry.skills.count { it.lowercase() in installed }
        SkillEntryDetailDialog(
            entry = entry,
            installedCount = installedCount,
            installing = installingId == entry.id,
            onDismiss = { selected = null },
            onInstall = {
                viewModel.install(entry)
                selected = null
            }
        )
    }
}

@Composable
private fun SkillEntryCard(
    entry: SelfDevSkillMarketEntry,
    installedCount: Int,
    totalSkills: Int,
    installing: Boolean,
    onClick: () -> Unit
) {
    SettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = entry.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onClick, enabled = !installing) {
                    Text(
                        when {
                            installing -> "安装中…"
                            installedCount > 0 && installedCount >= totalSkills -> "已安装"
                            installedCount > 0 -> "已装 $installedCount/$totalSkills"
                            else -> "查看"
                        }
                    )
                }
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "${entry.author} · ${entry.license.ifBlank { "未知许可" }} · ${entry.effectiveSkillCount} 个技能 · ${entry.tags.joinToString(" / ")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SkillEntryDetailDialog(
    entry: SelfDevSkillMarketEntry,
    installedCount: Int,
    installing: Boolean,
    onDismiss: () -> Unit,
    onInstall: () -> Unit
) {
    val total = entry.effectiveSkillCount.coerceAtLeast(installedCount)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.name) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Text(entry.description, style = MaterialTheme.typography.bodyMedium)
                Text("作者：${entry.author}", style = MaterialTheme.typography.bodySmall)
                Text("许可证：${entry.license.ifBlank { "未知" }}", style = MaterialTheme.typography.bodySmall)
                Text("来源：${entry.sourceRepo}", style = MaterialTheme.typography.bodySmall)
                Text("版本：${entry.version} · ${entry.effectiveSkillCount} 个技能", style = MaterialTheme.typography.bodySmall)
                if (entry.sizeBytes > 0) {
                    Text("大小：${entry.sizeBytes / 1024} KB", style = MaterialTheme.typography.bodySmall)
                }
                Text("SHA-256：${entry.sha256.take(16)}…", style = MaterialTheme.typography.bodySmall)
                if (entry.skills.isNotEmpty()) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text("将安装的技能（同名将被覆盖）：", style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = entry.skills.joinToString("、"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
                if (installedCount > 0) {
                    Text(
                        text = "已安装 $installedCount/$total 个同名技能；继续安装会覆盖同名目录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onInstall, enabled = !installing) {
                Text(if (installedCount > 0) "覆盖安装" else "安装")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
