#!/usr/bin/env python3
"""检查自研功能的「关键接线」是否还在。

【为什么有这条】
2026-12-08 合并上游 46 提交后，7 个自研功能静默失效：编译通过、单测通过、门禁通过，
但功能死了。根因是 Kotlin 参数有默认值——漏传不报错；或是 provide/调用点被整段覆盖。

【v2 重要修正】
第一版只统计「全仓库是否有使用」，被审计 D 证明有致命缺陷：
删掉 `AIChatPanel` 的 `LocalChatBubbleStyle provides bubbleStyle` 后仍然 PASS，
因为 `import` 行、`ChatMessageStyle.kt` 里的 `.current` 读取、设置页预览的 provide
都被算作「使用」。

**结论：全仓库有引用 ≠ 关键接线还在。**

v2 改成查「指定文件里必须有指定形态的片段」（literal anchor）：
每个自研功能登记若干 (文件, 必需片段)。片段是字面量，不是正则，
只要那一行被上游版覆盖掉就会 FAIL。

【与其他检查的分工】
- `SelfDevelopedWiringTest`（单测）：同样查字面量锚点，随 `./gradlew test` 跑
- 本脚本：作为门禁常驻，不依赖构建，秒级完成
两者覆盖同一批锚点，互为兜底——单测可能被跳过，门禁不会。

【维护】
新增自研功能时，在 ANCHORS 里登记 (文件, 片段, 说明)。
片段要选「被删掉就一定出问题」的那一行，不要选 import 或类型声明。
"""
from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KT = 'app/src/main/java/com/aicode/'

# (相对路径, 必需片段, 说明) 或 (相对路径, 必需片段, 说明, scope)
# scope 非空时，片段必须出现在「scope(...) 的调用块内」，而不只是文件里。
ANCHORS: list[tuple] = [
    ('feature/agent/presentation/component/AIChatPanel.kt', 'LocalChatBubbleStyle provides state.bubbleStyle', '气泡样式 CompositionLocal 的 provide（缺失则 8 套样式全失效，设置页预览却正常）'),
    ('feature/agent/presentation/component/ChatPanelState.kt', 'settingsViewModel?.chatBubbleStyle', '气泡样式来源必须取自设置页的 StateFlow'),
    ('feature/agent/presentation/component/ChatFloatingLayer.kt', 'SessionContextUsageBinding(', '聊天面板必须调用独立的用量状态绑定组件'),
    ('feature/agent/presentation/component/SessionContextUsageBinding.kt', 'sessionStats = sessionStats[sessionId]', '用量面板数据源（缺失则面板打开全是 0）'),
    ('feature/agent/presentation/component/SessionContextUsageBinding.kt', 'sessionId?.let(viewModel::refreshSessionStats)', '用量刷新回调'),
    ('feature/agent/presentation/component/ChatFloatingLayer.kt', 'contextUsageEnabled = true', '用量面板启用开关（缺失则入口点不开）'),
    ('feature/agent/presentation/component/SessionContextUsageBinding.kt', 'onCompactContext = viewModel::compactCurrentSession', '手动压缩回调'),
    ('feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt', 'interjectionTurnPolicy.promote(sessionId, req.id)', '强制插话必须登记原队列项优先级，而非复制/丢弃请求'),
    ('feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt', 'interjectionSettlingSessions', '旧轮停止结算期间必须阻止普通队列抢先消费'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'userMessageIsInterjection = prioritized', '优先队列请求落库必须保留插话身份'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'interjectionCoordinator.interjectQueuedRequest(sessionId, id)', '强制插话入口必须委托独立编排协调器'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'interjectionCoordinator.completeInterjectionSettlement(sessionId)', '旧轮部分回复结算完成后必须由协调器解除屏障并消费队列'),
    ('feature/agent/presentation/component/ChatHeaderComponents.kt', 'SelfDevMemoryChip()', '顶栏必须实际挂载独立内存组件'),
    ('feature/agent/presentation/component/ChatInputToolbar.kt', 'SelfDevContextUsageButton(', '输入栏必须挂载上下文用量入口'),
    ('feature/agent/presentation/component/ChatInputBar.kt', 'onContextUsageBounds = { usageAnchor = it }', '用量入口必须把窗口坐标写入共享弹层锚点'),
    ('feature/agent/presentation/component/ChatInputBar.kt', 'onOpenContextUsage = { showContextUsagePanel = true }', '发送键外圈必须打开同一用量弹层'),
    ('feature/agent/presentation/component/ChatInputBar.kt', 'anchor = usageAnchor', '独立用量弹层必须使用图标上报的窗口坐标', 'SelfDevContextUsagePopup'),
    ('feature/agent/presentation/component/SelfDevContextUsageButton.kt', 'LaunchedEffect(Unit) { onRefreshSessionStats() }', '用量弹层每次打开必须刷新累计会话统计'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'sessionStatsHolder.refreshSessionStats(sessionId)', 'ViewModel 刷新入口必须委托独立统计状态持有者'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'handoffSettings.thresholdFlow.collect', '交接阈值订阅（缺失则弹窗永远显示默认 60M）'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'if (!isSubSession) {\n                handoffCoordinator.checkAfterTurn(sessionId)', '只在主会话轮末调用交接候选检查'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'val handoffCandidates: StateFlow<Set<String>> = handoffCoordinator.candidates', '运行侧只暴露协调器持有的候选状态'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'val handoffCandidates', '交接候选会话集合'),
    ('feature/agent/presentation/component/AIChatPanel.kt', 'HandoffNoticeBannerSlot(', '交接横幅在 AIChatPanel 里的调用点（组件已抽到 HandoffDialogs.kt）'),
    ('feature/agent/presentation/component/AIChatPanel.kt', 'HandoffDialogs(', '交接两个 Dialog 在 AIChatPanel 里的调用点'),
    ('feature/agent/presentation/component/HandoffDialogs.kt', 'viewModel.performHandoff(sessionId)', '交接执行入口（缺失则点确认没反应）'),
    ('feature/agent/presentation/component/HandoffDialogs.kt', 'handle.requestConfirm =', '外层触发二次确认的绑定（缺失则「立即交接」菜单点了没反应）'),
    ('navigation/ChatNavGraph.kt', 'onOpenFile = state.onOpenFile', '交接横幅「查看文档」的跳转回调（缺失则点了没反应）', 'AIChatPanel'),
    ('feature/agent/domain/workflow/LlmRequestPipeline.kt', 'RequestBodyRecoveryPolicy.evaluateHistoricalImageRecovery', 'workflow 必须委托独立策略判断第一道历史图片剥离'),
    ('feature/agent/domain/workflow/LlmRequestPipeline.kt', 'RequestBodyRecoveryPolicy.shouldAttemptForcedCompaction', 'workflow 必须委托独立策略判定单次强制压缩 recovery'),
    ('feature/agent/domain/workflow/RequestBodyRecoveryPolicy.kt', 'RequestBodySizeEstimator.estimateRequestBytes(systemPrompt, stripped, tools)', '剥图后是否重新发请求的策略必须独立可测'),
    ('feature/agent/domain/workflow/RequestBodyRecoveryPolicy.kt', 'HistoricalImageStripper.strip(messages)', '第一道预检：剥历史图片（缺失则 413 后死循环）'),
    ('feature/agent/domain/workflow/LlmRequestPipeline.kt', 'isRequestTooLarge(error)', '413 判定接入上下文超限判定'),
    ('MainActivity.kt', 'touchLockSettings.holdDurationMs', '解锁时长从设置读取'),
    ('MainActivity.kt', 'holdDurationMs = touchLockHoldMs', '遮罩使用用户设定的时长（缺失则永远默认 3 秒）'),
    ('AppNavigation.kt', 'onTouchLockHoldMsChange(value)', '时长变更回调（必须被真正调用，只有参数声明不算）'),
    ('AppNavigation.kt', 'TouchLockDurationDialog(', '解锁时长设置弹窗'),
    ('feature/agent/presentation/component/AIChatPanel.kt', 'onInstallPlugin: (() -> Unit)?', '顶栏「安装插件」参数'),
    ('AppNavigation.kt', 'settingsAutoPickPlugin = true', '自动拉起插件包选择器'),
    ('AppNavigation.kt', 'autoPickPlugin = settingsAutoPickPlugin', '传给 SettingsScreen'),
    ('feature/agent/presentation/component/ChatFloatingLayer.kt', 'clipboardImageAvailable = clipboardImageHint.available', '剪贴板提示条 UI 接线（缺失则截图后提示条不出现）'),
    ('feature/agent/presentation/component/ChatFloatingLayer.kt', 'attachments.handlePickedImages(listOf(uri))', '剪贴板/系统截图插入必须走图片上传路径，禁止按普通文件处理'),
    ('feature/agent/presentation/component/AttachmentPickers.kt', 'handlePickedImages = { uris -> handlePickedAttachments(uris, images = true) }', '图片上传路径必须生成 includeImageData 的缩略图与预览数据'),
    ('feature/agent/presentation/component/MessageAttachmentComponents.kt', 'attachment.isPreviewableImage', '已发送附件必须按图片类型渲染缩略图并可点击预览（兼容旧数据 isImage=false）'),
    ('feature/agent/presentation/component/ClipboardImageHint.kt', 'clipboardHasImage(context)', '剪贴板图片检测监听（缺失则提示条不会检测剪贴板）'),
    ('feature/agent/presentation/component/MessageBubbles.kt', 'message.isUserInterjection', '插话视觉标识（缺失则分不清哪句是打断运行说的）'),
    ('feature/agent/presentation/component/MessageBubbles.kt', 'message.role == MessageRole.ASSISTANT && isChunkHeader && displayText == null && contentSlice == null', '网页卡片与内联 HTML 仅处理助手正文（缺失则工具结果 JSON 被渲染成错乱卡片）'),
    ('feature/agent/data/provider/OpenAIAdapter.kt', 'if (useFullUrl) return baseUrl', '完整 URL 按用户配置使用'),
    ('feature/agent/data/provider/OpenAIAdapter.kt', 'if (useResponseApi) return completeViaResponses', '显式启用 Responses 时使用对应请求体'),
    ('feature/agent/data/provider/OpenAIAdapter.kt', 'resolveCustomHeaders(customHeaders, logSessionId, apiKey)', '使用配置的占位符请求头'),
    ('feature/agent/data/provider/OpenAIAdapter.kt', 'stream = false,\n            service_tier = OpenAIRequestPolicy.serviceTier(fastMode)', 'Chat 非流式必须接入兼容档位，防止恢复 service_tier=fast 后被 400'),
    ('feature/agent/data/provider/OpenAIAdapter.kt', 'stream_options = StreamOptions(include_usage = true),\n            service_tier = OpenAIRequestPolicy.serviceTier(fastMode)', 'Chat 流式必须接入同一兼容档位策略'),
    ('feature/agent/data/provider/ResponsesTransport.kt', 'OpenAIRequestPolicy.serviceTier(fastMode)?.let { request["service_tier"] = it }', 'Responses 共用载荷必须接入档位策略，覆盖非流式、SSE 与 WebSocket'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'if (agentRunManager.isSessionRunning(sid))', '手动压缩必须区分会话繁忙'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'const val MANUAL_COMPACTION_COMMAND = "/compress"', '手动压缩使用固定 /compress 命令'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'request = MANUAL_COMPACTION_COMMAND', '繁忙时复用 /compress 的排队语义'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'content = context.getString(R.string.agent_compaction_busy)', '无法排队时必须把原因写进对话'),
    ('feature/agent/domain/workflow/ContextCompactor.kt', 'provider.completeStream(', '压缩摘要必须走流式，兼容只接受流式的网关'),
    ('feature/plugin/domain/PluginManifestParser.kt', 'providerContributions.read(contributes["providers"], "contributes.providers")', '主清单解析器必须将 provider 贡献委托给独立 parser'),
    ('feature/plugin/domain/PluginProviderContributionParser.kt', 'object PluginProviderContributionPolicy', 'provider 自研规则必须保留在独立 policy/parser 文件'),
    ('feature/plugin/domain/PluginProviderContributionParser.kt', 'PluginProviderContributionPolicy::normalizeBaseUrl', '生产 provider parser 必须调用独立 URL policy'),
    ('feature/plugin/data/index/PluginIndexClient.kt', 'repoStats.fetch(plugin, forceRefresh)', '商店仓库统计必须委托独立统计仓储'),
    ('feature/plugin/data/index/PluginRepoStatsRepository.kt', 'PluginRepoStatsPolicy.releaseNotes(plugin.id, releases)', '仓储必须按当前插件筛选更新日志'),
    ('feature/plugin/data/index/PluginRepoStatsRepository.kt', 'PluginRepoStatsPolicy.sumDownloads(plugin.id, releases)', '生产统计必须向下载量策略传递正确的插件及 Release 列表'),
    ('feature/plugin/runtime/PluginProviderService.kt', 'PluginProviderPolicy.ownedProviderId(pluginId, raw, plugin.content.providers)', '操作提供商前必须核对调用插件和清单归属'),
    ('feature/agent/presentation/component/MessageAttachmentComponents.kt', 'ImageAttachmentBlock(attachment = attachment, topPadding = topPadding)', '消息图片必须使用独立呈现组件'),
    ('feature/agent/presentation/component/ChatInputAttachments.kt', 'QueuedImageThumbnails(req.inputAttachments)', '队列缩略图必须取当前排队项的附件'),
    ('feature/editor/presentation/MarkdownPreviewViewModel.kt', 'MarkdownLocalAssetPrefetchPolicy.prefetch(text, path, WS_ROOT', 'Markdown 预览生产路径必须使用有界预取'),
    ('AppNavigation.kt', 'handoffDialogs.confirm(target.id)', '抽屉必须复用当前会话二次确认'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'handoffUiCoordinator.confirmHandoff(editedText)', '交接接受操作只交给预览协调器'),
    ('feature/agent/domain/prompt/PromptFragmentCatalog.kt', 'PromptFragmentToggleStore.setEnabled(file, enabled)', '启停须更新真实片段标记'),
    ('feature/agent/domain/prompt/PromptFragmentCatalog.kt', 'RolePromptRenderer.render(list(projectRoot)', '片段渲染须应用角色身份规则'),
    ('feature/agent/domain/prompt/SystemPromptProvider.kt', 'SubAgentStandards(standardsSource.build())', '子代理上下文复用本轮规范内容'),
    ('feature/agent/domain/session/MessagePersistenceUseCase.kt', 'historyCache.getOrBuild(sessionId, pendingToolMarker, readContextStartAt', '缓存命中前须核对会话起点'),
    ('feature/agent/data/local/dao/LlmCallRecordDao.kt', 'interface LlmCallRecordDao : SessionCallStatsQueries', '原 DAO 继承独立统计查询'),
    ('feature/credentials/data/repository/FileCredentialRepository.kt', 'LegacyCredentialMigration.merge(_credentials.value, credentials)', '旧凭据迁移复用独立合并逻辑'),
    ('feature/credentials/data/CredentialRequestBridge.kt', 'SavedCredentialReply.forHost(credentialRepository, host)', '已保存凭据回填复用安全的命中流程'),
    ('feature/agent/domain/checkpoint/CheckpointManager.kt', 'CheckpointSnapshotStorage.capture(fileAccess, filePath, exists)', '检查点须通过受限快照读取'),
    ('feature/agent/presentation/component/StatusBubbles.kt', 'shouldAutoCollapseReasoning(live, defaultExpanded, expandedOverride)', '自动收起须尊重手动选择'),
    ('feature/agent/presentation/component/ChatScrollFollowState.kt', 'observeChatFollowGestures(', '聊天列表使用独立跟随手势'),
    ('feature/agent/presentation/component/ChatMessageList.kt', 'computeTurnUsage(messages, lastTurnFinished = !isBusy)', '轮末耗时统计须在聊天列表中实际消费'),
    ('feature/backup/data/BackupRestoreFlow.kt', 'userDirectoryBackupArchive.restoreEntry(tar, entry.name)', '用户目录还原委托独立归档策略'),
    ('feature/agent/domain/memory/ProjectMemorySource.kt', 'LegacyProjectMemoryMigration.migrate(base, target, projectRoot)', '远端项目记忆源必须委托独立的旧目录迁移策略'),
    ('feature/agent/domain/skill/SkillParser.kt', 'SkillFrontmatterParser.parseWithFallback(block)', '技能 YAML 容错必须从生产解析入口调用独立策略'),
    ('feature/editor/presentation/EditorLeaveGuard.kt', 'class EditorLeaveGuard', '编辑器离开确认守卫'),
    ('di/AgentModule.kt', 'register("schedule", scheduleTool)', '定时任务工具必须注册到 ToolRegistry'),
    ('feature/agent/domain/tool/subagent/TaskTool.kt', 'SelfDevSubAgentForkPolicy.buildForkMessages(\n                        parentMessages.map { com.aicode.feature.agent.data.local.entity.AgentMessageEntity.fromDomain(it) },\n                        subSessionId', '子代理 fork 上下文必须写入子会话'),
    ('feature/agent/domain/tool/subagent/TaskTool.kt', 'selfDevSubAgentBudgetMonitor.register(', '子代理 token 预算必须登记到监控器'),
    ('feature/agent/domain/tool/subagent/TaskTool.kt', 'mode = if (spec.readOnly) AgentMode.PLAN else definition?.mode', '子代理 readOnly 必须强制 PLAN 只读边界'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskWorker.kt', 'runner.runTask(task)', '定时任务 Worker 必须调用 Runner 执行'),
    ('feature/settings/presentation/component/SettingsAgentsGroup.kt', 'initialSessionId = scheduleTargetSessionId', '设置页必须挂载定时任务安全页面并透传待绑定会话'),
    ('feature/settings/presentation/component/SettingsAgentsGroup.kt', 'SelfDevSkillsHub(', '技能页必须挂载技能/技能市场共用入口'),
    ('feature/settings/selfdev/SelfDevSkillsHub.kt', 'SelfDevSkillMarketScreen(marketViewModel, onTrialSkill = onTrialSkill)', '技能市场页签必须渲染市场页面与试用回调'),
    ('feature/settings/presentation/component/SettingsMenu.kt', 'ScheduledTaskSettingsRow(onOpen = { onOpen(SettingsSection.Schedules) })', '设置主菜单必须在提示词下方渲染定时任务入口'),
    ('feature/settings/presentation/component/SettingsMenu.kt', 'title = stringResource(SettingsSection.Schedules.titleRes)', '设置主菜单必须渲染定时任务入口'),
    ('feature/settings/presentation/component/SettingsDialogs.kt', 'skillsHubTab = "market"', '技能添加入口必须切到技能市场页签'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketRepository.kt', 'skillRepository.importZip(', '技能市场安装必须复用现有 SkillRepository 导入'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketViewModel.kt', 'SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(entries, records, seenUpdates)', '技能包有更新时必须按已查看版本计算未提醒集合'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketScreen.kt', 'viewModel.acknowledgeUpdates()', '技能市场更新提醒横幅点击后必须记录已查看版本'),
    ('feature/settings/selfdev/SelfDevSkillsHub.kt', 'marketViewModel.unseenUpdateIds.collectAsStateWithLifecycle()', '技能市场页签必须显示未查看更新数量'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketScreen.kt', 'SelfDevSkillMarketFilters.chips(entries, recommendedIds)', '技能市场分类筛选必须由注册表标签动态生成'),
    ('feature/settings/presentation/component/SettingsScreen.kt', 'ActivityResultContracts.OpenMultipleDocuments()', '安装插件入口必须支持多选插件 ZIP'),
    ('feature/settings/presentation/component/SettingsScreen.kt', 'pluginsViewModel.importBatch(uris)', '多选插件结果必须交给批量顺序安装'),
    ('feature/plugin/presentation/PluginImport.kt', 'repositoryInputInitialValue(state.expectedRepository)', '第三方插件来源仓库必须自动填入输入框'),
    ('feature/plugin/presentation/PluginInstallCoordinator.kt', 'resolveLocalPluginSource(preview.manifest.repository)', '本地插件包必须按官方判定决定是否来源确认'),
    ('feature/plugin/presentation/PluginsViewModel.kt', 'confirmBatchInstall()', '批量确认必须只安装当前项并继续队列'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketUpdater.kt', 'repository.refreshRemoteCatalog(force = force)', '技能目录每日调度必须拉取远程自动精选/热门目录'),
    ('AppNavigation.kt', 'skillMarketRefreshViewModel.refreshIfDue()', '每天首次进入主界面必须触发技能目录刷新检查'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketRepository.kt', 'REMOTE_CATALOG_URL,', '技能目录必须从 skills-data 分支自动精选地址拉取'),
    ('feature/settings/selfdev/skillmarket/SelfDevOnlineSkillSearch.kt', '"https://skillsmp.com/api/v1/skills/search?q=${encode(query)}&limit=20&page=$page&sortBy=stars"', '在线技能搜索必须接入 SkillsMP 公开目录搜索'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketViewModel.kt', 'onlineSearchService.search(query, page = 1)', '技能市场必须接线在线搜索结果加载'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketViewModel.kt', 'repository.installOnline(candidate)', '在线搜索结果安装必须走在线包校验与安装'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketScreen.kt', 'OnlineSkillCard(', '技能市场搜索必须渲染在线技能卡片'),
    ('feature/settings/presentation/section/SkillsAndSubAgentsStateHolder.kt', 'SelfDevSkillPackageGrouper.build(entries, records, catalog, pluginVersions)', '技能列表刷新必须按安装记录与插件前缀构造技能包分组'),
    ('feature/settings/presentation/component/SettingsScreen.kt', 'skillListModel = skillListModel,', '技能页必须把技能包分组传给一级列表'),
    ('feature/settings/presentation/component/SkillsSection.kt', 'SelfDevSkillPackageRow(', '一级技能包行必须渲染统计、总开关、详情与卸载入口'),
    ('feature/agent/domain/prompt/SystemPromptProvider.kt', 'SelfDevAutoDispatchPrompt.TEXT', '主代理系统提示必须注入自动派工规则'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'currentSessionActiveSubAgentCount', '聊天页必须订阅当前会话活跃子代理数用于动态重算'),
    ('feature/agent/presentation/AIAgentViewModel.kt', 'currentSessionAutoDispatchQueuedCount', '聊天页必须订阅自动派工排队任务数'),
    ('feature/agent/presentation/component/ChatPanelState.kt', 'SelfDevAutoDispatchPolicy.state(', '聊天页必须按运行中、待处理与排队任务动态计算自动并发'),
    ('feature/agent/presentation/component/ChatPanelState.kt', 'autoDispatchState = autoDispatchState', '聊天页必须计算并传递自动派工状态'),
    ('feature/agent/presentation/component/ChatInputStatusSection.kt', 'SelfDevAutoDispatchBar(state = state.autoDispatchState, modifier = Modifier)', '聊天输入区上方必须显示可展开的只读自动派工状态'),
    ('feature/agent/presentation/component/SelfDevAutoDispatchBar.kt', 'SelfDevAutoDispatchPolicy.shouldShowStatus(', '无运行/待处理/排队任务时派工状态条必须隐藏'),
    ('feature/agent/domain/tool/subagent/TaskTool.kt', 'SelfDevAutoDispatchQueueTracker', 'TaskTool 超限任务必须进入自动排队而非直接拒绝'),
    ('feature/agent/domain/tool/subagent/TaskTool.kt', 'SelfDevAutoDispatchPolicy.effectiveLimit(', 'TaskTool 必须按自动并发策略逐次准入'),
    ('feature/agent/domain/tool/subagent/TaskTool.kt', 'selfDevSubAgentTaskLedger.register(', '子代理创建必须登记任务台账以支持失败换路'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'selfDevSubAgentFailover.tryScheduleRetry(', '子代理失败必须先尝试自动换路重试'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'selfDevSubAgentFailover.onSubAgentCompleted(', '子代理完成必须回写任务台账状态'),
    ('feature/agent/domain/subagent/selfdev/SelfDevSubAgentFailoverCoordinator.kt', 'SelfDevSubAgentFailoverPolicy.candidates(', '自动换路重试必须按失败分类与候选顺序选模型'),
    ('feature/settings/presentation/component/SkillsSection.kt', 'R.string.skill_row_uninstall', '所有一级技能行必须统一提供三点卸载入口'),
    ('feature/settings/presentation/component/SettingsAgentsGroup.kt', 'SelfDevSkillPackageDetailSection(', '技能包详情页必须支持搜索、子技能启停与两级卸载选择'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketRepository.kt', 'SelfDevSkillPackageUninstallPolicy.resolveTargets(', '技能包卸载必须只删除安装记录中且当前实际存在的全局技能'),
    ('feature/settings/presentation/section/SkillsAndSubAgentsStateHolder.kt', 'skillMarketRepository.uninstallInstalledSkills(entryId, distinctNames)', '技能包卸载必须经安装记录同步排除名单与安装记录'),
    ('feature/settings/selfdev/skillmarket/SelfDevOnlineSkillPackage.kt', 'filterZipToSubdir(', 'GitHub 子目录技能必须按目录裁剪打包'),
    ('feature/agent/domain/tool/file/FileTools.kt', 'selfDevTrashStore?.snapshot(fileAccess, path,', '受保护目录覆盖前必须写入废纸篓'),
    ('feature/agent/domain/tool/editor/EditFileTool.kt', 'selfDevTrashStore?.snapshot(fileAccess, path,', '受保护目录编辑前必须写入废纸篓'),
    ('feature/settings/presentation/component/StorageSection.kt', 'SelfDevTrashSection()', '存储页必须挂载废纸篓入口'),
    ('feature/agent/domain/tool/subagent/TaskTool.kt', 'selfDevSubAgentResumeLifecycle.resume(', '子代理续跑必须走生命周期统一入口'),
    ('feature/agent/domain/subagent/selfdev/SelfDevSubAgentResumeLifecycle.kt', 'budgetMonitor.resumeBudget(subSessionId, parentSessionId, minutes)', '子代理续跑必须登记时间预算'),
    ('feature/agent/presentation/component/AIChatPanel.kt', 'SelfDevSubAgentPill(', '聊天顶部必须显示运行中子代理胶囊'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskRunner.kt', 'triggerCompletionDependents(updated, result, depth)', '定时任务完成后必须触发依赖它的下游任务'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskRunner.kt', 'applyPrefillTool(task, runtimePrompt, session.workspacePath, session.id)', '定时任务触发前必须支持预填工具调用'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskRepository.kt', 'sessionHold.update(updated)', '保持活跃会话必须同步注册表'),
    ('feature/agent/presentation/component/ChatDrawer.kt', 'onScheduleSession(session)', '会话长按菜单必须提供按计划运行入口'),
    ('feature/agent/domain/model/ChatSession.kt', 'EXPERT; // 专家模式', 'AgentMode 必须包含 EXPERT（否则模式切换与提醒失效）'),
    ('feature/agent/presentation/component/ChatInputToolbar.kt', 'AgentMode.AUTO -> AgentMode.EXPERT', '输入区模式按钮必须能切换到 EXPERT'),
    ('feature/agent/domain/workflow/AgentModeTransitions.kt', 'MODE_REMINDER_EXPERT_FILE = "agent/expert-mode.md"', 'EXPERT 模式提醒必须指向 expert-mode.md'),
    ('feature/agent/domain/workflow/AgentModeTransitions.kt', 'AgentMode.EXPERT -> if (isSubSession) null', '子代理不注入 Lead 专家模式提醒'),
    ('di/AgentModule.kt', 'register("messagePeer", messagePeerTool)', 'messagePeer 工具必须注册到 ToolRegistry'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'SubAgentEventType.MESSAGE_FROM_PEER -> subAgentEventCoordinator.deliverMessageToPeer(event)', '专家子代理互发消息必须送达目标子会话'),
    ('feature/agent/domain/session/SessionUseCase.kt', 'if (parent == AgentMode.EXPERT) AgentMode.BUILD else parent', '子代理不得继承 EXPERT 模式（Lead 专属）'),
    ('feature/agent/domain/tool/file/FileTools.kt', 'writeLease?.acquire(context.sessionId, key)', 'writeFile 必须检查子代理写路径租约'),
    ('feature/agent/domain/tool/editor/EditFileTool.kt', 'writeLease?.acquire(sessionId, key)', 'editFile 必须检查子代理写路径租约'),
    ('feature/backup/data/BackupRestoreFlow.kt', 'SelfDevImportPreviewScanner.scan(source.tar, json, existingSessionIds, ::checkVersion)', '导入预览必须由独立扫描器统计新增/跳过数据'),
    ('feature/backup/presentation/BackupScreen.kt', 'SelfDevImportConfirmDialog(', '导入流程必须先显示恢复前确认对话框'),
    ('feature/backup/presentation/component/SelfDevImportConfirmDialog.kt', 'backup_preview_sessions_skipped', '恢复确认对话框必须显示已有会话将跳过的提示'),
    ('feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt', 'selfDevQueuedRequestStore.save(', '排队请求变化必须持久化到磁盘'),
    ('feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt', 'interjectionTurnPolicy.next(sessionId, it)', '生产队列调度必须查询插话优先策略'),
    ('feature/agent/presentation/run/AgentRunManager.kt', 'interjectionCoordinator.restorePendingRequests(restoredRetryIds)', '应用启动必须恢复持久化排队请求'),
    ('feature/settings/data/remote/UpdateCheckService.kt', 'runCatching { checkViaAtom(', '更新检查 API 失败必须退回 Atom 通道'),
    ('core/ui/OpenUrl.kt', 'resolveDefaultBrowserPackage(context)', '外部链接必须优先使用默认浏览器打开'),
    ('feature/settings/presentation/component/UpdateCheckDialog.kt', 'com.aicode.core.ui.openUrl(context, url)', '设置页 openUrl 必须委托统一默认浏览器实现'),
    ('feature/git/domain/GitRepository.kt', 'tags.sortWith(GitTagOrdering.releaseOrderDescending)', 'Git 标签列表必须按发版顺序倒序'),
    ('feature/settings/selfdev/skillmarket/SelfDevSkillMarketScreen.kt', 'if (installedCount > 0) {\n                            Text(\n                                text = "已安装",', '场景包部分已安装也必须显示红色「已安装」标记'),
    ('AIEditorApp.kt', 'selfDevAppStartup.prepareProcess(applicationInfo.sourceDir, cacheDir.absolutePath)', '启动前必须装配虚拟屏与无障碍运行时'),
    ('feature/selfdev/SelfDevAppStartup.kt', 'accessibilityGuard.start()', '无障碍守护必须在应用启动时启动'),
    ('AIEditorApp.kt', 'selfDevAppStartup.startBackgroundServices(appScope)', '应用启动必须拉起自研后台服务'),
    ('feature/selfdev/SelfDevAppStartup.kt', 'selfDevAutoResume.start()', '应用启动时必须启动续跑检查点消费钩子'),
    ('feature/selfdev/resume/SelfDevAutoResume.kt', 'agentRunManager.enqueueAgentRequest(', '续跑检查点必须把指令投递回原会话'),
    ('feature/selfdev/resume/SelfDevResumeCheckpoint.kt', 'selfdev_resume.json', '续跑检查点必须落在应用私有目录的固定文件'),
    ('feature/selfdev/resume/SelfDevAutoResume.kt', 'providerReadiness.awaitReady(providerId, providerWaitMs)', '自动续跑投递前必须等待 AI 供应商本地端点就绪'),
    ('feature/selfdev/resume/SelfDevAutoResume.kt', 'CHECKPOINT_WAIT_MS', '覆盖安装后应用可能先于守护脚本启动，必须短暂等待检查点落盘'),
    ('feature/selfdev/resume/SelfDevAutoResume.kt', 'sessionSelectionStore.load()', '检查点原会话已删除时必须回退最近选中会话'),
    ('feature/selfdev/resume/SelfDevProviderReadiness.kt', 'val LOCAL_HOSTS = setOf("127.0.0.1", "localhost", "::1", "0.0.0.0")', '供应商就绪检查必须识别本机端点'),
    ('feature/selfdev/SelfDevAppStartup.kt', 'selfDevLocalProviderGuard.start()', '应用启动时必须启动插件型本地供应商端点守护'),
    ('feature/agent/domain/workflow/LlmRequestPipeline.kt', 'selfDevLocalProviderGuard.ensureReady(provider.providerId)', '发 LLM 请求前必须确认本地插件供应商端点就绪并尝试重新拉起'),
    ('feature/plugin/runtime/PluginHookDispatcher.kt', 'suspend fun dispatchAppStartedTo(pluginId: String, appVersion: String = "")', '宿主必须能仅向指定插件补发 app.started 事件'),
    ('feature/selfdev/provider/SelfDevLocalProviderGuard.kt', 'pluginHookDispatcher.dispatchAppStartedTo(pluginId, "")', '端点不通时必须向所属插件补发启动事件'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskScheduler.kt', 'scheduleAlarm(task.id, task.nextRunAt)', 'schedule() 必须同时写入 AlarmManager（缺失则只剩 WorkManager 兜底）'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskScheduler.kt', 'alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)', '精确闹钟必须用 setExactAndAllowWhileIdle 到点唤醒'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskScheduler.kt', 'alarmManager.cancel(pendingIntent)', 'cancel() 必须同时撤销 AlarmManager 的 PendingIntent'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskAlarmReceiver.kt', 'ExistingWorkPolicy.REPLACE', 'Alarm 到点必须 REPLACE 同 uniqueName 的延迟 Work，避免重复执行'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskBootReceiver.kt', 'scheduler.rescheduleAll()', '开机/应用更新后必须重排全部定时任务'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskRunner.kt', 'if (!runningTaskIds.add(task.id)) return "skipped"', '同一任务的并发触发必须被进程内去重'),
    ('feature/schedule/selfdev/SelfDevScheduledTasksViewModel.kt', 'SelfDevScheduledTaskHealthChecker.check(tasks, System.currentTimeMillis())', '健康报告必须接入任务列表 StateFlow'),
    ('feature/schedule/selfdev/SelfDevScheduledTasksScreen.kt', 'healthReport.levels[task.id]', '任务卡片必须消费健康报告等级（缺失则 OVERDUE 标记不显示）'),
    ('feature/schedule/selfdev/SelfDevScheduledTasksScreen.kt', 'task.runReport()', '展开详情必须展示运行报告'),
    ('feature/schedule/selfdev/SelfDevScheduledTaskHealthChecker.kt', 'object SelfDevScheduledTaskHealthChecker', '健康检查器必须存在且独立于 Android API'),
    ('feature/git/domain/GitRepository.kt', 'suspend fun pushPreview(): GitPushPreview', '推送前必须能收集预览（分支/待推送提交/文件统计）'),
    ('feature/git/presentation/GitViewModel.kt', 'repository.pushPreview()', 'push() 必须先加载推送预览而不是直接推送'),
    ('feature/git/presentation/GitViewModel.kt', 'fun confirmPush()', '确认弹窗必须走 confirmPush 才真正执行 push'),
    ('feature/git/presentation/component/GitScreen.kt', 'state.pushPreview?.let { preview ->', 'Git 页必须渲染推送预览确认弹窗'),
    ('feature/git/presentation/component/SelfDevGitPushPreviewDialog.kt', 'preview.commits.take(MAX_LISTED_COMMITS)', '推送预览必须展示待推送提交列表（最多 5 条）'),
    ('feature/plugin/presentation/PluginSettingsContributionImpl.kt', 'downloadMirror = downloadMirror,\n            plugins = plugins,\n            hiddenInDrawerIds = hiddenInDrawerPluginIds,', '插件设置弹窗必须传入下载镜像与抽屉可见性状态'),
    ('feature/plugin/presentation/PluginSettingsContributionImpl.kt', 'onSetDownloadMirror = viewModel::setDownloadMirror,', '插件设置弹窗必须接线下载镜像保存回调'),
    ('feature/plugin/presentation/PluginSettingsContributionImpl.kt', 'onSetDrawerVisible = { pluginId, visible ->', '插件设置弹窗必须接线抽屉可见性回调'),
    ('feature/settings/presentation/component/SettingsProvidersGroup.kt', 'onSaveProfile = { viewModel.saveProvider(it) }', '供应商页模型档案更新回调必须接线'),
    ('feature/settings/presentation/component/SettingsAgentsGroup.kt', 'onToggleFragment = { fragment, enabled ->\n                            promptsViewModel.setFragmentEnabled(fragment, enabled)', '提示词片段启停回调必须接线'),
    ('feature/agent/domain/session/SessionUseCase.kt', 'sessionHold.isHeld(session.id)', '自动空会话回收必须跳过 keepSessionActive 绑定的会话'),
    ('feature/agent/presentation/session/SessionCoordinator.kt', 'sessionUseCase.isSessionHeld(it.id)', '工作区自动回收/复用空会话必须跳过 held 会话'),
    ('AppNavigation.kt', 'settingsInitialScheduleSessionId = sessionId', '长按会话「按计划运行」必须透传会话 ID'),
    ('feature/schedule/selfdev/SelfDevScheduledTasksViewModel.kt', 'sessionId: String? = null', '定时任务创建必须支持预绑定指定会话'),
    ('feature/schedule/selfdev/SelfDevScheduledTasksScreen.kt', 'sessionId = boundSessionId', '长按会话进入时新建任务必须绑定选定会话'),
    ('feature/schedule/selfdev/SelfDevScheduleTool.kt', 'optionalString(args, "triggerKind")', 'schedule 工具 update 必须读取 triggerKind 等进阶字段'),
    ('feature/schedule/selfdev/SelfDevScheduleTool.kt', 'optionalBoolean(args, "keepSessionActive")', 'schedule 工具 update 必须读取布尔进阶字段'),
    ('feature/agent/domain/subagent/selfdev/SelfDevSubAgentBudgetMonitor.kt', 'startTokenWatcher(subSessionId, resolvedParent, tokenLimit)', '子代理 resumeBudget 必须恢复 token watcher'),
    ('feature/agent/domain/subagent/selfdev/SelfDevSubAgentBudgetMonitor.kt', 'val tokenLimit = existing?.tokenLimit ?: 0L', '子代理续跑必须保留原 tokenLimit，不能归零'),
]


def exists(path: str) -> bool:
    return (ROOT / KT / path).is_file()


def read_src(path: str) -> str:
    try:
        return (ROOT / KT / path).read_text(encoding='utf-8', errors='replace')
    except Exception:
        return ''


def contains(path: str, snippet: str) -> bool:
    return snippet in read_src(path)


def call_block(src: str, callee: str) -> str:
    """返回 callee(...) 的实参区间文本（括号配平）。

    用于把「片段必须在这个调用块里」落到实处——同一串在文件别处出现不算数。
    找不到 callee 调用返回空串。
    """
    import re as _re
    for m in _re.finditer(r'(?<![\w.])' + _re.escape(callee) + r'\s*\(', src):
        # 跳过定义行
        ls = src.rfind('\n', 0, m.start()) + 1
        if _re.search(r'fun\s+' + _re.escape(callee) + r'\s*\(', src[ls:m.end()]):
            continue
        open_idx = src.index('(', m.start())
        d, k = 1, open_idx + 1
        while k < len(src) and d > 0:
            if src[k] == '(':
                d += 1
            elif src[k] == ')':
                d -= 1
            k += 1
        return src[open_idx:k]
    return ''


def contains_in_scope(path: str, snippet: str, scope: str) -> bool:
    """片段必须出现在 scope 调用块内。"""
    block = call_block(read_src(path), scope)
    return bool(block) and snippet in block


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--quiet', action='store_true')
    ap.add_argument('--verbose', '-v', action='store_true')
    args = ap.parse_args()

    # 先确认 git 仓库可用（本脚本依赖相对路径）
    r = subprocess.run(['git', '-C', str(ROOT), 'rev-parse', '--show-toplevel'],
                       capture_output=True, text=True)
    if r.returncode != 0:
        print('[FAIL] 不在 git 仓库内，无法定位源码根')
        return 1

    broken = []
    for anchor in ANCHORS:
        path, snippet, desc = anchor[0], anchor[1], anchor[2]
        scope = anchor[3] if len(anchor) > 3 else None
        if not exists(path):
            broken.append((path, snippet, desc, '文件不存在'))
            continue
        if scope:
            if not contains_in_scope(path, snippet, scope):
                broken.append((path, snippet, desc,
                               f'片段不在 {scope}() 调用块内（文件别处有同名片段不算）'))
        elif not contains(path, snippet):
            broken.append((path, snippet, desc, '片段缺失'))

    if broken:
        print(f'[FAIL] {len(broken)} 处自研功能接线断了：')
        print()
        for path, snippet, desc, reason in broken:
            print(f'  ● {desc}')
            print(f'    文件：{path}')
            print(f'    必需片段：{snippet}')
            print(f'    原因：{reason}')
            print()
        print('  这类问题编译不会报错（参数有默认值 / 引用被整体覆盖），但功能会静默失效。')
        print('  修法：从 文档/upstream-anchors.md 找到该功能的锚点位置，按上游新结构重新接回。')
        return 1

    # 结论行始终输出（--quiet 只压制明细）：门禁要能区分「通过」与「没跑」。
    files = len({a[0] for a in ANCHORS})
    print(f'[PASS] {len(ANCHORS)} 处关键接线完好（覆盖 {files} 个文件）')
    return 0


if __name__ == '__main__':
    sys.exit(main())
