package com.aicode.feature.backup.presentation.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.backup.domain.ImportPreview

/**
 * 备份导入「恢复前确认」对话框（自研）：展示将新增/恢复的数据摘要、已有会话跳过提示，
 * 以及备份内工作区文件恢复的勾选列表。
 */
@Composable
internal fun SelfDevImportConfirmDialog(
    preview: ImportPreview,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val workspaces = preview.workspaces
    var checked by remember(workspaces) { mutableStateOf(workspaces.associate { it.name to true }) }
    val anyChecked = workspaces.isEmpty() || checked.values.any { it }
    val allChecked = workspaces.isNotEmpty() && checked.values.all { it }
    val summaryLines = listOfNotNull(
        preview.chatSessions.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_sessions, it) },
        preview.existingChatSessions.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_sessions_skipped, it) },
        preview.agentMessages.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_messages, it) },
        preview.todoItems.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_todos, it) },
        preview.memories.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_memories, it) },
        preview.skills.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_skills, it) },
        preview.pluginFiles.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_plugins, it) },
        preview.providers.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_providers, it) },
        preview.mcpServers.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_mcp, it) },
        preview.permissionRules.takeIf { it > 0 }?.let { stringResource(R.string.backup_preview_permission_rules, it) }
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_preview_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.backup_preview_summary_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(Spacing.xs))
                if (summaryLines.isEmpty()) {
                    Text(
                        text = stringResource(R.string.backup_preview_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    summaryLines.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (preview.hasWorkspaceData) {
                    Spacer(Modifier.height(Spacing.md))
                    Text(
                        text = stringResource(R.string.backup_restore_workspaces_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.backup_restore_workspaces_warning),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = allChecked,
                            onCheckedChange = { v -> checked = workspaces.associate { it.name to v } }
                        )
                        Text(
                            text = stringResource(R.string.backup_restore_workspaces_select_all),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    workspaces.forEach { ws ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = checked[ws.name] ?: false,
                                onCheckedChange = { v -> checked = checked + (ws.name to v) }
                            )
                            Text(
                                text = ws.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = stringResource(R.string.backup_restore_workspaces_files, ws.fileCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(checked.filterValues { it }.keys) },
                enabled = anyChecked
            ) {
                Text(stringResource(R.string.backup_restore_workspaces_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}
