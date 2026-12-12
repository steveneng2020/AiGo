# 自研功能独立成块审计

## 基线与门禁口径

本审计以 `1d8b46ff`（本轮开始时的 AiGo `origin/main`）与 `b9b7028f`（已核对的上游 `main`）为参考。默认 `scripts/check_selfdev_placement.py` 是提交门禁：只针对上游 90 天内活跃至少 10 次、且本地差异超过 30 行的上游既有文件，要求新增命中在提交中说明 `SelfDev-Placement`，或保留已审查的豁免计划。豁免基线仍为原有 37 项，没有为本轮审计增加豁免。

```bash
python3 scripts/check_selfdev_placement.py --audit --upstream-ref b9b7028f
python3 scripts/check_selfdev_placement.py --audit --upstream-ref b9b7028f --format json
python3 -m unittest scripts.test_check_selfdev_placement
```

`--audit` 是只读全量差异视图，不影响默认门禁。它呈现指定上游引用与当前工作树之间所有受控文件的差异，包括低频、小差异、二进制文件、豁免基线和本地新增文件。使用提交哈希固定引用可复现结果；活跃时间窗口默认从该引用的提交日期倒推 90 天，也可用 `--since YYYY-MM-DD` 固定起点。未跟踪新文件尚未进入 Git diff，所以需先暂存，或由其他直接读取工作树的检查覆盖。

## 分类结论

基于基线快照的审计曾得到 571 条路径（其中 569 条为 tracked diff）、37 项既有豁免和 10 项基线外高频大差异。该 10 项是审计对象，不是新豁免；各自应按下表分类，后续逐项处理。审核时注意：

- `plugins/sdk/types/host.d.ts`、`plugins/sdk/types/aicode.d.ts`：主要为未移植的上游运行时注册供应商定义差异，不等同自研遗漏。
- `PluginStoreSection.kt`：重要差异为移除已决定不移植的商店热榜，不要为了搬迁而重写整页。
- `PluginManifestParser.kt`：解析器与 manifest/schema 强耦合，入口本身已是边界；只有后续 provider 解析可明确独立时再抽取。
- `OpenAIAdapter.kt`：供应商 URL 路由与兼容字段属于 adapter 接线职责，优先将可纯测策略独立，而非重构整个适配器。
- `SystemPromptProvider.kt`、`AgentModule.kt`：提示词组装与依赖注册分别是宿主接线点，保持差异小且有断言。
- `MessageBubbles.kt`：保留说明行、附件和确认文案的布局组合；气泡主体和策略应保持独立模块。
- `AIAgentViewModel.kt`：会话统计查询聚合在本轮已抽到 `SessionStatsStateHolder`；交接状态和 UI API 仍留薄编排接线。
- `SettingsScreen.kt`：聚合入口可保留组合接线；新增设置模块应优先独立文件。
- 本地新增文件视为独立成块，但仍须检查调用方是否真的接线。

本轮新增或补强的独立组件：`SelfDevMemoryChip`、`SelfDevContextUsageButton`（含弹层）、`SessionStatsStateHolder`。其生产调用由 `check_self_developed_wiring.py` 与 `SelfDevelopedWiringTest` 锁定。编辑器快捷栏独立分组/呈现文件属于功能自身边界，不应误列成上游高频宿主混入。

## 本轮需要特别关注

强制插话属于高风险生命周期流程。策略文件若存在但未从 `AgentRunManager` 的生产路径调用，就不是有效拆分。必须保留：插话优先于普通排队、旧轮部分回复先持久化、附件/图片/模型请求上下文完整、插话消息只落库一次、取消或启动失败不吞消息。完成后给策略真实接线添加门禁和行为测试。

Checkpoint 上限为 8 MiB；快照必须保持原始文件字节，不能把任意字节静默解码成 UTF-8 再写回。OpenAI Chat Completions 的请求转换缓冲上限为 16 MiB，该限制只覆盖注册了专用 converter 的 Chat Completions 请求，不应宣传为所有端点/全局上限。

## 范围限制

审计视图不能证明功能正确，也不自动替代逐项评估。默认门禁维持原阈值和豁免数，不扩大宽泛豁免、不以 `audit_only` 标记豁免文件。上游合并仍须先完成依赖评估、品牌/迁移号核对和相应测试，再考虑用 `git merge -s ours` 记录已审定基线。
