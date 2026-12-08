#!/usr/bin/env python3
"""检查自研符号是否变成孤儿（有定义、无生产使用）。

【为什么有这条】
2026-12-08 合并上游 46 提交后发现 5 个功能静默失效，其中 3 个的共同症状是：
符号在代码里「有定义」，但没有任何地方「使用」它。

- `LocalChatBubbleStyle` 有定义、有设置页预览引用，但聊天页没有 provide
  → 用户选任何气泡样式，聊天页永远显示 CLASSIC 白色
- `HistoricalImageStripper` 有实现、有单测，但生产代码无调用
  → 413 字节预检被删，带图会话陷入「413 → 压缩 → 再发 → 还是 413」
- `refreshSessionStats` 有定义无调用 → 用量面板打开后全是 0

这类问题的共同点：**编译通过、单测通过、门禁通过，但功能死了。**

【判定方法】
对每个登记的自研标志符号：
1. 找所有声明行（fun/val/class/object/interface 定义）
2. 找所有使用行（排除声明行、排除注释行、排除测试目录）
3. 若「使用行 - 声明行」为空 → 孤儿

【为什么不用 Kotlin 编译器的 unused 警告】
- 公开 API 的符号不会被报 unused
- Composable 的 provide/collect 关系无法被编译器理解
- 本项目大量符号是 internal 跨文件使用，编译器视为已使用

【维护方式】
新增自研功能时，把标志性符号加进 SYMBOLS。
判定为孤儿不一定是错（可能正在开发中），所以本检查支持白名单。
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PROD = 'app/src/main/java/'
TEST = 'app/src/test/java/'

# 自研功能的标志性符号 → 功能说明
SYMBOLS: dict[str, str] = {
    # 交接（Handoff）
    'handoffThreshold': '交接阈值（弹窗显示用）',
    'handoffCandidates': '达到阈值的会话集合',
    'HandoffNoticeBanner': '交接完成横幅',
    'performHandoff': '执行交接',
    'dismissHandoffNotice': '关闭交接横幅',
    'INJECTED_PREAMBLE': '交接后首条消息开场白',
    # 触摸锁
    'TouchLockOverlay': '防误触遮罩',
    'TouchLockDurationDialog': '解锁时长设置弹窗',
    'touchLockHoldMs': '解锁时长参数',
    'onTouchLockHoldMsChange': '时长变更回调',
    # 会话统计
    'sessionStats': '会话用量统计',
    'refreshSessionStats': '刷新用量统计',
    'ContextUsageIconButton': '上下文用量入口图标',
    # 聊天气泡样式
    'LocalChatBubbleStyle': '气泡样式 CompositionLocal',
    'ChatBubbleStyleSheet': '气泡样式选择弹窗',
    # 413 预检
    'HistoricalImageStripper': '历史图片剥离（413 预检）',
    'isRequestTooLarge': '413 判定',
    'estimateRequestBytes': '请求体字节估算',
    # 其他自研
    'migrateLegacyMemoryDir': '记忆目录迁移',
    'tryRepairYaml': '技能 YAML 容错',
    'MAX_PENDING_ATTACHMENTS': '附件数量上限',
    'EditorLeaveGuard': '编辑器离开确认',
    'VirtualDisplayController': '虚拟屏控制',
    'clipboardImageAvailable': '剪贴板图片提示条',
}

# 已知的合理孤儿（正在开发中 / 只在特定构建变体使用）
ALLOWLIST = {
    # 剪贴板提示条：合并前（ddacdeba）就未接线，是历史遗留，已登记待修
    'clipboardImageAvailable',
}

DECL_PAT = re.compile(
    r'^\s*(?:@\w+(?:\([^)]*\))?\s+)*'
    r'(?:public |private |internal |protected |override |suspend |inline |'
    r'operator |infix |const |lateinit |data |sealed |enum |abstract |open )*'
    r'(fun|val|var|class|object|interface)\s+'
)


def git_grep(pattern: str, path: str) -> list[tuple[str, int, str]]:
    """返回 (file, line, text) 列表。"""
    r = subprocess.run(
        ['git', '-C', str(ROOT), 'grep', '-n', '--no-color', pattern, '--', path],
        capture_output=True, text=True,
    )
    out = []
    for line in r.stdout.splitlines():
        # git grep -n 输出：file:line:text（无 --column 时只有 3 段）
        parts = line.split(':', 2)
        if len(parts) < 3:
            continue
        f, ln, text = parts
        try:
            out.append((f, int(ln), text))
        except ValueError:
            continue
    return out


def classify(sym: str, hits: list[tuple[str, int, str]]) -> tuple[list, list]:
    """把命中分成 (声明, 使用)。"""
    decls, uses = [], []
    for f, ln, text in hits:
        t = text.strip()
        if not t or t.startswith('//') or t.startswith('*') or t.startswith('/*'):
            continue
        # 声明行判定：行内有声明关键字，且符号出现在声明名位置附近
        if DECL_PAT.match(text) and re.search(
                r'(fun|val|var|class|object|interface)\s+' + re.escape(sym) + r'\b',
                text):
            decls.append((f, ln, t))
        else:
            uses.append((f, ln, t))
    return decls, uses


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--quiet', action='store_true')
    ap.add_argument('--verbose', '-v', action='store_true')
    args = ap.parse_args()

    orphans: list[tuple[str, str, int, int]] = []
    not_found: list[tuple[str, str]] = []

    for sym, desc in SYMBOLS.items():
        prod_hits = git_grep(sym, PROD)
        decls, uses = classify(sym, prod_hits)

        if not prod_hits:
            # 完全不存在：可能功能被删了，也可能从未实现
            not_found.append((sym, desc))
            continue

        # 使用行里排除「定义所在行」（如 val x = ... 同时是声明与初始化）
        real_uses = [u for u in uses if u not in decls]
        if not real_uses:
            if sym in ALLOWLIST:
                continue
            orphans.append((sym, desc, len(decls), 0))

    # 报告
    if orphans:
        print(f'[FAIL] {len(orphans)} 个自研符号是孤儿（有定义、无生产使用）：')
        for sym, desc, nd, _ in orphans:
            print(f'  - {sym}  ({desc})')
            print(f'      声明 {nd} 处，使用 0 处')
            # 贴出定义位置，方便定位
            for f, ln, t in [d for d in classify(
                    sym, git_grep(sym, PROD))[0]][:2]:
                print(f'      {f}:{ln}  {t[:70]}')
        print()
        print('  这类符号通常意味着「接线断了」：功能有实现，但没被任何地方调用/提供。')
        print('  若是正在开发中的功能，加进本脚本 ALLOWLIST 并写明原因。')
        return 1

    if not args.quiet:
        alive = len(SYMBOLS) - len(not_found) - len(ALLOWLIST)
        print(f'[PASS] {alive} 个自研符号均有生产使用')
        if not_found and args.verbose:
            print(f'  （{len(not_found)} 个符号未找到，可能功能已删或未实现）')
            for sym, desc in not_found:
                print(f'    - {sym} ({desc})')
    return 0


if __name__ == '__main__':
    sys.exit(main())
