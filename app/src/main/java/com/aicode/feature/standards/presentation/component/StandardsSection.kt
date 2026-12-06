package com.aicode.feature.standards.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.component.SettingsGroup
import com.aicode.feature.agent.domain.memory.Standard
import com.aicode.feature.standards.presentation.StandardsViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Trash2

/**
 * 「AI 规范手册」设置页。
 *
 * 版式：顶部说明 → 「+ 新建手册」→ 条目列表（标题加粗 + 摘要一行）→ 点击编辑。
 *
 * 列表行不复用 [com.aicode.feature.settings.presentation.component.SettingsRow]：
 * 那个组件会带右箭头（表示「进入下一页」），但这里的行是「进弹窗编辑」，
 * 加箭头会让人以为还有一层页面。同理也不加分割线——规范条目正文可能多行，
 * 密集的分割线会让整片列表显得碎。
 *
 * 页面顶部必须写清「全文发送给 AI」，否则用户会以为这是一份给自己看的笔记，
 * 往里塞大段文档，结果每轮都在烧 token。
 */
@Composable
internal fun StandardsSection(viewModel: StandardsViewModel = hiltViewModel()) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val editing by viewModel.editing.collectAsStateWithLifecycle()

    var pendingDelete by remember { mutableStateOf<Standard?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = stringResource(R.string.standards_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(horizontal = Spacing.sm)
        )

        // 群聊版这里是蓝色文字行，不套卡片：它是一个动作，不是一条数据。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = viewModel::startCreate)
                .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = FeatherIcons.Plus,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(Spacing.xs))
            Text(
                text = stringResource(R.string.standards_new),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        SettingsGroup {
            if (items.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    Text(
                        text = stringResource(R.string.standards_empty_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.standards_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
            } else {
                items.forEach { item ->
                    StandardRow(
                        item = item,
                        onClick = { viewModel.startEdit(item) },
                        onDelete = { pendingDelete = item }
                    )
                }
            }
        }
    }

    editing?.let { target ->
        val isNew = target.name.isBlank()
        StandardsEditorDialog(
            target = target,
            isNew = isNew,
            onDismiss = viewModel::cancelEdit,
            onSave = { name, summary, body ->
                viewModel.save(
                    originalName = if (isNew) null else target.name,
                    name = name,
                    summary = summary,
                    body = body
                )
            }
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.standards_delete_title), fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.standards_delete_message, target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(target)
                    pendingDelete = null
                }) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/**
 * 单个规范条目行。
 *
 * 标题 SemiBold + 摘要 bodySmall：摘要只是索引提示，正文在弹窗里看，
 * 用 bodyMedium 会让每行都显得很重，一屏放不下几条。
 */
@Composable
private fun StandardRow(
    item: Standard,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.lg, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = FeatherIcons.FileText,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(Spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                // titleMedium（16sp + SemiBold）而不是 bodyLarge：
                // 规范名是这一行的主体，正文 16sp 会让标题与摘要的字号差太小，
                // 满屏都是一样重的字，扫一眼分不出条目边界。
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (item.summary.isNotBlank()) {
                Text(
                    text = item.summary,
                    // 摘要 14sp 单行截断，对齐参考页：
                    // 参考页同一句「Compose 界面改动的工作流程与统一尺寸约定，做任何 UI 任务前遵守」
                    // 在 1080 宽屏上刚好一行放下；AiGo 原来折成两行，条目标高翻倍。
                    // 两处差异都要改：字号 12sp→14sp 反而更大，真正的原因是
                    // 行内可用宽度——见下面列内边距与图标间距的收缩。
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        // 删除按钮独立于整行点击：点行是编辑，点图标才是删。
        Icon(
            imageVector = FeatherIcons.Trash2,
            contentDescription = stringResource(R.string.standards_delete),
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .size(18.dp)
                .clickable(onClick = onDelete)
        )
        // 最右侧的向右箭头：与设置页其余可点行一致，暗示「点这行能进去」。
        // 没有它时，图标 + 文字看起来像一条静态说明，用户不会去点。
        Spacer(Modifier.width(Spacing.xs))
        Icon(
            imageVector = FeatherIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun StandardsEditorDialog(
    target: Standard,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var name by remember(target) { mutableStateOf(target.name) }
    var summary by remember(target) { mutableStateOf(target.summary) }
    var body by remember(target) { mutableStateOf(target.body) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (isNew) R.string.standards_editor_new else R.string.standards_editor_edit
                ),
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                AppTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.standards_name),
                    placeholder = stringResource(R.string.standards_name_hint),
                    // 名称是文件身份，改名会写新文件。允许改，旧文件由 ViewModel 清掉。
                    enabled = true
                )
                AppTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    label = stringResource(R.string.standards_summary),
                    placeholder = stringResource(R.string.standards_summary_hint)
                )
                AppTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = stringResource(R.string.standards_body),
                    placeholder = stringResource(R.string.standards_body_hint),
                    singleLine = false,
                    // 正文不限行数：规范正文动辄十几行，封顶后写到一半就看不到下文，
                    // 看起来像「显示不全」。弹窗整体已可滚动，外壳高度交给它算。
                    maxLines = Int.MAX_VALUE,
                    minLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 360.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name, summary, body) },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}