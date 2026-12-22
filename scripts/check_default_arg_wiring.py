#!/usr/bin/env python3
"""默认值参数漏传检查：与基线对比，只报警「新增的省略」。

【为什么需要】
Kotlin 参数有默认值 → 调用点漏传编译不报错 → 功能静默失效。

2026-12-08 合并上游后 7 个功能失效，其中至少 3 个是这个机制：
- ChatInputBar 的 9 个用量面板参数全漏传 → 面板打开全是 0
- onOpenFile 漏传 → 交接横幅「查看」点了没反应
- onConfigureTouchLockDuration 漏传 → 长按菜单项无反应

【为什么不用全仓扫描】
实测（审计 D 原型验证）：502 个调用点中 482 个（96%）都在省略默认值参数，
其中绝大多数是正当的（modifier / alwaysBottom 这类 UI 调优参数）。
全报 = 永久红灯 = 最终被关掉。

【判定口径】
只关注「行为关闭型」默认值（null / false / 0 / 空集合 / 空 lambda），
即以「漏传后功能静默降级」为特征的参数。把这些省略固化为基线，
只对「新增的省略」或「已有调用点又少传」报警。

【基线维护】
有意新增一处省略时：
    python3 scripts/check_default_arg_wiring.py --update-baseline
并在提交信息里说明理由（基线文件会进 diff，天然可审查）。

【与 SelfDevelopedWiringTest 的分工】
- 本脚本：管广度，机器推导所有调用点的参数契约，基线对比
- WiringTest：管深度，表达「必须从 settingsViewModel 收集」这类语义断言

【实现来源】
审计 D 报告 §6 G-1，含已验证的原型。以下四个坑都是实测踩过的：
1. 空 lambda `{}` 必须算关闭型默认（本次最危险的三个参数都是回调）
2. `->` 不能被当作泛型闭括号（否则 ChatInputBar 只解析出 2 个参数而非 67）
3. 基线 key 不能用行号（编辑后全员报警），用「文件+函数名+第N次出现」
4. 只统计顶层命名参数，不统计嵌套里的（否则会把嵌套赋值误判成已传）
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = 'app/src/main/java/'
BASELINE = ROOT / 'scripts' / 'default_arg_wiring_baseline.json'

# 行为关闭型默认值：漏传后功能静默降级
NOOP = (r'(?:null|false|true|0|0f|0L|""|emptyList\(\)|emptyMap\(\)|emptySet\(\)'
        r'|Unit|Modifier|Modifier\.\w+|\{\s*\}'
        r'|\{\s*(?:_|\w+(?:\s*:\s*[\w.<>?\[\]]+)?)(?:\s*,\s*(?:_|\w+(?:\s*:\s*[\w.<>?\[\]]+)?))*\s*->\s*(?:Unit\s*)?\})')


def strip_comments(text: str) -> str:
    """去掉注释但保留字符串字面量；不剥字符串里的 //（URL 常见）。"""
    out: list[str] = []
    i, n = 0, len(text)
    in_line = in_str = in_raw = False
    block_depth = 0
    while i < n:
        c = text[i]
        nxt = text[i + 1] if i + 1 < n else ''
        if in_line:
            if c == '\n':
                in_line = False
                out.append('\n')
            else:
                out.append(' ')
            i += 1
            continue
        if block_depth:
            if c == '/' and nxt == '*':
                block_depth += 1
                out.extend((' ', ' '))
                i += 2
            elif c == '*' and nxt == '/':
                block_depth -= 1
                out.extend((' ', ' '))
                i += 2
            else:
                out.append('\n' if c == '\n' else ' ')
                i += 1
            continue
        if in_raw:
            if text.startswith('"""', i):
                out.extend('"""')
                in_raw = False
                i += 3
            else:
                out.append(c)
                i += 1
            continue
        if in_str:
            out.append(c)
            if c == '\\' and i + 1 < n:
                out.append(nxt)
                i += 2
                continue
            if c == '"':
                in_str = False
            i += 1
            continue
        if text.startswith('"""', i):
            in_raw = True
            out.extend('"""')
            i += 3
            continue
        if c == '"':
            in_str = True
            out.append(c)
            i += 1
            continue
        if c == "'":
            out.append(c)
            i += 1
            while i < n:
                out.append(text[i])
                if text[i] == '\\' and i + 1 < n:
                    out.append(text[i + 1])
                    i += 2
                    continue
                if text[i] == "'":
                    i += 1
                    break
                i += 1
            continue
        if c == '/' and nxt == '/':
            in_line = True
            out.extend((' ', ' '))
            i += 2
            continue
        if c == '/' and nxt == '*':
            block_depth = 1
            out.extend((' ', ' '))
            i += 2
            continue
        out.append(c)
        i += 1
    return ''.join(out)


def split_top(s: str) -> list[str]:
    """按顶层逗号切分；不把 `<`/`>` 当括号，避免比较表达式 `a < b` 破坏顶层切分。"""
    parts, d, cur, k = [], 0, '', 0
    while k < len(s):
        if s.startswith('->', k):
            cur += '->'
            k += 2
            continue
        ch = s[k]
        if ch in '([{':
            d += 1
        elif ch in ')]}':
            d -= 1
        if ch == ',' and d == 0:
            parts.append(cur)
            cur = ''
        else:
            cur += ch
        k += 1
    if cur.strip():
        parts.append(cur)
    return parts


def close_paren(src: str, open_idx: int) -> int:
    d, k = 1, open_idx + 1
    while k < len(src) and d > 0:
        if src[k] == '(':
            d += 1
        elif src[k] == ')':
            d -= 1
        k += 1
    return k - 1


def kt_files() -> list[str]:
    # 候选工作树包含尚未 stage 的新组件；不能等到提交之后才检查迁出的调用。
    r = subprocess.run(['git', 'ls-files', '-z', '--cached', '--others', '--exclude-standard', '--', SRC],
                       cwd=ROOT, capture_output=True, text=True, check=True)
    return sorted({f for f in r.stdout.split('\0') if f.endswith('.kt') and (ROOT / f).is_file()})


def mask_literals(text: str) -> str:
    """把字符串/字符字面量内容掩为空格，保留长度与换行，避免其中的括号/逗号干扰解析。"""
    out: list[str] = []
    i, n = 0, len(text)
    while i < n:
        if text.startswith('"""', i):
            out.extend('   ')
            i += 3
            while i < n and not text.startswith('"""', i):
                out.append('\n' if text[i] == '\n' else ' ')
                i += 1
            if i < n:
                out.extend('   ')
                i += 3
            continue
        c = text[i]
        if c in ('"', "'"):
            quote = c
            out.append(' ')
            i += 1
            while i < n:
                ch = text[i]
                if ch == '\\' and i + 1 < n:
                    out.append(' ')
                    out.append('\n' if text[i + 1] == '\n' else ' ')
                    i += 2
                    continue
                if ch == quote:
                    out.append(' ')
                    i += 1
                    break
                out.append('\n' if ch == '\n' else ' ')
                i += 1
            continue
        out.append(c)
        i += 1
    return ''.join(out)


def declarations() -> dict[str, set[str]]:
    """函数名 → 该函数所有「行为关闭型默认值」参数名。仅收唯一定义的函数。"""
    decl: dict[str, list[set[str]]] = {}
    for f in kt_files():
        try:
            lines = (ROOT / f).read_text(encoding='utf-8').splitlines()
        except Exception:
            continue
        for i, l in enumerate(lines):
            m = re.match(
                r'^\s*(?:internal |private |public )?(?:@\w+(?:\([^)]*\))?\s*)*fun\s+(\w+)\s*\($',
                l)
            if not m:
                continue
            depth, buf = 0, []
            for j in range(i, min(i + 140, len(lines))):
                depth += lines[j].count('(') - lines[j].count(')')
                buf.append(lines[j])
                if depth <= 0 and j > i:
                    break
            sig = '\n'.join(buf)
            defs = {pm.group(1) for pm in re.finditer(
                r'^    (\w+)\s*:[^=\n]*=\s*' + NOOP + r'\s*,?\s*$', sig, re.M)}
            if defs:
                decl.setdefault(m.group(1), []).append(defs)
    # 只收唯一定义的（重名函数无法可靠推导契约）
    return {k: v[0] for k, v in decl.items() if len(v) == 1}


def scan(decl: dict[str, set[str]]) -> dict[str, list[str]]:
    """返回 {文件:第N次调用|函数: [省略参数]}。

    key 刻意不含行号——行号在任何编辑后漂移，会导致全员报警。
    """
    out: dict[str, list[str]] = {}
    for f in kt_files():
        try:
            src = (ROOT / f).read_text(encoding='utf-8')
        except Exception:
            continue
        masked = mask_literals(strip_comments(src))
        for name, defs in decl.items():
            ordinal = -1
            for m in re.finditer(r'(?<![\w.])' + re.escape(name) + r'\s*\(', masked):
                ordinal += 1
                ls = masked.rfind('\n', 0, m.start()) + 1
                # 定义行不占序号
                if re.search(r'fun\s+' + re.escape(name) + r'\s*\(', masked[ls:m.end()]):
                    ordinal -= 1
                    continue
                open_idx = masked.index('(', m.start())
                args = masked[open_idx + 1:close_paren(masked, open_idx)]
                # 只取顶层命名参数
                passed = set()
                for seg in split_top(args):
                    am = re.match(r'\s*(\w+)\s*=(?!=)', seg)
                    if am:
                        passed.add(am.group(1))
                omitted = sorted(defs - passed)
                if omitted:
                    out[f'{f}:{ordinal}|{name}'] = omitted
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--update-baseline', action='store_true',
                    help='重写基线快照（有意新增省略时用，理由写进提交信息）')
    ap.add_argument('--quiet', action='store_true')
    args = ap.parse_args()

    decl = declarations()
    if not decl:
        print('[FAIL] 未解析到任何带默认值参数的函数；解析器可能已失效。')
        print('        拒绝以「没有发现问题」上报——这通常意味着正则或文件路径变了。')
        return 1

    cur = scan(decl)

    if args.update_baseline:
        BASELINE.write_text(
            json.dumps(cur, ensure_ascii=False, indent=1, sort_keys=True),
            encoding='utf-8')
        print(f'[PASS] 基线已更新：{len(cur)} 处省略（解析函数 {len(decl)} 个）')
        print(f'       文件：{BASELINE.relative_to(ROOT)}')
        print('       请在提交信息里说明每一处放宽的理由。')
        return 0

    if not BASELINE.is_file():
        print(f'[FAIL] 基线缺失：{BASELINE.relative_to(ROOT)}')
        print('       先跑：python3 scripts/check_default_arg_wiring.py --update-baseline')
        return 1

    base = json.loads(BASELINE.read_text(encoding='utf-8'))

    # 报警一：新增的省略（本次 bug 的直接形态）
    added = {k: v for k, v in cur.items() if k not in base}
    # 报警二：已有调用点又少传了参数
    worsened = {k: sorted(set(v) - set(base[k]))
                for k, v in cur.items()
                if k in base and set(v) - set(base[k])}
    # 提示：省略减少（好事）
    improved = [k for k, v in cur.items()
                if k in base and set(base[k]) - set(v)]

    if added or worsened:
        print('[FAIL] 发现新增的默认值参数漏传（编译不报错，功能会静默失效）：')
        print()
        for k in sorted(added):
            loc, name = k.rsplit('|', 1)
            print(f'  - {loc.split(":")[0]}  调用 {name}()')
            print(f'      漏传：{", ".join(added[k])}')
        for k in sorted(worsened):
            loc, name = k.rsplit('|', 1)
            print(f'  - {loc.split(":")[0]}  调用 {name}()  追加漏传：{", ".join(worsened[k])}')
        print()
        print('  这些参数有默认值，编译不会报错，但功能会静默降级：')
        print('    面板打开全是 0 / 按钮点了没反应 / 样式切换不生效。')
        print()
        print('  处理：')
        print('    1. 把参数显式传下去（首选）；')
        print('    2. 确属有意省略的，跑 --update-baseline 并把理由写进提交信息。')
        return 1

    # 结论行始终输出（--quiet 只压制明细）：门禁要能区分「通过」与「没跑」。
    print(f'[PASS] {len(cur)} 处默认值参数省略均在基线内（解析函数 {len(decl)} 个）')
    if improved and not args.quiet:
        print(f'  （{len(improved)} 处省略已减少，可跑 --update-baseline 收紧基线）')
    return 0


if __name__ == '__main__':
    sys.exit(main())
