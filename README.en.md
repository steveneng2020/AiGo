<p align="center">
  <img src="docs/icon.webp" width="112" alt="AiGo" />
  <h1 align="center">AiGo</h1>
  <p align="center">
    Universal AI Coding Agent for Android · Linux dev environment · Local & remote SSH
    <br />
    <a href="README.md">中文</a> · <a href="README.en.md">English</a>
  </p>
</p>

> [!IMPORTANT]
> **AiGo is an unofficial re-development of AiCode, released under GPL-3.0.**
>
> - **This project**: [github.com/steveneng2020/AiGo](https://github.com/steveneng2020/AiGo)
> - **Upstream**: [jieapi/AiCode](https://github.com/jieapi/AiCode) (this repo is a fork and keeps merging from it)
> - **License**: [GPL-3.0](LICENSE); modifications are released under it too
> - **Package**: `com.aigo` (differs from AiCode's `com.aicode`, so both can coexist on one device)
>
> Highlights: EXPERT mode with subagent collaboration, skills marketplace and scheduled tasks, background virtual display and deep phone capabilities, six built-in subagents, six switchable launcher icons, and a permission-health self-check page.

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg" alt="License GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Platform-Android-green.svg" alt="Android Platform" />
  <a href="https://github.com/steveneng2020/AiGo/releases"><img src="https://img.shields.io/github/v/release/steveneng2020/AiGo?display_name=tag&include_prereleases" alt="Latest Release" /></a>
</p>

<p align="center">
  <table>
    <tr>
      <td align="center"><img src="docs/screenshots/home.png" alt="AiGo home - AI chat interface with code generation and Markdown rendering" width="270"/></td>
      <td align="center"><img src="docs/screenshots/git.png" alt="AiGo Git integration - visual commit history and branch management" width="270"/></td>
    </tr>
    <tr>
      <td align="center">Home · AI Chat</td>
      <td align="center">Git · Commit History</td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/container.png" alt="AiGo container settings - container image management" width="270"/></td>
      <td align="center"><img src="docs/screenshots/models.png" alt="AiGo model list - multi-provider model management" width="270"/></td>
    </tr>
    <tr>
      <td align="center">Container · Image Manager</td>
      <td align="center">Models · Provider List</td>
    </tr>
  </table>
</p>

---

## Overview

AiGo is a universal AI coding agent that runs on Android, packing a full Linux development environment into your phone: it bundles an Alpine Linux container and terminal, and the AI agent can read and write files, run shell commands and run build tools, so writing, debugging and building all happen on-device. A remote SSH server can also serve as the execution backend, turning your phone into a mobile workstation for remote projects.

There is nothing to set up beforehand: install the app, configure a model under AI Vendors, and you can start coding — no computer, no environment to build yourself. AiGo ships no models and locks you into no vendor: it supports the OpenAI / Anthropic / Gemini protocols plus custom providers, with models, keys and endpoints all configured by you.

## Sponsors

| Icon | Description |
|------|-------------|
| <img src="https://www.rainyun.com/favicon.ico" width="24" alt="RainYun" /> | **[RainYun](https://www.rainyun.com/logins_)** — Sponsor of this project's server; a Chinese cloud provider whose AI model gateway is uniformly compatible with the OpenAI protocol, giving zero-code access to mainstream LLMs: the Pro plan offers enterprise-grade stability and Zero Data Retention (ZDR), billed by actual token usage, with ¥5 free credit on sign-up (real-name verification required); also offers VPS, game hosting (one-click Minecraft and other game servers), bare-metal machines and object storage |
| <img src="https://net.arsn.cn/favicon.png" width="24" alt="FlowLoss" /> | **[FlowLoss](https://net.arsn.cn/)** — Network dashboard with traffic usage, speed tests, multi-region IP lookup and real-time latency checks |

## Advertisement

| Icon | Description |
|------|-------------|
| <img src="https://www.qiniu.com/favicon.ico" width="24" alt="Qiniu" /> | **[Qiniu Cloud AI](https://s.qiniu.com/vUryau)** — New users get 3,000,000 free tokens on sign-up (valid for 2 years), covering 50+ popular models |

## Features

### AI Agent

- **AI Agent** — Built-in tools for file read/write/edit, shell execution, background terminal, code & web search, image recognition, todo lists, and more; streaming output with live Markdown rendering and automatic context compression
- **Built-in browser** — A multi-tab WebView browser the AI can drive to navigate, click, fill forms and take screenshots to complete web tasks; supports night mode and local file previews
- **Parallel subagents** — Spawn subagents with their own isolated context to research, review or compare approaches in the background without blocking the current chat; six built-in subagents cover exploration, implementation, debugging, review, verification and UI, each constraining the usual failure modes of that kind of task, and you can define your own with a custom model, tool set and prompt
- **Four run modes** — BUILD for normal development, PLAN for read-only planning (writes blocked at the tool layer), AUTO to approve everything without prompts, EXPERT where a Lead breaks down work, dispatches expert subagents and consolidates results (same permissions as BUILD) — pick the permission scope you trust
- **Expert mode & subagent collaboration** — Subagents run in isolated context; support fork context, read-only sandbox, time/token budgets and resume; experts can message each other by id and discover siblings via `messagePeer`; a pill at the top of chat shows running subagents; write-path leases prevent parallel subagents from overwriting the same file
- **Skill market** — Toggle between Skills / Skill market with a floating bottom tab bar matching Plugins / Plugin store; the search field at the top of Skills filters installed skills by name or description with an empty-match state; the market supports search, sort by stars/updated/name, install bundles, preview SKILL.md, uninstall; about 40 automatically curated skill packages and an automatic hot feed refresh in the background on the first app open each day; queries of 2+ characters search external online skills ranked by relevance and support confirmed subdirectory installs; installed entries show a red Installed badge; expanded details support local-only ratings and comments, a background worker checks for installed-package updates and sends notifications, partial uninstalls keep deleted skills excluded from updates, and deleting plugin-provided skills explains how to disable them or uninstall the plugin
- **Scheduled tasks** — Settings → AI config → Scheduled tasks: Chinese schedule expressions, notify policy, run history and failure counts, create via the `schedule` tool, completion triggers, session hold and prefilled tool calls
- **Handoff & todo reminders** — Prompt to generate a fixed five-section handoff document and switch to a new session when usage reaches the threshold; todo lists remind unfinished items at turn end and during tool results
- **Deep phone capabilities** — Background virtual display, tiered Root permissions with path allowlists, accessibility auto-repair and phone control tools, AI standards handbook, context usage panel, mid-turn interjections, inline web cards/video/HTML
- **Data protection** — Old content is saved automatically before overwriting or editing protected files (Settings → Storage → Trash to restore or delete); backup import previews new sessions/messages/memories/skills/plugins and skips existing sessions instead of overwriting them
- **Checkpoints & Undo** — Snapshots are recorded before the agent edits code; one-tap rollback of code, chat history, or both
- **Skills & Auto Memory** — Global/project-level skills and long-term memory let the AI reuse experience and project conventions across sessions
- **MCP Protocol** — Connect to local (stdio) or remote (HTTP) MCP servers to dynamically extend AI tool capabilities
- **Plugin system (preview)** — Install plugins from local `.zip` files (select multiple and install sequentially) or the built-in plugin store to add skills, subagents, AI tools, MCP servers, OpenAI-compatible providers, settings/sidebar pages, run hooks and more in one package, with unified enable/disable and uninstall; third-party source repositories are pre-filled and copyable but still require manual confirmation; plugin logic runs in a container subprocess rather than in the app process. A TypeScript SDK and template are provided for building your own (see the [plugin docs](https://steveneng2020.github.io/AiGo/guide/plugins), currently Chinese only)
- **Tool permissions & custom prompts** — Per-tool authorization rules; system prompts can be overridden by the user and survive app upgrades

### Models & Providers

- **Model-agnostic** — No bundled models and no vendor lock-in: models, keys and endpoints are yours to configure
- **Protocol support** — Compatible with the OpenAI / Anthropic / Gemini protocols, with presets for several official providers and support for custom ones; model lists and pricing are customizable
- **Multiple keys** — Configure several keys per provider with sequential or round-robin rotation; reasoning effort is adjustable

### Development Environment

- **Built-in Terminal & Container** — A local Linux container built on Termux and PRoot with a built-in Alpine image; supports custom rootfs images and host directory mounts; multi-tab terminals that can stay alive in the background
- **Remote SSH Mode** — Use a remote SSH server as the execution backend: commands, files and terminal all act on the remote project
- **Shizuku backend** — With Shizuku, the AI can run shell and adb commands on the host Android system to debug or operate other devices (requires per-call approval)
- **File tree & code editor** — An indented file tree that opens files in a full-screen editor with syntax highlighting for mainstream languages and Markdown preview; `file:line` links in AI replies jump straight to that line, in both local and remote SSH workspaces
- **Git Integration** — Visual management of status, branches, commit history, diffs and tags, plus staging/discarding changes, sign-off and credentials
- **Workspace Sync** — SFTP / FTP synchronization with a built-in FTP server for desktop file management

### Experience

- **Tablet & large screen** — Layout adapts to window width: a persistent sidebar on wide screens with code or terminal beside the chat, falling back to a single pane when narrow
- **Token stats** — Usage and cost estimates per provider and model, with a drill-down into individual calls
- **Appearance & language** — Light/dark themes, preset color schemes, Material You colors, custom background images, and a bilingual (Chinese/English) UI
- **Network proxy** — Configure a global proxy and per-provider proxies separately
- **Backup & Restore** — Encrypted export/import of provider configs, credentials, chat history and workspace files

## Recent Changes

This is a deliberately brief English overview; the authoritative, complete release notes live in **[CHANGELOG.md](CHANGELOG.md)** (Chinese, one entry per version with what changed and why).

Project highlights:

- **EXPERT mode** — the lead breaks down the task, dispatches expert subagents and aggregates results; experts can talk to peers by id via `messagePeer`; subagents support forked context, read-only sandbox, time/token budgets and resume, with write-path leases so parallel subagents do not overwrite each other
- **Six switchable app icons** — tap the icon on the About page; home screen, status bar and notification icons all follow
- **Permission health check** — one screen showing which of the 5 permissions (background, overlay, storage, notifications, install) is missing and what breaks without it
- **Six built-in subagents** — explore / implement / debug / review / verify / UI, each constraining the usual failure modes of that kind of task
- **Skills marketplace and scheduled tasks** — switch to the scene-pack marketplace from the floating bottom tabs on the Skills page, with a search field at the top of the Skills list; supports search, install, preview and removal; scheduled tasks with natural-language schedules, notify policies and run history
- **Background virtual display and deep phone capabilities** — give the AI a background screen without disturbing yours; tiered Root permissions with path allowlists, self-healing accessibility and phone-control tools, AI standards handbook
- **Auto-resume after install** — reopening after an update injects the resume prompt back into the original session (unattended re-launch needs Root with a watchdog script)
- **Data protection** — trash keeps old content for protected directories; backup import previews the scope and skips sessions that already exist

## Getting Started

| Item | Description |
|------|-------------|
| System requirements | Android 8.0+ (API 26), arm64-v8a / x86_64 |
| Download | [GitHub Releases](https://github.com/steveneng2020/AiGo/releases/latest): pick `armsolo` for real devices, `x86solo` for emulators, `universal` for both |
| Quick start | Settings → AI Vendors to add a model → Container & Images to pick local or SSH → new session and chat |
| Changelog | [Releases](https://github.com/steveneng2020/AiGo/releases) (all versions & notes) |
| User guide | [Online docs](https://steveneng2020.github.io/AiGo): quick start, user manual and advanced guides (same content as the in-app docs); you can also browse the [docs source](https://github.com/steveneng2020/AiGo/tree/main/docs-site/docs) |

## Feedback & Contribution

- **Feedback**: email [steveneng@163.com](mailto:steveneng@163.com), or open an [Issue](https://github.com/steveneng2020/AiGo/issues) with reproduction steps, device model and OS version
- **Contributing**: [Pull Requests](https://github.com/steveneng2020/AiGo/pulls) are welcome

## Acknowledgements

- [AiCode](https://github.com/jieapi/AiCode) — the upstream project this is built on, providing the full Android AI agent framework and container solution
- [OpenCode](https://github.com/anomalyco/opencode) — Terminal-based AI coding tool, the core inspiration for this project
- [Termux](https://github.com/termux/termux-app) — Android terminal emulator, provided terminal components and PRoot solution
- [Kelivo](https://github.com/Chevey339/kelivo) — Cross-platform LLM chat client, AI conversation UI design reference

## Disclaimer

AiGo is provided "as is", for learning, research and lawful software development only. Using it for any illegal or infringing purpose is strictly prohibited, including but not limited to unauthorized access to, cracking or reverse engineering of others' software or systems, circumventing technological protection measures, stealing or leaking others' data, or distributing malicious code.

You bear all risks and responsibility for your use of this software. The authors and contributors shall not be liable for any loss arising from your use of, or inability to use, this software, nor for any act you perform using it or its consequences.

If you do not agree with this disclaimer, please stop using the software and uninstall it immediately.

## License

This project is licensed under [GPL-3.0](LICENSE).
