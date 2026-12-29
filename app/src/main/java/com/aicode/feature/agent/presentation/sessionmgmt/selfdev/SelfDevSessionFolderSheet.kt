package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import com.aicode.core.ui.AppIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AdaptiveModalBottomSheet
import com.aicode.core.ui.AppTextField
import com.aicode.core.ui.dialogTextFieldColors
import com.aicode.feature.agent.domain.model.SessionFolder
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Inbox
import compose.icons.feathericons.Trash2

/**
 * 文件夹选择 sheet：当前工作区的文件夹 + 未分组 + 新建输入行，文件夹行带重命名/删除入口。
 * 版式对齐 TargetWorkspacePickerSheet（标题 + 限高列表 + 圆角行）。
 * 删除只退回未分组，二次确认文案见 session_folder_delete_hint。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfDevSessionFolderSheet(
    folders: List<SessionFolder>,
    currentFolderId: String?,
    onSelectFolder: (String?) -> Unit,
    onCreateFolder: (String) -> Unit,
    onRenameFolder: (String, String) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    var newName by remember { mutableStateOf("") }
    var renamingFolder by remember { mutableStateOf<SessionFolder?>(null) }
    var deletingFolder by remember { mutableStateOf<SessionFolder?>(null) }
    val trimmedNewName = newName.trim()

    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = Spacing.lg)
                .padding(bottom = Spacing.xl)
        ) {
            Text(
                text = stringResource(R.string.session_folder_move_to),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                item(key = "folder-unfiled") {
                    FolderPickerRow(
                        icon = { tint ->
                            AppIcon(
                                imageVector = FeatherIcons.Inbox,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        name = stringResource(R.string.session_folder_unfiled),
                        selected = currentFolderId == null,
                        onClick = { onSelectFolder(null) }
                    )
                }
                items(folders, key = { it.id }) { folder ->
                    FolderPickerRow(
                        icon = { tint ->
                            AppIcon(
                                imageVector = FeatherIcons.Folder,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        name = folder.name,
                        selected = folder.id == currentFolderId,
                        onClick = { onSelectFolder(folder.id) },
                        trailing = {
                            IconButton(onClick = { renamingFolder = folder }) {
                                AppIcon(
                                    imageVector = FeatherIcons.Edit2,
                                    contentDescription = stringResource(R.string.session_folder_rename),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { deletingFolder = folder }) {
                                AppIcon(
                                    imageVector = FeatherIcons.Trash2,
                                    contentDescription = stringResource(R.string.session_folder_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = stringResource(R.string.session_folder_new),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(Spacing.sm))
                TextButton(
                    enabled = trimmedNewName.isNotEmpty(),
                    onClick = {
                        onCreateFolder(trimmedNewName)
                        newName = ""
                    }
                ) { Text(stringResource(R.string.common_create)) }
            }
        }
    }

    renamingFolder?.let { folder ->
        var renameText by remember(folder.id) { mutableStateOf(folder.name) }
        AlertDialog(
            onDismissRequest = { renamingFolder = null },
            title = { Text(stringResource(R.string.session_folder_rename)) },
            text = {
                AppTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = stringResource(R.string.common_name),
                    modifier = Modifier.fillMaxWidth(),
                    colors = dialogTextFieldColors()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameFolder(folder.id, renameText)
                        renamingFolder = null
                    },
                    enabled = renameText.isNotBlank() && renameText.trim() != folder.name
                ) { Text(stringResource(R.string.common_rename)) }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolder = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    deletingFolder?.let { folder ->
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text(stringResource(R.string.session_folder_delete)) },
            text = { Text(stringResource(R.string.session_folder_delete_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteFolder(folder.id)
                    deletingFolder = null
                }) { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingFolder = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
private fun FolderPickerRow(
    icon: @Composable (Color) -> Unit,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon(tint)
        Spacer(Modifier.width(Spacing.md))
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            AppIcon(
                imageVector = FeatherIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
        trailing?.invoke()
    }
}

/** 抽屉「…」菜单新建文件夹的命名弹窗：与重命名会话弹窗同一套 AlertDialog + AppTextField 版式。 */
@Composable
fun SelfDevNewFolderDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    initialName: String = "",
    titleRes: Int = R.string.session_folder_new
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            AppTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = stringResource(R.string.common_name),
                modifier = Modifier.fillMaxWidth(),
                colors = dialogTextFieldColors()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) { Text(stringResource(R.string.common_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
