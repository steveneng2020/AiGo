#!/usr/bin/env python3
"""死字符串检查：strings.xml 里定义了、但全仓没有任何引用的资源。

【为什么需要】
2026-12-12 真机验收发现插话的「已打断当前回复，正在优先处理这条新要求。」
（chat_interjection_ack）与气泡上方说明行（chat_bg_user_interjection）整段消失：
字符串还在 strings.xml 里，Kotlin 里的引用却没了——合并上游时被覆盖、重写组件时漏搬，
编译、单测、既有门禁全部通过，用户却在真机上看到缺失。

字符串资源是「实现是否还在」最便宜的哨兵：文案还在、引用没了，几乎一定是功能被回退。

【判定口径】
- 收集 app/src/main/res/values/strings.xml 里的全部 <string name>；
- 引用来源：app/src 下所有 .kt（R.string.name）与 .xml（@string/name）；
- 与 scripts/dead_strings_baseline.json 的基线比对，只报「新增的无引用字符串」。

基线里的条目是历史上确属有意重构/删除后遗留的文案（插件 JSON 工具页、旧 Token 统计表头等），
不允许无理由扩大基线。

【维护】
确属有意删除引用（功能整体下线）时：
    python3 scripts/check_lost_string_refs.py --update-baseline
并在提交信息里说明理由。
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = 'app/src'
STRINGS = ROOT / 'app/src/main/res/values/strings.xml'
BASELINE = ROOT / 'scripts' / 'dead_strings_baseline.json'


def git_grep(pattern: str, paths: list[str]) -> set[str]:
    # 新组件尚未暂存时也必须计入，忽略规则继续生效。
    r = subprocess.run(['git', 'grep', '--untracked', '--exclude-standard', '-h', '-o', '-E', pattern, '--', *paths],
                       cwd=ROOT, capture_output=True, text=True)
    return set(r.stdout.split())


def defined_names() -> set[str]:
    if not STRINGS.exists():
        return set()
    text = STRINGS.read_text(encoding='utf-8')
    return {m.group(1) for m in re.finditer(r'<string name="([^"]+)"', text)}


def referenced_names() -> set[str]:
    kt = git_grep(r'R\.string\.[A-Za-z0-9_]+', [SRC])
    xml = git_grep(r'@string/[A-Za-z0-9_]+', [SRC])
    names = {n.split('R.string.', 1)[1] for n in kt if 'R.string.' in n}
    names |= {n.split('@string/', 1)[1] for n in xml if '@string/' in n}
    return names


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--update-baseline', action='store_true')
    args = ap.parse_args()

    names = defined_names()
    if not names:
        print('[FAIL] 未解析到任何字符串资源；解析器可能已失效（路径或格式变了）。')
        return 1

    dead = names - referenced_names()
    base: set[str] = set()
    if BASELINE.exists():
        base = set(json.loads(BASELINE.read_text(encoding='utf-8')).get('dead', []))

    if args.update_baseline:
        BASELINE.write_text(
            json.dumps({'dead': sorted(dead)}, ensure_ascii=False, indent=1),
            encoding='utf-8')
        print(f'[PASS] 基线已更新：{len(dead)} 个无引用字符串')
        print(f'       文件：{BASELINE.relative_to(ROOT)}')
        return 0

    added = sorted(dead - base)
    removed = sorted(base - dead)

    if added:
        print('[FAIL] 以下字符串已无任何引用，疑似功能被回退（合并覆盖 / 重写漏搬）：')
        for n in added:
            print(f'  - {n}')
        print()
        print('  处理：恢复引用；确属功能下线就删掉字符串并 --update-baseline，')
        print('        理由写进提交信息（基线文件会进 diff，天然可审查）。')
        return 1

    note = f'（基线里 {len(removed)} 项已恢复引用，可跑 --update-baseline 收紧）' if removed else ''
    print(f'[PASS] {len(names)} 个字符串资源；无引用 {len(dead)} 项均在基线内{note}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
