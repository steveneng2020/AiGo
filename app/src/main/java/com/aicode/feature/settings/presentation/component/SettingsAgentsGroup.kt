package com.aicode.feature.settings.presentation.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.feature.agent.domain.mcp.McpServerEntry
import com.aicode.feature.agent.domain.mcp.McpServerStatus
import com.aicode.feature.settings.presentation.SettingsViewModel
import com.aicode.feature.settings.presentation.SkillUiEntry
import com.aicode.feature.settings.presentation.SubAgentUiEntry
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.aicode.feature.settings.selfdev.SelfDevSkillListModel

/** MCP / 技能 / 提示词 / 子代理分区渲染所需的只读数据。 */
internal data class SettingsAgentsState(
    val viewModel: SettingsViewModel,
    val mcpEntries: List<McpServerEntry>,
    val mcpStatuses: List<McpServerStatus>,
    val mcpReloading: Boolean,
    val skills: List<SkillUiEntry>,
    val skillListModel: SelfDevSkillListModel,
    val onTrialSkillPrompt: (String) -> Unit,
    val currentProjectName: String?,
    val skillDeleting: Set<String>,
    val subAgents: List<SubAgentUiEntry>,
    val subAgentDeleting: Set<String>,
    val scheduleTargetSessionId: String? = null,
    val onScheduleTargetSessionConsumed: () -> Unit = {}
)

@Composable
internal fun SettingsAgentsGroupBody(
    current: SettingsSection,
    state: SettingsAgentsState,
    ui: SettingsUiState
) {
    val selectedSkillPackage = state.skillListModel.packageByKey(ui.selectedSkillPackageKey)
    LaunchedEffect(state.skillListModel, ui.selectedSkillPackageKey, ui.section) {
        if (ui.section == SettingsSection.SkillPackageDetail && ui.selectedSkillPackageKey != null && selectedSkillPackage == null) {
            ui.selectedSkillPackageKey = null
            ui.section = SettingsSection.Skills
        }
    }
    with(state) {
        with(ui) {
            when (current) {
                SettingsSection.Mcp -> McpSection(
                    entries = mcpEntries,
                    statuses = mcpStatuses,
                    reloading = mcpReloading,
                    selection = selectionFor(SettingsSection.Mcp),
                    onReload = { viewModel.reloadMcp() },
                    onToggle = { name, enabled, scope -> viewModel.setMcpServerEnabled(name, enabled, scope) },
                    onEdit = {
                        editingMcp = it
                        showMcpDialog = true
                    },
                    onDelete = { name, scope -> viewModel.deleteMcpServer(name, scope) },
                    onBatchDelete = { targets -> viewModel.deleteMcpServers(targets) },
                    onBatchSetEnabled = { targets, enabled -> viewModel.setMcpServersEnabled(targets, enabled) },
                    onBatchReconnect = { names -> viewModel.reconnectMcpServers(names) }
                )
                SettingsSection.Skills -> {
                    val marketViewModel: com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketViewModel =
                        androidx.hilt.navigation.compose.hiltViewModel()
                    val skillsContent: @Composable () -> Unit = {
                        SkillsSection(
                            projectName = currentProjectName,
                            entries = skills,
                            skillListModel = skillListModel,
                            selection = selectionFor(SettingsSection.Skills),
                            deletingInProgress = skillDeleting.isNotEmpty(),
                            onDelete = { skillToDelete = it },
                            onOpenDetail = {
                                selectionFor(SettingsSection.Skills).exit()
                                selectedSkill = it
                                skillDetailReturn = SettingsSection.Skills
                                section = SettingsSection.SkillDetail
                            },
                            onOpenPackage = { packageUi, query ->
                                selectionFor(SettingsSection.Skills).exit()
                                selectedSkillPackageKey = packageUi.key
                                skillPackageQuery = query
                                section = SettingsSection.SkillPackageDetail
                            },
                            onSetPackageEnabled = { packageUi, enabled ->
                                viewModel.setSkillPackageEnabled(packageUi, enabled)
                            },
                            onUninstallPackage = { packageUi ->
                                skillPackageToUninstall = packageUi
                            },
                            onToggleSkill = { entry, enabled ->
                                viewModel.setSkillEnabled(entry.name, enabled, entry.scope)
                            },
                            onBatchDelete = { targets ->
                                viewModel.deleteSkills(targets.map { it.name to it.scope })
                            },
                            onBatchSetEnabled = { targets, enabled ->
                                viewModel.setSkillsEnabled(targets.map { it.name to it.scope }, enabled)
                            },
                            contentBottomPadding = 112.dp
                        )
                    }
                    com.aicode.feature.settings.selfdev.SelfDevSkillsHub(
                        selectedTab = skillsHubTab,
                        onSelectTab = { skillsHubTab = it },
                        marketViewModel = marketViewModel,
                        onTrialSkill = onTrialSkillPrompt,
                        skillsSelectionActive = selectionFor(SettingsSection.Skills).isActive,
                        skillsContent = skillsContent
                    )
                }
                SettingsSection.Schedules -> {
                    val scheduleViewModel: com.aicode.feature.schedule.selfdev.SelfDevScheduledTasksViewModel =
                        androidx.hilt.navigation.compose.hiltViewModel()
                    com.aicode.feature.schedule.selfdev.SelfDevScheduledTasksScreen(
                        viewModel = scheduleViewModel,
                        initialSessionId = scheduleTargetSessionId,
                        onInitialSessionConsumed = onScheduleTargetSessionConsumed
                    )
                }
                SettingsSection.Memory -> {
                    val memoryViewModel: com.aicode.feature.settings.presentation.MemoryViewModel =
                        androidx.hilt.navigation.compose.hiltViewModel()
                    MemorySection(viewModel = memoryViewModel)
                }
                SettingsSection.Roles -> {
                    val rolesViewModel: com.aicode.feature.settings.presentation.RolesViewModel =
                        androidx.hilt.navigation.compose.hiltViewModel()
                    val rolesState by rolesViewModel.state.collectAsStateWithLifecycle()
                    val pendingCrop by rolesViewModel.pendingCrop.collectAsStateWithLifecycle()
                    RolesSection(
                        state = rolesState,
                        pendingCrop = pendingCrop,
                        onSelect = rolesViewModel::select,
                        onCreate = rolesViewModel::create,
                        onSave = rolesViewModel::save,
                        onDelete = rolesViewModel::delete,
                        onPickAvatar = rolesViewModel::pickAvatar,
                        onCancelCrop = rolesViewModel::cancelCrop,
                        onCommitCrop = rolesViewModel::commitAvatar,
                        onRemoveAvatar = rolesViewModel::removeAvatar
                    )
                }
                SettingsSection.Standards ->
                    com.aicode.feature.standards.presentation.component.StandardsSection()
                SettingsSection.SkillPackageDetail -> selectedSkillPackage?.let { packageUi ->
                    SelfDevSkillPackageDetailSection(
                        packageUi = packageUi,
                        initialQuery = skillPackageQuery,
                        deletingInProgress = skillDeleting.isNotEmpty(),
                        onOpenSkill = { entry ->
                            selectedSkill = entry
                            skillDetailReturn = SettingsSection.SkillPackageDetail
                            section = SettingsSection.SkillDetail
                        },
                        onToggleSkill = { entry, enabled ->
                            viewModel.setSkillEnabled(entry.name, enabled, entry.scope)
                        },
                        onTogglePackage = { enabled ->
                            viewModel.setSkillPackageEnabled(packageUi, enabled)
                        },
                        onUninstallSkills = { targets ->
                            viewModel.uninstallSkillPackageSkills(packageUi, targets)
                        },
                        onOpenPluginManagement = {
                            selectedSkillPackageKey = null
                            section = SettingsSection.Plugins
                        }
                    )
                }
                SettingsSection.Prompts -> {
                    val promptsViewModel: com.aicode.feature.settings.presentation.PromptsViewModel =
                        androidx.hilt.navigation.compose.hiltViewModel()
                    val promptsState by promptsViewModel.state.collectAsStateWithLifecycle()
                    LaunchedEffect(Unit) { promptsViewModel.refresh() }
                    PromptsSection(
                        state = promptsState,
                        selection = selectionFor(SettingsSection.Prompts),
                        onOpenFragment = { fragment ->
                            selectionFor(SettingsSection.Prompts).exit()
                            selectedPrompt = fragment
                            section = SettingsSection.PromptDetail
                        },
                        onDeleteFragment = promptsViewModel::deleteFragment,
                        onReorder = promptsViewModel::reorderFragments,
                        onToggleBuiltinDisabled = promptsViewModel::setBuiltinDisabled,
                        onBatchDeleteFragments = promptsViewModel::deleteFragments,
                        onToggleFragment = { fragment, enabled ->
                            promptsViewModel.setFragmentEnabled(fragment, enabled)
                        }
                    )
                    if (showResetPrompts) {
                        AlertDialog(
                            onDismissRequest = { showResetPrompts = false },
                            title = { Text(stringResource(R.string.prompts_reset_custom)) },
                            text = { Text(stringResource(R.string.prompts_reset_confirm)) },
                            confirmButton = {
                                TextButton(onClick = {
                                    promptsViewModel.resetCustomFragments()
                                    showResetPrompts = false
                                }) { Text(stringResource(R.string.common_reset)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showResetPrompts = false }) {
                                    Text(stringResource(R.string.common_cancel))
                                }
                            }
                        )
                    }
                }
                SettingsSection.PromptDetail -> {
                    val promptsViewModel: com.aicode.feature.settings.presentation.PromptsViewModel =
                        androidx.hilt.navigation.compose.hiltViewModel()
                    val promptsState by promptsViewModel.state.collectAsStateWithLifecycle()
                    selectedPrompt?.let { sel ->
                        promptsState.fragments.firstOrNull { it.number == sel.number }?.let { fragment ->
                            PromptDetailSection(fragment = fragment)
                        }
                    }
                }
                SettingsSection.PromptEditor -> Unit
                SettingsSection.SkillDetail -> selectedSkill?.let { entry ->
                    SkillDetailSection(
                        entry = entry,
                        cache = skillMarkdownCache,
                        onToggle = { enabled ->
                            viewModel.setSkillEnabled(entry.name, enabled, entry.scope)
                            // 同步更新详情页快照，开关立即响应
                            selectedSkill = selectedSkill?.copy(disabled = !enabled)
                        }
                    )
                }
                SettingsSection.SubAgents -> SubAgentsSection(
                    projectName = currentProjectName,
                    entries = subAgents,
                    selection = selectionFor(SettingsSection.SubAgents),
                    deletingInProgress = subAgentDeleting.isNotEmpty(),
                    onDelete = { subAgentToDelete = it },
                    onOpenDetail = {
                        selectionFor(SettingsSection.SubAgents).exit()
                        selectedSubAgent = it
                        section = SettingsSection.SubAgentDetail
                    },
                    onBatchDelete = { targets ->
                        viewModel.deleteSubAgents(targets.map { it.name to it.scope })
                    },
                    onBatchSetEnabled = { targets, enabled ->
                        viewModel.setSubAgentsEnabled(targets.map { it.name to it.scope }, enabled)
                    }
                )
                SettingsSection.SubAgentDetail -> selectedSubAgent?.let { entry ->
                    SubAgentDetailSection(
                        entry = entry,
                        cache = subAgentMarkdownCache,
                        onToggle = { enabled ->
                            viewModel.setSubAgentEnabled(entry.name, enabled, entry.scope)
                            // 同步更新详情页快照，开关立即响应
                            selectedSubAgent = selectedSubAgent?.copy(disabled = !enabled)
                        }
                    )
                }
                else -> {}
            }
        }
    }
}
