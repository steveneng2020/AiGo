package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.aicode.core.ui.AppIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.FloatingSelectionBar
import com.aicode.core.ui.SelectionActionButton
import com.aicode.feature.agent.domain.skill.SkillScope
import com.aicode.feature.settings.presentation.SkillUiEntry
import com.aicode.feature.settings.selfdev.SelfDevSkillPackageGrouper
import com.aicode.feature.settings.selfdev.SelfDevSkillPackageUi
import compose.icons.FeatherIcons
import compose.icons.feathericons.Book
import compose.icons.feathericons.MoreVertical
import compose.icons.feathericons.Package
import compose.icons.feathericons.Trash2
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.McpPill
import com.aicode.core.ui.ModelSearchField
import com.aicode.core.ui.LazyGroupItem

/** 一级技能列表里的技能包行：包名、三组统计、包级启停开关、进入详情与卸载入口。 */
@Composable
internal fun SelfDevSkillPackageRow(
    packageUi: SelfDevSkillPackageUi,
    onOpen: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onUninstall: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = Spacing.lg, end = Spacing.xs, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            AppIcon(
                imageVector = if (packageUi.isPlugin) FeatherIcons.Book else FeatherIcons.Package,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(Spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = packageUi.title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!packageUi.version.isNullOrBlank()) {
                    Spacer(modifier = Modifier.width(Spacing.xs))
                    Text(
                        text = "v${packageUi.version}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText,
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.width(Spacing.sm))
                AppSwitch(
                    checked = packageUi.anyEnabled,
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
                            contentDescription = stringResource(R.string.skill_package_uninstall_title),
                            tint = MaterialTheme.semanticColors.subtleText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.skill_package_uninstall_title),
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onUninstall()
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(Spacing.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                McpPill(
                    text = stringResource(
                        if (packageUi.isPlugin) R.string.plugins_scope_badge else R.string.skills_package_badge
                    ),
                    textColor = MaterialTheme.colorScheme.primary,
                    backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    modifier = Modifier
                )
                Spacer(modifier = Modifier.width(Spacing.xs))
                Text(
                    text = stringResource(
                        R.string.skill_package_stats,
                        packageUi.totalSkillCount,
                        packageUi.installedCount,
                        packageUi.enabledCount
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** 技能包二级页：包信息/总开关/卸载入口、可搜索的子技能列表、可单选或多选的卸载流程。 */
@Composable
internal fun SelfDevSkillPackageDetailSection(
    packageUi: SelfDevSkillPackageUi,
    initialQuery: String,
    deletingInProgress: Boolean,
    onOpenSkill: (SkillUiEntry) -> Unit,
    onToggleSkill: (SkillUiEntry, Boolean) -> Unit,
    onTogglePackage: (Boolean) -> Unit,
    onUninstallSkills: (List<SkillUiEntry>) -> Unit,
    onOpenPluginManagement: () -> Unit
) {
    var query by rememberSaveable(packageUi.key, initialQuery) { mutableStateOf(initialQuery) }
    var selectionMode by rememberSaveable(packageUi.key, initialQuery) { mutableStateOf(false) }
    var selectedNames by remember(packageUi.key) { mutableStateOf(setOf<String>()) }
    var showSelectedConfirm by remember { mutableStateOf(false) }
    var showPluginUninstall by remember { mutableStateOf(false) }

    LaunchedEffect(packageUi.children) {
        val valid = packageUi.children.mapTo(HashSet()) { it.name.lowercase() }
        if (selectedNames.any { it !in valid }) selectedNames = selectedNames.filterTo(HashSet()) { it in valid }
    }

    val visibleChildren = remember(packageUi, query) {
        SelfDevSkillPackageGrouper.visibleChildren(packageUi, query)
    }
    val displayChildren = if (selectionMode) packageUi.children else visibleChildren
    val selectedEntries = packageUi.children.filter { it.name.lowercase() in selectedNames }
    val allSelected = packageUi.children.isNotEmpty() && selectedEntries.size == packageUi.children.size
    val partialEnabled = packageUi.anyEnabled && !packageUi.allEnabled

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = Spacing.lg,
                end = Spacing.lg,
                bottom = if (selectionMode) 96.dp else Spacing.xl
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            item(key = "package-header", contentType = "header") {
                SettingsGroup {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.lg, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                        ) {
                            Text(
                                text = packageUi.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            if (!packageUi.version.isNullOrBlank()) {
                                Text(
                                    text = "v${packageUi.version}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.semanticColors.subtleText,
                                    maxLines = 1
                                )
                            }
                            if (packageUi.isPlugin) {
                                McpPill(
                                    text = stringResource(R.string.plugins_scope_badge),
                                    textColor = MaterialTheme.colorScheme.primary,
                                    backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    modifier = Modifier
                                )
                            } else {
                                McpPill(
                                    text = stringResource(R.string.skills_package_badge),
                                    textColor = MaterialTheme.colorScheme.primary,
                                    backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    modifier = Modifier
                                )
                            }
                        }
                        if (packageUi.description.isNotBlank()) {
                            Text(
                                text = packageUi.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = stringResource(
                                R.string.skill_package_stats,
                                packageUi.totalSkillCount,
                                packageUi.installedCount,
                                packageUi.enabledCount
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.semanticColors.subtleText
                        )
                        if (packageUi.totalSkillCount > packageUi.installedCount) {
                            Text(
                                text = stringResource(
                                    R.string.skill_package_uninstalled_count,
                                    packageUi.totalSkillCount - packageUi.installedCount
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.semanticColors.subtleText
                            )
                        }
                        if (packageUi.isPlugin) {
                            Text(
                                text = stringResource(
                                    R.string.skill_package_plugin_hint,
                                    packageUi.pluginId ?: packageUi.title
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!selectionMode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.skills_enable),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                if (partialEnabled) {
                                    TextButton(
                                        enabled = !deletingInProgress,
                                        onClick = { onTogglePackage(true) }
                                    ) {
                                        Text(stringResource(R.string.skill_package_enable_all))
                                    }
                                }
                                AppSwitch(
                                    checked = packageUi.anyEnabled,
                                    onCheckedChange = onTogglePackage,
                                    modifier = Modifier,
                                    enabled = !deletingInProgress
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                enabled = !deletingInProgress && packageUi.children.isNotEmpty(),
                                onClick = {
                                    if (packageUi.isPlugin) {
                                        showPluginUninstall = true
                                    } else {
                                        selectionMode = true
                                        selectedNames = emptySet()
                                    }
                                }
                            ) {
                                AppIcon(
                                    imageVector = FeatherIcons.Trash2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(Spacing.xs))
                                Text(
                                    text = stringResource(R.string.skill_package_uninstall),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            if (!selectionMode) {
                item(key = "package-search", contentType = "search") {
                    ModelSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = stringResource(R.string.skills_search_placeholder),
                        modifier = Modifier.padding(bottom = Spacing.xs),
                        iconKey = null,
                        trailing = null
                    )
                }
                if (query.isNotBlank()) {
                    item(key = "package-match", contentType = "status") {
                        Text(
                            text = stringResource(
                                R.string.skill_package_match_count,
                                visibleChildren.size,
                                packageUi.installedCount
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = Spacing.xs)
                        )
                    }
                }
            }

            if (displayChildren.isEmpty()) {
                item(key = "package-empty", contentType = "empty") {
                    SettingsGroup {
                        Text(
                            text = stringResource(R.string.skill_package_no_match),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = 12.dp)
                        )
                    }
                }
            } else {
                items(displayChildren, key = { "${it.scope.name}:${it.name}" }) { entry ->
                    LazyGroupItem {
                        if (selectionMode) {
                            SelfDevSkillPackageSelectableChildRow(
                                entry = entry,
                                selected = entry.name.lowercase() in selectedNames,
                                onToggleSelect = {
                                    val key = entry.name.lowercase()
                                    selectedNames = if (key in selectedNames) selectedNames - key else selectedNames + key
                                }
                            )
                        } else {
                            SelfDevSkillPackageChildRow(
                                entry = entry,
                                onClick = { onOpenSkill(entry) },
                                onToggleEnabled = { enabled -> onToggleSkill(entry, enabled) }
                            )
                        }
                    }
                }
            }
        }

        FloatingSelectionBar(
            visible = selectionMode,
            selectedCount = selectedEntries.size,
            allSelected = allSelected,
            onToggleSelectAll = {
                selectedNames = if (allSelected) {
                    emptySet()
                } else {
                    packageUi.children.mapTo(HashSet()) { it.name.lowercase() }
                }
            },
            onExit = {
                selectionMode = false
                selectedNames = emptySet()
            },
            modifier = Modifier.align(Alignment.BottomCenter),
            showCloseButton = false,
            actions = {
                SelectionActionButton(
                    text = stringResource(R.string.skill_package_uninstall_selected_action, selectedEntries.size),
                    onClick = { showSelectedConfirm = true },
                    modifier = Modifier,
                    enabled = selectedEntries.isNotEmpty() && !deletingInProgress,
                    loading = false,
                    tint = MaterialTheme.colorScheme.error,
                    icon = null
                )
            }
        )
    }

    if (showSelectedConfirm) {
        val names = selectedEntries.map { it.name }
        val preview = names.take(5).joinToString("、") + if (names.size > 5) " 等 ${names.size} 个" else ""
        AlertDialog(
            onDismissRequest = { if (!deletingInProgress) showSelectedConfirm = false },
            title = { Text(stringResource(R.string.skill_package_uninstall_selected_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.skill_package_uninstall_selected_message,
                        names.size,
                        preview
                    )
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !deletingInProgress,
                    onClick = {
                        showSelectedConfirm = false
                        selectionMode = false
                        selectedNames = emptySet()
                        onUninstallSkills(selectedEntries)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.skill_package_uninstall),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !deletingInProgress,
                    onClick = { showSelectedConfirm = false }
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showPluginUninstall) {
        SelfDevSkillPackagePluginUninstallDialog(
            pluginId = packageUi.pluginId ?: packageUi.title,
            onDismiss = { showPluginUninstall = false },
            onOpenPluginManagement = {
                showPluginUninstall = false
                onOpenPluginManagement()
            }
        )
    }
}

@Composable
private fun SelfDevSkillPackageChildRow(
    entry: SkillUiEntry,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.lg, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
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
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.description.ifBlank { stringResource(R.string.mcp_no_description) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(Spacing.sm))
        AppSwitch(
            checked = !entry.disabled,
            onCheckedChange = onToggleEnabled,
            modifier = Modifier,
            enabled = true
        )
    }
}

@Composable
private fun SelfDevSkillPackageSelectableChildRow(
    entry: SkillUiEntry,
    selected: Boolean,
    onToggleSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleSelect)
            .padding(start = Spacing.sm, end = Spacing.lg, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = selected,
            onCheckedChange = { onToggleSelect() }
        )
        Spacer(modifier = Modifier.width(Spacing.xs))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.description.ifBlank { stringResource(R.string.mcp_no_description) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun SelfDevSkillPackagePluginUninstallDialog(
    pluginId: String,
    onDismiss: () -> Unit,
    onOpenPluginManagement: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.skill_package_plugin_uninstall_title)) },
        text = { Text(stringResource(R.string.skill_package_plugin_uninstall_message, pluginId)) },
        confirmButton = {
            TextButton(onClick = onOpenPluginManagement) {
                Text(stringResource(R.string.skill_package_open_plugin_management))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}
