package com.aicode.feature.settings.presentation.component

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.rememberNavigationBarBottomInset
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.BatchDeleteConfirmDialog
import com.aicode.core.ui.FloatingSelectionBar
import com.aicode.core.ui.ListSelectionState
import com.aicode.core.ui.McpPill
import com.aicode.core.ui.SelectionActionButton
import com.aicode.core.ui.SelectionActionIconButton
import com.aicode.core.ui.SwipeToDeleteRow
import com.aicode.feature.agent.domain.skill.SkillScope
import com.aicode.feature.settings.presentation.SkillUiEntry
import com.aicode.feature.settings.selfdev.SelfDevSkillListModel
import com.aicode.feature.settings.selfdev.SelfDevSkillListRow
import com.aicode.feature.settings.selfdev.SelfDevSkillPackageGrouper
import com.aicode.feature.settings.selfdev.SelfDevSkillPackageUi
import compose.icons.FeatherIcons
import compose.icons.feathericons.Book
import compose.icons.feathericons.MoreVertical
import compose.icons.feathericons.Search
import compose.icons.feathericons.Trash2
import com.aicode.core.ui.CollapsibleGroupHeader
import com.aicode.core.ui.LazyGroupItem
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.AppIcon
import com.aicode.core.ui.ModelSearchField

/**
 * 技能二级页：与「工具授权」一致的折叠分组列表——「当前项目 / 全局」两组各自可折叠，
 * 每行一个技能（图标 + 名称 + 描述），左滑删除，点击行进入详情。
 *
 * 列表走 [LazyColumn] 只组合可见行：技能数量随项目增长且没有上限，
 * 用 Column + verticalScroll 一次性组合全部行会让滚动明显掉帧。
 *
 * 顶栏右上角「多选」进入批量模式（[selection] 由 SettingsScreen 持有）：可批量启用 / 停用 / 删除。
 * 全选覆盖两组（含折叠起来的组），避免「点了全选却漏掉折叠里的」。
 */
@Composable
internal fun SkillsSection(
    projectName: String?,
    entries: List<SkillUiEntry>,
    skillListModel: SelfDevSkillListModel = SelfDevSkillListModel.EMPTY,
    selection: ListSelectionState,
    deletingInProgress: Boolean,
    onDelete: (SkillUiEntry) -> Unit,
    onOpenDetail: (SkillUiEntry) -> Unit,
    onOpenPackage: (SelfDevSkillPackageUi, String) -> Unit = { _, _ -> },
    onSetPackageEnabled: (SelfDevSkillPackageUi, Boolean) -> Unit = { _, _ -> },
    onUninstallPackage: (SelfDevSkillPackageUi) -> Unit = {},
    onToggleSkill: (SkillUiEntry, Boolean) -> Unit,
    onBatchDelete: (List<SkillUiEntry>) -> Unit,
    onBatchSetEnabled: (List<SkillUiEntry>, Boolean) -> Unit,
    contentBottomPadding: Dp = Spacing.xl
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val normalizedQuery = searchQuery.trim()
    val searching = normalizedQuery.isNotEmpty()
    val filteredEntries = remember(entries, normalizedQuery) {
        if (normalizedQuery.isEmpty()) entries else entries.filter { entry ->
            entry.name.contains(normalizedQuery, ignoreCase = true) ||
                entry.description.contains(normalizedQuery, ignoreCase = true)
        }
    }
    // 分组模式按安装记录/插件前缀聚合；进入多选时回退为逐技能扁平列表，保留原有批量语义。
    val groupedMode = !selection.isActive && (
        skillListModel.project.isNotEmpty() ||
            skillListModel.global.isNotEmpty() ||
            skillListModel.plugin.isNotEmpty()
        )
    val groupedModel = remember(skillListModel, normalizedQuery, groupedMode) {
        if (groupedMode) SelfDevSkillPackageGrouper.filter(skillListModel, normalizedQuery) else SelfDevSkillListModel.EMPTY
    }
    val projectRows: List<SelfDevSkillListRow> = remember(groupedMode, groupedModel, filteredEntries) {
        if (groupedMode) groupedModel.project
        else filteredEntries.filter { it.scope == SkillScope.PROJECT }.map { SelfDevSkillListRow.Single(it) }
    }
    val globalRows: List<SelfDevSkillListRow> = remember(groupedMode, groupedModel, filteredEntries) {
        if (groupedMode) groupedModel.global
        else filteredEntries.filter { it.scope == SkillScope.GLOBAL }.map { SelfDevSkillListRow.Single(it) }
    }
    val pluginRows: List<SelfDevSkillListRow> = remember(groupedMode, groupedModel, filteredEntries) {
        if (groupedMode) groupedModel.plugin
        else filteredEntries.filter { it.scope == SkillScope.PLUGIN }.map { SelfDevSkillListRow.Single(it) }
    }

    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    // 插件技能只读、不可通过技能页批量删除，剔除出全选键集
    val allKeys = remember(entries) {
        entries.filter { it.scope != SkillScope.PLUGIN }.map { skillSelectionKey(it) }
    }
    val keyToEntry = remember(entries) { entries.associateBy { skillSelectionKey(it) } }

    // 列表刷新后剔除已消失的选中项；全空了就退出多选。
    LaunchedEffect(allKeys, selection.isActive) {
        selection.retainOnly(allKeys.toSet())
        if (selection.isActive && entries.isEmpty()) selection.exit()
    }

    if (entries.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.xl, vertical = 48.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(Radius.lg)),
                    contentAlignment = Alignment.Center
                ) {
                    AppIcon(
                        FeatherIcons.Book,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = stringResource(R.string.skills_empty),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.skills_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    var projectExpanded by rememberSaveable { mutableStateOf(true) }
    var globalExpanded by rememberSaveable { mutableStateOf(true) }
    var pluginExpanded by rememberSaveable { mutableStateOf(true) }
    val allSelected = selection.selectedCount > 0 && selection.selectedCount == allKeys.size
    val selectedEntries: List<SkillUiEntry> = selection.selectedKeys.mapNotNull { keyToEntry[it] }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 批量删除期间给一行文字提示：远程模式下逐条 SFTP 递归删可能持续数秒，没有反馈会以为没生效。
            if (deletingInProgress) {
                Text(
                    text = stringResource(R.string.common_batch_deleting),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = Spacing.lg, bottom = Spacing.xs)
                )
            }

            val navBottom = rememberNavigationBarBottomInset()
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = Spacing.lg,
                    end = Spacing.lg,
                    bottom = (if (selection.isActive) 88.dp else contentBottomPadding) + navBottom
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
            item(key = "search", contentType = "search") {
                ModelSearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = stringResource(R.string.skills_search_placeholder),
                    modifier = Modifier.padding(bottom = Spacing.xs),
                    iconKey = null,
                    trailing = null
                )
            }
            if (searching && projectRows.isEmpty() && globalRows.isEmpty() && pluginRows.isEmpty()) {
                item(key = "search-empty", contentType = "empty") {
                    SkillSearchEmptyState()
                }
            } else {
                if (!searching || projectRows.isNotEmpty()) {
                    item(key = "project-header", contentType = "header") {
                        CollapsibleGroupHeader(
                            text = if (projectName != null) {
                                stringResource(R.string.perm_current_project, projectName)
                            } else {
                                stringResource(R.string.perm_current_project_none)
                            },
                            expanded = projectExpanded,
                            onToggle = { projectExpanded = !projectExpanded }
                        )
                    }
                    if (projectExpanded) {
                        if (projectRows.isEmpty()) {
                            item(key = "project-empty", contentType = "empty") {
                                SettingsGroup { SkillEmptyHint(stringResource(R.string.skills_no_project_skills)) }
                            }
                        } else {
                            itemsIndexed(
                                items = projectRows,
                                key = { _, row -> "project:${row.key}" },
                                contentType = { _, row -> if (row is SelfDevSkillListRow.PackageRow) "skill-package-row" else "skill-row" }
                            ) { _, row ->
                                SkillListRowItem(
                                    row = row,
                                    query = normalizedQuery,
                                    selectionMode = selection.isActive,
                                    selected = (row as? SelfDevSkillListRow.Single)?.let { selection.isSelected(skillSelectionKey(it.entry)) } == true,
                                    onToggleSelect = { (row as? SelfDevSkillListRow.Single)?.let { selection.toggle(skillSelectionKey(it.entry)) } },
                                    onDelete = onDelete,
                                    onOpenDetail = onOpenDetail,
                                    onOpenPackage = onOpenPackage,
                                    onSetPackageEnabled = onSetPackageEnabled,
                                    onUninstallPackage = onUninstallPackage, onToggleSkill = onToggleSkill
                                )
                            }
                        }
                    }
                }

                if (!searching || globalRows.isNotEmpty()) {
                    item(key = "global-header", contentType = "header") {
                        CollapsibleGroupHeader(
                            text = stringResource(R.string.perm_global),
                            expanded = globalExpanded,
                            onToggle = { globalExpanded = !globalExpanded }
                        )
                    }
                    if (globalExpanded) {
                        if (globalRows.isEmpty()) {
                            item(key = "global-empty", contentType = "empty") {
                                SettingsGroup { SkillEmptyHint(stringResource(R.string.skills_no_global_skills)) }
                            }
                        } else {
                            itemsIndexed(
                                items = globalRows,
                                key = { _, row -> "global:${row.key}" },
                                contentType = { _, row -> if (row is SelfDevSkillListRow.PackageRow) "skill-package-row" else "skill-row" }
                            ) { _, row ->
                                SkillListRowItem(
                                    row = row,
                                    query = normalizedQuery,
                                    selectionMode = selection.isActive,
                                    selected = (row as? SelfDevSkillListRow.Single)?.let { selection.isSelected(skillSelectionKey(it.entry)) } == true,
                                    onToggleSelect = { (row as? SelfDevSkillListRow.Single)?.let { selection.toggle(skillSelectionKey(it.entry)) } },
                                    onDelete = onDelete,
                                    onOpenDetail = onOpenDetail,
                                    onOpenPackage = onOpenPackage,
                                    onSetPackageEnabled = onSetPackageEnabled,
                                    onUninstallPackage = onUninstallPackage, onToggleSkill = onToggleSkill
                                )
                            }
                        }
                    }
                }

                if (pluginRows.isNotEmpty()) {
                    item(key = "plugin-header", contentType = "header") {
                        CollapsibleGroupHeader(
                            text = stringResource(R.string.skills_group_plugin),
                            expanded = pluginExpanded,
                            onToggle = { pluginExpanded = !pluginExpanded }
                        )
                    }
                    if (pluginExpanded) {
                        itemsIndexed(
                            items = pluginRows,
                            key = { _, row -> "plugin:${row.key}" },
                            contentType = { _, row -> if (row is SelfDevSkillListRow.PackageRow) "skill-package-row" else "skill-row" }
                        ) { _, row ->
                            SkillListRowItem(
                                row = row,
                                query = normalizedQuery,
                                selectionMode = selection.isActive,
                                selected = false,
                                onToggleSelect = {},
                                onDelete = onDelete,
                                onOpenDetail = onOpenDetail,
                                onOpenPackage = onOpenPackage,
                                onSetPackageEnabled = onSetPackageEnabled,
                                onUninstallPackage = onUninstallPackage, onToggleSkill = onToggleSkill
                            )
                        }
                    }
                }
            }
        }
        }

        FloatingSelectionBar(
            visible = selection.isActive,
            selectedCount = selection.selectedCount,
            allSelected = allSelected,
            onToggleSelectAll = {
                if (allSelected) selection.clear() else selection.replaceAll(allKeys)
            },
            onExit = { selection.exit() },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val enabled = selection.selectedCount > 0
            SelectionActionButton(
                text = stringResource(R.string.common_batch_enable),
                enabled = enabled,
                tint = MaterialTheme.colorScheme.primary,
                onClick = { onBatchSetEnabled(selectedEntries, true) }
            )
            SelectionActionButton(
                text = stringResource(R.string.common_batch_disable),
                enabled = enabled,
                onClick = { onBatchSetEnabled(selectedEntries, false) }
            )
            SelectionActionIconButton(
                icon = FeatherIcons.Trash2,
                contentDescription = stringResource(R.string.common_batch_delete),
                enabled = enabled,
                onClick = { showBatchDeleteConfirm = true },
                tint = MaterialTheme.colorScheme.error
            )
        }
    }

    if (showBatchDeleteConfirm) {
        BatchDeleteConfirmDialog(
            title = stringResource(R.string.skills_batch_delete_title),
            message = stringResource(R.string.skills_batch_delete_confirm, selectedEntries.size),
            onConfirm = {
                showBatchDeleteConfirm = false
                selection.exit()
                onBatchDelete(selectedEntries)
            },
            onDismiss = { showBatchDeleteConfirm = false }
        )
    }
}

/** 列表搜索无结果时的占位，与插件列表空结果样式一致。 */
@Composable
private fun SkillSearchEmptyState() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            AppIcon(
                FeatherIcons.Search,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            Text(
                text = stringResource(R.string.skills_search_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 多选 key：同名技能可能同时存在于项目层与全局层，必须带作用域前缀。 */
private fun skillSelectionKey(entry: SkillUiEntry): String = "${entry.scope.name}:${entry.name}"

@Composable
private fun SkillListRowItem(
    row: SelfDevSkillListRow,
    query: String,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onDelete: (SkillUiEntry) -> Unit,
    onOpenDetail: (SkillUiEntry) -> Unit,
    onOpenPackage: (SelfDevSkillPackageUi, String) -> Unit,
    onSetPackageEnabled: (SelfDevSkillPackageUi, Boolean) -> Unit,
    onUninstallPackage: (SelfDevSkillPackageUi) -> Unit,
    onToggleSkill: (SkillUiEntry, Boolean) -> Unit
) {
    val context = LocalContext.current
    LazyGroupItem {
        when (row) {
            is SelfDevSkillListRow.PackageRow -> {
                SelfDevSkillPackageRow(
                    packageUi = row.packageUi,
                    onOpen = { onOpenPackage(row.packageUi, query) },
                    onToggleEnabled = { enabled -> onSetPackageEnabled(row.packageUi, enabled) },
                    onUninstall = { onUninstallPackage(row.packageUi) }
                )
            }
            is SelfDevSkillListRow.Single -> {
                val entry = row.entry
                val isPlugin = entry.scope == SkillScope.PLUGIN
                SkillRow(
                    entry = entry,
                    onDelete = {
                        if (isPlugin) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.skills_plugin_delete_hint),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            onDelete(entry)
                        }
                    },
                    onClick = { onOpenDetail(entry) },
                    onToggleEnabled = { enabled -> onToggleSkill(entry, enabled) },
                    selectionMode = selectionMode,
                    selected = selected,
                    onToggleSelect = onToggleSelect
                )
            }
        }
    }
}

/** 单个技能行：图标 + 名称/描述 + 右箭头；左滑删除，点击行进入详情。 */
@Composable
private fun SkillRow(
    entry: SkillUiEntry,
    onDelete: () -> Unit,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {}
) {
    val isPlugin = entry.scope == SkillScope.PLUGIN
    var menuExpanded by remember { mutableStateOf(false) }
    // 行背景由 SwipeToDeleteRow 提供，这里不再重复画一层，省一次整行绘制。
    SwipeToDeleteRow(
        onDelete = onDelete,
        onClick = onClick,
        deleteEnabled = true,
        selectable = !isPlugin,
        selectionMode = selectionMode,
        selected = selected,
        onToggleSelect = onToggleSelect
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.lg, end = Spacing.xs, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                AppIcon(
                    imageVector = FeatherIcons.Book,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(Spacing.md))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.height(36.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!entry.version.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(Spacing.xs))
                        Text(
                            text = "v${entry.version}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.semanticColors.subtleText,
                            maxLines = 1
                        )
                    }
                    if (!selectionMode) {
                        Spacer(modifier = Modifier.width(Spacing.sm))
                        AppSwitch(
                            checked = !entry.disabled,
                            onCheckedChange = onToggleEnabled,
                            modifier = Modifier,
                            enabled = true
                        )
                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(36.dp)
                            ) {
                                AppIcon(
                                    imageVector = FeatherIcons.MoreVertical,
                                    contentDescription = stringResource(R.string.skill_row_uninstall),
                                    tint = MaterialTheme.semanticColors.subtleText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.skill_row_uninstall),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDelete()
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(Spacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isPlugin) {
                        McpPill(
                            text = stringResource(R.string.plugins_scope_badge),
                            textColor = MaterialTheme.colorScheme.primary,
                            backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            modifier = Modifier
                        )
                        Spacer(modifier = Modifier.width(Spacing.xs))
                    }
                    Text(
                        text = entry.description.ifBlank { stringResource(R.string.mcp_no_description) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

        }
    }
}

/** 分组内空状态：一行灰字，与行内容对齐。 */
@Composable
private fun SkillEmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = 12.dp)
    )
}
