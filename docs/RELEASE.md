# 发版流程

本文是本仓库的发版 SOP。**它是唯一权威来源**，CLAUDE.md 里只留摘要与指向这里的链接。

## 一、版本号：唯一来源是 Git

`app/build.gradle.kts` 从 git 推导，不要手改：

| 字段 | 来源 | 规则 |
| --- | --- | --- |
| `versionName` | `git describe --tags` | 当前 commit 有 tag → 去掉 `v` 前缀（`v1.0.0-rc1` → `1.0.0-rc1`）；领先 tag N 个提交 → `1.0.0-rc1-dev.N+g<hash>`；无 tag → `1.7.0-dev+<hash>` |
| `versionCode` | `git rev-list --count HEAD` | 每次提交 +1，单调递增 |

推论：

- **提交数就是 versionCode**。任何改写历史（rebase / squash / force push）都会让它变小，导致新包装不上旧包。
- **CI 不能浅克隆**。`actions/checkout` 必须 `fetch-depth: 0`，否则 `rev-list --count` 得到 1。
- 同一 commit 上打 rc 与正式 tag，versionCode 相等，这是允许的。

### 日期不进 tag

写进 tag 的预发布段会参与 SemVer 比较，`1.0.0-rc1@2026.12.4` 这种格式还会让 `git describe` 与比较器都要特殊处理。**日期由 `CHANGELOG.md` 的版本标题承载**，资产名与 Release 标题从那里读：

```
tag          v1.0.0-rc1
versionName  1.0.0-rc1
CHANGELOG    ## v1.0.0-rc1 — 2026-12-04
资产名        AiGo-arm64-1.0.0-rc1-vc1403-20261204.apk
Release 标题  AiGo v1.0.0-rc1 — 2026-12-04
```

### 本仓库的 tag 从头开始

上游 AiCode 的 tag（`v1.14.0-rc5` 等）指向的是上游历史，会让 `git describe` 返回与本仓版本体系不符的值。**本项目发布版本线从 `v1.0.0-rc1` 起算**。不要批量删除本地 tag：先逐个确认标签来源、对象、是否已发布及是否有未推送用途。若旧的本地同名标签挡住一个尚不存在于远端的新发布 tag，须先保留 tag object 并创建可恢复备份 ref，再按维护者明确批准释放名称；禁止强制移动/覆盖已有标签。fork 关系与 tag ref 相互独立，但删除 tag 会影响本地 `git describe` 与对账。

### RC 与正式版的更新日记核对

每个 RC 章节记录相对上一已发布版本的用户可见增量，已发布的 RC 历史保留。正式版新增独立 `vX.Y.Z` 章节，以最终正式代码为准，从上一正式版基线核对所有功能：同一功能多次变化时只写最终行为，合并重复项，删去已撤销或未进入正式包的条目，排除测试、CI、构建和 merge 噪声。保留用户可感知的跨 RC 累计价值，上游同步条目列出来源 commit。不要机械拼接 RC 正文，也不要照抄未经核验的自动提交清单。

发布 RC 前先推送待验收代码到 `main`，不触发 Android Release；按明确版本名构建正式签名测试 APK，覆盖安装并完成真机验收。验收通过后确认发布代码与验收 APK 对应的提交一致，再手动触发 Release workflow。若验收后改了代码，重新测试、构建和安装对应包后再发布。

### 更新日记与 versionCode 绑定（2026-12-20 起）

- **已发布章节冻结**：每个版本只写「上一已发布版本之后新增」的用户可见改动；发版后不再往该版本章节追加后续提交，新改动写在 `CHANGELOG.md` 顶部的下一版本草稿章节（无锚点）。
- **版本码锚点**：已发布版本标题下一行写 `<!-- aigo-release-vc:N -->`（N 为该 release tag 提交的 versionCode）；未发布草稿不写。注释被 `parse-changelog.py` 剔除，不影响 Release 正文。
- **历史基线必须同步**：`scripts/release_version_codes.json` 必须包含 CHANGELOG 中除顶部草稿/候选外的每个历史版本；新版本移到下一版本下面时，先把它的实际 Release vc 加入基线再提交。门禁会同时拦截历史章节缺锚点和“有锚点但没进基线”，不再依赖记忆补登记。
- **按 vc 显示**：关于页「更新内容」顶部优先展示未发布草稿章节（如 rc3），其后保留按 versionCode 过滤的已发布历史章节（rc2、rc1 等，供「更多更新日记」展开）；已发版 rc2 不再被当成顶部草稿，历史章节缺锚点时不会继承当前 APK 的 versionCode。
- **发布 vc 防重门禁**：`scripts/release_version_codes.json` 保存已发布 Release 资产核实过的 versionCode 基线；`scripts/check_changelog_release_vcs.py` 强制检查所有历史章节存在唯一锚点、历史章节全部进入基线、锚点值与基线一致、不同提交不重复使用 vc；顶部未打 tag 的候选章节若带锚点必须等于当前 `git rev-list --count HEAD`，顶部已是带 tag 的已发布版本时锚点必须等于该 tag 提交数。同一提交上的 RC/正式 tag 可共用 vc。新增版本必须先计算最终提交数、写入锚点，再提交；不能先用旧 vc 出包后补锚点。
- **打包过滤**：`syncChangelog` 只剥离条目行尾的普通证据注释，必须保留 `aigo-release-vc` 锚点（否则内置资产丢失发布状态，已发版章节会被当草稿展示）；`check_release_metadata.py` 已加静态校验。
- **删旧重新发新**：同一版本名重发时更新该章节正文与 `aigo-release-vc` 为新 vc；旧安装包的更新日记是构建时内嵌快照，不受影响；新包内嵌新内容。更新检查同时比较 release 正文的 `<!-- aigo-versionCode:N -->`（Atom 兜底比较资产名 `-vcN-`），同版本号但更高 vc 仍会提示更新。
- **更新日记反向覆盖与提交尾注门禁**：`scripts/check_changelog_coverage.py` 检查基线到当前版本新增的生产文件是否被条目证据符号覆盖，新增 `@Composable` 文件必须归入 `### 新增`（或在 `scripts/changelog_coverage_waivers.json` 按版本登记原因）；同时要求基线 `scripts/changelog_coverage_baseline.json` 之后触碰 `app/src/main` 的提交带 `Changelog: 新增|改进|优化|修复|变更|取消|无` 尾注，`无` 必须附 `Changelog-Reason`。该检查已接入 `run_quality_gate.py`，不能只靠发版前回忆补条目。
- **自动变更台账与同功能协调**：改 `app/src/main` 后先 `git add`，在提交前执行 `python3 scripts/changelog_record.py --staged --category <分类> --summary <摘要> [--feature-id <稳定 ID>]`，把 `scripts/changelog_ledger.jsonl` 一并提交；脚本自动采集文件、符号、字符串和源码树哈希，并按文件/符号重合自动归并到已有 Feature-ID。同一功能反复修改/优化/修复沿用同一 `Feature-ID`；取消用 `Changelog: 取消` 并指定同一 `Feature-ID`，对账时保留历史但从当前版本建议中剔除。提交后可用 `python3 scripts/changelog_record.py --commits` 补齐，用 `--reconcile` 查看归并摘要。`scripts/check_changelog_ledger.py` 已接入门禁：基线后每个触碰 `app/src/main` 的提交必须有匹配台账记录，分类合法，且不同 active Feature-ID 共享证据符号会被判为未协调冲突。

### 技能市场自动目录（2026-12-20 起）

- 自动精选约 40 个条目和自动热门（最多 20 条、14 天 TTL）由 CI 脚本发现、校验、评分与类别配额生成，无人工审核；初始快照随仓库进入 `skills-registry.json` 与内置 asset。
- 工作流每 6 小时将 `skills-registry.json`、`skills-hot.json`、`skills-trends.json` 原子更新到专用 `skills-data` 分支，不提交 `main`，避免数据更新推高 `git rev-list --count HEAD` 版本码。
- App 只在每天首次进入主界面时后台条件拉取两个目录 JSON（失败退避，支持手动刷新与缓存回退）；已安装条目按安装 SHA-256 与目录比较提示更新。
- 数据分支更新无需重新出包；内置 40 条快照用于首次启动/离线兜底，最新 40 条位于 `skills-data:skills-registry.json` 并由自动精选来源标签读取。
- 在线技能搜索与在线安装不写入精选注册表；搜索结果按来源标注「在线 · 未审核」，安装记录保留来源快照，可卸载且支持重启后展示。

## 二、首次发版的一次性准备

### 1. 生成自己的 keystore

**必须自己生成，不要用上游的**——签名不同，包无法覆盖安装，这也是安全底线。

```bash
cd app
keytool -genkeypair -v \
  -keystore aigo.jks \
  -alias aigo \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass '<你的口令>' -keypass '<你的口令>' \
  -dname "CN=AiGo, OU=AiGo, O=AiGo, L=, ST=, C=CN"
```

`*.jks` 已在 `.gitignore` 里，不会误提交。**务必备份到仓库之外**（丢了只能换包名或让用户卸载重装）。

核验生成结果：

```bash
keytool -list -v -keystore app/aigo.jks -storepass '<你的口令>' | grep -E "Alias|Valid|Signature algorithm"
```

### 2. 配置 GitHub Secrets

仓库 `Settings → Secrets and variables → Actions → New repository secret`，添加 4 个：

| Secret | 值 |
| --- | --- |
| `AIGO_KEYSTORE_BASE64` | `base64 -w 0 app/aigo.jks` 的输出（**单行，不能带换行**） |
| `AIGO_KEYSTORE_PASSWORD` | keystore 口令 |
| `AIGO_KEY_ALIAS` | `aigo` |
| `AIGO_KEY_PASSWORD` | key 口令 |

生成 base64：

```bash
base64 -w 0 app/aigo.jks > /tmp/aigo-ks.b64
wc -c /tmp/aigo-ks.b64    # 确认是单行
# 复制内容粘贴到 Secret，注意不要带换行
```

workflow 会把 base64 还原到 `app/aigo.jks` 并生成 `app/keystore.properties`，与 `build.gradle.kts` 期望一致。

若 Secret 名称沿用上游（`AICODE_*`），改 workflow 里的四个引用即可；本仓库已统一为 `AIGO_*`。

### 3. 无用的 workflow 建议禁用

上游自带的以下 workflow 对本 fork 无意义（**不要删文件**，删了会与上游冲突，在 Actions 页面逐个 **Disable**）：

| workflow | 处理 | 原因 |
| --- | --- | --- |
| `ci.yml` | 保留 | push 到 main 时编译 + 门禁 |
| `beta.yml` | 保留 | 每次 push 产出可测包 |
| `android-release.yml` | 保留 | 发版主路径 |
| `docs-deploy.yml` | **保留并改写** | 已从 Vercel 改为 GitHub Pages，部署本项目自己的文档站（见上一节） |
| `sync-gitcode.yml` | 禁用 | 同步到 GitCode 镜像 |
| `sync-container-images.yml` | 禁用 | 每日抓容器镜像清单写 data 分支 |
| `sync-models.yml` | 禁用 | 每日同步模型清单 |

禁用副作用：`app/src/main/assets/container-images.json` 不再自动刷新。需要更新时手动跑：

```bash
python3 scripts/sync-container-images.py --out app/src/main/assets/container-images.json
```

## 二·五、文档站（GitHub Pages）

站点地址：`https://steveneng2020.github.io/AiGo/`

push `main` 时由 `.github/workflows/docs-deploy.yml` 自动构建并发布，不跟 tag 走。

**一次性前置**：仓库 `Settings → Pages → Build and deployment → Source` 选 **GitHub Actions**。
选错了会让 deploy 步骤报 `Get Pages site failed`。

**关键约束**：Pages 项目站点发布在 `/<repo>/` 子路径下，VitePress 必须知道这个前缀，
否则产物里的 `/assets/...` 会解析到域名根而全量 404。CI 通过 `DOCS_BASE=/<repo>/` 注入，
`docs-site/.vitepress/config.ts` 的 `base: docsBase` 消费它。**不要删这一行。**

本地验证（无法完整构建时至少确认配置）：

```bash
cd docs-site && npm ci
DOCS_BASE=/AiGo/ npm run build   # 产物在 .vitepress/dist
npm run preview                  # 本地预览
```

已移除上游的两项 Vercel 专用内容：

| 文件 | 处理 | 原因 |
| --- | --- | --- |
| `docs-site/vercel.json` | 删除 | Vercel 平台配置，Pages 不读 |
| `docs-site/api/download.js` | 删除 | Vercel Serverless 函数，Pages 无此能力；首页「下载 APK」已直接指向 Releases |
| `@vercel/analytics` | 移除依赖与 `inject()` 调用 | 只在 Vercel 生效；且隐私政策写明「不内置统计、埋点、广告」，网页端应一致 |

## 三、日常发版

### 本地迭代：一次编译并验证 Universal Release（不发布）

仅适用于已配置 AiGo 正式签名的 Android PRoot 本机，需 Python 3.11+、JDK 17、Android SDK 36、Build Tools 35.0.0、完整 Git 历史及离线依赖。按长任务规范先派监督者、登记任务，结束时按结果闭环。

```bash
# 端到端：并行静态门禁 + fast_release + 构建后新鲜度复核 + 自动归档（统一安装包目录）
python3 scripts/release_pipeline.py 1.0.0-rcX --summary "主要更新摘要"
# 仅构建与验包（不归档、不跑门禁），传入不带 v 的目标版本名
python3 scripts/fast_release.py 1.0.0-rcX
# 性能验收：先在同一目录建库，再实际修改业务 Kotlin 代码后执行
python3 scripts/fast_release.py 1.0.0-rcX --benchmark
```

- 同一次 Gradle 调用执行 `:app:compileUniversalReleaseUnitTestKotlin` 和 `:app:assembleUniversalRelease`，复用 Release 主编译。**只编译单测源码，不执行单测**；不替代下方发版前置检查、Debug 测试或 CI。
- 仅本入口启用 Kotlin Build Tools API。保留 `app/build`、`.gradle`，不要在迭代间 `clean`；切回普通 Gradle 入口即回退，之后可能要重建增量历史。不要与其他 Gradle 构建并发，锁只在本脚本实例间有效。
- 静态门禁 32 项由 `run_quality_gate.py` 4 路并行执行（实测约 47 秒，原串行约 120 秒）；`release_pipeline.py` 让静态门禁与 Release 构建并行，构建结束再单独复核 `check_stale_build_artifacts.py` 并归档。不要为出包额外编译 Debug 变体：新鲜度检查只查最近构建的变体，多编译一个变体会白耗 1–3 分钟。
- 按当前 Kotlin 2.2.21 验证。KSP/Hilt 聚合可能扩大重编范围，R8 仍处理整个应用。变更公共 API、注解、插件版本或大量资源时，应重新看任务报告，不能按局部改码耗时外推。增量编译与全量编译的 Compose 字节码可能不同；发布前仍需执行完整门禁和功能验收，不以包名、版本号相同替代验收。
- 脚本检查签名有效性及正式证书指纹、包名和版本、两套容器镜像及原生库、R8 mapping 标识、构建前后 HEAD 和工作树快照。输出 APK 路径和 SHA-256；`release_pipeline.py` 按 `AiGo-universal-<版本>-vc<编号>-<日期>-<摘要>.apk` 统一复制到 `/storage/emulated/0/Download/AiGo/AiGo开发/安装包`（容器内对应 `~/workspace/安装包`），已存在同内容目标则复用、内容不同则拒绝覆盖。`build-output/` 不作为 APK 归档目录。正式证书若轮换，须独立核实并更新脚本内的公开指纹。
- 30 分钟是 `fast_release.py`：**已有增量历史、局部改码**的上限，不是冷启动保证；本机端到端目标 **10 分钟以内**（热增量缓存下，静态门禁并行于构建，R8 仍为最慢单任务约 5–6 分钟）。达到 1800 秒仍完成验包，但报告超时并返回 2。`--benchmark` 禁用 Gradle 任务输出缓存，不清除 Kotlin 增量历史；主编译、R8、打包任一未实跑就拒绝该样本。结合实际源码差异和 `build/reports/profile/`、`build/reports/kotlin-build/` 复核，不能把无改动构建当作成绩。

### 为什么要手动触发而不是 push tag

**本仓库是 fork。GitHub 对 fork 仓库的 push（含 tag push）事件不启动 workflow**，这是平台行为，无法用仓库设置绕过（除非脱离 fork 网络，那会破坏与上游的血缘）。

所以发版主路径是 `workflow_dispatch` 手动触发，**由 CI 自己创建 tag 与 Release**。

### 步骤

```bash
# 1. 工作区干净、与远端一致
git status --short
git fetch origin && git rev-list --left-right --count origin/main...HEAD

# 2. 拉最新远端 tag（首版之后需要）；同名对象冲突时先停止核对，勿用强制更新
git fetch --tags origin

# 3. 核对发布 tag 是否已存在以及对象是否一致
git show-ref --tags
# 不要批量删除或移动本地 tag；遗留 tag 必须先备份对象/ref 并取得明确批准

# 4. 静态门禁、Debug 编译和单测分别执行；有 Robolectric 环境守卫 skip 时，须由标准 Linux CI 实际运行
PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py
sh gradlew :app:compileUniversalDebugKotlin --offline --no-daemon
sh gradlew :app:testUniversalDebugUnitTest --offline --no-daemon

# 5. CHANGELOG 必须已写好本版条目
PYTHONPATH=.venv-gate/lib python3 scripts/parse-changelog.py --markdown-for v1.0.0-rc1 | head -20

# 6. 确认工作树干净、纳入范围逐文件审查、测试通过后再推送（共享状态操作）
git push origin main
```

### 本地装机暂存

容器不能直接写入宿主安装路径，统一用脚本验证并暂存，再由 Root 复制到 `/data/local/tmp`：

```bash
python3 scripts/stage_apk.py app/build/outputs/apk/armsolo/release/app-armsolo-release.apk \
  --expected-version-code "$(git rev-list --count HEAD)"
# 脚本会校验包名、versionCode/versionName、大小、SHA-256、签名证书，
# 拒绝 FUSE 媒体路径，写入 ~/.aicode/apk-staging 和同名 .json manifest，
# 并打印下一步 Root：cp <stagedApk> /data/local/tmp/<name>
```

本地出包入口（`fast_release.py` / `local_fast_pipeline.py`）会先执行
`scripts/check_release_preflight.py`，确认仓库根目录、完整 HEAD、非浅克隆、空白错误与 upstream 祖先关系。

### 触发发版

容器内没有 `gh` CLI，用 API：

```bash
TOKEN=$(printf 'protocol=https\nhost=github.com\n\n' \
  | /root/.aicode/git-credential-aicode get | sed -n 's/^password=//p')

curl -s -o /dev/null -w "HTTP %{http_code}\n" -X POST \
  -H "Authorization: Bearer $TOKEN" \
  -H "Accept: application/vnd.github+json" \
  -H "X-GitHub-Api-Version: 2022-11-28" \
  https://api.github.com/repos/steveneng2020/AiGo/actions/workflows/android-release.yml/dispatches \
  -d '{"ref":"main","inputs":{"release_tag":"v1.0.0-rc1","prerelease":"true","flavors":"all"}}'
# 期望 HTTP 204
```

| 输入 | 值 | 说明 |
| --- | --- | --- |
| `release_tag` | `v1.0.0-rc1` | 须与 `CHANGELOG.md` 的版本标题**完全一致**（CI 会校验） |
| `prerelease` | `true` | RC 用 true；正式版 false（带 `-rc1` 后缀时也会自动判定） |
| `flavors` | `all` | 三包全出；只出真机包用 `arm64` |
| `replace_existing` | `false` | 重发同版本时才设 true |
| `publish_at` | 空 / `2027-01-01T00:00:00+08:00` | 可选定时发布：verify/build 照常先跑，release job 等到该时间再建 tag 与 Release；必须带时区，距触发不能超过 4 小时 |

### 定点发布（如 2027-01-01 00:00:00）

`publish_at` 用于「日期必须落在 00:00」的发布：提前触发 workflow，让它先完成 verify/build，release job 在最后一步等待到目标时间再创建 tag 与 Release。

- `publish_at` 示例：`2027-01-01T00:00:00+08:00`（必须带时区；`Z` 也可）
- 触发时机：建议目标时间前 15～25 分钟触发；workflow 会立即跑 verify 与三架构构建，release job 等目标时间后再执行发布步骤
- CHANGELOG 顶部正式版的日期可以为**目标发布日**（门禁仅在 `AIGO_SCHEDULED_PUBLISH_AT` 与顶部日期一致且在 24 小时窗口内时允许）
- 限制：release job 若在目标时间后超过 15 分钟才开始会拒绝继续；GitHub runner 调度与 `softprops/action-gh-release` 本身仍有数秒抖动，因此只能保证「不早于目标时间、尽量贴近 00:00:00」，不能承诺精确到毫秒级

触发示例（正式版）：

```bash
curl -s -o /dev/null -w "HTTP %{http_code}\n" -X POST \
  -H "Authorization: Bearer $TOKEN" \
  -H "Accept: application/vnd.github+json" \
  -H "X-GitHub-Api-Version: 2022-11-28" \
  https://api.github.com/repos/steveneng2020/AiGo/actions/workflows/android-release.yml/dispatches \
  -d '{"ref":"main","inputs":{"release_tag":"v1.0.2","prerelease":"false","flavors":"all","publish_at":"2027-01-01T00:00:00+08:00"}}'
```

本地推送带 `2027-01-01` 日期的发布材料时需设置同一环境变量：

```bash
AIGO_SCHEDULED_PUBLISH_AT='2027-01-01T00:00:00+08:00' AIGO_GATE_FAST=1 git push origin main
```

### 流水线结构

```
verify ──► build (matrix × 3) ──► release
```

| job | 内容 |
| --- | --- |
| `verify` | versionCode 单调校验、门禁全套、单元测试 |
| `build` | matrix 并行三个 flavor：`armsolo` / `x86solo` / `universal` |
| `release` | 汇总三个 artifact，建 tag 与 Release，正文从 `CHANGELOG.md` 读取 |

**`verify` 里的门禁与单测是硬门槛。** 任一项失败，三个 APK 都建好了也出不了 Release。

CI 的 `Fetch upstream provenance history` 把上游最新历史放进 `upstream-provenance/main` 供更新日记来源校验，并把 `upstream/main` 指向 `upstream_merge_plan.json` 中已审核的 `reviewed_upstream` 供祖先与自研成块门禁对照，不把未评估的新上游 tip 当作发版基线；上游同步仍由本地显式评估后做真实 merge。

### 发布后把 tag 拉到本地

tag 由 CI 建在远端，本地从不自动拉取，所以 App 的 Git 页起初看不到新版本标签——那行提交是对的，只是缺 tag 徽标。发布成功后补一步：

```bash
# 只拉本次标签，不碰历史同名 tag（上游同名但指向不同的 tag 会让整批 fetch 被拒）
git fetch origin '+refs/tags/vX.Y.Z-rcN:refs/tags/vX.Y.Z-rcN' --no-tags
```

App 的 Git 页刷新时也会自动拉「远端有、本地没有」的标签（跳过同名不同指向的），所以只是不想等的话，直接点刷新即可。

### 产物

| 产物 | 内容 | 适用 |
| --- | --- | --- |
| `AiGo-arm64-<ver>-vc<N>-<date>.apk` | 仅 arm64-v8a | 绝大多数真机 |
| `AiGo-x86_64-<ver>-vc<N>-<date>.apk` | 仅 x86_64 | 模拟器 / Chromebook |
| `AiGo-universal-<ver>-vc<N>-<date>.apk` | 两套镜像 | 不确定架构时用，体积最大 |
| `AiGo-universal-<ver>-mapping.txt.gz` | R8 混淆映射 | 排查崩溃栈 |

## 四、发版后归档

下载 arm64 包到 `~/workspace/安装包/`（宿主路径 `/storage/emulated/0/Download/AiGo/AiGo开发/安装包`），并按以下名字保存：

```
AiGo-<abi>-<versionName>-vc<versionCode>-<YYYYMMDD>-<主要更新>.apk
例：AiGo-arm64-1.0.0-rc1-vc1403-20261204-可切换的六套应用图标.apk
```

主要更新取 `CHANGELOG.md` 该版本首条要点的短标题，去掉空格以便文件名可读；`<abi>` 用 `arm64` / `x86_64` / `universal`。

`<YYYYMMDD>`：根目录正式/RC 归档取 `CHANGELOG.md` 对应版本的发布日期并必须带主要更新摘要；dev 测试包放 `开发测试/`，日期取实际构建/归档当天（Asia/Shanghai）。

**开发测试包**统一放在 `安装包/开发测试/`，文件名使用 `dev-` 前缀区分，例如：

```
dev-AiGo-arm64-1.0.3-rc1-vc2217-20270101-定时任务启动恢复与更新检查.apk
```

dev 测试包必须内置当前最新 `CHANGELOG.md`（关于页可核对本次更新内容与缺口）：先提交 `CHANGELOG.md` 对应版本条目，再构建并按 `dev-` 前缀归档。门禁 `dev apk changelog` 会校验：只保留 1 个最新 dev 包、`dev-` 前缀、文件名版本/versionCode/日期与 APK 一致、不复用已发布 tag、内置 `assets/CHANGELOG.md` 与当前一致且含对应版本标题、versionCode 对应当前 HEAD 且工作树干净。根目录归档完整性由 `archive inventory` 门禁检查（每个发布 tag 一份，豁免写在 `scripts/archive_inventory_exemptions.json` 并写原因）。

**同 RC 更新日记只增不减**：门禁 `changelog append-only growth` 比较当前 CHANGELOG 与上一提交，要求历史版本/同版本章节里的 `- **标题**` 条目全部保留，保证最新 dev 测试包包含前面测试包的全部更新内容。确需删除某条时，在同版本章节写显式说明：

```markdown
<!-- aigo-changelog-removed: 旧标题 | 删除原因 -->
```

标题与原因均不能为空；该注释会被 `syncChangelog` 过滤，不会显示给用户。

**命名约定的唯一真源是 `/storage/emulated/0/Download/AiGo/AiGo开发/安装包` 的实际文件名**（容器内为 `~/workspace/安装包/`）——`check_pushed_apk.py` 与 CI 的
APK 身份核对都读 APK 内建字段（`aapt2 dump badging`），不依赖文件名。
文件名只为人读方便，不参与校验。

> 2026-12-08 审计 D 指出：此处曾写 `AiGo-arm64-v8a-<版本>-release-<摘要>-<日期>.apk`，
> 而 CI 产出是 `AiGo-<abi>-<versionName>-vc<VC>-<日期>.apk`，实际归档又是第三种。
> 三套规则并存，文档那一套从 rc1 起就已与现实脱节。现已统一为上述规则。
> 2026-12-11 补充：归档名须带主要更新与日期（用户要求），门禁正则接受尾部摘要段。

核验（不要相信命令行参数，直接读 APK）：

```bash
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging <apk> | head -1     # versionCode / versionName
$ANDROID_HOME/build-tools/35.0.0/apksigner verify --print-certs <apk>   # 应为 CN=AiGo
```

按 Release 真实发布时间回填 mtime，否则文件管理器按时间排序会乱：

```bash
touch -d "2026-12-15 12:00:00" "AiGo-arm64-1.0.0-rc4-vc1668-20261215-聊天细节与插件管理.apk"
```

## 五、发版前必查

| 项 | 检查方式 |
| --- | --- |
| versionCode 是否递增 | `git rev-list --count HEAD`，与上个 tag 的提交数比较 |
| applicationId 仍是 `com.aigo` | `rg -n 'applicationId' app/build.gradle.kts` |
| 迁移编号连续且未篡改已发布迁移 | `python3 scripts/check_migrations.py` |
| 中英 strings 都有新文案 | 新增 `R.string.xxx` 时搜两份 `strings.xml` |
| 更新检查地址指向本仓库 | `rg -n 'jieapi/AiCode' app/src/main/java/com/aicode/feature/settings/data/remote/UpdateCheckService.kt` 应只出现在注释里 |
| CHANGELOG 有本版条目且条目带实现标识符 | `run_quality_gate.py` 的 `changelog claims` 项 |
| 新增生产文件/UI 与提交声明未漏更新日记 | `run_quality_gate.py` 的 `changelog coverage` 项 |
| NOTICE 修改声明已更新 | 新增显著改动时补一条 |

## 六、常见失败

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `versionCode 回退` | 历史被改写（rebase/squash） | 不要改写历史；在旧 tag 之上重新线性推进 |
| release 变 unsigned | 4 个 Secret 缺任一个 | 补齐 Secrets |
| `Keystore was tampered with` | base64 带换行或口令错 | 重新生成 base64（`-w 0`），核对口令 |
| 构建 OOM | runner 内存不足 | `gradle.properties` 已按 16 GB runner 调优，别调低 |
| `Verify` job 红在单元测试 | 改行为漏改测试断言 | 本地先跑 `run_quality_gate.py --tests`；改断言而非删测试 |
| `Verify` job 红在 `changelog claims` | 自研条目没写在 diff 里能找到的实现标识符 | 给条目加 `（类名或函数名）`，或删掉没做的条目 |
| `versionName` 变成 `1.0.0-rc1-dev.N+<hash>` | 构建时仓库里没有该 tag（tag 由 CI 后建） | 正常现象，`build` job 已显式传 `-PversionNameOverride`，检查是否被删 |
| `Release` job 报 tag 或 Release 已存在 | 重发时忘了启用替换 | 用 `replace_existing=true` 重新触发 |
| Actions 未触发 | workflow 被禁用 / fork 的 tag push 不触发 | Actions 页面确认启用；用 `workflow_dispatch` |

## 七、重发同版本

**只改 `CHANGELOG.md` 不够**——那只改仓库文件，已发布的 Release 页面不会自动更新。

```bash
# 1. 先推代码（改动必须先上去，否则重发的包还是旧的）
git push origin main

# 2. 用 replace_existing=true 重新触发 workflow（release job 会先删旧 Release 与 tag）
```

CI 的 `Remove existing release and tag for explicit replacement` 步骤会处理删除，**不要手动删 tag 再 push**——`pre-push` 钩子会阻止删除发布 tag。

**删之前确认**：代码已推送、门禁通过、单测过了。中途失败会留下「tag 存在但无 Release」的半成品，再跑一次替换流程即可。

## 八、签名长期管理

- keystore 与口令离线备份至少一份（丢了只能换包名或让用户卸载重装）。
- 不要提交 keystore 到任何仓库，也不要贴进 AI 对话。
- 换机器后把 `app/aigo.jks` 放回原位即可本地出正式包。

## 九、包名变更的历史包袱

`v1.0.0-rc1` 把 applicationId 从 `com.aicode` 改成了 `com.aigo`，因此：

- **不能覆盖安装上游 AiCode**，用户需先卸载旧版。
- 卸载会清掉本地数据（会话、供应商配置、已下载的容器镜像）。
- 若将来再用别的包名，同样需要在 CHANGELOG 的「优化」类里明确写出来，并考虑加数据迁移。

## 十、门禁清单

`scripts/run_quality_gate.py` 是统一入口。**检查项以代码为单一来源**，不在此手写：

```bash
PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py --list
```

输出当前实际执行的检查项（Markdown 表格）。

> 文档不再逐项列清单，统一引用 `--list`；门禁项数以 `python3 scripts/run_quality_gate.py --list` 为准（当前 29 项）。

几项容易被问到具体行为的：

| 检查 | 何时会红 |
| --- | --- |
| 自研接线 | 自研功能的 CompositionLocal / 回调片段从关键文件里消失 |
| 默认值参数契约 | 新增「行为关闭型」默认参数的漏传（编译不报错但功能静默失效） |
| 文档交叉引用 | 文档相对链接指向不存在的文件（含仓库根 README 的 `](LICENSE)` 等） |
| 产物新鲜度 | 编译产物旧于源码；CI 环境自动跳过（干净检出无历史产物） |

未移植的三项及原因见 `scripts/run_quality_gate.py` 文件头注释。
