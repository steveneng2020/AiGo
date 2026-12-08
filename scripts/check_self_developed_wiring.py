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

# (相对路径, 必需片段, 说明)
ANCHORS: list[tuple[str, str, str]] = [
    # ── 聊天气泡样式：8 套样式全靠这一行 provide ──
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'LocalChatBubbleStyle provides bubbleStyle',
     '气泡样式 CompositionLocal 的 provide（缺失则 8 套样式全失效，设置页预览却正常）'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'settingsViewModel?.chatBubbleStyle',
     '气泡样式来源必须取自设置页的 StateFlow'),

    # ── 会话用量面板：ChatInputBar 的 9 个参数上游没有，全靠 AIChatPanel 传 ──
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'sessionStats = sessionStats[currentSessionId]',
     '用量面板数据源（缺失则面板打开全是 0）'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'onRefreshSessionStats = {',
     '用量刷新回调'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'contextUsageEnabled = true',
     '用量面板启用开关（缺失则入口点不开）'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'onCompactContext = { viewModel.compactCurrentSession() }',
     '手动压缩回调'),

    # ── 交接：阈值订阅 + 横幅 + 二次确认 ──
    ('feature/agent/presentation/AIAgentViewModel.kt',
     'handoffSettings.thresholdFlow.collect',
     '交接阈值订阅（缺失则弹窗永远显示默认 60M）'),
    ('feature/agent/presentation/AIAgentViewModel.kt',
     'val handoffCandidates',
     '交接候选会话集合'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'HandoffNoticeBanner(',
     '交接横幅调用点'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'handoffConfirmSession',
     '交接二次确认（交接不可撤销，必须确认）'),
    ('AppNavigation.kt',
     'onOpenFile = { path -> openFile(path, 0) }',
     '交接横幅「查看文档」的跳转回调（缺失则点了没反应）'),

    # ── 413 字节预检：带图会话的唯一防线 ──
    ('feature/agent/domain/workflow/StatefulAgentWorkflow.kt',
     'HistoricalImageStripper.strip',
     '第一道预检：剥历史图片（缺失则 413 后死循环）'),
    ('feature/agent/domain/workflow/StatefulAgentWorkflow.kt',
     'isRequestTooLarge(error)',
     '413 判定接入上下文超限判定'),

    # ── 触摸锁 ──
    ('MainActivity.kt',
     'touchLockSettings.holdDurationMs',
     '解锁时长从设置读取'),
    ('MainActivity.kt',
     'holdDurationMs = touchLockHoldMs',
     '遮罩使用用户设定的时长（缺失则永远默认 3 秒）'),
    ('AppNavigation.kt',
     'onTouchLockHoldMsChange',
     '时长变更回调'),
    ('AppNavigation.kt',
     'TouchLockDurationDialog(',
     '解锁时长设置弹窗'),

    # ── 安装插件入口（三段） ──
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'onInstallPlugin: (() -> Unit)?',
     '顶栏「安装插件」参数'),
    ('AppNavigation.kt',
     'settingsAutoPickPlugin = true',
     '自动拉起插件包选择器'),
    ('AppNavigation.kt',
     'autoPickPlugin = settingsAutoPickPlugin',
     '传给 SettingsScreen'),

    # ── 剪贴板图片提示条 ──
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'clipboardImageAvailable = clipboardImageAvailable',
     '剪贴板提示条接线（缺失则截图后提示条不出现）'),

    # ── 插话 UI 标识 ──
    ('feature/agent/presentation/component/MessageBubbles.kt',
     'message.isUserInterjection',
     '插话视觉标识（缺失则分不清哪句是打断运行说的）'),

    # ── 纯嵌入功能（零独有文件，合并风险最高） ──
    ('feature/agent/domain/memory/ProjectMemorySource.kt',
     'migrateLegacyMemoryDir',
     '远端记忆目录迁移（缺失则升级后远端项目记忆读不到）'),
    ('feature/agent/domain/skill/SkillParser.kt',
     'tryRepairYaml',
     '技能 YAML 容错（缺失则含冒号的 description 解析失败）'),
    ('feature/editor/presentation/EditorLeaveGuard.kt',
     'class EditorLeaveGuard',
     '编辑器离开确认守卫'),
]


def exists(path: str) -> bool:
    return (ROOT / KT / path).is_file()


def contains(path: str, snippet: str) -> bool:
    p = ROOT / KT / path
    try:
        return snippet in p.read_text(encoding='utf-8', errors='replace')
    except Exception:
        return False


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
    for path, snippet, desc in ANCHORS:
        if not exists(path):
            broken.append((path, snippet, desc, '文件不存在'))
            continue
        if not contains(path, snippet):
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

    if not args.quiet:
        files = len({p for p, _, _ in ANCHORS})
        print(f'[PASS] {len(ANCHORS)} 处关键接线完好（覆盖 {files} 个文件）')
    return 0


if __name__ == '__main__':
    sys.exit(main())
