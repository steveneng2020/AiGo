# 上游锚点清单

> **用途**：每次合并上游后，按本清单逐项核对自研功能是否还在。
> 2026-12-08 合并 46 个上游提交时，5 个功能静默失效——编译通过、门禁通过、单测通过，
> 但功能死了。本清单就是为了不再重复这个错误。

## 为什么需要它

这次失效的共同模式：

| 现象 | 根因 |
|:--|:--|
| 气泡样式选了不生效 | `LocalChatBubbleStyle` 有定义，但没人 `provide` 它 |
| 用量面板全是 0 | `ChatInputBar` 有 10 个参数，`AIChatPanel` 用上游版时不传，参数有默认值→编译不报错 |
| 交接「查看」点了没反应 | `onOpenFile` 没传给 `AIChatPanel`，取默认空实现 |
| 413 后反复重试 | 两道字节预检被整体删除，`HistoricalImageStripper` 变成死代码 |

**共同点：编译器和类型系统都不会报错。** 只能靠人工核对或专门的检查。

## 嵌入式 vs 插件式

实测（2026-12-08）：9 个自研功能中 **5 个是零独有文件**，全部嵌在上游也有的文件里：

| 功能 | 共享文件 | 独有文件 | 类型 |
|:--|--:|--:|:--|
| 交接 handoff | 7 | 5 | 混合 |
| 触摸锁 | 7 | 2 | 混合 |
| **会话统计 sessionStats** | **3** | **1** | **状态绑定独立，弹层留在输入栏** |
| 气泡样式 | 3 | 2 | 混合 |
| **413 预检** | **3** | **1** | **纯嵌入** |
| 虚拟屏 | 3 | 8 | 插件为主 |
| **记忆迁移** | **1** | **0** | **纯嵌入** |
| **技能 YAML 容错** | **1** | **0** | **纯嵌入** |
| **剪贴板图片** | **2** | **1** | **剪贴板监听独立，输入栏提示接线留在面板** |

纯嵌入功能的合并风险最高——上游改那个文件时，自研代码可能被整段覆盖。本表按当前迁出实现更新；AIChatPanel 仍保留消息列表相关接线与 CompositionLocal provide。

---

## 清单

### 1. 交接 Handoff

**锚点位置**

| 文件 | 锚点 |
|:--|:--|
| `feature/agent/presentation/AIAgentViewModel.kt` | 构造器：`private val handoffSettings: HandoffSettingsRepository` |
| 同上 | `init { ... }` 里：`handoffSettings.thresholdFlow.collect { _handoffThreshold.value = it.toLong() }` |
| 同上 | 属性：`val handoffThreshold: StateFlow<Long>`、`val handoffCandidates: StateFlow<Set<String>>` |
| 同上 | 方法：`performHandoff` / `dismissHandoffNotice` / `snoozeHandoff` / `refreshSessionStats` |
| 同上 | 顶层类：`data class HandoffNotice` |
| 同上 | 委托 `HandoffUiCoordinator` 的确认、取消与通知状态；种子内容在 `HandoffSeedBuilder` |
| `feature/agent/presentation/component/HandoffDialogs.kt` | `HandoffNoticeBannerSlot(...)` 与 `HandoffDialogs(...)` 组件实现、确认状态、执行/关闭/延后回调 |
| `feature/agent/presentation/component/AIChatPanel.kt` | `HandoffNoticeBannerSlot(...)` 和 `HandoffDialogs(...)` 调用点；由导航传入同一个 handle，`handle = handoffDialogs` 接线 |
| 同上 | `onHandoffNow = currentSessionId?.let { sid -> { ... } }` 传给 `ChatHeader`；立即交接入口调用 `handoffDialogs.confirm(sid)` |
| `AppNavigation.kt` | `rememberHandoffDialogsHandle()` → `AIChatPanel(handoffDialogs = handoffDialogs, …)`；抽屉快捷入口仅触发 `handoffDialogs.confirm(target.id)`，Git 复用 `openWorkbench`。 |

**合并后自检**
```bash
grep -c "HandoffNoticeBannerSlot\|HandoffDialogs(\|handoffDialogs.confirm(sid)\|onHandoffNow" \
  app/src/main/java/com/aicode/feature/agent/presentation/component/AIChatPanel.kt
# 期望 >= 4
grep -c "viewModel.performHandoff(sessionId)\|handle.requestConfirm =" \
  app/src/main/java/com/aicode/feature/agent/presentation/component/HandoffDialogs.kt
# 确认入口与执行入口均须存在
```

---

### 2. 触摸锁

**锚点位置**

| 文件 | 锚点 |
|:--|:--|
| `MainActivity.kt` | `@Inject lateinit var touchLockSettings: TouchLockSettingsRepository` |
| 同上 | `val touchLockHoldMs by touchLockSettings.holdDurationMs.collectAsStateWithLifecycle(...)` |
| 同上 | `touchLockActive` 分支里的 `TouchLockOverlay(onUnlock=..., holdDurationMs = touchLockHoldMs)` |
| 同上 | `AppNavigation(...)` 传 `touchLockHoldMs` / `onTouchLockHoldMsChange` |
| `AppNavigation.kt` | 函数签名有这两个参数，并透传给 `AIChatPanel` |
| 同上 | `showTouchLockDurationDialog` 状态 + `TouchLockDurationDialog(...)` 渲染 |
| `AIChatPanel.kt` | 签名：`onConfigureTouchLockDuration: () -> Unit = {}` |
| 同上 | 传给 `ChatHeader(onConfigureTouchLockDuration = ...)` |
| `ChatHeaderComponents.kt` | `MenuItemRow` 支持 `onLongClick`（长按「防误触」弹时长设置） |

**合并后自检**
```bash
grep -c "touchLockHoldMs\|onTouchLockHoldMsChange\|onConfigureTouchLockDuration" \
  app/src/main/java/com/aicode/AppNavigation.kt app/src/main/java/com/aicode/MainActivity.kt
# 每个文件期望 >= 2
```

---

### 3. 会话用量统计与设备内存组件

**锚点位置**

| 文件 | 锚点 |
|:--|:--|
| `feature/agent/presentation/AIAgentViewModel.kt` | `sessionStatsHolder` 暴露统计及加载状态流，`refreshSessionStats` 在 `viewModelScope` 委托刷新 |
| `feature/agent/presentation/SessionStatsStateHolder.kt` | DAO 聚合、附属查询降级、取消清理及统计状态管理 |
| `feature/agent/presentation/component/SessionContextUsageBinding.kt` | `viewModel.sessionStats.collectAsStateWithLifecycle()`、`contextUsages` 与 `rewindContextUsages` 收集；预算、阈值与上下文 token 计算 |
| 同上 | `onRefreshSessionStats`、`onCompactionThresholdChange`、`onCompactContext` 的绑定 |
| `feature/agent/presentation/component/AIChatPanel.kt` | `SessionContextUsageBinding(...)` 调用点及 `ChatInputBar(...)` 调用里传 9 个参数：`sessionStats` / `onRefreshSessionStats` / `contextUsageEnabled` / `contextTokens` / `contextInputBudget` / `contextWindowSize` / `onCompactionThresholdChange` / `isCompacting` / `onCompactContext` |
| `feature/agent/presentation/component/ChatInputBar.kt` | 保留共享弹层状态与 `usageAnchor`；挂载 `SelfDevContextUsageButton` 和 `SelfDevContextUsagePopup`，图标与发送键外圈共同打开弹层 |
| `feature/agent/presentation/component/SelfDevContextUsageButton.kt` | 图标通过 `boundsInWindow()` 上报坐标；弹层使用传入锚点，每次打开刷新统计 |
| `feature/agent/presentation/component/ChatHeaderComponents.kt` | `SelfDevMemoryChip()` 的实际挂载 |
| `feature/agent/presentation/component/SelfDevMemoryChip.kt` | 三秒刷新整机内存占用，点击展示详情 |

**合并后自检**
```bash
grep -c "SessionContextUsageBinding\|sessionStats = contextUsage.sessionStats\|onRefreshSessionStats = contextUsage.onRefreshSessionStats\|contextUsageEnabled = true" \
  app/src/main/java/com/aicode/feature/agent/presentation/component/AIChatPanel.kt
# 期望 >= 4

grep -c "viewModel.sessionStats.collectAsStateWithLifecycle\|viewModel.contextUsages.collectAsStateWithLifecycle\|viewModel.rewindContextUsages.collectAsStateWithLifecycle" \
  app/src/main/java/com/aicode/feature/agent/presentation/component/SessionContextUsageBinding.kt
# 期望 = 3
```

**为什么特别标注**：`ChatInputBar.kt` 是本地版本，带用量面板参数及锚定弹层；参数有默认值，若 `AIChatPanel.kt` 采用上游版而漏传，**编译不会报错**，面板能打开但数据全是 0。统计与上下文状态计算已迁入 `SessionContextUsageBinding.kt`，核对时需同时确认该组件状态收集和 `AIChatPanel` → `ChatInputBar` 的关键参数接线。

---

### 4. 聊天气泡样式

**锚点位置**

| 文件 | 锚点 |
|:--|:--|
| `feature/agent/presentation/component/ChatMessageStyle.kt` | `val LocalChatBubbleStyle = staticCompositionLocalOf { ChatBubbleStyle.CLASSIC }` |
| `feature/agent/presentation/component/AIChatPanel.kt` | **`CompositionLocalProvider(... LocalChatBubbleStyle provides bubbleStyle ...)`** ← 关键 |
| 同上 | `val bubbleStyle by settingsViewModel?.chatBubbleStyle.collectAsStateWithLifecycle(...)` |
| `feature/settings/presentation/component/SettingsScreen.kt` | 设置页预览（`ChatBubbleStyleSheet`） |

**合并后自检**
```bash
grep -c "LocalChatBubbleStyle provides" \
  app/src/main/java/com/aicode/feature/agent/presentation/component/AIChatPanel.kt
# 期望 = 1，若是 0 则气泡样式全部失效
```

**失效表现**：设置页预览正常变色，聊天页永远白色。最容易漏掉的一种。

---

### 5. 413 字节预检

| 文件 | 应保留的生产调用 |
|:--|:--|
| `feature/agent/domain/workflow/StatefulAgentWorkflow.kt` | 第一道调用 `RequestBodyRecoveryPolicy.evaluateHistoricalImageRecovery`；token 预算检查后才调用 `shouldAttemptForcedCompaction`。宿主执行强压缩以及 `isRequestTooLarge(error)` 判断。 |
| `feature/agent/domain/workflow/RequestBodyRecoveryPolicy.kt` | 先用 `RequestBodySizeEstimator` 估算；仅对超限请求调用 `HistoricalImageStripper.strip`，确实变小才重试。 |

**合并后自检**：运行 `python3 scripts/check_self_developed_wiring.py`；再运行 `RequestBodyRecoveryPolicyTest` 验证边界与单次重试。

**失效表现**：带图会话发纯文字就 413，压缩后还是 413，形成死循环。

---

### 6. 记忆目录迁移（纯嵌入）

| 文件 | 锚点 |
|:--|:--|
| `feature/agent/domain/memory/ProjectMemorySource.kt` | `LegacyProjectMemoryMigration.migrate(base, target, projectRoot)` |
| `feature/agent/domain/memory/LegacyProjectMemoryMigration.kt` | `legacyProjectKey`、`if (target.exists()) return` |

**自检**：检查生产迁移委托与独立旧 key 计算均存在；已由接线门禁及 `LegacyProjectMemoryMigrationTest` 覆盖。

---

### 7. 技能 YAML 容错（纯嵌入）

| 文件 | 锚点 |
|:--|:--|
| `feature/agent/domain/skill/SkillParser.kt` | `SkillFrontmatterParser.parseWithFallback(block)` |
| `feature/agent/domain/skill/SkillFrontmatterParser.kt` | `repair(block)`、`extractDisplayFields(block)` |

**自检**：检查生产 frontmatter 解析委托及独立修复/兜底策略；已由接线门禁和 `SkillParserTest` 覆盖。

**历史**：修前 217 个技能里 198 个（91%）解析失败，修后全通过。

---

### 8. 虚拟屏（插件为主，风险低）

独有文件 8 个，主要是 `feature/agent/domain/virtualdisplay/` 整个包。
共享文件只有 3 处引用（`AIEditorApp.kt`、`di/AgentModule.kt`、`AgentRunManager.kt`）。

---

### 9. 剪贴板图片提示条（监听独立，输入栏提示已接线）

| 文件 | 锚点 |
|:--|:--|
| `ClipboardImageHint.kt` | `rememberClipboardImageHintState()` 持有剪贴板检测与可用状态 |
| `ChatAttachmentUtils.kt` | `clipboardImageUri()` / `clipboardImageSignature()` |
| `AIChatPanel.kt` | `clipboardImageAvailable = clipboardImageHint.available`、`onPasteClipboardImage`、`onDismissClipboardImage` |
| `ChatInputBar.kt` | 提示条 UI 及以上三个参数 |

**状态**：剪贴板检测和生命周期监听已迁出 `AIChatPanel.kt`；提示条仍在 `ChatInputBar`，由面板传入当前可用状态和粘贴/关闭回调。

---

## 使用方式

### 合并上游后

```bash
# 1. 跑各功能的「合并后自检」grep
# 2. 跑自研接线与默认参数契约门禁
python3 scripts/check_self_developed_wiring.py
python3 scripts/check_default_arg_wiring.py

# 3. 跑完整门禁（检查项以 --list 为准）
PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py
```

### 新增自研功能时

1. 在这里登记锚点位置
2. 把关键接线补进 `scripts/check_self_developed_wiring.py` 的 `ANCHORS` 与 `SelfDevelopedWiringTest`；行为关闭型默认参数按 `scripts/check_default_arg_wiring.py` 更新基线
3. 尽量做成「插件式」（独立文件），而不是改上游文件内部

---

## 维护记录

| 日期 | 变更 |
|:--|:--|
| 2026-12-08 | 建立。源于 46 提交合并后 5 个功能静默失效的复盘 |
| 2026-12-15 | 门禁引用更新为 `check_self_developed_wiring.py` / `check_default_arg_wiring.py` / `SelfDevelopedWiringTest`，项数与锚点以脚本与 `--list` 为准 |

---

## 防线的分工（2026-12-08 补）

三道防线不是互相替代，各有侧重。实测两边覆盖面：

| 防线 | 覆盖 | 强项 | 弱点 |
|:--|--:|:--|:--|
| `check_self_developed_wiring.py`（门禁；检查项数见 `python3 scripts/run_quality_gate.py --list`） | `ANCHORS` 登记的关键接线 | 精确字面量，覆盖状态绑定定义及 `AIChatPanel` 调用接线 | 只查字面量存在，不查语义 |
| `SelfDevelopedWiringTest`（单测） | 随独立组件同步的 `@Test` 方法 | 语义断言与精确调用参数检查，含 ViewModel 刷新函数、行为钩子、状态绑定与弹层参数 | 要跑 Gradle，较慢 |
| 本清单（人工） | 9 个功能 | 能表达「为什么这样接」和结构意图 | 靠人记得看 |

**两者内容并非完全重合**：Python 门禁检查关键字面锚点，Kotlin 测试另外验证 ViewModel 刷新函数、行为钩子与弹层参数接线；同一断言在两处互为兜底。测试文件目前有 34 个 `@Test` 方法。

**为什么两个都要**：
- 门禁不依赖构建，秒级，永远会跑（除非有人删了它）；
- 单测随 `./gradlew test` 跑，适合开发时快速反馈，但可能被跳过。

## 合并时的检查顺序

```bash
# 1. 先跑门禁（接线锚点见 scripts/check_self_developed_wiring.py 的 ANCHORS，检查项见 python3 scripts/run_quality_gate.py --list）
PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py

# 2. 门禁 FAIL 时，按报错里给的文件和片段去修

# 3. 修完再跑单测确认语义层没坏
sh gradlew :app:testUniversalDebugUnitTest --tests "com.aicode.SelfDevelopedWiringTest"
```

---

## 已修的并发缺陷（2026-12-08）

审计 C 报的 4 个确定 bug，已修 3 个。这些点合并时容易被上游版本覆盖回去，记录在此。

### VirtualDisplayController.close() 竞态（审计 C S1）

**修法**：`pendingClose` 标志 + 延迟释放协程双保险。

`close()` 拿不到 `sessionLock` 时：
1. 置 `pendingClose = true`，由 `ensureDisplayLocked()` 结尾自查并释放（主路径）
2. 同时启动一个协程 `sessionLock.withLock { releaseLocked() }` 兜底
   （覆盖建屏线程抛异常、没走到自查点的情况）

**为什么两条路**：只有 pendingClose 时，若建屏线程异常退出（spawn 失败、超时），
自查点永远到不了，close 意图丢失。延迟协程不依赖建屏成功与否。

**安全性**：`releaseLocked()` 和 `Session.release()` 都幂等
（后者有 `closed.compareAndSet`），双击 release 是空操作。

**锚点**（合并后自检）：
```bash
grep -c "pendingClose\|releaseLocked" \
  app/src/main/java/com/aicode/feature/agent/domain/virtualdisplay/VirtualDisplayController.kt
# 期望 >= 6（声明 + 判断 + 置位 + 调用）
```

### 2026-12-15 自研三件套锚点

`scripts/check_self_developed_wiring.py` 与 `SelfDevelopedWiringTest` 已登记：

- `di/AgentModule.kt`必须有 `register("schedule", scheduleTool)`。
- `feature/agent/domain/tool/subagent/TaskTool.kt` 必须有 `SelfDevSubAgentForkPolicy.buildForkMessages`、`selfDevSubAgentBudgetMonitor.register(...)`、`mode = if (spec.readOnly) AgentMode.PLAN else definition?.mode`。
- `feature/schedule/selfdev/SelfDevScheduledTaskWorker.kt` 必须有 `runner.runTask(task)`。
- `feature/settings/presentation/component/SettingsScreen.kt` 必须分别调用 `SelfDevScheduledTasksScreen(scheduleViewModel)`、`SelfDevSkillMarketScreen(marketViewModel)`，且有 `section = SettingsSection.SkillMarket` 入口。
- `feature/settings/selfdev/skillmarket/SelfDevSkillMarketRepository.kt` 必须通过 `skillRepository.importZip(` 安装。

若上游覆盖 SettingsScreen/SkillAddSheet/TaskTool/AgentModule 这些接线点，按上述字面量重新接回；技能市场注册表变更后同步复制到 `skills-registry.json` 与 `app/src/main/assets/skills-market/registry.json`，并跑 `python3 scripts/check_skills_registry.py`。

### LspDocumentSession client* 字段可见性（审计 C S5）

**修法**：`clientText` / `clientRevision` / `clientVersion` / `clientOpen`
四个字段加 `@Volatile`。

**为什么**：它们由 `syncMutex` 临界区写入、由 `snapshotFullySynced()` 在
`snapshotLock` 临界区读取——**两把锁不交叉**，`snapshotLock` 无法建立 happens-before。
`scheduleDiagnostics()` 派发的新协程可能在另一线程读到陈旧或半更新的值。

**锚点**：
```bash
grep -B1 "private var client\(Text\|Revision\|Version\|Open\)" \
  app/src/main/java/com/aicode/feature/editor/domain/lsp/LspDocumentSession.kt | grep -c "@Volatile"
# 期望 = 4
```

### MarkdownPreviewViewModel 的 runBlocking（审计 C S4）

**部分修复**：加 `ConcurrentHashMap` 缓存 + `withTimeoutOrNull(8s)`。

**为什么没根治**：`WebViewAssetLoader.PathHandler.handle()` 是同步接口
（返回 `WebResourceResponse?`），无法改成 suspend。完整修法需要自定义
SchemeHandler + 异步预取，属独立排期。

### FileCredentialRepository 混淆存储（审计 C S3）

**只加说明，未改机制**。

容器内 `assets/aicode/git-credential-aicode` 是 shell 脚本，git 通过
`credential.helper` 调它拿明文；shell 无法访问 Android Keystore。
落盘加密必须配套改造凭据交接方式（tmpfs 一次性文件 / App 注入点）。

已在 `encode()` 的 KDoc 写清安全边界：这是混淆不是加密、其余 6 类凭据都走
KeystoreCipher、任何能读到文件的路径都能一行还原、SAF 封堵只是「堵了一个入口没换锁」。
