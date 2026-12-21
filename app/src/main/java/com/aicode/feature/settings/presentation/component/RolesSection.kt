package com.aicode.feature.settings.presentation.component

// ui-tokens-exempt: 存量文件，字号尚未迁移到 PanelTokens（1 处）。
// 迁移时按界面的信息密度选择令牌档位，不要机械替换成最小值；
// 迁移完成前本文件不参与 UI 门禁检查。

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.SwipeToDeleteRow
import com.aicode.core.ui.decodeSampledBitmap
import com.aicode.feature.agent.domain.role.Role
import com.aicode.feature.settings.presentation.PendingAvatar
import com.aicode.feature.settings.presentation.RolesUiState
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Plus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import compose.icons.feathericons.User
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.ui.SettingsRow
import com.aicode.core.ui.SettingsDivider

/**
 * 角色页：选中哪个角色，对话就用哪份身份提示词。
 *
 * 左滑角色行可以删除（与技能、模型列表一致）；头像留空时用应用图标。
 */
@Composable
internal fun RolesSection(
    state: RolesUiState,
    pendingCrop: PendingAvatar?,
    onSelect: (String) -> Unit,
    onCreate: (String) -> Role,
    onSave: (Role) -> Unit,
    onDelete: (String) -> Boolean,
    onPickAvatar: (String, Uri) -> Unit,
    onCancelCrop: () -> Unit,
    onCommitCrop: (ByteArray) -> Unit,
    onRemoveAvatar: (String) -> Unit
) {
    // 新建角色时用户没填名字就用它。走资源而不是写死中文，
    // 否则英文界面里会冒出一个中文角色名。
    val defaultNewName = stringResource(R.string.roles_default_new_name)
    var editing by remember { mutableStateOf<Role?>(null) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var deleteBlocked by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.roles_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm)
        )

        SettingsGroupHeader(text = stringResource(R.string.roles_group_title))
        SettingsGroup {
            state.roles.forEachIndexed { index, role ->
                if (index > 0) SettingsDivider()
                SwipeToDeleteRow(
                    onDelete = {
                        if (!onDelete(role.id)) deleteBlocked = true
                    },
                    onClick = { onSelect(role.id) }
                ) {
                    RoleRow(
                        role = role,
                        selected = role.id == state.currentId,
                        onEdit = { editing = role }
                    )
                }
            }
        }

        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Plus,
                title = stringResource(R.string.roles_create),
                subtitle = stringResource(R.string.roles_create_subtitle),
                onClick = {
                    newName = ""
                    creating = true
                }
            )
        }
    }

    // 编辑弹窗里的头像要跟着最新状态走，否则换完头像点保存会用打开弹窗时的旧值覆盖掉。
    val editingLive = editing?.let { open ->
        state.roles.firstOrNull { it.id == open.id } ?: open
    }

    editingLive?.let { role ->
        RoleEditorDialog(
            role = role,
            canDelete = state.roles.size > 1,
            onDismiss = { editing = null },
            onSave = { updated ->
                onSave(updated)
                editing = null
            },
            onDelete = {
                if (onDelete(role.id)) editing = null else deleteBlocked = true
            },
            onPickAvatar = { uri -> onPickAvatar(role.id, uri) },
            onRemoveAvatar = { onRemoveAvatar(role.id) }
        )
    }

    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.roles_create)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.roles_name)) },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val role = onCreate(newName.trim().ifBlank { defaultNewName })
                        onSelect(role.id)
                        creating = false
                        editing = role
                    }
                ) { Text(stringResource(R.string.roles_create_action)) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(stringResource(android.R.string.cancel)) } }
        )
    }

    if (deleteBlocked) {
        AlertDialog(
            onDismissRequest = { deleteBlocked = false },
            title = { Text(stringResource(R.string.roles_delete_blocked_title)) },
            text = { Text(stringResource(R.string.roles_delete_blocked_message)) },
            confirmButton = { TextButton(onClick = { deleteBlocked = false }) { Text(stringResource(R.string.common_ok)) } }
        )
    }

    // 选完头像先裁剪：头像只显示成小圆，直接拿整张照片裁成圆，
    // 人脸经常偏在一边。让用户自己拖动缩放确认构图。
    pendingCrop?.let { pending ->
        AvatarCropDialog(
            source = pending.source,
            onCancel = onCancelCrop,
            onConfirm = onCommitCrop
        )
    }
}

@Composable
private fun RoleRow(
    role: Role,
    selected: Boolean,
    onEdit: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RoleAvatar(role = role, size = 40)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = role.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (role.identity.isBlank()) {
                    stringResource(R.string.roles_identity_unset)
                } else {
                    stringResource(R.string.roles_identity_summary, role.identity.length)
                },
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) {
            Image(
                imageVector = FeatherIcons.Check,
                contentDescription = stringResource(R.string.roles_current),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clickable(onClick = onEdit),
            contentAlignment = Alignment.Center
        ) {
            Image(
                imageVector = FeatherIcons.Edit2,
                contentDescription = stringResource(R.string.common_edit),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/** 头像：有自定义图就用它，否则回退到应用图标。 */
@Composable
internal fun RoleAvatar(role: Role, size: Int) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val maxEdge = with(density) { (size * 2).dp.roundToPx() }.coerceAtLeast(1)
    var bitmap by remember(role.avatarPath, maxEdge) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    LaunchedEffect(role.avatarPath, maxEdge) {
        bitmap = role.avatarPath?.let { path ->
            withContext(Dispatchers.IO) { decodeSampledBitmap(path = path, maxEdge = maxEdge) }
        }
    }
    val appIcon = remember {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(context.packageName)
            val w = drawable.intrinsicWidth.coerceAtLeast(1)
            val h = drawable.intrinsicHeight.coerceAtLeast(1)
            val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        }.getOrNull()
    }

    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val shown = bitmap ?: appIcon
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = role.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Image(
                imageVector = FeatherIcons.User,
                contentDescription = role.name,
                modifier = Modifier.size((size * 0.5).dp)
            )
        }
    }
}

@Composable
private fun RoleEditorDialog(
    role: Role,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (Role) -> Unit,
    onDelete: () -> Unit,
    onPickAvatar: (Uri) -> Unit,
    onRemoveAvatar: () -> Unit
) {
    var name by remember(role.id) { mutableStateOf(role.name) }
    var identity by remember(role.id) { mutableStateOf(role.identity) }
    val context = LocalContext.current

    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let(onPickAvatar) }

    val identityImporter = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()?.let { identity = it }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.roles_edit)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoleAvatar(role = role, size = 56)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        TextButton(onClick = { avatarPicker.launch("image/*") }) {
                            Text(stringResource(R.string.roles_change_avatar))
                        }
                        if (role.avatarPath != null) {
                            TextButton(onClick = onRemoveAvatar) {
                                Text(stringResource(R.string.roles_remove_avatar), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.roles_name)) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = identity,
                    onValueChange = { identity = it },
                    label = { Text(stringResource(R.string.roles_identity)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp),
                    maxLines = 12
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { identityImporter.launch("*/*") }) {
                        Text(stringResource(R.string.roles_import_identity))
                    }
                    if (canDelete) {
                        TextButton(onClick = onDelete) {
                            Text(stringResource(R.string.roles_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(role.copy(name = name.trim().ifBlank { role.name }, identity = identity))
                }
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}
