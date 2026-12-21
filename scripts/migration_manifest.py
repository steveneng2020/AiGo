"""AiGo 相对上游的功能移植清单——单一事实来源。

`gen_migration_doc.py` 从这里读数据生成 Word 文档，`verify_manifest.py`
用它跟源码对账。改状态只改这一处，文档重新生成即可。

## 字段含义

- `name`     功能名（中文）
- `status`   「已移植」/「部分移植」/「未移植」
- `detail`   一句话说明它是什么、为什么有用
- `source`   上游出处（类名或目录），便于对照
- `priority` P0/P1/P2，只对未完成项有意义
- `effort`   规模：小/中/大
- `verify`   源码里应存在的相对路径（`已移植`项必填，供对账脚本检查）

## 维护约定

声称「已移植」必须同时填 `verify`，且该路径确实存在——否则对账脚本报错。
这条约束是为了防止清单自我美化：功能没做却说做了，比没做更糟。
"""

from __future__ import annotations

from dataclasses import dataclass, field

REPO_URL = "https://github.com/steveneng2020/AiGo"
DOC_URL = "https://steveneng2020.github.io/AiGo/"


@dataclass(frozen=True)
class Feature:
    name: str
    status: str
    detail: str
    source: str
    priority: str = "P2"
    effort: str = "中"
    verify: tuple[str, ...] = field(default_factory=tuple)


FEATURES: list[Feature] = [
    # ══════════════════ P0 核心 ══════════════════
    Feature(
        name="413 请求体超限",
        status="已移植",
        detail="历史图片每轮重复内联导致纯文字也 413；超限时剥离较早消息的图片 base64，只保留最近 6 条",
        source="HistoricalImageStripper",
        priority="P0",
        effort="中",
        verify=("app/src/main/java/com/aicode/feature/agent/domain/workflow/HistoricalImageStripper.kt",),
    ),
    Feature(
        name="顶栏设备内存胶囊",
        status="已移植",
        detail="显示整机内存占用率，每 3 秒刷新，点击查看已用、总量和可用内存；由 SelfDevMemoryChip 独立承载",
        source="SelfDevMemoryChip.kt",
        priority="P1",
        effort="小",
        verify=("app/src/main/java/com/aicode/feature/agent/presentation/component/SelfDevMemoryChip.kt",),
    ),
    Feature(
        name="上下文用量入口图标",
        status="已移植",
        detail="输入框左侧渐变入口与发送键外圈共用用量弹层；入口及锚点/弹层实现已抽至 SelfDevContextUsageButton.kt",
        source="SelfDevContextUsageButton.kt",
        priority="P0",
        effort="小",
        verify=("app/src/main/java/com/aicode/feature/agent/presentation/component/SelfDevContextUsageButton.kt",),
    ),
    Feature(
        name="完整版上下文用量面板",
        status="已移植",
        detail="替换原轻量卡：Token 用量 / 会话统计 / 自动压缩三组，含 TPS、TTFB、缓存命中率、推理 token、轮次步数、重试、子代理与压缩代价。依赖新增迁移 71（headersMillis）、72（reasoningTokens）",
        source="ContextUsagePanel.kt（678 行）+ PanelTokens + PanelSection + PanelIcons",
        priority="P0",
        effort="大",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/ContextUsagePanel.kt",
            "app/src/main/java/com/aicode/feature/agent/presentation/SessionStatsStateHolder.kt",
            "app/src/main/java/com/aicode/core/theme/PanelTokens.kt",
            "app/src/main/java/com/aicode/core/ui/PanelSection.kt",
        ),
    ),
    Feature(
        name="记忆 Memory",
        status="已移植",
        detail="全局存 ~/.aicode/memory，项目存 <项目>/.aicode/memory；设置页可增删改。全局与项目双作用域；远程 SSH 下项目级改存私有目录并按 host:port:path 哈希隔离",
        source="MemorySection + MemoryViewModel + domain/memory（434 行）",
        priority="P0",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/settings/presentation/component/MemorySection.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/memory/MemoryRepository.kt",
        ),
    ),
    Feature(
        name="角色 Roles",
        status="已移植",
        detail="2026-12-11 独立复核后补齐接线：设置页角色增删改/头像裁剪/持久化在；SystemPromptProvider 每次取 RoleRepository.current().identity，经 PromptFragmentCatalog.renderStatic/renderCustomOnly 替换 00-identity，选中角色即参与系统提示词；头像在角色列表展示，聊天界面未头像化（如需要可后续补）",
        source="RolesSection + RolesViewModel + domain/role（493 行）",
        priority="P0",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/settings/presentation/component/RolesSection.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/role/RoleRepository.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/prompt/SystemPromptProvider.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/prompt/PromptFragmentCatalog.kt",
        ),
    ),
    Feature(
        name="备份含记忆/技能/插件",
        status="已移植",
        detail="BackupOptions 新增 memories/skills/plugins 三项，导出按相对路径写入 tar，导入时校验路径不越界后还原",
        source="BackupManager.BackupOptions",
        priority="P0",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/backup/domain/BackupManager.kt",
            "app/src/main/java/com/aicode/feature/backup/data/BackupManagerImpl.kt",
        ),
    ),
    Feature(
        name="迁移助手",
        status="已移除",
        detail="2026-12-11 用户决定暂不移植（当前无需求），需要时重新开启",
        source="LegacyMigrationManager 等 6 文件",
        priority="P0",
        effort="大",
    ),
    Feature(
        name="上下文起点 contextStartAt",
        status="已移植",
        detail="2026-12-11 自研：chat_sessions.contextStartAt（迁移 74）；消息菜单「从这里开始作为上下文」/「恢复完整上下文」，回放历史时过滤更早消息",
        source="迁移 74_add_session_context_start",
        priority="P0",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/domain/session/MessagePersistenceUseCase.kt",
            "app/src/main/assets/migrations/74_add_context_start_at.sql",
        ),
    ),

    # ══════════════════ P1 体验 ═════════════════,
    Feature(
        name="运行中添加附件",
        status="已移植",
        detail="AI 工作时 + 号保持激活，附件随队列消息一起提交，可排队补资料",
        source="ChatInputBar.UploadIconButton",
        priority="P1",
        effort="小",
        verify=("app/src/main/java/com/aicode/feature/agent/presentation/component/ChatInputBar.kt",),
    ),
    Feature(
        name="插话气泡与即时落库",
        status="已移植",
        detail="插话立刻落库成 user 气泡并加「用户中途插话」标识，附图一起带上，不等下一批工具结果",
        source="AgentRunManager.interjectQueuedRequest",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/run/AgentRunManager.kt",
            "app/src/main/assets/migrations/70_add_user_interjection_flag.sql",
        ),
    ),
    Feature(
        name="防误触解锁时长可调",
        status="已移植",
        detail="长按顶栏三点菜单的「防误触」弹出滑杆，0.3～5 秒，默认 3 秒；菜单项右侧有「长按可调」提示",
        source="TouchLockDurationDialog + TouchLockSettingsRepository",
        priority="P1",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/core/ui/touchlock/TouchLockDurationDialog.kt",
            "app/src/main/java/com/aicode/core/ui/touchlock/TouchLockSettingsRepository.kt",
        ),
    ),
    Feature(
        name="消息导航器",
        status="已移植",
        detail="常显 7 条用户消息横条，长按展开半圆轮盘按角度铺满全部轮次，沿弧推动切换并浮出预览卡；独立轻量投影查询，不受聊天分页影响",
        source="自研（本项目 6c377050 首次实现，上游 AiCode/AiMax 均无对应代码）",
        priority="P1",
        effort="小",
        verify=("app/src/main/java/com/aicode/feature/agent/presentation/component/ChatMessageNavigator.kt",),
    ),
    Feature(
        name="弧色自定义",
        status="已移植",
        detail="2026-12-11 自研：预设色（跟随主题/蓝/绿/橙/紫/红），设置页选择，发送键用量弧即时生效",
        source="ContextArcColorDialog",
        priority="P1",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/settings/data/repository/SelfDevArcColorRepository.kt",
            "app/src/main/java/com/aicode/feature/settings/presentation/component/SelfDevArcColorRow.kt",
        ),
    ),
    Feature(
        name="内联 HTML 渲染",
        status="已移植",
        detail="2026-12-11 自研：消息中的 HTML 块用 WebView 内联渲染，禁用 JS、文件访问与网络加载，限高 260dp",
        source="InlineHtmlView",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/SelfDevInlineMedia.kt",
        ),
    ),
    Feature(
        name="内联视频播放",
        status="已移植",
        detail="2026-12-11 自研：mp4/webm/m3u8 链接用系统 VideoView 内联播放（点击播放、带控制条），限高 220dp",
        source="InlineVideoPlayer",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/SelfDevInlineMedia.kt",
        ),
    ),
    Feature(
        name="内联网页卡片",
        status="已移植",
        detail="2026-12-11 自研：正文 URL 渲染卡片；异步抓取网页 title/description（前 256KB，失败回退域名），点击系统浏览器打开",
        source="InlineWebCard",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/SelfDevWebCards.kt",
        ),
    ),
    Feature(
        name="图片保存到相册",
        status="已移植",
        detail="聊天里的图片一键存进系统相册（MediaStore）；Android 10 起用 MediaStore 免存储权限，9 及以下直接写公共 Pictures 目录。2026-12-07 核实：此前清单标未移植属过期，实现一直在，只是类名改了（上游 ImageGallerySaver -> 本项目 ImageAttachmentActions）",
        source="ImageGallerySaver",
        priority="P1",
        effort="小",
        verify=("app/src/main/java/com/aicode/feature/agent/presentation/component/ImageAttachmentActions.kt",),
    ),
    Feature(
        name="剪贴板图片提示条",
        status="已移植",
        detail="剪贴板有图时输入框上方出现提示；ChatInputBar 调用独立 ClipboardImageHint 提示条，点击后插入附件。",
        source="chat_clipboard_image_hint",
        priority="P1",
        effort="小",
        verify=("app/src/main/java/com/aicode/feature/agent/presentation/component/ClipboardImageHintBar.kt",),
    ),
    Feature(
        name="上传 App（APK）",
        status="已移植",
        detail="2026-12-11 自研：附件面板「从已安装应用选择 APK」，复制 sourceDir 到 cache 后经 FileProvider 作为附件",
        source="AppPickerSheet + ApkIconLoader",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/SelfDevInstalledAppPicker.kt",
        ),
    ),
    Feature(
        name="轮末耗时明细",
        status="已移植",
        detail="2026-12-11 自研：独立 ChatTurnMetrics 保留本轮耗时、首 token、生成及工具耗时的计算。气泡展示总耗时；计算字段不等于都已展示，不新增表",
        source="chat_turn_detail_* + 迁移 73",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/MessageBubbles.kt",
        ),
    ),
    Feature(
        name="工具执行耗时埋点",
        status="已移植",
        detail="2026-12-11 自研：独立表 tool_execution_records（迁移 75），同步与流式工具都记录耗时与成败；会话统计优先读该表，无数据时回退旧反推",
        source="迁移 75_add_tool_execution_records",
        priority="P1",
        effort="中",
        verify=("app/src/main/java/com/aicode/feature/agent/data/local/dao/SessionCallStatsQueries.kt",
                "app/src/main/java/com/aicode/feature/agent/data/local/dao/ToolExecutionRecordDao.kt"),
    ),
    Feature(
        name="聊天气泡样式自定义",
        status="已移植",
        detail="8 套预设（经典/阴影/…），配色、圆角与阴影可切换（无字号控制）；设置页预览即生效。与来源同一实现，另把鲲图标占比 58.6%→87.7% 纳入同批",
        source="ChatBubbleStyleSheet + ChatBubbleSettingsRepository（提交 95d79ede）",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/settings/data/repository/ChatBubbleSettingsRepository.kt",
            "app/src/main/java/com/aicode/feature/agent/presentation/component/ChatMessageStyle.kt",
        ),
    ),
    Feature(
        name="插件抽屉可见性",
        status="已移植",
        detail="2026-12-11 自研：独立 hiddenInDrawer 名单，抽屉入口过滤，插件详情页开关；插件能力与设置项保留",
        source="PluginDrawerVisibilityRepository",
        priority="P1",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/plugin/selfdev/SelfDevPluginData.kt",
            "app/src/main/java/com/aicode/AppNavigation.kt",
        ),
    ),
    Feature(
        name="提示词片段开关",
        status="已移植",
        detail="2026-12-11 自研：片段文件旁的 <文件名>.disabled 标记实现逐条开关；设置页每行开关，重排时标记跟随，删除时一并清理；内置片段无文件不可关",
        source="PromptFragmentToggleRepository",
        priority="P1",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/domain/prompt/PromptFragmentCatalog.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/prompt/PromptFragmentResolver.kt",
            "app/src/main/java/com/aicode/feature/settings/presentation/PromptsViewModel.kt",
        ),
    ),
    Feature(
        name="会话分组折叠持久化",
        status="已移植",
        detail="2026-12-11 复核：setWorkspacesCollapsed 将折叠状态写入 DataStore（WorkspaceRepository.updateSidebarPreferences），ChatDrawer 消费 sidebarPreferences.isCollapsed，重启后保持；不再依赖 rememberSaveable",
        source="SessionGroupCollapseStore",
        priority="P1",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/ChatDrawer.kt",
            "app/src/main/java/com/aicode/feature/workspace/domain/repository/WorkspaceRepository.kt",
        ),
    ),
    Feature(
        name="聊天建议（解释/修复/测试）",
        status="已移除",
        detail="2026-12-12 用户决定取消：建议 chips 在输入框上方时有时无，妨碍输入；已移除展示、每轮生成调用与组件文件。重新开启条件：用户明确需要追问建议",
        source="chat_suggestion_* 8 条",
        priority="P1",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/ChatInputBar.kt",
        ),
    ),
    Feature(
        name="App 图标切换（眼镜/扳手）",
        status="已移除",
        detail="用户决定关闭该移植项：现有 6 套图标切换已满足需求，不再引入上游眼镜/扳手两套图标",
        source="app_icon_glasses / app_icon_wrench",
        priority="P1",
        effort="小",
    ),

    # ══════════════════ P2 专项 ══════════════════
    Feature(
        name="后台虚拟屏",
        status="已移植",
        detail=(
            "纯 root app_process 桥接创建 TRUSTED 虚拟屏，支持启动、输入、截图、连续帧、"
            "操作历史，以及 present_to_user/hand_back 的台前呈现与后台恢复。"
            "已接入无障碍语义操作与空间路由，实时画面流和用户接管入口已有独立实现；"
            "跨 ROM 无障碍兼容性继续按真机专项验证。"
        ),
        source="Eta virtualdisplay/ 6 文件 + ShellProcessSupervisor + BoundedRootCommandExecutor",
        priority="P1",
        effort="大",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/domain/virtualdisplay/VirtualDisplayBridge.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/virtualdisplay/VirtualDisplayController.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/virtualdisplay/VirtualDisplayInput.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/virtualdisplay/VirtualDisplayScreenshot.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/tool/virtualdisplay/VirtualDisplayTool.kt",
        ),
    ),
    Feature(
        name="赞助页",
        status="已移除",
        detail="已于 rc-3 移除。它指向上游作者的赞助渠道，对 AiGo 用户无意义",
        source="SponsorSection",
        priority="P2",
        effort="小",
    ),
    Feature(
        name="手机控制",
        status="已移植",
        detail="2026-12-11 自研：PhoneControl 工具支持 screenshot（Android 11+）/uiTree/click/inputText/back/home/recents，全部走 ASK 权限；节点树最多 200 个节点",
        source="PhoneControlService（AiGoAccessibilityService 基础生命周期；PhoneControlManager/Tracker 未移植）",
        priority="P2",
        effort="大",
        verify=("app/src/main/java/com/aicode/feature/device/a11y/AiGoAccessibilityService.kt",),
    ),
    Feature(
        name="Root 权限分级",
        status="已移植",
        detail=(
            "已做执行层（su 探测三态 / 管道防死锁 / stderr 合并）、"
            "RootTokenizer 拒绝 shell 元字符、三层开关（总开关/私有数据/跳过确认）、"
            "与工作模式联动（PLAN 恒 DENY，BUILD/AUTO 由用户跳过确认开关决定）。"
            "2026-12-11 自研 RootPolicyEngine：绝对路径词法规范化、父目录拆段拦截、关键分区/块设备与 dd/fastboot/setenforce 0 永远拒绝；单测覆盖路径绕过"
        ),
        source="AiMax root/ 9 文件（策略引擎）+ VantaCode RootManager/RootSection（执行层与 UI）",
        priority="P2",
        effort="大",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/domain/root/RootManager.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/root/RootTokenizer.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/tool/root/RootTool.kt",
            "app/src/main/java/com/aicode/feature/settings/presentation/component/RootSection.kt",
        ),
    ),
    Feature(
        name="无障碍守护",
        status="已移植",
        detail=(
            "已做 L1 感知（ContentObserver 监听 ENABLED_ACCESSIBILITY_SERVICES 与 "
            "ACCESSIBILITY_ENABLED，掉线即知）+ L2 root 修复（settings put 只补回自身条目、"
            "保留其他无障碍服务，带退避/冷却/失败上限）。"
            "L3（LSPosed）不做：本项目无该框架；在纯 root 场景下 L1+L2 已满足守护需求"
        ),
        verify=(
            "app/src/main/java/com/aicode/feature/device/a11y/AccessibilityGuard.kt",
            "app/src/main/java/com/aicode/feature/device/a11y/AccessibilityKeepAlive.kt",
            "app/src/main/java/com/aicode/feature/device/a11y/AiGoAccessibilityService.kt",
        ),
        source="AccessibilityGuard + A11yEnforcer",
        priority="P2",
        effort="大",
    ),
    Feature(
        name="桌宠",
        status="已移除",
        detail="2026-12-11 用户决定暂不移植（当前无需求），需要时重新开启",
        source="PetOverlayService + PetIconView",
        priority="P2",
        effort="中",
    ),
    Feature(
        name="插件登录 WebView",
        status="已移除",
        detail="2026-12-11 用户决定暂不移植（当前无需求），需要时重新开启",
        source="PluginLoginWebViewActivity",
        priority="P2",
        effort="中大",
    ),
    Feature(
        name="插件屏蔽",
        status="已移植",
        detail="2026-12-11 自研：独立屏蔽名单（DataStore），不复用 enabled；抽屉入口过滤，插件详情页开关，管理列表保留以便取消",
        source="PluginBlockRepository",
        priority="P2",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/plugin/selfdev/SelfDevPluginData.kt",
            "app/src/main/java/com/aicode/feature/plugin/presentation/PluginDetailSection.kt",
        ),
    ),
    Feature(
        name="插件导出分享",
        status="已移植",
        detail="2026-12-11 自研：插件程序目录打包 zip，经 FileProvider 走系统分享；不导出插件数据目录（可能含登录凭据）",
        source="PluginPackageExporter",
        priority="P2",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/plugin/selfdev/SelfDevPluginData.kt",
            "app/src/main/java/com/aicode/feature/plugin/presentation/PluginDetailSection.kt",
        ),
    ),
    Feature(
        name="插件上传发布",
        status="已移除",
        detail="2026-12-11 用户决定暂不移植（当前无需求），需要时重新开启",
        source="PluginStoreUploader + PluginPublishPrep",
        priority="P2",
        effort="中",
    ),
    Feature(
        name="插件自定义源",
        status="已移植",
        detail="支持逐行配置多个插件索引 URL，校验并去重后持久化，供商店合并多个来源展示",
        source="plugins_store_sources_* 5 条",
        priority="P2",
        effort="中",
        verify=("app/src/main/java/com/aicode/feature/plugin/data/index/PluginIndexSourceRepository.kt",),
    ),
    Feature(
        name="供应商自定义 HTTP 头",
        status="已移植",
        detail="给供应商请求附加自定义头，中转站鉴权常用。2026-12-07 核实：AIProviderEntity.customHeaders 字段 -> SecretEncryptionMigrator 加密 -> ModelApiService.applyCustomHeaders 应用到请求，链路完整；编辑界面在 ProviderEditorScreen。此前标未移植属过期",
        source="provider_headers_* 4 条",
        priority="P2",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/settings/presentation/component/ProviderEditorScreen.kt",
            "app/src/main/java/com/aicode/feature/settings/data/local/entity/AIProviderEntity.kt",
        ),
    ),
    Feature(
        name="API Key 备注",
        status="已移植",
        detail="2026-12-11 自研：ProviderKey.note 字段，多 Key 编辑页可填写备注，折叠行显示「备注 · 掩码」；不参与请求与调度",
        source="provider_key_note_* 3 条",
        priority="P2",
        effort="小",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/domain/provider/model/AIProviderConfig.kt",
            "app/src/main/java/com/aicode/feature/settings/presentation/component/ProviderKeysPage.kt",
        ),
    ),
    Feature(
        name="插件 DSL 体系",
        status="已移除",
        detail="2026-12-11 用户决定暂不移植（当前无需求），需要时重新开启",
        source="PluginDsl + PluginDslRenderer + PluginChatStyle",
        priority="P2",
        effort="大",
    ),
    Feature(
        name="统一面板设计令牌",
        status="已移植",
        detail="PanelTokens / PanelSection / PanelIcons 三件套已落地并用于用量面板，各面板视觉一致",
        source="core/theme/PanelTokens + core/ui/PanelSection（提交 811e2a4d）",
        priority="P2",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/core/theme/PanelTokens.kt",
            "app/src/main/java/com/aicode/core/ui/PanelSection.kt",
        ),
    ),
    Feature(
        name="锚点弹层",
        status="已移植",
        detail="AnchorPopup + AnchorPopupPositionProvider，贴触发元素弹出、带边界避让；锚点由调用方用 boundsInWindow() 上报（与来源同一做法）",
        source="core/ui/AnchorPopup（提交 95d79ede）",
        priority="P2",
        effort="中",
        verify=("app/src/main/java/com/aicode/core/ui/AnchorPopup.kt",),
    ),
    Feature(
        name="工作区浏览器",
        status="已移植",
        detail="2026-12-11 独立复核：FileBrowserTab 已提供完整工作区文件树（就地展开/新建/重命名/复制粘贴/上传/移除/插件菜单），入口是聊天抽屉的「文件」页签，与上游「长按工作区图标」入口不同但功能更全",
        source="WorkspaceBrowserScreen 等 4 文件",
        priority="P2",
        effort="中大",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/presentation/component/FileBrowserTab.kt",
            "app/src/main/java/com/aicode/feature/agent/presentation/component/ChatDrawer.kt",
        ),
    ),
    Feature(
        name="会话-项目绑定",
        status="已移植",
        detail="2026-12-11 复核：ChatSessionEntity.workspacePath 持久化会话所属工作区并按该列建索引；ChatDrawer 用 WorkspaceSessionGroup 按工作区分组，onNewSessionInWorkspace 在新会话时落入对应工作区",
        source="SessionProjectBindingRepository",
        priority="P2",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/data/local/entity/ChatSessionEntity.kt",
            "app/src/main/java/com/aicode/feature/agent/presentation/component/ChatDrawer.kt",
        ),
    ),
    Feature(
        name="内置插件工具",
        status="已移植",
        detail="已把插件工作区工具聚合并接入 Agent/项目工具抽屉",
        verify=(
            "app/src/main/java/com/aicode/feature/plugin/domain/PluginManager.kt",
            "app/src/main/java/com/aicode/feature/plugin/presentation/drawer/ProjectToolsViewModel.kt",
        ),
        source="PluginTool.kt",
        priority="P2",
        effort="中",
    ),
    Feature(
        name="Beta 水印",
        status="已移除",
        detail="来源是整屏半透明水印；本项目改为顶栏小徽章（BetaBuildBadge），位置在版本号旁。刻意不做全屏水印——它会盖住代码与对话内容。功能目的（一眼看出是测试包）相同，呈现方式不同",
        source="core/ui/BetaWatermark（对应本项目 BetaBuildBadge，提交 2ccf23ee）",
        priority="P2",
        effort="小",
        verify=("app/src/main/java/com/aicode/core/ui/BetaBuildBadge.kt",),
    ),
    Feature(
        name="会话快速模式 fastMode",
        status="已移植",
        detail="单开关切换快速/标准通道。2026-12-11 复核：ChatSessionEntity.fastMode → OpenAIAdapter 快速模式发送 service_tier=auto，标准模式省略该字段，仅 OpenAI 系生效，Anthropic 路径忽略该开关（UI 也只在 OPENAI 类型显示）",
        source="迁移 68_add_session_fast_mode",
        priority="P2",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/data/local/entity/ChatSessionEntity.kt",
            "app/src/main/java/com/aicode/feature/agent/data/provider/OpenAIAdapter.kt",
        ),
    ),
    Feature(
        name="定时任务 / 调度",
        status="已移植",
        detail="2026-12-15 自研：文件持久化定时任务 + 5 字段 cron / in / at 解析 + WorkManager 到点调度 + AI schedule 工具 + 设置页管理（列表/新建/开关/立即执行/删除）+ 结果通知",
        source="自研（无上游对应实现）",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/schedule/selfdev/SelfDevScheduleParser.kt",
            "app/src/main/java/com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskRepository.kt",
            "app/src/main/java/com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskWorker.kt",
            "app/src/main/java/com/aicode/feature/schedule/selfdev/SelfDevScheduledTaskRunner.kt",
            "app/src/main/java/com/aicode/feature/schedule/selfdev/SelfDevScheduleTool.kt",
            "app/src/main/java/com/aicode/feature/schedule/selfdev/SelfDevScheduledTasksScreen.kt",
        ),
    ),
    Feature(
        name="子代理深化",
        status="已移植",
        detail="2026-12-15 自研：task 工具新增 fork（复制父会话最近纯文本上下文）、readOnly（强制 PLAN 只读沙箱）、maxTokens（累计 token 预算，超限自动 STOPPED）；保留原有 tier / 并发名额 / send 续聊",
        source="自研（在 TaskTool 上最小接线）",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/agent/domain/subagent/selfdev/SelfDevSubAgentForkPolicy.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/subagent/selfdev/SelfDevSubAgentBudgetMonitor.kt",
            "app/src/main/java/com/aicode/feature/agent/domain/tool/subagent/TaskTool.kt",
        ),
    ),
    Feature(
        name="技能市场",
        status="已移植",
        detail="2026-12-15 自研：精进 16 项注册表（固定 commit + SHA-256 + 许可证白名单）+ 远程优先/内置快照兜底 + 搜索/详情/覆盖安装 + 每周校验工作流；第三方技能文件不随 APK 分发",
        source="自研（GitHub 归档链接 + SkillRepository.zip 导入）",
        priority="P1",
        effort="中",
        verify=(
            "app/src/main/java/com/aicode/feature/settings/selfdev/skillmarket/SelfDevSkillMarketRepository.kt",
            "app/src/main/java/com/aicode/feature/settings/selfdev/skillmarket/SelfDevSkillMarketScreen.kt",
            "skills-registry.json",
            "scripts/check_skills_registry.py",
        ),
    ),
]


def status_counts() -> dict[str, int]:
    """按状态计数，供文档首页与命令行输出。"""
    counts = {"已移植": 0, "部分移植": 0, "未移植": 0, "已移除": 0}
    for f in FEATURES:
        counts[f.status] = counts.get(f.status, 0) + 1
    return counts


def grouped() -> dict[str, list[Feature]]:
    """按优先级分组，供文档「未移植汇总」章节。"""
    out: dict[str, list[Feature]] = {"P0": [], "P1": [], "P2": []}
    for f in FEATURES:
        if f.status in ("已移植", "已移除"):
            continue
        out.setdefault(f.priority, []).append(f)
    return out


# 分类标题 → 该类功能。顺序即文档里的呈现顺序。
CATEGORIES: dict[str, list[Feature]] = {
    "核心对话与上下文": [
        f for f in FEATURES
        if f.name in {
            "413 请求体超限", "上下文用量入口图标", "完整版上下文用量面板",
            "上下文起点 contextStartAt", "轮末耗时明细", "工具执行耗时埋点",
            "聊天建议（解释/修复/测试）",
        }
    ],
    "输入与插话": [
        f for f in FEATURES
        if f.name in {
            "运行中添加附件", "插话气泡与即时落库", "剪贴板图片提示条",
            "上传 App（APK）", "弧色自定义",
        }
    ],
    "记忆、角色与提示词": [
        f for f in FEATURES
        if f.name in {"记忆 Memory", "角色 Roles", "提示词片段开关"}
    ],
    "数据与迁移": [
        f for f in FEATURES
        if f.name in {"备份含记忆/技能/插件", "迁移助手", "会话分组折叠持久化",
                      "会话-项目绑定"}
    ],
    "界面与外观": [
        f for f in FEATURES
        if f.name in {"聊天气泡样式自定义", "内联 HTML 渲染", "内联视频播放",
                      "内联网页卡片", "图片保存到相册", "消息导航器",
                      "App 图标切换（眼镜/扳手）", "统一面板设计令牌",
                      "锚点弹层", "Beta 水印", "赞助页", "顶栏设备内存胶囊"}
    ],
    "插件": [
        f for f in FEATURES
        if f.name in {"插件抽屉可见性", "插件登录 WebView", "插件屏蔽",
                      "插件导出分享", "插件上传发布", "插件自定义源",
                      "插件 DSL 体系", "内置插件工具"}
    ],
    "供应商": [
        f for f in FEATURES
        if f.name in {"供应商自定义 HTTP 头", "API Key 备注", "会话快速模式 fastMode"}
    ],
    "防误触与工作区": [
        f for f in FEATURES
        if f.name in {"防误触解锁时长可调", "工作区浏览器"}
    ],
    "设备能力（专项）": [
        f for f in FEATURES
        if f.name in {"手机控制", "Root 权限分级", "无障碍守护", "桌宠", "后台虚拟屏"}
    ],
    "自研自动化与扩展": [
        f for f in FEATURES
        if f.name in {"定时任务 / 调度", "子代理深化", "技能市场"}
    ],
}
