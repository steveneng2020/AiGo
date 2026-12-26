package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.RotateCcw
import compose.icons.feathericons.X
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 已归档会话页：搜索 + 行（标题 / 归档时间）+ 单条恢复 + 批量恢复 / 彻底删除。
 * 以全屏 Dialog 承载（抽屉「…」菜单在根节点组合，走 Dialog 不需要改导航图）。
 * 归档≠删除：恢复把 archivedAt 清零回主列表；彻底删除沿用会话删除的 checkpoint 清理。
 */
@Composable
fun SelfDevArchivedSessionsScreen(
    workspacePath: String,
    viewModel: SelfDevSessionOrganizeViewModel,
    onDismiss: () -> Unit
) {
    val sessions by viewModel.archivedFlow(workspacePath).collectAsStateWithLifecycle(initialValue = emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    val selection = rememberListSelectionState()
    var pendingDeleteIds by remember { mutableStateOf<Set<String>?>(null) }
    val filtered = remember(sessions, query) {
        val keyword = query.trim()
        if (keyword.isEmpty()) sessions else sessions.filter { it.title.contains(keyword, ignoreCase = true) }
    }
    LaunchedEffect(filtered, selection.isActive) {
        selection.retainOnly(filtered.map { it.id }.toSet())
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
                        Icon(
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
                        text = filtered.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ModelSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.session_mgmt_search_hint),
                    trailing = if (query.isEmpty()) null else {
                        {
                            IconButton(onClick = { query = "" }, modifier = Modifier.size(24.dp)) {
                                Icon(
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
                                    else R.string.session_archived_empty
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
                            items(filtered, key = { it.id }) { session ->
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
                                    onRestore = { viewModel.restoreSessions(setOf(session.id)) }
                                )
                                Spacer(Modifier.height(Spacing.xs))
                            }
                        }
                    }
                    val allSelected = filtered.isNotEmpty() && filtered.all { selection.isSelected(it.id) }
                    FloatingSelectionBar(
                        visible = selection.isActive,
                        selectedCount = selection.selectedCount,
                        allSelected = allSelected,
                        onToggleSelectAll = {
                            if (allSelected) selection.clear() else selection.replaceAll(filtered.map { it.id })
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
                            text = stringResource(R.string.session_restore),
                            enabled = selection.selectedCount > 0,
                            onClick = {
                                val ids = selection.selectedKeys.toSet()
                                selection.exit()
                                viewModel.restoreSessions(ids)
                            }
                        )
                        SelectionActionDangerButton(
                            text = stringResource(R.string.common_batch_delete),
                            enabled = selection.selectedCount > 0,
                            onClick = { pendingDeleteIds = selection.selectedKeys.toSet() }
                        )
                    }
                }
            }
        }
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
    onRestore: () -> Unit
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
            IconButton(onClick = onRestore) {
                Icon(
                    imageVector = FeatherIcons.RotateCcw,
                    contentDescription = stringResource(R.string.session_restore),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
