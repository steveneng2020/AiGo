package com.aicode.feature.standards.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.component.SettingsGroup
import com.aicode.feature.settings.presentation.component.SettingsRow
import com.aicode.feature.agent.domain.memory.Standard
import com.aicode.feature.standards.presentation.StandardsViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Trash2

/**
 * 「AI 规范手册」设置页。
 *
 * 版式对齐截图：顶部说明 → 新建手册 → 条目列表（摘要一行）→ 点击编辑（名称/摘要/正文）。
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
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(horizontal = Spacing.sm)
        )

        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Plus,
                title = stringResource(R.string.standards_new),
                onClick = viewModel::startCreate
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
                items.forEachIndexed { index, item ->
                    if (index > 0) {
                        // 列表项之间用留白分隔而不是分割线：规范条目正文可能多行，
                        // 分割线会让密集的行显得更碎。
                        androidx.compose.material3.HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    }
                    SettingsRow(
                        icon = FeatherIcons.FileText,
                        title = item.name,
                        subtitle = item.summary.takeIf { it.isNotBlank() },
                        onClick = { viewModel.startEdit(item) },
                        trailing = {
                            Icon(
                                imageVector = FeatherIcons.Trash2,
                                contentDescription = stringResource(R.string.standards_delete),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { pendingDelete = item }
                            )
                        }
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
                    maxLines = 14,
                    minLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp)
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
