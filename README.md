<p align="center">
  <img src="docs/icon.webp" width="112" alt="AiGo" />
  <h1 align="center">AiGo</h1>
  <p align="center">
    Android 上的通用 AI Coding Agent · Linux 开发环境 · 支持本地与远程 SSH
    <br />
    <a href="README.md">中文</a> · <a href="README.en.md">English</a>
  </p>
</p>

> [!IMPORTANT]
> **AiGo 是基于 AiCode 的二次开发版（非官方），遵循 GPL-3.0 开源。**
>
> - **本项目**：[github.com/steveneng2020/AiGo](https://github.com/steveneng2020/AiGo)
> - **源自**：[jieapi/AiCode](https://github.com/jieapi/AiCode)，遵循同一协议
> - **许可证**：[GPL-3.0](LICENSE)，改动同样开源
> - **包名**：`com.aigo`（与 AiCode 的 `com.aicode` 不同，可同机共存）
>
> 主要特色：专家模式与子代理协作、技能市场与定时任务、后台虚拟屏与手机深度能力、六类子代理、六套可切换图标、权限健康自检。

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg" alt="License GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Platform-Android-green.svg" alt="Android Platform" />
  <a href="https://github.com/steveneng2020/AiGo/releases"><img src="https://img.shields.io/github/v/release/steveneng2020/AiGo?display_name=tag&include_prereleases" alt="Latest Release" /></a>
</p>

<p align="center">
  <table>
    <tr>
      <td align="center"><img src="docs/screenshots/home.png" alt="AiGo 主页 - AI 对话界面，支持代码生成与 Markdown 渲染" width="270"/></td>
      <td align="center"><img src="docs/screenshots/git.png" alt="AiGo Git 集成 - 可视化提交记录与分支管理" width="270"/></td>
    </tr>
    <tr>
      <td align="center">主页 · AI 对话</td>
      <td align="center">Git · 提交历史</td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/container.png" alt="AiGo 容器设置 - 容器镜像管理" width="270"/></td>
      <td align="center"><img src="docs/screenshots/models.png" alt="AiGo 模型列表 - 多供应商模型管理" width="270"/></td>
    </tr>
    <tr>
      <td align="center">容器 · 镜像管理</td>
      <td align="center">模型 · 列表配置</td>
    </tr>
  </table>
</p>

---

## 简介

AiGo 是运行在 Android 上的通用 AI Coding Agent，把一套完整的 Linux 开发环境装进手机：内置 Alpine Linux 容器与终端，AI Agent 能读写文件、执行 Shell 命令、运行构建工具，写代码、调试到构建都在手机本地完成；也可改用远程 SSH 服务器作为执行后端，把手机变成远程项目的移动工作站。

上手无需任何准备：装上 App、在「AI 供应商」配好模型即可直接开发，不用电脑，也不用自己搭建环境。AiGo 不内置模型、不绑定供应商，支持 OpenAI / Anthropic / Gemini 三类协议与自定义供应商，模型、密钥与端点都由你自行配置。

## 赞助商

| 图标 | 描述 |
|------|------|
| <img src="https://www.rainyun.com/favicon.ico" width="24" alt="RainYun" /> | **[雨云](https://www.rainyun.com/logins_)** — 本项目服务器赞助商，国产云服务商；旗下 AI 大模型网关统一兼容 OpenAI 协议接口，零改造接入主流大模型，专业版企业级稳定与零数据保留（ZDR）保障，按实际 Token 用量计费，注册送 5 元（需实名）；另主营云服务器、游戏云（Minecraft 等一键开服）、裸金属物理机与对象存储 |
| <img src="https://net.arsn.cn/favicon.png" width="24" alt="FlowLoss" /> | **[FlowLoss](https://net.arsn.cn/)** — 网络面板，提供流量消耗、网速测试、多地 IP 查询和实时延迟检测，帮助掌握网络连接质量与访问状态 |

## 广告

| 图标 | 描述 |
|------|------|
| <img src="https://www.qiniu.com/favicon.ico" width="24" alt="Qiniu" /> | **[七牛云 AI](https://s.qiniu.com/vUryau)** — 新用户注册赠 300 万 Token（2 年有效），支持 50+ 热门大模型 |

## 功能特性

### AI Agent

- **AI Agent** — 内置文件读写与编辑、Shell 执行、后台终端、代码与网页搜索、图片识别、待办清单等工具；流式输出并实时渲染 Markdown，长对话自动压缩上下文
- **内置浏览器** — 内置多标签 WebView 浏览器，AI 可导航、点击、填表与截图，直接在网页上完成操作；支持夜间模式与本地文件预览
- **子代理并行** — 主会话可派生独立上下文的子代理在后台并行调研、审查或对比方案，不阻塞当前对话；内置探索 / 实现 / 排查 / 审查 / 验证 / 界面六类子代理，各自约束该类任务的常见失误，也可自定义模型、工具集与提示词
- **四种运行模式** — BUILD 正常开发、PLAN 只读规划（工具层拦截写操作）、AUTO 免授权全放行、EXPERT 专家模式（Lead 拆解调度专家子代理并汇总验收，权限同 BUILD），按信任程度切换 AI 权限
- **专家模式与子代理协作** — 主会话可派生独立上下文的子代理并行调研、审查或对比方案；支持 fork 上下文、只读沙箱、时间/token 预算与续跑，专家之间可用 `messagePeer` 按 id 直连、发现同组专家；聊天顶部显示运行中子代理胶囊；多个子代理并行写同一文件时用写路径租约避免互相覆盖
- **技能市场** — 设置 → 技能页底部悬浮页签在「技能 / 技能市场」间切换（与插件/插件商店一致），技能列表顶部搜索框可按名称或描述过滤并显示无匹配占位；技能市场支持搜索、按星数/更新时间/名称排序、场景包安装、预览 SKILL.md、卸载已安装技能；约 40 个自动精选技能包与自动热门目录每天首次打开时后台更新；输入 2 字以上可搜索外部在线技能并按相关度排序，确认后可安装子目录技能；已安装条目带红色「已安装」标记；详情支持本机评分/评论，后台定期检查更新并通知，部分卸载后更新不装回已删技能；插件技能删除会提示到插件详情处理
- **定时任务** — 设置 → AI 配置 → 提示词下方新增「定时任务」，支持中文计划、通知策略、执行历史与失败计数，可用 `schedule` 工具创建，并支持完成后触发、保持会话活跃、预填工具调用
- **自动交接与待办提醒** — 会话用量到阈值时提示生成固定五段交接文档并切换到新会话；待办清单随轮次提醒未闭环项并在工具回执中提醒同步
- **深度手机能力** — 后台虚拟屏、Root 权限分级与按路径放行、无障碍自动修复与手机控制工具、AI 规范手册、上下文用量面板、中途插话、聊天内嵌网页卡片/视频/HTML
- **数据保护** — 覆盖或编辑受保护目录文件前自动留一份旧内容（设置 → 存储 → 废纸篓恢复或删除）；备份导入前先预览将新增的会话、消息、记忆、技能、插件等数据，已有会话不覆盖
- **检查点与撤销** — Agent 改代码前自动记录文件快照，对话中可一键回滚代码、对话或两者
- **技能与自动记忆** — 支持全局/项目级技能（Skills）与长期记忆，AI 可跨会话复用经验与项目约定
- **MCP 协议** — 支持连接本地（stdio）与远程（HTTP）MCP 服务器，动态扩展 AI 工具能力
- **插件系统（预览）** — 从本地 `.zip`（可多选并按顺序批量安装）或内置插件商店安装插件，一次带来技能、子代理、AI 工具、MCP 服务器、OpenAI 兼容供应商、设置页与侧栏页面、运行 hooks 等能力，统一启停与卸载；第三方来源仓库地址会自动填入并可复制，仍需手动确认；插件逻辑在容器子进程中运行，不进入 App 主进程。提供 TypeScript SDK 与模板，可自行开发（详见[插件文档](https://steveneng2020.github.io/AiGo/guide/plugins)）
- **工具授权与自定义提示词** — 逐工具配置授权规则，系统提示词支持用户覆盖且 App 升级不丢失

### 模型与供应商

- **模型无关** — 不内置模型、不绑定供应商，模型、密钥与端点自行配置
- **协议兼容** — 兼容 OpenAI / Anthropic / Gemini 三类协议，内置多家官方预设，也支持自定义供应商，模型列表与单价可自定义
- **多 Key 轮换** — 同一供应商可配多个 Key，按顺序或轮询自动轮换，思考强度可调

### 开发环境

- **内置终端与容器** — 基于 Termux 与 PRoot 的本地 Linux 容器，内置 Alpine 镜像，支持导入自定义 rootfs、挂载宿主目录；终端多标签、可后台常驻
- **远程 SSH 模式** — 把远程服务器作为执行后端，命令、文件与终端都作用于远端项目
- **Shizuku 执行后端** — 借助 Shizuku，AI 可在宿主 Android 系统上执行 shell 与 adb 命令，用于调试或操作其他设备（需逐次授权确认）
- **文件树与代码编辑器** — 缩进式文件树点开即进全屏编辑器，支持主流语言语法高亮与 Markdown 预览；AI 回复里的 `文件:行号` 链接可直接跳转到对应行，本地与远程 SSH 工作区都支持
- **Git 集成** — 可视化管理状态、分支、提交历史、差异与标签，支持暂存与回退改动、署名与凭据配置
- **工作区同步** — 支持 SFTP / FTP 同步，内置 FTP 服务端方便电脑端管理文件

### 使用体验

- **平板与大屏适配** — 按窗口宽度自适应：宽屏常驻侧边栏，聊天旁并排显示代码或终端；变窄时退回单栏
- **Token 统计** — 按渠道与模型统计用量、估算费用，可下钻查看调用明细
- **外观与语言** — 主题明暗、预设配色、莫奈取色、自定义背景图，中英双语界面
- **网络代理** — 支持全局代理与供应商级代理分别配置
- **备份与还原** — 加密导出/导入供应商配置、凭据、聊天历史与工作区文件

## 近期更新

> 本节指向权威来源，不镜像逐条日志。
> 「这个项目长期做了什么」看上面的【功能特性】，那部分不随版本膨胀。不要手改。

<!-- 新增与改进:START -->

完整版本日记只有一处权威来源，不在此处镜像（镜像必然漂移）：

- **[CHANGELOG.md](CHANGELOG.md)** —— 每个版本、改了什么、为什么
- **GitHub**：[Releases](https://github.com/steveneng2020/AiGo/releases)

本项目的特色功能：

- **专家模式（EXPERT）** —— Lead 拆解任务、调度专家子代理并汇总验收；专家之间可用 `messagePeer` 按 id 直连，子代理支持 fork 上下文、只读沙箱、时间/token 预算与续跑，并行写同一文件用写路径租约避免互相覆盖
- **可切换的六套应用图标** —— 在「关于」页点图标即可换，桌面、状态栏与通知图标同步
- **权限健康自检** —— 一屏看完后台、悬浮窗、存储、通知、安装这 5 项缺什么、缺了会怎样
- **内置六类子代理** —— 探索 / 实现 / 排查 / 审查 / 验证 / 界面，各自约束该类任务的常见失误
- **技能市场与定时任务** —— 技能页底部悬浮页签切换场景包市场，技能列表顶部支持搜索，支持安装、预览与卸载；定时任务支持中文计划、通知策略、执行历史与失败计数
- **后台虚拟屏与手机深度能力** —— 给 AI 一块不影响主屏的后台屏幕；Root 权限分级与按路径放行、无障碍自动修复与手机控制工具、AI 规范手册
- **安装后自动续跑** —— 覆盖安装新包后重新打开即把续跑指令发回原会话（无人值守需 Root 配合守护脚本）
- **数据保护** —— 受保护目录废纸篓保留旧内容；备份导入前预览范围，已有会话不覆盖

> 更早的历史与每一条完整说明见 [CHANGELOG.md](CHANGELOG.md)。

<!-- 新增与改进:END -->

## 快速开始

| 项目 | 说明 |
|------|------|
| 系统要求 | Android 8.0+（API 26），arm64-v8a / x86_64 |
| 下载地址 | [GitHub Releases](https://github.com/steveneng2020/AiGo/releases/latest)：真机选 `armsolo`、模拟器选 `x86solo`、通用选 `universal` 包 |
| 快速上手 | 「设置 → AI 供应商」配模型 → 「容器与镜像」选本地或 SSH → 新建会话开始对话 |
| 更新记录 | [Releases](https://github.com/steveneng2020/AiGo/releases)（历史版本与更新说明） |
| 使用指南 | [在线文档](https://steveneng2020.github.io/AiGo)：快速上手、使用手册与进阶教程（与 App 内置文档同源）；也可直接浏览[文档目录](https://github.com/steveneng2020/AiGo/tree/main/docs-site/docs) |

## 反馈与贡献

- **反馈问题**：邮件至 [steveneng@163.com](mailto:steveneng@163.com)，或到 [Issues](https://github.com/steveneng2020/AiGo/issues) 提交，附上复现步骤、设备型号与系统版本，便于定位
- **贡献代码**：欢迎 [Pull Request](https://github.com/steveneng2020/AiGo/pulls)

## 致谢

- [AiCode](https://github.com/jieapi/AiCode) — 本项目的上游，提供了完整的 Android AI Agent 框架与容器方案
- [OpenCode](https://github.com/anomalyco/opencode) — 终端 AI 编码工具，本项目的核心灵感来源
- [Termux](https://github.com/termux/termux-app) — Android 终端模拟器，提供了终端组件与 PRoot 方案
- [Kelivo](https://github.com/Chevey339/kelivo) — 跨平台 LLM 聊天客户端，AI 对话界面设计参考

## 免责声明

AiGo 按「现状」提供，仅供学习、研究与合法的软件开发用途。严禁将本软件用于任何违法或侵权用途，包括但不限于未经授权入侵、破解、逆向工程他人软件或系统，绕过技术保护措施，窃取或泄露他人数据，传播恶意代码等侵害他人合法权益的行为。

使用者应自行承担使用本软件的全部风险与责任；对于使用者因使用或无法使用本软件而产生的任何损失，以及其利用本软件实施的任何行为及后果，作者与贡献者均不承担任何责任。

若不同意上述声明，请立即停止使用并卸载本软件。

## 开源协议

本项目基于 [GPL-3.0](LICENSE) 协议开源。
