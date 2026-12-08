#!/usr/bin/env python3
"""检查自研代码是否「独立成块」，防止混进上游高频活跃文件。

【为什么有这条】(用户 2026-12-09 明确要求，见 ~/.aicode/standards/上游同步.md)

本项目 fork 自 jieapi/AiCode。合并铁律（check_upstream_reuse.py）管
「合上游时少改」，但管不住另一半问题：**自研功能直接插进上游高频
活跃文件的函数体内部**。

实测（2026-12-09 审计）：AIChatPanel.kt 上游 90 天改 110 次，本地在
它内部插了 6 块自研功能——每次合并上游都要在 6 个位置手工重解。

【判据】

对同时满足以下两个条件的文件，要求提交信息里有 SelfDev-Placement 标记：

1. 上游近 90 天活跃：`git log --since=<90天前> upstream/main -- <file>`
   计数 >= ACTIVE_THRESHOLD（10 次提交）；
2. 本地相对上游改动行数 > CHANGED_LINES_THRESHOLD（30 行）。

- 本地**新增**（上游不存在）的文件不判——它们本身就是独立成块的；
- `scripts/selfdev_placement_baseline.json` 里的文件豁免（每项必须带
  `plan` 字段说明迁出计划），基线不允许无理由长期豁免；
- 基线之外的文件命中阈值且提交信息缺 `SelfDev-Placement:` → 失败。

【如何消除告警】

二选一：
1. 把自研代码迁到独立文件（推荐，参照 HandoffDialogs.kt 的抽法）；
2. 提交信息里写一行 `SelfDev-Placement: <原因与迁出计划>`。

检查「本提交」新增的超标文件：用 `git log -1 --numstat HEAD` 与基线比对，
只对「本提交新进入超标状态」的文件要求提交信息标记——存量已豁免在基线里。
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from datetime import date, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASELINE = ROOT / "scripts" / "selfdev_placement_baseline.json"

ACTIVE_THRESHOLD = 10  # 上游 90 天内改动次数
CHANGED_LINES_THRESHOLD = 30  # 本地相对上游的改动行数


def git(*args: str) -> str:
    r = subprocess.run(["git", *args], capture_output=True, text=True, cwd=ROOT)
    return r.stdout


def files_in_upstream(path: str) -> bool:
    """文件在上游是否存在（不存在 = 本地新增，是独立成块，不判）。"""
    # cat-file -e 用退出码表达存在性（0=存在），stdout 恒为空，不能拿输出当判据
    r = subprocess.run(
        ["git", "cat-file", "-e", f"upstream/main:{path}"],
        capture_output=True, text=True, cwd=ROOT,
    )
    return r.returncode == 0


def upstream_active_counts(since: str) -> dict[str, int]:
    """上游近 N 天每个文件的提交改动次数。"""
    counts: dict[str, int] = {}
    out = git("log", "--name-only", "--pretty=format:", f"--since={since}", "upstream/main")
    for line in out.splitlines():
        f = line.strip()
        if f:
            counts[f] = counts.get(f, 0) + 1
    return counts


def local_changed_lines() -> dict[str, int]:
    """本地相对 upstream/main 每个文件的改动行数。"""
    out = git("diff", "upstream/main", "--numstat")
    changed: dict[str, int] = {}
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) < 3:
            continue
        added, deleted, path = parts[0], parts[1], parts[2]
        try:
            n = (int(added) if added != "-" else 0) + (int(deleted) if deleted != "-" else 0)
        except ValueError:
            continue
        if n:
            changed[path] = n
    return changed


def load_baseline() -> dict[str, dict]:
    if not BASELINE.is_file():
        return {}
    data = json.loads(BASELINE.read_text(encoding="utf-8"))
    entries = data.get("files", data if isinstance(data, list) else [])
    return {e["path"]: e for e in entries if isinstance(e, dict) and "path" in e}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--commit", help="检查指定提交（默认 HEAD）的提交信息")
    parser.add_argument("--list", action="store_true", help="列出当前全部超标文件（含豁免）")
    args = parser.parse_args()

    since = (date.today() - timedelta(days=90)).isoformat()
    active = upstream_active_counts(since)
    changed = local_changed_lines()
    baseline = load_baseline()

    violations: list[str] = []  # 基线外、本提交新命中的
    baseline_problems: list[str] = []  # 基线里缺 plan 的

    for path, n_changed in sorted(changed.items()):
        n_active = active.get(path, 0)
        if n_active < ACTIVE_THRESHOLD or n_changed <= CHANGED_LINES_THRESHOLD:
            continue
        if not files_in_upstream(path):
            continue  # 本地新增文件 = 独立成块
        entry = baseline.get(path)
        if entry is not None:
            if not entry.get("plan"):
                baseline_problems.append(f"{path}：基线条目缺 plan 字段")
            continue
        # 基线外：只有「本提交改了这个文件」才要求提交信息标记，
        # 否则历史遗留会在每次门禁都响（基线就是给历史遗留的）。
        commit = args.commit or "HEAD"
        touched = git("log", "-1", "--name-only", "--pretty=format:", commit)
        if path in touched.splitlines():
            msg = git("log", "-1", "--pretty=%B", commit)
            if "SelfDev-Placement:" not in msg:
                violations.append(
                    f"{path}：上游 90 天改 {n_active} 次、本地改 {n_changed} 行，"
                    "提交信息缺 SelfDev-Placement 标记"
                )

    if args.list:
        print(f"上游活跃阈值: {ACTIVE_THRESHOLD} 次/90天  改动阈值: {CHANGED_LINES_THRESHOLD} 行")
        print(f"{'上游次数':>6} {'本地行数':>6}  豁免  文件")
        for path, n_changed in sorted(changed.items(), key=lambda x: -active.get(x[0], 0)):
            n_active = active.get(path, 0)
            if n_active < ACTIVE_THRESHOLD or n_changed <= CHANGED_LINES_THRESHOLD:
                continue
            mark = "基线" if path in baseline else "新命中"
            print(f"{n_active:>6} {n_changed:>6}  {mark}  {path}")
        return 0

    problems = violations + baseline_problems
    if problems:
        print("[FAIL] 自研代码混入上游高频活跃文件：")
        for p in problems:
            print(f"  - {p}")
        print()
        print("消除方式（二选一）：")
        print("  1. 把自研代码迁到独立文件（推荐，参照 HandoffDialogs.kt）")
        print("  2. 提交信息加一行：SelfDev-Placement: <原因与迁出计划>")
        return 1

    n_exempt = len(baseline)
    print(
        f"[PASS] 自研成块检查通过（豁免基线 {n_exempt} 项，均含迁出计划；"
        "本提交无新增混入）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
