package com.aicode

import com.aicode.testutil.WiringAssertions.assertCallPasses
import com.aicode.testutil.WiringAssertions.assertContains
import com.aicode.testutil.WiringAssertions.assertCount
import com.aicode.testutil.WiringAssertions.assertNotContains
import com.aicode.testutil.WiringAssertions.readSource
import org.junit.Test

/**
 * 自研功能接线存活测试。
 *
 * 【定位】
 *
 * 这批测试**不验证行为**，只验证「接线还在不在」。
 * 它们挡的是 2026-12-08 合并上游后暴露的那类问题：编译通过、单测通过、门禁通过，
 * 但功能静默失效。
 *
 * 【为什么用源码静态分析】
 *
 * 要验证「LocalChatBubbleStyle 有没有被 provide」，运行时测试要启动整棵 Compose 树；
 * 而问题的本质是「那一行代码不在了」，直接查源码文本即可，快且稳定。
 *
 * 【维护】
 *
 * 新增自研功能时，在这里加一个 @Test 方法。
 * 配套的锚点位置记录在 `文档/upstream-anchors.md`。
 */
class SelfDevelopedWiringTest {

    private val chatPanel =
        "com/aicode/feature/agent/presentation/component/AIChatPanel.kt"
    private val chatInputBar =
        "com/aicode/feature/agent/presentation/component/ChatInputBar.kt"
    private val chatHeader =
        "com/aicode/feature/agent/presentation/component/ChatHeaderComponents.kt"
    private val handoffDialogs =
        "com/aicode/feature/agent/presentation/component/HandoffDialogs.kt"
    private val sessionContextUsageBinding =
        "com/aicode/feature/agent/presentation/component/SessionContextUsageBinding.kt"
    private val agentViewModel =
        "com/aicode/feature/agent/presentation/AIAgentViewModel.kt"
    private val appNav = "com/aicode/AppNavigation.kt"
    private val mainActivity = "com/aicode/MainActivity.kt"
    private val memoryChip =
        "com/aicode/feature/agent/presentation/component/SelfDevMemoryChip.kt"
    private val contextUsageButton =
        "com/aicode/feature/agent/presentation/component/SelfDevContextUsageButton.kt"
    private val statsStateHolder =
        "com/aicode/feature/agent/presentation/SessionStatsStateHolder.kt"
    private val agentRunManager =
        "com/aicode/feature/agent/presentation/run/AgentRunManager.kt"
    private val pluginsViewModel =
        "com/aicode/feature/plugin/presentation/PluginsViewModel.kt"
    private val pluginProviderSync =
        "com/aicode/feature/plugin/selfdev/SelfDevPluginData.kt"
    private val workflow =
        "com/aicode/feature/agent/domain/workflow/StatefulAgentWorkflow.kt"
    private val pluginManifestParser =
        "com/aicode/feature/plugin/domain/PluginManifestParser.kt"
    private val pluginProviderParser =
        "com/aicode/feature/plugin/domain/PluginProviderContributionParser.kt"
    private val skillParser =
        "com/aicode/feature/agent/domain/skill/SkillParser.kt"
    private val memorySource =
        "com/aicode/feature/agent/domain/memory/ProjectMemorySource.kt"
    private val byteEstimator =
        "com/aicode/feature/agent/domain/workflow/RequestBodySizeEstimator.kt"
    private val recoveryPolicy = "com/aicode/feature/agent/domain/workflow/RequestBodyRecoveryPolicy.kt"
    private val chatPanelState = "com/aicode/feature/agent/presentation/component/ChatPanelState.kt"
    private val chatFloatingLayer = "com/aicode/feature/agent/presentation/component/ChatFloatingLayer.kt"
    private val chatInputToolbar = "com/aicode/feature/agent/presentation/component/ChatInputToolbar.kt"
    private val chatInputStatusSection = "com/aicode/feature/agent/presentation/component/ChatInputStatusSection.kt"
    private val chatNavGraph = "com/aicode/navigation/ChatNavGraph.kt"
    private val settingsNavGraph = "com/aicode/navigation/SettingsNavGraph.kt"
    private val llmRequestPipeline = "com/aicode/feature/agent/domain/workflow/LlmRequestPipeline.kt"
    private val agentModeTransitions = "com/aicode/feature/agent/domain/workflow/AgentModeTransitions.kt"
    private val settingsAgentsGroup = "com/aicode/feature/settings/presentation/component/SettingsAgentsGroup.kt"
    private val settingsMenu = "com/aicode/feature/settings/presentation/component/SettingsMenu.kt"
    private val settingsDialogs = "com/aicode/feature/settings/presentation/component/SettingsDialogs.kt"
    private val skillsAndSubAgentsStateHolder = "com/aicode/feature/settings/presentation/section/SkillsAndSubAgentsStateHolder.kt"
    private val backupRestoreFlow = "com/aicode/feature/backup/data/BackupRestoreFlow.kt"
    private val messageBubbles =
        "com/aicode/feature/agent/presentation/component/MessageBubbles.kt"
    private val interjectionBubble =
        "com/aicode/feature/agent/presentation/component/SelfDevInterjectionBubble.kt"

    @Test
    fun `插件提供商同步必须由独立职责接线`() {
        assertContains(pluginsViewModel, "SelfDevPluginProviderSync(pluginProviderRegistrar)",
            "PluginsViewModel 必须接入独立的提供商同步职责")
        assertContains(pluginsViewModel, "pluginProviderSync.sync(pluginId)",
            "插件启用与安装后的提供商同步必须经过独立职责")
        assertContains(pluginsViewModel, "pluginProviderSync.removeAll(pluginId)",
            "插件停用与卸载后的提供商移除必须经过独立职责")
        assertContains(pluginProviderSync, "registrar.sync(pluginId)",
            "独立职责必须委托给现有 PluginProviderRegistrar")
        assertContains(pluginProviderSync, "registrar.removeAll(pluginId)",
            "独立职责必须委托提供商移除")
    }

    // ── 1. 聊天气泡样式 ──────────────────────────────────────────

    /**
     * 8 套气泡样式全靠这个 CompositionLocal 传递。
     *
     * 失效表现：设置页预览正常变色，聊天页永远白色 CLASSIC。
     * 这是 2026-12-08 最隐蔽的一个 bug——设置页看起来是好的。
     */
    @Test
    fun `气泡样式必须被 provide 到 CompositionLocal`() {
        assertContains(
            chatPanel,
            "LocalChatBubbleStyle provides state.bubbleStyle",
            "AIChatPanel 必须 provide LocalChatBubbleStyle，否则 8 套气泡样式全部失效"
        )
    }

    @Test
    fun `气泡样式必须从 settingsViewModel 收集`() {
        assertContains(
            chatPanelState,
            "settingsViewModel?.chatBubbleStyle",
            "bubbleStyle 的来源必须是设置页的那份 StateFlow，否则切换样式不生效"
        )
    }

    // ── 2. 会话用量面板 ──────────────────────────────────────────

    /**
     * 用量状态在独立绑定组件中收集，ChatInputBar 仍负责按图标坐标显示用量弹层。
     */
    @Test
    fun `会话统计与上下文用量必须由独立绑定组件接线`() {
        assertContains(chatFloatingLayer, "SessionContextUsageBinding(",
            "聊天浮层必须调用独立的用量状态绑定组件")
        assertContains(sessionContextUsageBinding, "viewModel.sessionStats.collectAsStateWithLifecycle()",
            "会话累计统计必须从 ViewModel 状态流收集")
        assertContains(sessionContextUsageBinding, "viewModel.contextUsages.collectAsStateWithLifecycle()",
            "实时上下文用量必须由绑定组件收集")
        assertContains(sessionContextUsageBinding, "viewModel.rewindContextUsages.collectAsStateWithLifecycle()",
            "回滚上下文估算必须由绑定组件收集")
        assertCallPasses(
            callerPath = chatFloatingLayer,
            calleeName = "ChatInputBar",
            requiredParams = listOf(
                "sessionStats",
                "onRefreshSessionStats",
                "contextUsageEnabled",
                "contextTokens",
                "contextInputBudget",
                "contextWindowSize",
                "onCompactionThresholdChange",
                "isCompacting",
                "onCompactContext",
            ),
            why = "用量绑定组件的数据与回调必须传给 ChatInputBar，否则用量面板会打开全是 0"
        )
    }

    @Test
    fun `会话统计必须在 ViewModel 里存在且有刷新实现`() {
        assertContains(agentViewModel, "val sessionStats",
            "ViewModel 必须暴露 sessionStats")
        assertContains(agentViewModel, "fun refreshSessionStats",
            "ViewModel 必须有 refreshSessionStats 实现")
    }

    @Test
    fun `聊天顶栏必须接入独立设备内存组件`() {
        assertContains(chatHeader, "SelfDevMemoryChip()",
            "顶栏必须实际挂载内存胶囊组件")
        assertContains(memoryChip, "delay(3_000)",
            "设备内存展示必须保留三秒刷新周期")
        assertContains(memoryChip, "R.string.memory_chip_label",
            "设备内存胶囊必须使用资源字符串")
    }

    @Test
    fun `上下文用量按钮与弹层必须独立且共享正确锚点`() {
        assertContains(chatInputToolbar, "SelfDevContextUsageButton(",
            "输入栏必须挂载独立用量入口")
        assertContains(chatInputToolbar, "onBoundsChange = onContextUsageBounds",
            "入口必须回报锚点坐标")
        assertContains(chatInputBar, "onContextUsageBounds = { usageAnchor = it }",
            "输入栏必须把锚点回调接到工具栏")
        assertContains(chatInputToolbar, "onSendRingClick = onOpenContextUsage",
            "发送键外圈必须共用用量弹层")
        assertContains(chatInputBar, "onOpenContextUsage = { showContextUsagePanel = true }",
            "发送键外圈必须打开同一个用量弹层")
        assertContains(chatInputBar, "SelfDevContextUsagePopup(",
            "输入栏必须挂载独立弹层")
        assertContains(chatInputBar, "anchor = usageAnchor",
            "弹层锚点必须使用入口坐标")
        assertContains(contextUsageButton, "LaunchedEffect(Unit) { onRefreshSessionStats() }",
            "展开用量面板必须刷新会话统计")
    }

    @Test
    fun `会话统计状态必须由 ViewModel 委托独立状态持有者`() {
        assertContains(agentViewModel, "sessionStatsHolder.refreshSessionStats(sessionId)",
            "ViewModel 刷新入口必须委托统计状态持有者")
        assertContains(statsStateHolder, "class SessionStatsStateHolder",
            "必须存在独立统计状态持有者")
    }

    @Test
    fun `强制插话必须保留队列请求并由优先策略调度`() {
        val coordinatorPath = "com/aicode/feature/agent/presentation/run/SelfDevInterjectionCoordinator.kt"
        assertContains(coordinatorPath, "interjectionTurnPolicy.promote(sessionId, req.id)",
            "点击插话必须只提升原队列请求，不得复制或提前移除")
        assertContains(coordinatorPath, "interjectionTurnPolicy.next(sessionId, queue)",
            "生产队列消费必须查询插话优先策略")
        assertContains(coordinatorPath, "interjectionSettlingSessions",
            "旧轮取消和部分消息结算期间不得消费普通队列")
        assertContains(agentRunManager, "userMessageIsInterjection = prioritized",
            "被优先消费的请求必须保留插话身份并按原请求上下文执行")
        assertContains(agentRunManager, "interjectionCoordinator.interjectQueuedRequest(sessionId, id)",
            "强制插话入口必须委托独立编排协调器")
        assertContains(agentRunManager, "interjectionCoordinator.completeInterjectionSettlement(sessionId)",
            "旧轮部分回复结算完成后必须由协调器解除屏障并消费队列")
    }

    @Test
    fun `OpenAI 请求策略必须接通两种协议与所有 fast 载荷`() {
        val adapter = "com/aicode/feature/agent/data/provider/OpenAIAdapter.kt"
        val responsesTransport = "com/aicode/feature/agent/data/provider/ResponsesTransport.kt"
        assertContains(adapter, "if (useFullUrl) return baseUrl", "完整 URL 按用户配置使用")
        assertContains(adapter, "if (useResponseApi) return completeViaResponses", "显式启用 Responses 时使用对应请求体")
        assertContains(adapter, "resolveCustomHeaders(customHeaders, logSessionId, apiKey)", "使用用户配置的请求头")
        assertCount(adapter, "service_tier = OpenAIRequestPolicy.serviceTier(fastMode)", 2,
            "Chat 非流式和流式都必须发送兼容档位")
        assertContains(responsesTransport, "OpenAIRequestPolicy.serviceTier(fastMode)?.let { request[\"service_tier\"] = it }",
            "Responses 共用载荷必须覆盖非流式、SSE 和 WebSocket")
        assertNotContains(adapter, "SERVICE_TIER_FAST",
            "fast 兼容决策必须由策略持有")
        assertNotContains(responsesTransport, "SERVICE_TIER_FAST",
            "Responses fast 兼容决策必须由策略持有")
    }

    @Test
    fun `手动压缩在会话繁忙时必须排队并说明原因`() {
        assertContains(
            "com/aicode/feature/agent/presentation/AIAgentViewModel.kt",
            "if (agentRunManager.isSessionRunning(sid))",
            "忙时不能直接调 compactSession，否则会被 startCommand 静默丢弃"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/AIAgentViewModel.kt",
            "const val MANUAL_COMPACTION_COMMAND = \"/compress\"",
            "手动压缩必须使用固定 /compress 命令"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/AIAgentViewModel.kt",
            "request = MANUAL_COMPACTION_COMMAND",
            "忙时应将固定压缩命令放入排队路径"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/run/AgentRunManager.kt",
            "content = context.getString(R.string.agent_compaction_busy)",
            "无法排队时必须把原因写进对话"
        )
        assertContains(
            "com/aicode/feature/agent/domain/workflow/ContextCompactor.kt",
            "provider.completeStream(",
            "压缩摘要走流式，兼容只接受流式的网关"
        )
    }

    // ── 插件 provider manifest 策略接线 ────────────────────────

    @Test
    fun `provider manifest 规则必须由独立解析器承载并接入生产解析器`() {
        assertContains(
            pluginManifestParser,
            "providerContributions.read(contributes[\"providers\"], \"contributes.providers\")",
            "PluginManifestParser 必须把 provider 贡献委托给独立解析器"
        )
        assertContains(
            pluginProviderParser,
            "object PluginProviderContributionPolicy",
            "provider 业务校验策略必须独立于上游标准解析器"
        )
        assertContains(
            pluginProviderParser,
            "PluginProviderContributionPolicy::normalizeBaseUrl",
            "生产 provider 解析必须使用独立 URL policy"
        )
    }

    @Test
    fun `低频自研主体技能容错记忆迁移及请求字节估算都要保持接线`() {
        assertContains(skillParser, "SkillFrontmatterParser.parseWithFallback(block)",
            "SkillParser 必须把 YAML 容错委托给独立策略")
        assertContains(memorySource, "LegacyProjectMemoryMigration.migrate(base, target, projectRoot)",
            "ProjectMemorySource 必须委托给独立旧目录迁移策略")
        assertContains(byteEstimator, "fun estimateRequestBytes(",
            "独立字节估算必须保留可复用入口")
        assertContains(recoveryPolicy, "RequestBodySizeEstimator.estimateRequestBytes(",
            "StatefulAgentWorkflow 的请求预检必须调用独立估算器")
    }

    // ── 3. 交接 Handoff ─────────────────────────────────────────

    @Test
    fun `交接阈值必须订阅设置变化`() {
        assertContains(
            agentViewModel,
            "handoffSettings.thresholdFlow.collect",
            "必须订阅 thresholdFlow，否则弹窗永远显示默认 60M 而非用户设置"
        )
    }

    @Test
    fun `交接阈值与候选集合必须存在`() {
        assertContains(agentViewModel, "val handoffThreshold", "必须有 handoffThreshold")
        assertContains(agentViewModel, "val handoffCandidates", "必须有 handoffCandidates")
    }

    @Test
    fun `交接横幅组件与调用点必须存在`() {
        assertContains(handoffDialogs, "fun HandoffNoticeBanner(",
            "必须有横幅组件定义")
        assertContains(handoffDialogs, "fun HandoffNoticeBannerSlot(",
            "必须有会话横幅插槽")
        assertContains(chatPanel, "HandoffNoticeBannerSlot(",
            "AIChatPanel 必须挂载横幅插槽")
        assertCallPasses(
            callerPath = chatNavGraph,
            calleeName = "AIChatPanel",
            requiredParams = listOf("onOpenFile"),
            why = "ChatNavGraph 必须传 onOpenFile，避免横幅查看按钮失效"
        )
        assertContains(handoffDialogs, "onOpen = { onOpenFile(visible.absolutePath) }",
            "横幅插槽必须将文件打开回调传给横幅")
        assertContains(handoffDialogs, "TextButton(onClick = onOpen",
            "横幅查看按钮必须实际调用 onOpen")
    }

    /**
     * 横幅的「查看文档」按钮靠 onOpenFile 回调跳转。
     *
     * 失效表现：按钮存在但点了没反应（回调取默认空实现）。
     */
    @Test
    fun `交接横幅的查看按钮必须有 onOpenFile 回调`() {
        assertContains(chatPanel, "onOpenFile: (String) -> Unit",
            "AIChatPanel 必须有 onOpenFile 参数")
        assertContains(
            appNav, "onOpenFile = { path -> openFile(path, 0) }",
            "AppNavigation 调用 AIChatPanel 时必须传 onOpenFile，否则「查看」点了没反应"
        )
    }

    @Test
    fun `交接二次确认弹窗必须存在`() {
        assertContains(handoffDialogs, "var confirmSession by remember",
            "必须有二次确认状态——交接不可撤销且会结束当前对话")
        assertContains(handoffDialogs, "confirmSession?.let",
            "必须根据确认状态渲染二次确认弹窗")
        assertContains(handoffDialogs, "handle.requestConfirm = receiver",
            "确认句柄必须把请求转成弹窗状态")
        assertContains(chatPanel, "handoffDialogs.confirm(sid)",
            "立即交接入口必须转发到二次确认弹窗")
        assertContains(chatPanel, "handle = handoffDialogs",
            "AIChatPanel 必须将确认句柄接到弹窗组件")
        assertCount(handoffDialogs, "viewModel.performHandoff(sessionId)", 1,
            "确认交接和阈值交接都必须执行 performHandoff")
        assertContains(handoffDialogs, "currentSessionId in handoffCandidates",
            "阈值提示必须根据当前会话候选状态显示")
    }

    // ── 4. 413 字节预检 ─────────────────────────────────────────

    /**
     * 两道字节预检是 413 的唯一防线。
     *
     * 失效表现：带图会话发纯文字就 413，压缩后还是 413，死循环。
     * 原因：聊天里贴过的图每轮以 base64 重发，压缩按 token 算（每图仅记 4096），
     * 压完图片仍内联，请求体一点没变小。
     */
    @Test
    fun `两道字节预检必须都存在`() {
        assertContains(llmRequestPipeline, "RequestBodyRecoveryPolicy.evaluateHistoricalImageRecovery(", "第一道：超限剥历史图片")
        assertContains(llmRequestPipeline, "RequestBodyRecoveryPolicy.shouldAttemptForcedCompaction(", "第二道：单次强制压缩")
    }

    @Test
    fun `历史图片剥离必须有生产调用`() {
        assertContains(
            recoveryPolicy, "HistoricalImageStripper.strip(messages)",
            "HistoricalImageStripper 必须有生产调用，否则就是死代码"
        )
    }

    @Test
    fun `413 判定必须被上下文超限判定调用`() {
        assertContains(
            llmRequestPipeline, "isRequestTooLarge(error)",
            "isContextOverflow 里必须调用 isRequestTooLarge，否则 413 不会触发压缩"
        )
    }

    // ── 5. 触摸锁 ───────────────────────────────────────────────

    @Test
    fun `触摸锁时长必须从设置读取并向下传递`() {
        assertContains(
            mainActivity, "touchLockSettings.holdDurationMs",
            "MainActivity 必须从设置读解锁时长"
        )
        assertContains(
            mainActivity, "touchLockHoldMs = touchLockHoldMs",
            "MainActivity 必须把时长传给 AppNavigation"
        )
        assertContains(
            appNav, "onTouchLockHoldMsChange",
            "AppNavigation 必须有变更回调"
        )
    }

    @Test
    fun `触摸锁遮罩必须使用用户设定的时长`() {
        assertContains(
            mainActivity, "holdDurationMs = touchLockHoldMs",
            "TouchLockOverlay 必须用用户设定的时长，否则永远是默认 3 秒"
        )
    }

    @Test
    fun `防误触时长设置弹窗必须存在`() {
        assertContains(appNav, "showTouchLockDurationDialog",
            "必须有弹窗状态")
        assertContains(appNav, "TouchLockDurationDialog(",
            "必须有弹窗渲染")
    }

    @Test
    fun `长按防误触入口必须接到弹窗`() {
        assertCallPasses(
            callerPath = chatNavGraph,
            calleeName = "AIChatPanel",
            requiredParams = listOf("onConfigureTouchLockDuration"),
            why = "必须把长按回调接给 AIChatPanel，否则长按菜单项无反应"
        )
    }

    // ── 6. 记忆与技能（纯嵌入，合并风险最高） ────────────────────

    @Test
    fun `记忆目录迁移逻辑必须保留`() {
        assertContains(
            "com/aicode/feature/agent/domain/memory/LegacyProjectMemoryMigration.kt",
            "legacyProjectKey",
            "旧记忆目录 key 算法必须保留，否则升级后远端项目记忆读不到"
        )
    }

    @Test
    fun `技能 YAML 容错逻辑必须保留`() {
        assertContains(
            "com/aicode/feature/agent/domain/skill/SkillParser.kt",
            "SkillFrontmatterParser.parseWithFallback(block)",
            "YAML 容错必须从生产解析入口委托给独立策略，否则含冒号的 description 会让技能解析失败"
        )
    }

    // ── 7. 合并残留结构检查 ─────────────────────────────────────

    /**
     * 合并时若采用上游版 MainActivity，旧的自研内容应已被删除。
     * 若两者共存会导致重复定义、编译失败或行为不确定。
     */
    @Test
    fun `MainActivity 不应保留已被 AppNavigation 接管的旧结构`() {
        assertNotContains(
            mainActivity,
            "private data class WorkspaceNavigation(",
            "WorkspaceNavigation 已迁到 AppNavigation，MainActivity 不应再有（会造成重复定义）"
        )
    }

    @Test
    fun `编辑器离开确认守卫必须存在`() {
        assertContains(
            "com/aicode/feature/editor/presentation/EditorLeaveGuard.kt",
            "class EditorLeaveGuard",
            "EditorLeaveGuard 是自研的未保存修改确认，必须保留"
        )
    }

    // ── 8. 构建配置 ─────────────────────────────────────────────

    /**
     * 容器环境只装得起 build-tools 35.0.0，靠这个属性覆盖。
     * 若被上游版覆盖成硬编码，本机构建会失败。
     */
    @Test
    fun `buildToolsVersion 必须支持属性覆盖`() {
        val gradle = readSource("../../../build.gradle.kts")
        if (!gradle.contains("aigoBuildTools")) {
            throw AssertionError(
                "build.gradle.kts 丢失了 aigoBuildTools 属性覆盖。\n" +
                    "容器环境只装了 build-tools 35.0.0，硬编码 35.0.1 会导致构建失败。"
            )
        }
    }

    // ── 9. 插话标识与安装插件入口（合并曾丢失） ──────────────────

    /**
     * 插话是用户在 Agent 运行时打断塞进来的消息。
     *
     * 失效表现：事后回看分不清哪句是正常提问、哪句是打断运行说的。
     * 数据层一直有标记（AgentUiModels 的 isUserInterjection），但 UI 曾整段丢失。
     *
     * 三层缺一不可：气泡上方说明「怎么来的」、气泡内首行说明「是什么内容」、
     * 末行确认「AI 已收到并优先处理」。2026-12-12 真机验收发现只剩中间一层——
     * 上方行在 7ccfefea 重写用户气泡时漏搬，确认文案在上游合并时被覆盖。
     */
    @Test
    fun `插话消息必须有视觉标识`() {
        // 三层标识的实现已迁到独立自研组件 SelfDevInterjectionBubble；MessageBubbles 只留调用接线。
        assertContains(
            messageBubbles,
            "interjection = message.isUserInterjection",
            "MessageBubbles 必须把 isUserInterjection 传给气泡，否则插话和普通提问长得一样"
        )
        assertContains(
            interjectionBubble,
            "R.string.chat_bg_user_interjection",
            "插话气泡上方必须有「用户在工作期间插入了一条消息」说明行"
        )
        assertContains(
            interjectionBubble,
            "R.string.chat_interjection_ack",
            "插话末行必须有「已打断当前回复，正在优先处理」确认文案，否则插话像丢进去没下文"
        )
        assertContains(
            interjectionBubble,
            "if (message.isUserInterjection) 0.dp else Spacing.xs",
            "插话附件必须紧贴气泡（top padding 归零），否则图片与气泡被双倍间距拆开"
        )
        // 调用点接线：三层缺一层都会让插话标识静默失效。
        assertContains(
            messageBubbles,
            "SelfDevInterjectionHeader(message)",
            "MessageBubbles 必须调用插话上方说明行组件"
        )
        assertContains(
            messageBubbles,
            "SelfDevInterjectionAck(message)",
            "MessageBubbles 必须调用插话末行确认组件"
        )
        assertContains(
            messageBubbles,
            "topPadding = selfDevInterjectionAttachmentTopPadding(message)",
            "MessageBubbles 附件间距必须走插话策略 helper"
        )
        // 两层文案只对用户插话渲染，普通消息不得出现。
        assertContains(
            interjectionBubble,
            "message.role != MessageRole.USER || !message.isUserInterjection",
            "插话说明/确认必须只对用户插话消息渲染"
        )
    }

    @Test
    fun `网页卡片与内联 HTML 只处理助手正文`() {
        assertContains(
            "com/aicode/feature/agent/presentation/component/MessageBubbles.kt",
            "message.role == MessageRole.ASSISTANT && isChunkHeader && displayText == null && contentSlice == null",
            "TOOL 消息 content 是工具结果 transport JSON，解析 URL/HTML 会渲染出错乱卡片"
        )
    }

    /**
     * 顶栏「安装插件」是本方自研入口（上游没有）。
     *
     * 失效表现：菜单项直接消失——`ChatHeaderComponents` 里 `if (onInstallPlugin != null)` 恒为假。
     * 完整的链路是三段：AIChatPanel 签名 → AppNavigation 传回调 → SettingsScreen 接收。
     */
    @Test
    fun `安装插件入口必须三段接通`() {
        assertContains(chatPanel, "onInstallPlugin: (() -> Unit)?",
            "AIChatPanel 必须有 onInstallPlugin 参数")
        assertCallPasses(
            callerPath = chatNavGraph,
            calleeName = "AIChatPanel",
            requiredParams = listOf("onInstallPlugin"),
            why = "ChatNavGraph 必须传 onInstallPlugin，否则顶栏菜单项不渲染"
        )
        assertContains(appNav, "settingsAutoPickPlugin = true",
            "必须置位自动拉起插件包选择器的标志")
        assertCallPasses(
            callerPath = settingsNavGraph,
            calleeName = "SettingsScreen",
            requiredParams = listOf("autoPickPlugin", "onAutoPickPluginConsumed"),
            why = "必须把自动选择标志传给 SettingsScreen，否则落不到导入界面"
        )
    }

    // ── 10. 剪贴板图片提示条（合并前就未接线，已补） ──────────────

    @Test
    fun `剪贴板图片提示条必须接线`() {
        assertCallPasses(
            callerPath = chatFloatingLayer,
            calleeName = "ChatInputBar",
            requiredParams = listOf(
                "clipboardImageAvailable",
                "clipboardImageFromScreenshot",
                "onPasteClipboardImage",
                "onDismissClipboardImage",
            ),
            why = "剪贴板提示条的三个参数必须传，否则截图后提示条永远不出现"
        )
    }

    @Test
    fun `插话按钮点击链路与提示条透传必须接线`() {
        val chatInputAttachments =
            "com/aicode/feature/agent/presentation/component/ChatInputAttachments.kt"
        val chatInputTextField =
            "com/aicode/feature/agent/presentation/component/ChatInputTextField.kt"
        // ⚡ 按钮 onClick → 状态区 → 输入栏 actions → 悬浮层 → ViewModel → 运行器，任一环断掉插话都失效。
        assertContains(chatInputAttachments, "onClick = { onInterjectQueued(req.id) }",
            "排队面板⚡按钮必须把点击接到 onInterjectQueued，否则插话入口失效")
        assertContains(chatInputStatusSection, "onInterjectQueued = actions.onInterjectQueued",
            "状态区必须把插话回调透传给排队面板")
        assertContains(chatInputBar, "onInterjectQueued = onInterjectQueued",
            "输入栏必须把插话回调收进 actions")
        assertContains(chatFloatingLayer, "onInterjectQueued = { viewModel.interjectQueuedRequest(it) }",
            "悬浮层必须把插话回调接到 ViewModel")
        assertContains(agentViewModel, "agentRunManager.interjectQueuedRequest(it, id)",
            "ViewModel 必须把插话委托给运行器")
        // 剪贴板提示条：悬浮层→输入栏→输入区的透传与可见条件，断一环提示条就不渲染。
        assertContains(chatInputBar, "clipboardImageAvailable = clipboardImageAvailable",
            "输入栏必须把剪贴板可用状态透传给输入区，否则提示条不渲染")
        assertContains(chatInputTextField, "visible = clipboardImageAvailable",
            "输入区提示条必须以 clipboardImageAvailable 为可见条件")
        assertContains(chatInputTextField, "onClick = onPasteClipboardImage",
            "提示条点击必须接到插入回调")
        assertContains(chatInputTextField, "onDismiss = onDismissClipboardImage",
            "提示条关闭必须接到 dismiss 回调")
    }

    @Test
    fun `定时任务工具与设置入口必须接线`() {
        assertContains(
            "com/aicode/di/AgentModule.kt",
            "register(\"schedule\", scheduleTool)",
            "定时任务工具必须注册到 ToolRegistry"
        )
        assertContains(
            settingsAgentsGroup,
            "initialSessionId = scheduleTargetSessionId",
            "设置页必须挂载定时任务管理页并透传待绑定会话"
        )
    }

    @Test
    fun `子代理深化接线必须保留`() {
        assertContains(
            "com/aicode/feature/agent/domain/tool/subagent/TaskTool.kt",
            "SelfDevSubAgentForkPolicy.buildForkMessages(\n                        parentMessages.map { com.aicode.feature.agent.data.local.entity.AgentMessageEntity.fromDomain(it) },\n                        subSessionId",
            "fork 上下文必须写入子会话"
        )
        assertContains(
            "com/aicode/feature/agent/domain/tool/subagent/TaskTool.kt",
            "mode = if (spec.readOnly) AgentMode.PLAN else definition?.mode",
            "readOnly 必须强制 PLAN 只读边界"
        )
        assertContains(
            "com/aicode/feature/agent/domain/tool/subagent/TaskTool.kt",
            "selfDevSubAgentBudgetMonitor.register(",
            "token 预算必须登记到监控器"
        )
    }

    @Test
    fun `技能市场页面与安装接线必须保留`() {
        assertContains(
            settingsAgentsGroup,
            "SelfDevSkillsHub(",
            "技能页必须挂载技能/技能市场共用入口"
        )
        assertContains(
            "com/aicode/feature/settings/selfdev/SelfDevSkillsHub.kt",
            "SelfDevSkillMarketScreen(marketViewModel, onTrialSkill = onTrialSkill)",
            "技能市场页签必须渲染市场页面与试用回调"
        )
        assertContains(
            settingsMenu,
            "ScheduledTaskSettingsRow(onOpen = { onOpen(SettingsSection.Schedules) })",
            "设置主菜单必须在提示词下方渲染定时任务入口"
        )
        assertContains(
            settingsMenu,
            "title = stringResource(SettingsSection.Schedules.titleRes)",
            "设置主菜单必须渲染定时任务入口"
        )
        assertContains(
            settingsDialogs,
            "skillsHubTab = \"market\"",
            "技能添加入口必须切到技能市场页签"
        )
        assertContains(
            "com/aicode/feature/settings/selfdev/skillmarket/SelfDevSkillMarketRepository.kt",
            "skillRepository.importZip(",
            "技能市场安装必须复用现有 SkillRepository 导入"
        )
    }

    @Test
    fun `专家模式、写路径租约与备份预览接线必须保留`() {
        assertContains(
            chatInputToolbar,
            "AgentMode.AUTO -> AgentMode.EXPERT",
            "输入区模式按钮必须能切换到 EXPERT"
        )
        assertContains(
            agentModeTransitions,
            "MODE_REMINDER_EXPERT_FILE = \"agent/expert-mode.md\"",
            "EXPERT 模式提醒必须指向 expert-mode.md"
        )
        assertContains(
            "com/aicode/di/AgentModule.kt",
            "register(\"messagePeer\", messagePeerTool)",
            "messagePeer 工具必须注册到 ToolRegistry"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/run/AgentRunManager.kt",
            "SubAgentEventType.MESSAGE_FROM_PEER -> subAgentEventCoordinator.deliverMessageToPeer(event)",
            "专家子代理互发消息必须送达目标子会话"
        )
        assertContains(
            "com/aicode/feature/agent/domain/session/SessionUseCase.kt",
            "if (parent == AgentMode.EXPERT) AgentMode.BUILD else parent",
            "子代理不得继承 EXPERT 模式"
        )
        assertContains(
            "com/aicode/feature/agent/domain/tool/file/FileTools.kt",
            "writeLease?.acquire(context.sessionId, key)",
            "writeFile 必须检查子代理写路径租约"
        )
        assertContains(
            "com/aicode/feature/agent/domain/tool/editor/EditFileTool.kt",
            "writeLease?.acquire(sessionId, key)",
            "editFile 必须检查子代理写路径租约"
        )
        assertContains(
            backupRestoreFlow,
            "SelfDevImportPreviewScanner.scan(source.tar, json, existingSessionIds, ::checkVersion)",
            "导入预览必须由独立扫描器统计"
        )
        assertContains(
            "com/aicode/feature/backup/presentation/BackupScreen.kt",
            "SelfDevImportConfirmDialog(",
            "导入流程必须先显示恢复前确认对话框"
        )
        assertContains(
            "com/aicode/feature/backup/presentation/component/SelfDevImportConfirmDialog.kt",
            "backup_preview_sessions_skipped",
            "恢复确认对话框必须显示已有会话跳过提示"
        )
    }

    @Test
    fun `安装后自动续跑接线必须保留`() {
        assertContains(
            "com/aicode/AIEditorApp.kt",
            "selfDevAppStartup.startBackgroundServices(appScope)",
            "应用启动必须拉起自研后台服务"
        )
        assertContains(
            "com/aicode/feature/selfdev/SelfDevAppStartup.kt",
            "selfDevAutoResume.start()",
            "应用启动时必须启动续跑检查点消费钩子"
        )
        assertContains(
            "com/aicode/feature/selfdev/resume/SelfDevAutoResume.kt",
            "agentRunManager.enqueueAgentRequest(",
            "续跑检查点必须把续跑指令投递回原会话"
        )
        assertContains(
            "com/aicode/feature/selfdev/resume/SelfDevAutoResume.kt",
            "providerReadiness.awaitReady(providerId, providerWaitMs)",
            "自动续跑前必须等待 AI 供应商本地端点就绪"
        )
        assertContains(
            "com/aicode/feature/selfdev/resume/SelfDevAutoResume.kt",
            "CHECKPOINT_WAIT_MS",
            "覆盖安装时应用可能先于守护脚本启动，必须短暂等待检查点落盘"
        )
        assertContains(
            "com/aicode/feature/selfdev/resume/SelfDevAutoResume.kt",
            "sessionSelectionStore.load()",
            "检查点原会话已删除时必须回退最近选中会话"
        )
    }

    @Test
    fun `外部链接默认浏览器接线必须保留`() {
        assertContains(
            "com/aicode/core/ui/OpenUrl.kt",
            "resolveDefaultBrowserPackage(context)",
            "外部链接必须优先使用默认浏览器打开"
        )
        assertContains(
            "com/aicode/feature/settings/presentation/component/UpdateCheckDialog.kt",
            "com.aicode.core.ui.openUrl(context, url)",
            "设置页 openUrl 必须委托统一默认浏览器实现"
        )
        assertContains(
            "com/aicode/UpdateCheckDialogHost.kt",
            "import com.aicode.core.ui.openUrl",
            "更新弹窗必须使用默认浏览器打开链接"
        )
        assertContains(
            "com/aicode/StarPromptDialogHost.kt",
            "import com.aicode.core.ui.openUrl",
            "求 Star 弹窗必须使用默认浏览器打开链接"
        )
        assertContains(
            "com/aicode/feature/plugin/presentation/PluginDetailSection.kt",
            "import com.aicode.core.ui.openUrl",
            "插件详情仓库链接必须使用默认浏览器打开"
        )
        assertContains(
            "com/aicode/feature/plugin/presentation/PluginStoreDetailSection.kt",
            "import com.aicode.core.ui.openUrl",
            "插件商店详情链接必须使用默认浏览器打开"
        )
    }

    @Test
    fun `会话保持、长按会话绑定与预算续跑接线必须保留`() {
        assertContains(
            "com/aicode/feature/agent/domain/session/SessionUseCase.kt",
            "sessionHold.isHeld(session.id)",
            "自动空会话回收必须跳过 keepSessionActive 绑定的会话"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/session/SessionCoordinator.kt",
            "sessionUseCase.isSessionHeld(it.id)",
            "工作区自动回收/复用空会话必须跳过 held 会话"
        )
        assertContains(
            "com/aicode/AppNavigation.kt",
            "settingsInitialScheduleSessionId = sessionId",
            "长按会话「按计划运行」必须透传会话 ID"
        )
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduledTasksScreen.kt",
            "sessionId = boundSessionId",
            "长按会话进入时新建任务必须绑定选定会话"
        )
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduleTool.kt",
            "optionalBoolean(args, \"keepSessionActive\")",
            "schedule 工具 update 必须读取布尔进阶字段"
        )
        assertContains(
            "com/aicode/feature/agent/domain/subagent/selfdev/SelfDevSubAgentBudgetMonitor.kt",
            "startTokenWatcher(subSessionId, resolvedParent, tokenLimit)",
            "子代理 resumeBudget 必须恢复 token watcher"
        )
    }

    @Test
    fun `附件图片插入与点击预览接线必须保留`() {
        assertContains(
            chatFloatingLayer,
            "attachments.handlePickedImages(listOf(uri))",
            "剪贴板/系统截图插入必须走图片上传路径，禁止按普通文件处理"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/component/AttachmentPickers.kt",
            "handlePickedImages = { uris -> handlePickedAttachments(uris, images = true) }",
            "图片上传路径必须生成 includeImageData 的缩略图与预览数据"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/component/AttachmentPickers.kt",
            "viewModel.queuedRequests.value.firstOrNull()",
            "队列非空时新附件默认路由到队首排队插话，禁止只落输入草稿"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/component/MessageAttachmentComponents.kt",
            "attachment.isPreviewableImage",
            "已发送附件必须按图片类型渲染缩略图并可点击预览"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/component/ChatInputAttachments.kt",
            "attachment.isPreviewableImage",
            "待发送图片附件必须展示缩略图并可点击预览"
        )
    }

    @Test
    fun `插件型本地供应商端点守护接线必须保留`() {
        assertContains(
            "com/aicode/feature/selfdev/SelfDevAppStartup.kt",
            "selfDevLocalProviderGuard.start()",
            "应用启动时必须启动插件型本地供应商端点守护"
        )
        assertContains(
            llmRequestPipeline,
            "selfDevLocalProviderGuard.ensureReady(provider.providerId)",
            "发 LLM 请求前必须确认本地插件供应商端点就绪"
        )
        assertContains(
            "com/aicode/feature/plugin/runtime/PluginHookDispatcher.kt",
            "suspend fun dispatchAppStartedTo(pluginId: String, appVersion: String = \"\")",
            "宿主必须能仅向指定插件补发 app.started 事件"
        )
    }

    @Test
    fun `定时任务精确调度与健康检查接线必须保留`() {
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskScheduler.kt",
            "scheduleAlarm(task.id, task.nextRunAt)",
            "schedule() 必须同时写入 AlarmManager"
        )
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskScheduler.kt",
            "alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)",
            "精确闹钟必须用 setExactAndAllowWhileIdle"
        )
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskAlarmReceiver.kt",
            "ExistingWorkPolicy.REPLACE",
            "Alarm 到点必须替换同 uniqueName 的延迟 Worker"
        )
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskBootReceiver.kt",
            "scheduler.rescheduleAll()",
            "开机 / 应用更新后必须重排定时任务"
        )
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskRunner.kt",
            "if (!runningTaskIds.add(task.id)) return \"skipped\"",
            "同一任务的并发触发必须被进程内去重"
        )
        assertContains(
            "com/aicode/feature/schedule/selfdev/SelfDevScheduledTasksScreen.kt",
            "healthReport.levels[task.id]",
            "任务卡片必须消费健康报告等级"
        )
    }

    @Test
    fun `自动派工接线必须保留`() {
        assertContains(
            "com/aicode/feature/agent/domain/prompt/SystemPromptProvider.kt",
            "SelfDevAutoDispatchPrompt.TEXT",
            "主代理系统提示必须注入自动派工规则"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/AIAgentViewModel.kt",
            "currentSessionActiveSubAgentCount",
            "聊天页必须订阅当前会话活跃子代理数用于动态重算"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/AIAgentViewModel.kt",
            "currentSessionAutoDispatchQueuedCount",
            "聊天页必须订阅自动派工排队任务数"
        )
        assertContains(
            chatPanelState,
            "SelfDevAutoDispatchPolicy.state(",
            "聊天页必须按运行中、待处理与排队任务动态计算自动并发"
        )
        assertContains(
            chatPanelState,
            "autoDispatchState = autoDispatchState",
            "聊天状态必须产出自动派工状态"
        )
        assertContains(
            chatFloatingLayer,
            "autoDispatchState = state.autoDispatchState",
            "聊天页必须把自动派工状态传给输入区状态条"
        )
        assertContains(
            chatInputStatusSection,
            "SelfDevAutoDispatchBar(state = state.autoDispatchState, modifier = Modifier)",
            "输入区上方必须显示可展开的只读自动派工状态"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/component/SelfDevAutoDispatchBar.kt",
            "SelfDevAutoDispatchPolicy.shouldShowStatus(",
            "无运行/待处理/排队任务时派工状态条必须隐藏"
        )
        assertContains(
            "com/aicode/feature/agent/domain/tool/subagent/TaskTool.kt",
            "SelfDevAutoDispatchQueueTracker",
            "TaskTool 超限任务必须进入自动排队而非直接拒绝"
        )
        assertContains(
            "com/aicode/feature/agent/domain/tool/subagent/TaskTool.kt",
            "SelfDevAutoDispatchPolicy.effectiveLimit(",
            "TaskTool 必须按自动并发策略逐次准入"
        )
        assertContains(
            "com/aicode/feature/agent/domain/tool/subagent/TaskTool.kt",
            "selfDevSubAgentTaskLedger.register(",
            "子代理创建必须登记任务台账以支持失败换路"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/run/AgentRunManager.kt",
            "selfDevSubAgentFailover.tryScheduleRetry(",
            "子代理失败必须先尝试自动换路重试"
        )
        assertContains(
            "com/aicode/feature/agent/presentation/run/AgentRunManager.kt",
            "selfDevSubAgentFailover.onSubAgentCompleted(",
            "子代理完成必须回写任务台账状态"
        )
        assertContains(
            "com/aicode/feature/agent/domain/subagent/selfdev/SelfDevSubAgentFailoverCoordinator.kt",
            "SelfDevSubAgentFailoverPolicy.candidates(",
            "自动换路重试必须按失败分类与候选顺序选模型"
        )
    }

    @Test
    fun `技能包分组与两级卸载接线必须保留`() {
        assertContains(
            skillsAndSubAgentsStateHolder,
            "SelfDevSkillPackageGrouper.build(entries, records, catalog, pluginVersions)",
            "技能列表刷新必须构造技能包分组"
        )
        assertContains(
            "com/aicode/feature/settings/presentation/component/SettingsScreen.kt",
            "skillListModel = skillListModel,",
            "技能页必须把技能包分组传给一级列表"
        )
        assertContains(
            "com/aicode/feature/settings/presentation/component/SkillsSection.kt",
            "SelfDevSkillPackageRow(",
            "一级技能包行必须渲染统计、总开关、详情与卸载入口"
        )
        assertContains(
            "com/aicode/feature/settings/presentation/component/SkillsSection.kt",
            "R.string.skill_row_uninstall",
            "所有一级技能行必须统一提供三点卸载入口"
        )
        assertContains(
            settingsAgentsGroup,
            "SelfDevSkillPackageDetailSection(",
            "技能包详情页必须支持搜索、子技能启停与两级卸载选择"
        )
        assertContains(
            "com/aicode/feature/settings/selfdev/skillmarket/SelfDevSkillMarketRepository.kt",
            "SelfDevSkillPackageUninstallPolicy.resolveTargets(",
            "技能包卸载必须只删除安装记录中且当前实际存在的全局技能"
        )
        assertContains(
            skillsAndSubAgentsStateHolder,
            "skillMarketRepository.uninstallInstalledSkills(entryId, distinctNames)",
            "技能包卸载必须经安装记录同步排除名单与安装记录"
        )
    }

    @Test
    fun `Git 推送预览接线必须保留`() {
        assertContains(
            "com/aicode/feature/git/presentation/GitViewModel.kt",
            "repository.pushPreview()",
            "push() 必须先加载推送预览"
        )
        assertContains(
            "com/aicode/feature/git/presentation/component/GitScreen.kt",
            "state.pushPreview?.let { preview ->",
            "Git 页必须渲染推送预览确认弹窗"
        )
        assertContains(
            "com/aicode/feature/git/domain/GitRepository.kt",
            "suspend fun pushPreview(): GitPushPreview",
            "仓库层必须提供 pushPreview"
        )
    }

    @Test
    fun `拆分后的设置与插件页面必须接通生产回调`() {
        val pluginSettings = "com/aicode/feature/plugin/presentation/PluginSettingsContributionImpl.kt"
        assertContains(pluginSettings, "downloadMirror = downloadMirror", "插件设置弹窗必须传入下载镜像状态")
        assertContains(pluginSettings, "onSetDownloadMirror = viewModel::setDownloadMirror", "下载镜像回调必须接线")
        assertContains(pluginSettings, "onSetDrawerVisible = { pluginId, visible ->", "抽屉可见性回调必须接线")
        assertContains(
            "com/aicode/feature/settings/presentation/component/SettingsProvidersGroup.kt",
            "onSaveProfile = { viewModel.saveProvider(it) }",
            "模型档案更新回调必须接线"
        )
        assertContains(
            "com/aicode/feature/settings/presentation/component/SettingsAgentsGroup.kt",
            "onToggleFragment = { fragment, enabled ->",
            "提示词片段启停回调必须接线"
        )
    }

    @Test
    fun `旧功能消费者与启动接线必须保留`() {
        assertContains(
            "com/aicode/feature/settings/presentation/component/SettingsScreen.kt",
            "pluginsViewModel.importBatch(uris)",
            "设置页多选插件 ZIP 必须交给批量导入"
        )
        assertContains(
            "com/aicode/feature/plugin/presentation/PluginInstallCoordinator.kt",
            "fun importBatch(uris: List<Uri>, scope: CoroutineScope)",
            "插件批量导入入口必须存在"
        )
        assertContains(
            "com/aicode/AppNavigation.kt",
            "!in hiddenInDrawerPluginIds",
            "首页抽屉必须消费插件的隐藏设置"
        )
        assertContains(
            "com/aicode/di/AgentModule.kt",
            "register(\"generateImage\", generateImageTool)",
            "图片生成工具必须注册"
        )
        assertContains(
            "com/aicode/di/AgentModule.kt",
            "register(\"VirtualDisplay\", virtualDisplayTool)",
            "虚拟屏工具必须注册"
        )
        assertContains(
            "com/aicode/di/AgentModule.kt",
            "register(\"schedule\", scheduleTool)",
            "定时任务工具必须注册"
        )
        assertContains(
            "com/aicode/AIEditorApp.kt",
            "selfDevAppStartup.prepareProcess(applicationInfo.sourceDir, cacheDir.absolutePath)",
            "启动前必须装配虚拟屏与无障碍运行时"
        )
        assertContains(
            "com/aicode/feature/selfdev/SelfDevAppStartup.kt",
            "accessibilityGuard.start()",
            "无障碍守护必须在应用启动时启动"
        )
        assertContains(
            "com/aicode/init/BuiltinAssetsInitStep.kt",
            "ContainerInstaller.extractDocs(app)",
            "内置文档必须由启动步骤释放"
        )
    }

    // ── 11. 会话分享（自研） ────────────────────────────────

    /**
     * 分享必须复用备份的单会话导出并经 FileProvider 授权。
     *
     * 失效表现：分享入口被合并覆盖后点了没反应，
     * 或接收方拿到真实文件路径无权限打开（丢了授权 URI）。
     */
    @Test
    fun `会话分享必须走备份导出与 FileProvider 授权`() {
        val sessionShare =
            "com/aicode/feature/agent/presentation/sessionmgmt/selfdev/SelfDevSessionShare.kt"
        assertContains(sessionShare, "backupManager.exportSession(sessionId, output)",
            "分享必须复用 BackupManager 的单会话导出，不得另写打包逻辑")
        assertContains(sessionShare, "File(context.cacheDir, \"share\")",
            "分享包必须落在 cacheDir/share/，与 file_paths.xml 的 cache-path 对应")
        assertContains(sessionShare, "FileProvider.getUriForFile(",
            "分享必须经 FileProvider 取授权 URI，禁止直接暴露文件路径")
        assertContains(sessionShare, "Intent(Intent.ACTION_SEND)",
            "分享必须使用系统 ACTION_SEND")
        assertContains(sessionShare, "type = \"application/gzip\"",
            "会话包是 tar.gz，MIME 必须为 application/gzip")
        assertContains(sessionShare, "putExtra(Intent.EXTRA_SUBJECT, title)",
            "分享必须携带会话标题作为主题")
        assertContains(sessionShare, "putExtra(Intent.EXTRA_TEXT, title)",
            "分享必须携带正文文本")
        assertContains(sessionShare, "addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)",
            "分享意图必须授予临时读权限，否则接收方打不开")
    }

    // ── 12. 会话目录组织接线（自研） ────────────────────────

    /**
     * 文件夹/归档/多选/分享的接线一旦被上游合并覆盖，入口会静默消失。
     * 这里锁定菜单行、抽屉菜单、批量栏、归档过滤与批量分享五组接线。
     */
    @Test
    fun `会话目录组织五组接线必须在位`() {
        val panels =
            "com/aicode/feature/agent/presentation/sessionmgmt/component/SessionManagementPanels.kt"
        assertContains(panels, "SelfDevSessionOrganizeRows(",
            "会话菜单必须挂移到文件夹/归档/分享三行")
        val host =
            "com/aicode/feature/agent/presentation/sessionmgmt/component/SessionManagementHost.kt"
        assertContains(host, "SelfDevSessionFolderSheet(",
            "管理页必须挂文件夹选择 sheet")
        assertContains(host, "shareSession(context",
            "单会话分享必须接 SelfDevSessionShare")
        val drawer = "com/aicode/feature/agent/presentation/component/ChatDrawer.kt"
        assertContains(drawer, "SelfDevBatchOrganizeBar(",
            "多选工具栏必须挂批量归档/移文件夹/分享")
        val nav = "com/aicode/AppNavigation.kt"
        assertContains(nav, "SelfDevDrawerOrganizeMenu(",
            "工作区「…」菜单必须挂目录组织四项")
        assertContains(
            nav,
            "workspaceNavigation.workspaceSidebarDialog = null\n                    sessionOrganizeViewModel.setSortMode(mode)",
            "排序项点击后必须先关面板再切排序模式（否则看着没反应）"
        )
        assertContains(nav, "SelfDevArchivedSessionsScreen(",
            "已归档页必须有宿主")
        assertContains(nav, "shareSessions(context, ids)",
            "批量分享必须接 shareSessions")
        val coordinator = "com/aicode/feature/agent/presentation/session/SessionCoordinator.kt"
        assertContains(coordinator, "archivedAt == 0L",
            "抽屉主列表必须隐藏归档会话")
        val mgmtVm =
            "com/aicode/feature/agent/presentation/sessionmgmt/SessionManagementViewModel.kt"
        assertContains(mgmtVm, "archivedAt == 0L",
            "管理页主列表必须隐藏归档会话")
        val actionSheet =
            "com/aicode/feature/agent/presentation/component/SessionActionSheet.kt"
        assertContains(actionSheet, "onMoveFolder",
            "抽屉会话长按菜单必须有移到文件夹")
        assertContains(actionSheet, "onArchive",
            "抽屉会话长按菜单必须有归档")
        assertContains(actionSheet, "onShare",
            "抽屉会话长按菜单必须有分享")
        assertContains(drawer, "onMoveFolder = {",
            "ChatDrawer 必须接单会话移到文件夹回调")
        assertContains(drawer, "onArchive = {",
            "ChatDrawer 必须接单会话归档回调")
        assertContains(drawer, "onShare = {",
            "ChatDrawer 必须接单会话分享回调")
        val listTab =
            "com/aicode/feature/agent/presentation/component/SessionListTab.kt"
        assertContains(listTab, "SelfDevFolderActionSheet(",
            "文件夹头长按必须有重命名/删除菜单")
        assertContains(listTab, "folderOrganizeViewModel.deleteFolder(folder.id)",
            "删除文件夹必须走组织单例（先 detach 再删，不删会话）")
    }
}
