---
layout: home
title: AiGo - 手机端 AI 编程工具与内置 Linux 终端
titleTemplate: false
description: AiGo 是一款开源的 Android 端 AI 编程工具，无需电脑，在手机上即可完成完整开发流程。内置 Linux 容器与终端，AI Agent 可直接读写代码并执行构建；支持 Git 版本控制、MCP 协议与远程 SSH 开发。
head:
  - - meta
    - name: keywords
      content: AiGo, Android AI 编程, 手机编程, 移动端开发, Linux 终端, PRoot, Termux, AI Agent, MCP 协议, 手机代码编辑器, Git 客户端, 移动工作站, 手机跑终端, 远程 SSH 开发

hero:
  name: AiGo
  text: 手机上的 AI 编程工具与移动工作站
  tagline: 无需电脑，在手机上即可完成从写代码、调试到提交的完整开发流程。内置 Linux 容器与终端，AI Agent 可自主读写文件、执行 Shell 命令与运行构建，还支持 Git、MCP、远程 SSH 与完整模型生态。
  image:
    src: /logo.png
    alt: AiGo
  actions:
    - theme: brand
      text: 快速上手
      link: /guide/quick-start
    - theme: alt
      text: 下载 APK
      link: https://github.com/steveneng2020/AiGo/releases/latest
    - theme: alt
      text: GitHub
      link: https://github.com/steveneng2020/AiGo

features:
  - title: AI Agent
    details: 支持 OpenAI / Anthropic / Gemini 兼容协议，多供应商随时切换；内置文件读写、Shell 执行、后台终端、搜索与图片识别等工具，流式输出，长对话自动压缩上下文。
  - title: 四种模式与专家协作
    details: BUILD / PLAN / AUTO / EXPERT 四种运行模式；EXPERT 下主对话作为 Lead 拆解任务、调度专家子代理并汇总验收，子代理支持 fork、只读沙箱、时间/token 预算、续跑与 messagePeer 专家直连。
  - title: 内置终端与 Linux 容器
    details: 基于 Termux 组件与 PRoot 的本地容器，内置 Alpine 镜像，可导入自定义 rootfs、挂载宿主目录，终端支持后台常驻。
  - title: 远程 SSH 模式
    details: 以远程服务器作为执行后端，命令走 exec channel、文件走 SFTP、终端走 shell channel，在手机上直接操作远程项目。
  - title: 手机深度能力
    details: 后台虚拟屏、Root 权限三道开关与受保护路径策略、无障碍自动修复与 PhoneControl 手机控制、AI 规范手册；权限健康一屏看完缺哪几项。
  - title: 自动化与数据保护
    details: 定时任务（cron / 中文计划 / 完成后触发）、自动交接、待办提醒、受保护目录废纸篓、备份恢复前确认且已有会话不覆盖。
  - title: 技能市场、插件与 MCP
    details: 技能页底部悬浮页签切换技能市场；插件可从本地包、商店或 GitHub 仓库地址安装，可装可屏蔽可导出，支持跨会话排队消息与文件发送；MCP 可连接本地 stdio 与远程 HTTP，另有角色、全局与项目级记忆。
  - title: 检查点与撤销
    details: AI 改代码前自动记录文件快照，对话中可一键回滚，支持只恢复代码、只恢复对话，或两者同时恢复。
  - title: Git 与工作区同步
    details: 内置状态、分支、提交、差异与标签管理，支持创建工作树作为独立工作区；支持 SFTP / FTP 同步，并自带 FTP 服务端方便电脑侧管理文件。
---
