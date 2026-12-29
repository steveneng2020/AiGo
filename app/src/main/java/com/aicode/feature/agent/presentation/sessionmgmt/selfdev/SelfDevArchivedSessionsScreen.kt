package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import com.aicode.core.ui.AppIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.FloatingSelectionBar
import com.aicode.core.ui.BatchDeleteConfirmDialog
import com.aicode.core.ui.ModelSearchField
import com.aicode.core.ui.SelectionActionButton
import com.aicode.core.ui.SelectionActionDangerButton
import com.aicode.core.ui.rememberListSelectionState
import com.aicode.feature.agent.domain.model.ChatSession
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowDown
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.ArrowUp
import compose.icons.feathericons.Check
import compose.icons.feathericons.Folder
import compose.icons.feathericons.FolderPlus
import compose.icons.feathericons.MoreVertical
import compose.icons.feathericons.RotateCcw
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.X
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 已归档会话页：搜索 + 行（标题 / 归档时间）+ 单条恢复 + 批量恢复 / 彻底删除。
 * 以全屏 Dialog 承载（抽屉「…」菜单在根节点组合，走 Dialog 不需要改导航图）。
 * 归档≠删除：恢复把 archivedAt 清零回主列表；彻底删除沿用会话删除的 checkpoint 清理。
 */
private const val ALL_ARCHIVED_FOLDER_ID = "__all_archived_folders__"
private const val UNFILED_ARCHIVED_FOLDER_ID = "__unfiled_archived_sessions__"

internal fun archivedFolderScope(workspacePath: String): String = "archived-session-folders::$workspacePath"

@Composable
fun SelfDevArchivedSessionsScreen(
    workspacePath: String,
    viewModel: SelfDevSessionOrganizeViewModel,
    onDismiss: () -> Unit
) {
    val sessions by viewModel.archivedFlow(workspacePath).collectAsStateWithLifecycle(initialValue = emptyList())
    val archivedSortMode by viewModel.archivedSortMode.collectAsStateWithLifecycle()
    val archivedSortAscending by viewModel.archivedSortAscending.collectAsStateWithLifecycle()
    val folderScope = remember(workspacePath) { archivedFolderScope(workspacePath) }
    val folders by viewModel.foldersFlow(folderScope).collectAsStateWithLifecycle(initialValue = emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var selectedFolderId by rememberSaveable(workspacePath) { mutableStateOf(ALL_ARCHIVED_FOLDER_ID) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var folderSheetTarget by remember { mutableStateOf<Set<String>?>(null) }
    var pendingNewFolderSessionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selection = rememberListSelectionState()
    var pendingDeleteIds by remember { mutableStateOf<Set<String>?>(null) }
    val archivedFolderIds = remember(folders) { folders.map { it.id }.toSet() }
    val filtered = remember(sessions, folders, query, selectedFolderId) {
        val keyword = query.trim()
        sessions.filter { session ->
            val matchesQuery = keyword.isEmpty() || session.title.contains(keyword, ignoreCase = true)
            val matchesFolder = when (selectedFolderId) {
                ALL_ARCHIVED_FOLDER_ID -> true
                UNFILED_ARCHIVED_FOLDER_ID -> session.folderId !in archivedFolderIds
                else -> session.folderId == selectedFolderId
            }
            matchesQuery && matchesFolder
        }
    }
    val displayed = remember(filtered, archivedSortMode, archivedSortAscending) {
        applyArchivedSort(filtered, archivedSortMode, archivedSortAscending)
    }
    LaunchedEffect(displayed, selection.isActive) {
        selection.retainOnly(displayed.map { it.id }.toSet())
    }

    fun restoreArchivedSessions(ids: Set<String>) {
        val archivedFolderSessionIds = sessions.asSequence()
            .filter { it.id in ids && it.folderId in archivedFolderIds }
            .map { it.id }
            .toSet()
        viewModel.restoreSessions(ids, archivedFolderSessionIds)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(horizontal = Spacing.lg)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        AppIcon(
                            imageVector = FeatherIcons.ArrowLeft,
                            contentDescription = stringResource(R.string.common_cancel),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = stringResource(R.string.session_archived_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = displayed.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box {
                        var sortMenuExpanded by remember { mutableStateOf(false) }
                        IconButton(onClick = { sortMenuExpanded = true }) {
                            AppIcon(
                                imageVector = FeatherIcons.Sliders,
                                contentDescription = stringResource(R.string.session_archived_sort),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false }
                        ) {
                            val modeOptions = listOf(
                                ArchivedSortMode.MANUAL to R.string.session_sort_manual,
                                ArchivedSortMode.NAME to R.string.session_sort_name,
                                ArchivedSortMode.ARCHIVED_TIME to R.string.session_sort_archived_time
                            )
                            modeOptions.forEach { (mode, labelRes) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(labelRes)) },
                                    trailingIcon = if (archivedSortMode == mode) {
                                        {
                                            AppIcon(
                                                imageVector = FeatherIcons.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        sortMenuExpanded = false
                                        viewModel.setArchivedSortMode(mode)
                                    }
                                )
                            }
                            HorizontalDivider()
                            listOf(
                                true to R.string.session_sort_asc,
                                false to R.string.session_sort_desc
                            ).forEach { (ascending, labelRes) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(labelRes)) },
                                    enabled = archivedSortMode != ArchivedSortMode.MANUAL,
                                    trailingIcon = if (archivedSortAscending == ascending) {
                                        {
                                            AppIcon(
                                                imageVector = FeatherIcons.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        sortMenuExpanded = false
                                        viewModel.setArchivedSortAscending(ascending)
                                    }
                                )
                            }
                        }
                    }
                    TextButton(
                        onClick = {
                            pendingNewFolderSessionIds = if (selection.isActive) {
                                selection.selectedKeys.toSet()
                            } else {
                                emptySet()
                            }
                            showNewFolderDialog = true
                        }
                    ) {
                        AppIcon(
                            imageVector = FeatherIcons.FolderPlus,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(stringResource(R.string.session_folder_new), maxLines = 1)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = selectedFolderId == ALL_ARCHIVED_FOLDER_ID,
                        onClick = { selectedFolderId = ALL_ARCHIVED_FOLDER_ID },
                        label = { Text(stringResource(R.string.session_archived_all_folders), maxLines = 1) }
                    )
                    FilterChip(
                        selected = selectedFolderId == UNFILED_ARCHIVED_FOLDER_ID,
                        onClick = { selectedFolderId = UNFILED_ARCHIVED_FOLDER_ID },
                        label = { Text(stringResource(R.string.session_folder_unfiled), maxLines = 1) }
                    )
                    folders.forEach { folder ->
                        FilterChip(
                            selected = selectedFolderId == folder.id,
                            onClick = { selectedFolderId = folder.id },
                            label = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                AppIcon(
                                    imageVector = FeatherIcons.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
                ModelSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.session_mgmt_search_hint),
                    trailing = if (query.isEmpty()) null else {
                        {
                            IconButton(onClick = { query = "" }, modifier = Modifier.size(24.dp)) {
                                AppIcon(
                                    imageVector = FeatherIcons.X,
                                    contentDescription = stringResource(R.string.chat_search_clear),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                )
                Spacer(Modifier.height(Spacing.sm))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (filtered.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(
                                    if (query.isNotBlank()) R.string.chat_search_no_result
                                    else if (selectedFolderId == ALL_ARCHIVED_FOLDER_ID) {
                                        R.string.session_archived_empty
                                    } else {
                                        R.string.session_archived_folder_empty
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = Spacing.xs,
                                bottom = if (selection.isActive) 88.dp else Spacing.xl
                            )
                        ) {
                            items(displayed, key = { it.id }) { session ->
                                val index = displayed.indexOf(session)
                                val canMoveUp = index > 0 &&
                                    displayed[index - 1].isPinned == session.isPinned
                                val canMoveDown = index < displayed.lastIndex &&
                                    displayed[index + 1].isPinned == session.isPinned
                                ArchivedSessionRow(
                                    session = session,
                                    selectionMode = selection.isActive,
                                    checked = selection.isSelected(session.id),
                                    onClick = {
                                        if (selection.isActive) selection.toggle(session.id)
                                        else selection.enterWith(session.id)
                                    },
                                    onLongClick = { selection.enterWith(session.id) },
                                    onCheckedChange = { selection.toggle(session.id) },
                                    onRestore = {
                                        restoreArchivedSessions(setOf(session.id))
                                    },
                                    onMoveToFolder = { folderSheetTarget = setOf(session.id) },
                                    canMoveUp = canMoveUp,
                                    canMoveDown = canMoveDown,
                                    onMoveUp = { viewModel.moveArchivedSession(displayed.map { it.id }, session.id, -1) },
                                    onMoveDown = { viewModel.moveArchivedSession(displayed.map { it.id }, session.id, 1) },
                                    onTogglePin = { viewModel.setArchivedPinned(session.id, !session.isPinned) }
                                )
                                Spacer(Modifier.height(Spacing.xs))
                            }
                        }
                    }
                    val allSelected = displayed.isNotEmpty() && displayed.all { selection.isSelected(it.id) }
                    FloatingSelectionBar(
                        visible = selection.isActive,
                        selectedCount = selection.selectedCount,
                        allSelected = allSelected,
                        onToggleSelectAll = {
                            if (allSelected) selection.clear() else selection.replaceAll(displayed.map { it.id })
                        },
                        onExit = { selection.exit() },
                        showCloseButton = true,
                        selectedCountText = stringResource(R.string.chat_sessions_selected_count, selection.selectedCount),
                        selectAllText = stringResource(
                            if (allSelected) R.string.provider_models_deselect_all else R.string.provider_models_select_all
                        ),
                        outerPadding = PaddingValues(bottom = Spacing.xs),
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        SelectionActionButton(
                            text = stringResource(R.string.session_folder_move_to),
                            onClick = { folderSheetTarget = selection.selectedKeys.toSet() },
                            modifier = Modifier,
                            enabled = selection.selectedCount > 0,
                            loading = false,
                            icon = FeatherIcons.Folder
                        )
                        Box {
                            var batchMenuExpanded by remember { mutableStateOf(false) }
                            IconButton(
                                onClick = { batchMenuExpanded = true },
                                modifier = Modifier.size(36.dp)
                            ) {
                                AppIcon(
                                    imageVector = FeatherIcons.MoreVertical,
                                    contentDescription = stringResource(R.string.session_archived_session_actions),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = batchMenuExpanded,
                                onDismissRequest = { batchMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.session_restore)) },
                                    leadingIcon = { AppIcon(FeatherIcons.RotateCcw, contentDescription = null) },
                                    onClick = {
                                        batchMenuExpanded = false
                                        val ids = selection.selectedKeys.toSet()
                                        selection.exit()
                                        restoreArchivedSessions(ids)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.common_batch_delete)) },
                                    onClick = {
                                        batchMenuExpanded = false
                                        pendingDeleteIds = selection.selectedKeys.toSet()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    showNewFolderDialog.takeIf { it }?.let {
        SelfDevNewFolderDialog(
            onConfirm = { name ->
                viewModel.createFolderAndMove(folderScope, name, pendingNewFolderSessionIds) { folderId ->
                    if (folderId != null && pendingNewFolderSessionIds.isNotEmpty()) {
                        selectedFolderId = folderId
                        selection.exit()
                    }
                    pendingNewFolderSessionIds = emptySet()
                    showNewFolderDialog = false
                }
            },
            onDismiss = {
                pendingNewFolderSessionIds = emptySet()
                showNewFolderDialog = false
            },
            initialName = ""
        )
    }

    folderSheetTarget?.let { ids ->
        val currentFolderIds = sessions.filter { it.id in ids }.mapNotNull { it.folderId }
            .filter { it in archivedFolderIds }.toSet()
        SelfDevSessionFolderSheet(
            folders = folders,
            currentFolderId = currentFolderIds.singleOrNull(),
            onSelectFolder = { folderId ->
                viewModel.moveToFolder(ids, folderId)
                selectedFolderId = folderId ?: UNFILED_ARCHIVED_FOLDER_ID
                selection.exit()
                folderSheetTarget = null
            },
            onCreateFolder = { name ->
                viewModel.createFolderAndMove(folderScope, name, ids) { folderId ->
                    if (folderId != null) selectedFolderId = folderId
                }
            },
            onRenameFolder = { id, name -> viewModel.renameFolder(id, name) },
            onDeleteFolder = { id -> viewModel.deleteFolder(id) },
            onDismiss = { folderSheetTarget = null }
        )
    }

    pendingDeleteIds?.let { ids ->
        BatchDeleteConfirmDialog(
            title = stringResource(R.string.chat_batch_delete_title),
            message = stringResource(R.string.chat_batch_delete_confirm, ids.size),
            onConfirm = {
                pendingDeleteIds = null
                selection.exit()
                viewModel.deleteSessionsPermanently(ids)
            },
            onDismiss = { pendingDeleteIds = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchivedSessionRow(
    session: ChatSession,
    selectionMode: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckedChange: () -> Unit,
    onRestore: () -> Unit,
    onMoveToFolder: () -> Unit,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onTogglePin: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Surface(
        shape = RoundedCornerShape(Radius.mdLarge),
        color = MaterialTheme.semanticColors.cardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.mdLarge))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = Spacing.md, vertical = Spacing.sm + 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onCheckedChange() },
                        colors = CheckboxDefaults.colors(
                            checkedColor = MaterialTheme.colorScheme.primary,
                            uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
                Spacer(Modifier.width(Spacing.sm))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = dateFormat.format(Date(session.archivedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                var menuExpanded by remember { mutableStateOf(false) }
                IconButton(onClick = { menuExpanded = true }) {
                    AppIcon(
                        imageVector = FeatherIcons.MoreVertical,
                        contentDescription = stringResource(R.string.session_archived_session_actions),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.session_archived_move_up)) },
                        enabled = canMoveUp,
                        leadingIcon = { AppIcon(FeatherIcons.ArrowUp, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onMoveUp()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.session_archived_move_down)) },
                        enabled = canMoveDown,
                        leadingIcon = { AppIcon(FeatherIcons.ArrowDown, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onMoveDown()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (session.isPinned) R.string.chat_unpin_session
                                    else R.string.chat_pin_session
                                )
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onTogglePin()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.session_folder_move_to)) },
                        leadingIcon = {
                            AppIcon(FeatherIcons.Folder, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onMoveToFolder()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.session_restore)) },
                        leadingIcon = {
                            AppIcon(FeatherIcons.RotateCcw, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onRestore()
                        }
                    )
                }
            }
        }
    }
}
