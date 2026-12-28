# 自研功能独立成块审计

## 基线与门禁口径

本审计以 `1d8b46ff`（本轮开始时的 AiGo `origin/main`）与 `b9b7028f`（已核对的上游 `main`）为参考。默认 `scripts/check_selfdev_placement.py` 是提交门禁：只针对上游 90 天内活跃至少 10 次、且本地差异超过 30 行的上游既有文件，要求新增命中在提交中说明 `SelfDev-Placement`，或保留已审查的豁免计划。豁免基线现为 35 项：本轮核实 `LinuxContainerEngine` 与 `RemoteSshConnection` 已与上游逐字相同，删除其过期豁免；没有为本轮审计新增豁免。

```bash
python3 scripts/check_selfdev_placement.py --audit --upstream-ref b9b7028f
python3 scripts/check_selfdev_placement.py --audit --upstream-ref b9b7028f --format json
python3 scripts/test_check_selfdev_placement.py
```

`--audit` 是只读全量差异视图，不影响默认门禁。它呈现指定上游引用与当前工作树之间所有受控文件的差异，包括低频、小差异、二进制文件、豁免基线和本地新增文件。使用提交哈希固定引用可复现结果；活跃时间窗口默认从该引用的提交日期倒推 90 天，也可用 `--since YYYY-MM-DD` 固定起点。未跟踪新文件不进入该统计，须另行直接读取文件并核对生产调用；本轮不暂存。固定上游引用只固定比较端，工作树变化后仍须重跑统计。

## 分类结论

对照 `b9b7028f` 的本轮 tracked 快照：582 条路径，580 项 diff，37 项既有基线，10 项基线外高频大差异，233 项低频，26 项小差异，276 项已跟踪的本地新增。未跟踪的新生产组件和测试通过工作树快照及真实调用另外核对；这些路径数字不是功能数量。

起点的 10 项基线外高频大差异仍作为复审集合，不因降到阈值内自动结案，也不是新豁免。审核时注意：

- `plugins/sdk/types/host.d.ts`、`plugins/sdk/types/aicode.d.ts`：主要为未移植的上游运行时注册供应商定义差异，不等同自研遗漏。
- `PluginStoreSection.kt`：重要差异为移除已决定不移植的商店热榜，不要为了搬迁而重写整页。
- `PluginManifestParser.kt`、`OpenAIAdapter.kt`：已抽 provider 贡献解析和请求策略（已提交，HEAD `54c2fda3`），见下表；宿主保留解析入口与协议接线，剩余差异继续复审，不重构整个宿主。
- `SystemPromptProvider.kt`、`AgentModule.kt`：提示词组装与依赖注册分别是宿主接线点，保持差异小且有断言。
- `MessageBubbles.kt`：保留说明行、附件和确认文案的布局组合；气泡主体和策略应保持独立模块。
- `AIAgentViewModel.kt`：stats 聚合已在 `SessionStatsStateHolder`；统计 Flow、刷新生命周期及 UI API 是合理宿主接线，运行侧候选与文档确认分别由下表两个 coordinator 持有。
- `SettingsScreen.kt`：聚合入口可保留组合接线；新增设置模块应优先独立文件。
- 本地新增文件视为独立成块，但仍须检查调用方是否真的接线。

已有独立组件：`SelfDevMemoryChip`、`SelfDevContextUsageButton`（含弹层）、`SessionStatsStateHolder`。生产接线的检查入口为 `check_self_developed_wiring.py` 与 `SelfDevelopedWiringTest`；接线存在不代替功能验收。编辑器快捷栏独立分组/呈现文件属于功能自身边界，不应误列成上游高频宿主混入。

## 本轮拆分决定与状态

上一批（含 `RequestBodyRecoveryPolicy`）全量验证：305 个 JUnit XML，2,828 tests / 0 failures / 0 errors / 23 skipped，26 项质量门禁通过。`MarkdownPreviewViewModelTest` 在该容器按类跳过，不能作为路径与预取行为通过的证据。随后 Markdown 预取、插件权限及附件组件这批的全量报告为 307 个 XML：2,842 项、0 失败、0 错误、23 跳过；预取纯 JVM 测试 4/4 通过，26 项门禁通过。最终合并工作树的 `:app:testUniversalDebugUnitTest` 于 16:24 完成，耗时 20 分 42 秒。323 份当次 JUnit XML 共记录 2,892 项，其中 2,866 项通过、26 项跳过、0 项失败、0 项错误。此次审计清单中待实施的拆分为 0。

下列源码路径均相对 `app/src/main/java/com/aicode/`；表中拆分均已提交（当前 HEAD `54c2fda3`）。各项的测试/编译状态单列于验证记录，不以抽取完成推定全部验收。

| 宿主文件 | 状态与决定 |
| --- | --- |
| `feature/agent/domain/workflow/StatefulAgentWorkflow.kt` | **已提交（HEAD 54c2fda3），已抽决策**至同目录 `RequestBodyRecoveryPolicy.kt`：是否先剥历史图、剥离后是否值得重试、超限时是否允许单次强制压缩；workflow 保留估算、状态推进、压缩执行与请求接线。第一道含字节评估与剥图后重新估算，估算实现委托独立 `RequestBodySizeEstimator`。 |
| `feature/plugin/domain/PluginManifestParser.kt` | **已提交（HEAD 54c2fda3），已抽**至同目录 `PluginProviderContributionParser.kt`（含贡献字段/URL 校验策略），宿主委托 `providerContributions.read`；manifest/schema 入口保留。 |
| `feature/agent/domain/provider/OpenAIAdapter.kt` | `OpenAIRequestPolicy.serviceTier` 负责 Fast 模式的通用映射。Adapter 按配置选择 Chat Completions 或 Responses，解析 URL 并执行请求。通过本机网关选模型见 [Magpie 接入说明](magpie.md)。 |
| `feature/plugin/presentation/PluginsViewModel.kt` | **已提交（HEAD 54c2fda3），已抽** provider sync/removeAll 与失败处理至 `feature/plugin/selfdev/SelfDevPluginData.kt`，宿主保留启停/安装生命周期触发，不另拆整个 ViewModel。 |
| `feature/agent/presentation/AIAgentViewModel.kt` | **已提交（HEAD 54c2fda3），已抽**：统计由 `SessionStatsStateHolder` 持有；`HandoffUiCoordinator` 持有预览、忙状态、通知和生成/确认/取消操作，宿主提供选中会话等回调。 |
| `feature/agent/presentation/run/AgentRunManager.kt` | **已提交（HEAD 54c2fda3），运行侧候选已抽**：`HandoffCandidateCoordinator` 持有候选集和进程内已交接标记，委托原 `HandoffTrigger` 判断；Manager 保留主会话轮末触发、运行作用域、会话锁与持久化入口。7 项独立 JVM 测试通过，含异步查询晚返回时不能重新登记已交接会话。不持有 UI 文档确认状态。 |

## 2026-12-15 插件自研块合并结果

插件域自研文件已合并到 `feature/plugin/selfdev/`，当前为 3 个文件：

- `SelfDevPluginData.kt`：插件屏蔽库、导出、包保存/下载、Provider 同步（`7645e1e7`）。
- `SelfDevPluginUi.kt`：已安装标记、抽屉可见性与额外设置界面（由 `SelfDevInstalledPluginVisibilitySection.kt` 改名并合并，`7645e1e7`）。
- `SelfDevPluginReleaseResolver.kt`：`PluginIndexClient` 的 Release 直链解析抽出，`PluginIndexClient` 只保留调用（`54c2fda3`）。

旧 7 个插件自研文件（6 个删除：`SelfDevPluginBlockRepository.kt`、`SelfDevPluginExporter.kt`、`SelfDevPluginPackageSaver.kt`、`SelfDevPluginExtraSettings.kt`、`SelfDevPluginProviderSync.kt`、`SelfDevPluginStoreInstalledMark.kt`；1 个改名为 `SelfDevPluginUi.kt`：`SelfDevInstalledPluginVisibilitySection.kt`）已不再单独存在。`PluginStoreViewModel.updatesOf` 属上游代码，保留未动。

## 低频但真实自研主体

低频仅指固定窗口内上游提交不足 10 次，不代表没有自研主体或已独立成块。以下是 `low_frequency` 中的持续复审子集，不是新增门禁分类/豁免；次数和差异行数是拆分前的审计快照，源码路径沿用上节前缀。

| 文件（上游次数 / 差异行） | 状态与后续边界 |
| --- | --- |
| `feature/agent/domain/skill/SkillParser.kt`（2 / 91） | **已提交（HEAD 54c2fda3），已抽** YAML 首次解析、修复重试与展示字段兜底到同目录 `SkillFrontmatterParser.kt`；SkillParser 保留目录/Frontmatter 边界、字段映射和序列化入口。`SkillParserTest` 及接线断言本轮通过。 |
| `feature/agent/domain/memory/ProjectMemorySource.kt`（3 / 69） | **已提交（HEAD 54c2fda3），已抽** 旧 key 计算与目录迁移到 `LegacyProjectMemoryMigration.kt`；数据源保留本地/私有目录选择及记忆读写。单测覆盖迁移、目标已存在不覆盖、legacy key。 |
| `feature/agent/presentation/component/MessageAttachmentComponents.kt`（5 / 199） | **已提交（HEAD 54c2fda3），已抽** `ImageAttachmentBlock.kt` 负责大图解码、呈现及保存/分享按钮，复用原有 `ImageAttachmentActions`。附件列表负责调用；尚无设备 UI 验收。 |
| `feature/plugin/data/index/PluginIndexClient.kt`（8 / 241） | **已提交（HEAD 54c2fda3），已抽**：`PluginRepoStatsRepository` 管理分页、锁、缓存及刷新回退，`PluginRepoStatsPolicy` 聚合共享 Release 模型，`PluginIndexClient` 只委托。 |
| `feature/plugin/runtime/PluginProviderService.kt`（2 / 324） | **已提交（HEAD 54c2fda3），已抽** `PluginProviderPolicy.kt` 承接插件提供商归属和入参边界。服务先检查插件活跃性，再验证归属、查仓储；模型及凭据读写仍在服务侧。 |
| `feature/agent/presentation/component/ChatInputAttachments.kt`（6 / 138） | **已提交（HEAD 54c2fda3），已抽**：队列缩略图、附件计数、剪贴板提示条独立；APK 选择/复制本已在 `SelfDevInstalledAppPicker`，面板只转发点击。 |
| `feature/editor/presentation/MarkdownPreviewViewModel.kt`（4 / 141） | **已提交（HEAD 54c2fda3），已抽** `MarkdownLocalAssetPrefetchPolicy.kt` 承接引用发现、单次解码、遍历去重、跨文档的 16 项总预算、深度、文本上限和并发限制。ViewModel 保留文件访问上下文、缓存与 WebView。普通 JVM 用例覆盖跨页限额、解码、外链过滤和深度/大小限制；WebView 集成仍需在支持 Robolectric 的环境或设备验证。 |

## 单轮清单与计数口径

对照 `b9b7028f` 的工作树和生产调用，不把同一功能横跨的 UI、DAO 和测试拆计，不把文档/schema/配置差异计为业务功能。原有三组（交接文档确认、附件应用入口、设置页）已迁出或核对为对既有组件的调用。扩大审查时逐名核对的 27 项为 15 项已独立、3 项接线、8 项主体在宿主、1 项轮末明细去留待定。这是复核样本，不是全仓功能总数。

| 新识别的 8 项宿主职责 | 当前实际实现 |
| --- | --- |
| 上下文起点、历史缓存 | `SessionHistoryCache` / `HistoryReplayPolicy`；缓存命中时也核对回放起点 |
| 提示词片段启停 | `PromptFragmentToggleStore`；覆盖、重排、启用与删除时一致处理禁用标记 |
| 角色身份注入 | `RolePromptRenderer`；主流程按当前角色委托，不复制 00 号拼装规则 |
| 会话统计 SQL 与投影 | `SessionCallStatsQueries`；Room DAO 继承接口，不改库表结构 |
| 旧 Git 凭据合并、命中回填 | `LegacyCredentialMigration` / `SavedCredentialReply`；密文写入仍在仓储锁内 |
| 检查点格式、路径保护与读取上限 | `CheckpointSnapshotStorage`；宿主保留快照冲突与会话隔离 |
| 思考结束自动收起 | `ReasoningCollapsePolicy`；Compose 组件仍持有手动展开状态 |
| 聊天滚动跟随 | `ChatFollowGesture`；手势策略与宿主滚动生命周期分开 |

3 项接线：安装插件原已接通；工作台抽屉补 Git 导航及当前会话确认 handle；子代理模板用具名参数绑定运行上下文，规范由 `SubAgentStandards` 只注入一次。轮末明细不因暂未展示就删数据，原计算整体移到 `ChatTurnMetrics`。

其他复核：备份用户目录归档在 `UserDirectoryBackupArchive`；设置气泡行、插件分享动作、队列附件计数、工作台快捷动作与菜单、气泡规则、剪贴板检测均独立。`LinuxContainerEngine` 和 `RemoteSshConnection` 在本次比较无文件差异；不拆上游。删除被替代的 `ContextUsageCard`、未调用的 `SelfDevTodoPolicy`；虚拟屏路由策略仅保留原测试契约，不将它接成新的自动跨屏能力。`needs_split` 是文件级执行计划，不是功能计数。

## 本轮需要特别关注

强制插话属于高风险生命周期流程。策略文件若存在但未从 `AgentRunManager` 的生产路径调用，就不是有效拆分。必须保留：插话优先于普通排队、旧轮部分回复先持久化、附件/图片/模型请求上下文完整、插话消息只落库一次、取消或启动失败不吞消息。完成后给策略真实接线添加门禁和行为测试。

Checkpoint 上限为 8 MiB；快照必须保持原始文件字节，不能把任意字节静默解码成 UTF-8 再写回。OpenAI Chat Completions 的请求转换缓冲上限为 16 MiB，该限制只覆盖注册了专用 converter 的 Chat Completions 请求，不应宣传为所有端点/全局上限。

## 范围限制

审计视图不能证明功能正确，也不自动替代逐项评估。默认门禁维持原阈值和豁免数，不扩大宽泛豁免、不以 `audit_only` 标记豁免文件。自研独立成块与定期真实 merge 并行推进，不等待所有迁移完成才同步。每批同步前按上游提交逐项分类为合入、明确不合、补充移植后视为已解决，记录理由与路径/测试证据；完成范围审阅、依赖评估、品牌/迁移号核对、冲突处理和验证后创建真实双亲 merge。禁止以 `git merge -s ours` 代替内容核查或隐藏尚未审阅的差异。

## 2026-12-15 自研：定时任务 / 子代理深化 / 技能市场

本轮按用户要求将三项功能登记为自研（不复制其它 fork 代码，设计参考 Eta / AiVerse / VantaCode / taixu 的能力思路，代码全部重新实现；第三方技能只以链接形式登记在注册表，不随 APK 分发）：

- **定时任务 / 调度**（`feature/schedule/selfdev/`）：`SelfDevScheduleParser`（5 字段 cron、in/at/tomorrow）、`SelfDevScheduledTaskRepository`（私有目录 JSON，无数据库迁移）、`SelfDevScheduledTaskScheduler`（WorkManager 到点）、`SelfDevScheduledTaskWorker`、`SelfDevScheduledTaskRunner`（绑定会话触发并等待本轮结束）、`SelfDevScheduleTool`（`schedule` 工具 create/list/toggle/delete/run_now）、`SelfDevScheduledTasksViewModel` + `SelfDevScheduledTasksScreen`（设置→定时任务）。接线：`AgentModule` 注册工具；`SettingsScreen` 增加 `Schedules` 分区与页面。
- **子代理深化**（`feature/agent/domain/subagent/selfdev/`）：`SelfDevSubAgentForkPolicy`（只复制父会话最近 USER/ASSISTANT 纯文本，排除工具行/压缩/插话，8 条/12000 字上限）；`SelfDevSubAgentBudgetMonitor`（观察活跃子会话用量流，累计超过预算发 STOPPED 事件）；`TaskTool` 最小接线新增 `fork` / `readOnly`（强制 PLAN）/ `maxTokens`，保留原 tier/并发/send 语义。
- **技能市场 MVP**（`feature/settings/selfdev/skillmarket/`）：`SelfDevSkillMarketModels`、`SelfDevSkillMarketRepository`（自有 `skills-registry.json` 远程优先、内置 asset 兜底；HTTPS + SHA-256 + SkillRepository.importZip 安全导入，同名覆盖）、`SelfDevSkillMarketViewModel`、`SelfDevSkillMarketScreen`；根目录 `skills-registry.json` 与 asset 同源（16 个固定 commit 的 MIT/Apache-2.0 仓库）；`scripts/check_skills_registry.py` 接入质量门禁；`.github/workflows/skills-registry-check.yml` 每周校验归档并失败时开 issue。接线：`SettingsScreen` 增加 `SkillMarket` 分区，`SkillAddSheet` 增加「从技能市场添加」入口。

## 2026-12-16 自研：OpenMinis P0 三项（独立成块，按域汇总）

按用户要求把 OpenMinis P0 三项做成自研独立模块，同类逻辑集中到同目录：

- **FileGuard + 废纸篓**（`feature/fileguard/selfdev/SelfDevFileGuard.kt`、`SelfDevTrashUi.kt`）：`SelfDevFileGuardRules` 判定受保护路径（`~/.aicode`、`/root/.aicode`、项目 `.aicode` 等，覆盖记忆/技能/子代理/插件/配置）；`SelfDevTrashStore` 在覆盖/编辑前把旧内容存入私有 `selfdev_trash.json`（上限 20 条/512KB），`SelfDevTrashEntry` 可恢复；`SelfDevTrashSection` 挂在设置 → 存储页。接线：`WriteFileTool`/`EditFileTool` 写前调用 snapshot（可选依赖，保持旧单测构造兼容）。受保护目录写入确认沿用现有 `ToolPermissionPolicy.ASK`。
- **子代理时间预算 + 续跑 + 顶部胶囊**（`feature/agent/domain/subagent/selfdev/SelfDevSubAgentBudgetMonitor.kt`、`feature/agent/presentation/component/SelfDevSubAgentPill.kt`）：`register(limitTokens, limitMinutes)` 同时观察 token 与时间预算，时间到 80% 发提醒、到期发 STOPPED；`resumeBudget(subSessionId, minutes)` 续期；`TaskTool` 新增 `action=resume` 与 `maxMinutes`/`minutes` 参数；`SelfDevSubAgentPill` 在聊天顶部显示运行中子代理与耗时，点击跳转子会话（`AIChatPanel` 接线）。
- **定时任务进阶编排**（`feature/schedule/selfdev/`）：`SelfDevScheduledTask` 增加 `triggerKind=completion`/`completionSourceTaskId`（完成后触发，`{{result}}` 替换）、`keepSessionActive`（`SelfDevScheduledSessionHold` 登记保持会话）、`prefillToolName/prefillToolArgs`（触发前预执行工具并把结果拼入提示，`SelfDevScheduledTaskRunner.applyPrefillTool`）；`SelfDevScheduledTaskRunner.triggerCompletionDependents` 在源任务成功后触发下游（深度上限 3）；`SelfDevScheduleTool` 与设置页面板补齐上述字段；会话长按菜单新增「按计划运行」（`ChatDrawer` + `AppNavigation` 打开定时任务分区）。

## 2026-12-16 自研：EXPERT 专家模式 / 子代理写路径租约 / 备份预览与已有会话不覆盖

按用户要求（来源：AiVerse `expert-mode.md`、taixu 子代理写路径租约、taixu/OpenMinis 备份预览与已有会话不覆盖）全部自研独立成块：

- **EXPERT 专家模式**：`AgentMode.EXPERT`（权限同 BUILD，仅用户界面切换；输入区 BUILD→PLAN→AUTO→EXPERT 循环）；模式提醒 `assets/prompts/agent/expert-mode.md`（按用户消息注入，`prompts.custom` 可覆盖；子代理不注入）；`SelfDevMessagePeerTool`（`feature/agent/domain/tool/subagent/`，`messagePeer` 的 send/list：同组专家按 id 直连与互相发现）；`SubAgentEventType.MESSAGE_FROM_PEER` 由 `AgentRunManager.deliverMessageToPeer` 按 id 投递；`AgentDefinition.filterToolNames` 默认保留 `messagePeer`（除非黑名单），主会话与插件侧剔除；`SessionUseCase.resolveChildMode` 将 EXPERT 父会话归一为 BUILD、拒绝定义声明 EXPERT（`AgentDefinitionParser.parseMode`、子代理编辑器均不提供 EXPERT）；`subagent-base.md` 说明 `messagePeer`。
- **子代理写路径租约**：`feature/agent/domain/subagent/selfdev/SelfDevSubAgentWriteLease.kt`（活跃子代理按路径取租约，TTL 10 分钟、同代理续租；其他子代理写/编辑返回 `WRITE_LEASE_CONFLICT`；离开活跃集合自动回收；主会话不受阻）；`WriteFileTool`/`EditFileTool` 最小接线调用 `acquire`。
- **备份导入预览与已有会话不覆盖**：`feature/backup/selfdev/SelfDevImportPreviewScanner.kt`（扫描 tar，按本机已有会话区分将新增与将跳过，统计会话/消息/待办/记忆/技能/插件/供应商/MCP/授权规则）；`feature/backup/presentation/component/SelfDevImportConfirmDialog.kt`（恢复前确认对话框：新增摘要、已有会话跳过提示、工作区勾选）；`BackupManagerImpl.previewImport` 仅一行委托扫描器；`BackupManagerImpl.restoreFromTar/restoreLegacy` 跳过本地已存在会话及其消息/待办，`RestoreStats.skippedChatSessions` 记录跳过数；`BackupViewModel` 导入预览统一进入 `ImportConfirm` 状态。
- **技能市场已安装标记**：`:installedCount > 0` 即显示名称后的红色「已安装」（含部分安装的场景包），一行修改，`SelfDevSkillMarketScreen` 本是自研文件。
- 接线断言：`scripts/check_self_developed_wiring.py` 新增 13 处锚点（114 处/53 文件）；`SelfDevelopedWiringTest` 新增「专家模式、写路径租约与备份预览接线必须保留」。

## 2026-12-16 自研：安装后自动续跑与文档同步机制

- **安装后自动续跑**：`feature/selfdev/resume/SelfDevResumeCheckpoint.kt`（`selfdev_resume.json` 检查点：sessionId/prompt/expectedVersionCode/expiresAt/attempts）、`SelfDevAutoResume.kt`（启动后轮询等待数据库就绪，版本达标且未过期即原子消费并 `enqueueAgentRequest` 投递原会话；失败最多回写重试 2 次）；`AIEditorApp.onCreate` 一行 `selfDevAutoResume.start()` 接线。外部 Root 守护脚本 `/data/local/tmp/aigo_resume_watch.sh` 检测 versionCode 变化后 `am start` 拉起 MainActivity（脚本不属于仓库）。
- **文档同步机制**：`docs/feature-docs.json` 登记 28 个工具、4 个运行模式与 8 个 feature 的文档关键词；`scripts/check_feature_docs.py` 接入 `run_quality_gate.py`（新工具/新模式未登记或 README/docs-site 缺说明即 FAIL）。同步更新 README.md / README.en.md（四种模式与新增功能、致谢）、docs-site（modes.md 四种模式、selfdev-features.md、overview、config、skills、backup）、NOTICE 修改说明。

## 2026-12-16 自研：自动续跑前的 AI 供应商链路就绪等待

覆盖安装后应用重启，插件型网关（如 magpie）进程尚未就绪会导致首个续跑请求失败。`feature/selfdev/resume/SelfDevProviderReadiness.kt` 解析会话实际使用的 provider（会话绑定优先，回退默认模型），对本地端点（127.0.0.1 / localhost / ::1 / 0.0.0.0）轮询 TCP 连通性，最多等待 90 秒；远程端点、未配置或找不到 provider 时直接放行。`SelfDevAutoResume.tryResume` 在消费检查点前调用 `awaitReady`，未就绪时保留检查点稍后重试（启动后总等待上限 3 分钟）。单测：`SelfDevAutoResumeTest`（未就绪不消费）+ `SelfDevProviderReadinessTest`（本地探测/截止/远程放行/回退默认模型）。

## 2026-12-20 自研：技能市场更新提醒、动态分类与周检查增强

按「技能市场 P3 第一批」实施：更新提醒、更多分类标签与场景包维护、注册表周检查增强；评分/评论与后台更新通知见本日后续批次。

- **更新提醒**（`SelfDevSkillMarketUpdateReminder.kt`、`SelfDevSkillMarketViewModel/Repository`）：已安装记录 SHA-256 与当前注册表不一致时记为可更新；`skill_market_updates_seen.json` 持久化已查看的条目 SHA-256。技能市场页签与市场顶部显示未查看更新数量，点击「查看」切到「有更新」筛选并记录当前版本；同一 SHA 不重复提醒，注册表换成新 SHA 后再次提醒。
- **动态分类与场景包**（`SelfDevSkillMarketFilters.kt`、`SelfDevSkillMarketModels.kt`）：分类筛选从注册表 `tags` 动态生成（固定标签优先、其余按频次，最多 24 个，排除 UI 保留筛选名），不再只限固定 9 项；新增「研究与提示词包」「设计与演示包」两个场景包。
- **注册表维护/周检查**（`scripts/check_skills_registry.py`、`.github/workflows/skills-registry-check.yml`）：新增顶层与条目字段（id/tags/version/updatedAt/skillCount/下载地址对齐）校验、解析 `SelfDevSkillMarketModels.kt` 校验场景包 id/entryIds 引用、`--stats` 只读统计；`--fetch` 增加 ZIP 成员路径安全与解压总大小校验并逐项输出结果；周工作流把失败日志末尾写入 issue，并对已有 open 的失败 issue 追加评论避免重复新建。

## 2026-12-20 自研：排队消息持久化、更新检查兜底与更新日记 vc 绑定

- **排队消息持久化**（`feature/agent/presentation/run/SelfDevQueuedRequestStore.kt`）：每个会话的排队请求（request/modelRequest/上下文/图片/附件/标志位）编码为 `filesDir/selfdev_queued_requests.json`，版本号防乱序写入；`AgentRunManager` 在入队、移除、排序、编辑、追加附件、消费、回滚、停止、清会话时落盘；进程启动 `restorePendingRequests` 过滤已删除会话、恢复队列，并等 `SelfDevProviderReadiness` 本地链路就绪后继续消费。
- **更新检查兜底与 versionCode 判定**（`UpdateCheckService.kt`、`UpdateCheckFallback.kt`）：GitHub API 403（匿名 60 次/小时）时回退 `releases.atom` 解析版本/说明，并用 `releases/expanded_assets/<tag>` 解析资产名称/链接/sha256；同时读取 release 正文 `<!-- aigo-versionCode:N -->` 或资产名 `-vcN-`，同版本号重发但 vc 更高也判为更新；资产选择兼容 `AiGo-<abi>-...` 与旧的 `aicode-*` 命名。
- **默认浏览器打开外部链接**（`UpdateCheckDialog.kt`）：`openUrl` 先探测 `example.com` 的默认 VIEW（设备实测解析到 `mark.via`），显式带包名启动避免被 GitHub 客户端 App Links 接管；探测不到再回退隐式 Intent。
- **更新日记与 vc 绑定**（`ChangelogParser/Repository`、`CHANGELOG.md`、`docs/RELEASE.md`）：已发布章节写 `<!-- aigo-release-vc:N -->` 锚点，关于页按当前 versionCode 选择；顶部无锚点草稿只在当前 vc 晚于最新已发布 vc 时展示，无锚点历史章节按版本名兼容；已发布 `v1.0.1-rc1` 章节恢复发布时内容，发版后新增内容移到顶部 `v1.0.1-rc2` 草稿。同版本重发时更新章节与锚点，旧包内嵌旧日记不变，新包显示新内容。

## 2026-12-20 自研：插件批量安装与来源自动填充 + 技能市场自动目录/在线搜索

- **插件多选批量安装**（`SettingsScreen.kt`、`PluginsViewModel.kt`、`PluginBatchImport.kt`）：文件选择改为 `OpenMultipleDocuments`；队列按选择顺序一次只 preview 一个包，失败/跳过/停止都会 `discard` 当前 token，安装事务中停止等当前项结束，避免 `PREVIEW_EXPIRED`；抽共用安装收尾（运行插件关闭、来源变化撤销 Shizuku/悬浮窗、Provider 同步、hook、开发绑定）。
- **第三方来源自动填充**（`PluginImport.kt`、`PluginStoreSection.kt`）：`PluginPreviewSheet` 与 `UnofficialPluginInstallSheet` 自动预填来源仓库，地址文本可选中并提供复制按钮，仍需手动点击确认/安装；本地 ZIP 以 manifest.repository 按 `PluginOfficialRepositories.isOfficial` 判定官方/非官方，安装记录 origin 仍为本地，非官方必须确认。
- **技能目录全自动精选**（`scripts/refresh_skill_catalog.py`、`scripts/skill_catalog_core.py`、`scripts/skill_catalog_policy.json`、`.github/workflows/skills-auto-catalog.yml`）：GitHub Search（失败/限流回退 SkillsMP）、许可证/固定 commit/SHA-256/ZIP 安全/SKILL.md/高危静态扫描、评分类别配额与稳定缓冲；自动刷新上游 HEAD；热门阈值（7 日 stars≥200 或 ≥80+30%，release 资产下载≥500 或 ≥200+50%）、最多 20 条、14 天 TTL；每 6 小时只写 `skills-data` 分支（`skills-registry.json`/`skills-hot.json`/`skills-trends.json`），不推高 main 版本码。初始自动生成 40 条（保留/刷新 16 条+新增 24 条，558 技能），根注册表/内置 asset 一致，`--fetch --security` 全通过。
- **每日更新与缓存**（`SelfDevSkillMarketUpdater.kt`、`SelfDevSkillMarketRepository.kt`、`SelfDevSkillMarketCache.kt`）：`AppNavigation` 在同意协议后每天首次进主界面调用 `refreshIfDue()`，失败 6h 重试最多两次，成功后当天跳过；`skills-data` 两个 JSON 条件请求/ETag 缓存/失败回退主分支及内置快照；ViewModel 通过 `catalogRevision` 热加载；手动刷新 30s 冷却。
- **在线技能搜索与安装**（`SelfDevOnlineSkillSearch.kt`、`SelfDevOnlineSkillPackage.kt`、`SelfDevOnlineSkillComponents.kt`、`SelfDevSkillMarketViewModel/Screen/Models`）：SkillsMP 主通道 + GitHub 仓库搜索回退，700ms 防抖、24h 缓存、6s 限流、重试/错误态、分页；本地精选/热门优先并去重，在线按相关度/星数/名称排序；GitHub 子目录技能通过 tree API/raw 文件重打包或整仓 ZIP 裁剪；ZIP 安全校验、SHA-256、手动安装确认、在线来源快照记录重启后仍可展示/卸载；在线条目标记 `online`，不写入精选注册表。

## 2026-12-21 自研：自动派工闭环与状态语义修正

- **自动派工**（`SelfDevAutoDispatchPolicy.kt`、`SelfDevAutoDispatchBar.kt`、`SelfDevAutoDispatchPrompt.kt`、`TaskTool.kt`、`SystemPromptProvider.kt`、`AIChatPanel.kt`）：并发上限 = min(子代理并发上限, 供应商并发上限)；主行仅显示真实运行中子代理数与并发上限，待办计划不直接计入并发；仅在子代理运行或排队时显示，归零隐藏并重置展开态；`TaskTool` 逐任务占用名额，超限自动在当前调用内排队，名额释放或上限变化后自动续派；点击状态条可展开查看运行中/排队/未完成待办与上限明细；主代理提示词注入规则：能并发的任务原则上默认同时执行，同一大任务按不重叠范围拆分给多个子代理各负责一部分，主代理负责拆解/集成/验证；同一 `task` 调用使用 `tasks` 批量派发；互赖/同文件/共享状态才串行；不修改上游核心流程，新增自研文件独立成块，接入点仅少量接线。
- **子代理自动换路重试**（`SelfDevSubAgentFailoverPolicy.kt`、`SelfDevSubAgentTaskLedger.kt`、`SelfDevSubAgentFailoverCoordinator.kt`）：失败分类只重试上游账号/鉴权/限流/额度/5xx/网络类故障；台账保留原 prompt、agent、tier、readOnly、fork、范围与预算，换路候选按档位等级从同档到更高档排序，并允许同名模型跨供应商；禁止降级（能力档位未知也不猜低配候选），避开失败及 5 分钟冷却通道；无合格候选直接 blocked；失败子代理先释放名额、由协调器换新会话重发并保留同任务身份；倍败重试耗尽后标记 blocked 并通知主代理；AgentRunManager 仅在非重试失败时向父会话发 FAILED，完成时回写台账。

## 2026-12-20 自研：技能市场评分评论/后台通知、部分卸载一致性、插话编排独立

- **本机评分与评论**（`SelfDevSkillMarketFeedback.kt`、`SelfDevSkillMarketViewModel.kt`、`SelfDevSkillMarketScreen.kt`）：展开技能包详情可点 1–5 星、填写并保存最多 200 字评价；`SelfDevSkillMarketFeedbackStore` 写入 `filesDir/skill_market_feedback.json`，支持修改/清除，不上传，不伪造社区数据。纯策略单测：`SelfDevSkillMarketFeedbackTest`。
- **后台更新通知**（`SelfDevSkillMarketBackground.kt`、`SelfDevSkillMarketUpdater.kt`）：复用 Hilt Worker/WorkManager 与通知通道，`SelfDevSkillMarketBackgroundScheduler` 在应用启动刷新调度中登记约每 12 小时、联网触发的 `SelfDevSkillMarketBackgroundWorker`；复用 `SelfDevSkillMarketUpdatePolicy` 计算已安装技能包未查看更新，`SelfDevSkillMarketNotification` 发送系统通知，同一更新签名只通知一次，无通知权限/通知关闭时静默不写入已通知状态；不写入应用内已查看标记，避免吞掉角标。纯策略测试在 `SelfDevSkillMarketUpdateReminderTest`。
- **技能包部分卸载后一致性**（`SelfDevSkillMarketRepository.kt` 的 `reconcileDeletedMarketRecords`/`syncDeletedGlobalSkills`、`SkillImport.kt` 的 `excludedNames`、`SkillRepository.importZip`、`SettingsViewModel.deleteSkills`）：从设置页成功删除全局技能后同步安装记录，剩余记录写入 `excludedSkills`，快照同步更新；部分删除保留记录，全部删除移除记录；技能包更新只导入仍安装的技能，跳过排除名单和未安装子集，冲突检测也只针对目标技能；安装记录的 `skills` 以实际导入清单为准。市场 ViewModel 订阅 `recordsRevision` 与技能配置变化刷新；`uninstall` 改为按记录内的技能清理且失败不丢记录。测试：`SelfDevSkillMarketRecordSyncTest`、`SkillImporterTest`。
- **排队/插话编排独立**（`SelfDevInterjectionCoordinator.kt`）：将自研队列状态、落盘、重启恢复、插话优先级 `InterjectionTurnPolicy`、旧轮结算屏障与出队选择收拢到协调器；协调器与 `AgentRunManager.sessionJobs` 共享同一锁对象，宿主保留 `stopAgentSession`、部分回复落库与 `executeAgentRequestStream` 生命周期，回调保留「取消旧 run → 等待旧 job 退出/结算 → 启动优先项」顺序。`clearSessionRuntimeState` 统一走协调器同时清理优先级与结算屏障。接线门禁与 `SelfDevelopedWiringTest` 锚点迁到协调器并增加宿主真实委托断言。
- **插件技能只读提示**（`SkillsSection.kt`、`strings.xml`）：插件技能行左滑仍可点击删除按钮，但只弹 Toast「插件技能请在插件详情卸载插件；单个技能可进详情关闭启用」，不调用删除；全局/项目技能删除不变。
- **技能包分组与两级卸载**（`SelfDevSkillPackages.kt`、`SelfDevSkillPackageComponents.kt`、`SkillsSection.kt`、`SettingsScreen.kt`、`SettingsViewModel.kt`、`SelfDevSkillMarketRepository.kt`）：设置 → 技能页按安装记录与插件前缀把子技能总数 ≥2 的包折叠为一级包行，显示总子技能/已安装/已启用计数、包级开关、进入详情与 ⋮「卸载技能包」；详情页展示同一组统计（及搜索匹配数）、可搜索子技能列表、子技能启停/详情入口与顶部卸载选择模式（单选/多选，底部批量卸载），一级与二级卸载均二次确认并写明不可恢复后果。安装记录新增 `totalSkillCount`（旧记录按市场注册表 → 快照 → 已安装数回退），安装快照保留完整包信息；包级与子技能卸载只处理安装记录中且当前实际存在的全局技能，部分失败保留剩余记录，成功删除写入 `excludedSkills`，删空移除安装记录；插件的技能包两级只提示前往插件管理，不删除插件文件。多选批量模式仍回退逐技能扁平列表；纯分组与卸载目标测试 `SelfDevSkillPackageGrouperTest`，同步 `SelfDevSkillMarketRecordSyncTest` 快照完整保留断言。
- **2026-12-20 真机反馈修正**：一级包行统计被尾部开关/菜单/箭头挤成省略号，改为将徽标与紧凑统计放第二行（`子技能N个 · 已安装M个 · 已启用K个`，完整换行不省略）；普通技能/插件单技能行去掉「已启用」胶囊，统一使用右侧启用开关；所有一级技能行都提供右侧三点卸载菜单（非插件走二次确认删除，插件弹出前往插件管理的提示），不再存在只能左滑卸载的行；接线门禁与 `SelfDevelopedWiringTest` 同步锚点。后续统一 36dp 标题行：单技能行与技能包行结构一致，开关与技能名称垂直对齐，插件标记统一位于第二行左侧对齐，行尾箭头删除；关于页改为只展示顶部未发布草稿（rc3 草稿可见）并排除带锚点的已发版章节。关于页 `ChangelogParser.visibleForVersion` 改为只展示顶部未发布草稿（当前 vc 晚于最新已发布 vc），已发版章节（rc2 补 `aigo-release-vc:1783` 锚点）不再出现在「更新内容」；根因是 `syncChangelog` 把全部 `<!-- -->` 注释剥掉（包括发布锚点），已改为保留 `aigo-release-vc` 锚点，并在 `check_release_metadata.py` 增加静态门禁；新增 rc3 草稿与 `ChangelogParserTest` 断言。实测真机验证见验收报告。

## 2026-12-28 系统语音输入（已取消，不要重复试错）

尝试移植 VantaCode 式系统 `SpeechRecognizer` 语音输入，随后按用户要求整体移除（提交 `3501861c`，文件树恢复到 `5d1a797b`）。以下为独立探针 APK 真机验证证据（未修改系统设置）：

- 本机 Xiaomi M15 / Android 17（API 37）：`Settings.Secure.voice_recognition_service=null`；默认 `SpeechRecognizer.createSpeechRecognizer(context)` 报 `SpeechRecognizer: no selected voice recognition service`，回调 `ERROR_CLIENT(5)`。
- 显式 `ComponentName` 调用全部 5 个已注册 `RecognitionService`（小米 `com.xiaomi.mibrain.speech/.asr.AsrService`、Eta `EtaRecognitionService`、Claude `ClaudeRecognitionService`、Muse `HatchRecognitionService`、DSH Go `CompanionAssistantRecognitionService`；探针 targetSdk=35 且 `RECORD_AUDIO` 已授权）均返回 `ERROR_INSUFFICIENT_PERMISSIONS(9)` 或 `ERROR_CLIENT(5)`。logcat：`system_server` 的 `RemoteSpeechRecognitionService` 绑定引擎，小米 `RecognitionService: #startListening received from a caller without permission android.permission.RECORD_AUDIO`；但 AiGo/探针 `RECORD_AUDIO granted=true`、AppOps allow，引擎自身也已授录音/电话状态权限，属 Android 17 系统代理与第三方引擎权限判定不兼容，不是 AiGo Manifest/权限错误，也不是 targetSdk 差异。
- 系统语音输入 Activity `com.xiaomi.mibrain.speech/.asr.AsrActivity`（`RecognizerIntent.ACTION_RECOGNIZE_SPEECH`）仅短暂显示「正在倾听」，随后报「似乎出错了呢 (2)」，探针 `result=4 data=null`；logcat `AivsSDK LiteCryptWsClient onFailure SocketException: Software caused connection abort` → `EngineCapabilityUtils onError code=40010008` → `AsrService error code=40010008`、`network is not available`；加上 `EXTRA_PREFER_OFFLINE=true` 仍走云端（`mUseLocal=false`）并失败；`access.speech.xiaomi.com` 在设备/容器 DNS 无法解析。按用户要求未修改系统设置（未设置 `voice_recognition_service`）。
- 可行方向（未实现，仅在需要时重新评估）：参考 Eta 的 App 内 `AudioRecord` 录音 + 可配置云端 ASR（源码含 `OpenAiCompatibleSpeechRecognition`、`DeepSeekSpeechRecognition`、Doubao/MiMo 等），不依赖系统引擎。再试前置条件：先确定并验证可用 ASR 端点/模型，用独立探针验证「录音→转写→中文出字」成功，再一次性改 AiGo 并只出一次包；不要照搬系统 `SpeechRecognizer` 方案或连续提交试错。
