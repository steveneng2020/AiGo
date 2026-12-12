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

# (相对路径, 必需片段, 说明) 或 (相对路径, 必需片段, 说明, scope)
# scope 非空时，片段必须出现在「scope(...) 的调用块内」，而不只是文件里。
ANCHORS: list[tuple] = [
    # ── 聊天气泡样式：8 套样式全靠这一行 provide ──
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'LocalChatBubbleStyle provides bubbleStyle',
     '气泡样式 CompositionLocal 的 provide（缺失则 8 套样式全失效，设置页预览却正常）'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'settingsViewModel?.chatBubbleStyle',
     '气泡样式来源必须取自设置页的 StateFlow'),

    # ── 会话用量面板：状态由独立绑定组件收集，输入栏仍负责锚定弹层 ──
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'SessionContextUsageBinding(',
     '聊天面板必须调用独立的用量状态绑定组件'),
    ('feature/agent/presentation/component/SessionContextUsageBinding.kt',
     'sessionStats = sessionStats[sessionId]',
     '用量面板数据源（缺失则面板打开全是 0）'),
    ('feature/agent/presentation/component/SessionContextUsageBinding.kt',
     'sessionId?.let(viewModel::refreshSessionStats)',
     '用量刷新回调'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'contextUsageEnabled = true',
     '用量面板启用开关（缺失则入口点不开）'),
    ('feature/agent/presentation/component/SessionContextUsageBinding.kt',
     'onCompactContext = viewModel::compactCurrentSession',
     '手动压缩回调'),

    # ── 插话队列策略的生产接线 ──
    ('feature/agent/presentation/run/AgentRunManager.kt',
     'interjectionTurnPolicy.promote(sessionId, req.id)',
     '强制插话必须登记原队列项优先级，而非复制/丢弃请求'),
    ('feature/agent/presentation/run/AgentRunManager.kt',
     'interjectionTurnPolicy.next(sessionId, queue)',
     '生产队列调度必须查询插话优先策略'),
    ('feature/agent/presentation/run/AgentRunManager.kt',
     'interjectionSettlingSessions',
     '旧轮停止结算期间必须阻止普通队列抢先消费'),
    ('feature/agent/presentation/run/AgentRunManager.kt',
     'userMessageIsInterjection = prioritized != null',
     '优先队列请求落库必须保留插话身份'),

    # ── 内存与上下文用量独立组件的生产接线 ──
    ('feature/agent/presentation/component/ChatHeaderComponents.kt',
     'SelfDevMemoryChip()',
     '顶栏必须实际挂载独立内存组件'),
    ('feature/agent/presentation/component/ChatInputBar.kt',
     'SelfDevContextUsageButton(',
     '输入栏必须挂载上下文用量入口'),
    ('feature/agent/presentation/component/ChatInputBar.kt',
     'onBoundsChange = { usageAnchor = it }',
     '用量入口必须把窗口坐标写入共享弹层锚点'),
    ('feature/agent/presentation/component/ChatInputBar.kt',
     'onSendRingClick = { showContextUsagePanel = true }',
     '发送键外圈必须打开同一用量弹层'),
    ('feature/agent/presentation/component/ChatInputBar.kt',
     'anchor = usageAnchor',
     '独立用量弹层必须使用图标上报的窗口坐标',
     'SelfDevContextUsagePopup'),
    ('feature/agent/presentation/component/SelfDevContextUsageButton.kt',
     'LaunchedEffect(Unit) { onRefreshSessionStats() }',
     '用量弹层每次打开必须刷新累计会话统计'),
    ('feature/agent/presentation/AIAgentViewModel.kt',
     'sessionStatsHolder.refreshSessionStats(sessionId)',
     'ViewModel 刷新入口必须委托独立统计状态持有者'),

    # ── 交接：阈值订阅 + 横幅 + 二次确认 ──
    ('feature/agent/presentation/AIAgentViewModel.kt',
     'handoffSettings.thresholdFlow.collect',
     '交接阈值订阅（缺失则弹窗永远显示默认 60M）'),
    ('feature/agent/presentation/AIAgentViewModel.kt',
     'val handoffCandidates',
     '交接候选会话集合'),
    # 交接三块 UI 于 2026-12-08 抽到 HandoffDialogs.kt（审计 B 的问题 2）。
    # 锚点跟着搬到新文件，且要查的是「AIChatPanel 是否真的调用了它」——
    # 只查新文件里有没有定义，无法发现「组件抽出来了但忘了在 AIChatPanel 里调用」。
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'HandoffNoticeBannerSlot(',
     '交接横幅在 AIChatPanel 里的调用点（组件已抽到 HandoffDialogs.kt）'),
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'HandoffDialogs(',
     '交接两个 Dialog 在 AIChatPanel 里的调用点'),
    ('feature/agent/presentation/component/HandoffDialogs.kt',
     'viewModel.performHandoff(sessionId)',
     '交接执行入口（缺失则点确认没反应）'),
    ('feature/agent/presentation/component/HandoffDialogs.kt',
     'handle.requestConfirm =',
     '外层触发二次确认的绑定（缺失则「立即交接」菜单点了没反应）'),
    # scope='AIChatPanel'：这串在 AppNavigation 的其他组件里也有（2026-12-08 实测
    # 有 3 处），不限定位置会假阳性。审计 E 指出过这一点。
    ('AppNavigation.kt',
     'onOpenFile = { path -> openFile(path, 0) }',
     '交接横幅「查看文档」的跳转回调（缺失则点了没反应）',
     'AIChatPanel'),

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
     'onTouchLockHoldMsChange(value)',
     '时长变更回调（必须被真正调用，只有参数声明不算）'),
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
    # 监听器迁到独立组件（2026-12-09 审计要求），分别校验 UI 调用点和剪贴板检测实现。
    ('feature/agent/presentation/component/AIChatPanel.kt',
     'clipboardImageAvailable = clipboardImageHint.available',
     '剪贴板提示条 UI 接线（缺失则截图后提示条不出现）'),
    ('feature/agent/presentation/component/ClipboardImageHint.kt',
     'clipboardHasImage(context)',
     '剪贴板图片检测监听（缺失则提示条不会检测剪贴板）'),

    # ── 插话 UI 标识 ──
    ('feature/agent/presentation/component/MessageBubbles.kt',
     'message.isUserInterjection',
     '插话视觉标识（缺失则分不清哪句是打断运行说的）'),

    # ── 纯嵌入功能（零独有文件，合并风险最高） ──
    ('feature/agent/domain/memory/ProjectMemorySource.kt',
     'migrateLegacyMemoryDir(base, target)',
     '远端记忆目录迁移（必须被调用，只有定义不算）'),
    ('feature/agent/domain/skill/SkillParser.kt',
     'tryRepairYaml(block)',
     '技能 YAML 容错（必须被调用，只有定义不算）'),
    ('feature/editor/presentation/EditorLeaveGuard.kt',
     'class EditorLeaveGuard',
     '编辑器离开确认守卫'),
]


def exists(path: str) -> bool:
    return (ROOT / KT / path).is_file()


def read_src(path: str) -> str:
    try:
        return (ROOT / KT / path).read_text(encoding='utf-8', errors='replace')
    except Exception:
        return ''


def contains(path: str, snippet: str) -> bool:
    return snippet in read_src(path)


def call_block(src: str, callee: str) -> str:
    """返回 callee(...) 的实参区间文本（括号配平）。

    用于把「片段必须在这个调用块里」落到实处——同一串在文件别处出现不算数。
    找不到 callee 调用返回空串。
    """
    import re as _re
    for m in _re.finditer(r'(?<![\w.])' + _re.escape(callee) + r'\s*\(', src):
        # 跳过定义行
        ls = src.rfind('\n', 0, m.start()) + 1
        if _re.search(r'fun\s+' + _re.escape(callee) + r'\s*\(', src[ls:m.end()]):
            continue
        open_idx = src.index('(', m.start())
        d, k = 1, open_idx + 1
        while k < len(src) and d > 0:
            if src[k] == '(':
                d += 1
            elif src[k] == ')':
                d -= 1
            k += 1
        return src[open_idx:k]
    return ''


def contains_in_scope(path: str, snippet: str, scope: str) -> bool:
    """片段必须出现在 scope 调用块内。"""
    block = call_block(read_src(path), scope)
    return bool(block) and snippet in block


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
    for anchor in ANCHORS:
        path, snippet, desc = anchor[0], anchor[1], anchor[2]
        scope = anchor[3] if len(anchor) > 3 else None
        if not exists(path):
            broken.append((path, snippet, desc, '文件不存在'))
            continue
        if scope:
            if not contains_in_scope(path, snippet, scope):
                broken.append((path, snippet, desc,
                               f'片段不在 {scope}() 调用块内（文件别处有同名片段不算）'))
        elif not contains(path, snippet):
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

    # 结论行始终输出（--quiet 只压制明细）：门禁要能区分「通过」与「没跑」。
    files = len({a[0] for a in ANCHORS})
    print(f'[PASS] {len(ANCHORS)} 处关键接线完好（覆盖 {files} 个文件）')
    return 0


if __name__ == '__main__':
    sys.exit(main())
