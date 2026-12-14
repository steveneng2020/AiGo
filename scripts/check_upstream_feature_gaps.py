#!/usr/bin/env python3
"""Check that upstream-synced features are not missing pieces in the current tree.

For every upstream commit classified as `merged` or `migrated` in
`scripts/upstream_merge_plan.json`, verify that:
  - every source file it added or modified under app/src/main still exists;
  - every string resource it added to values/strings.xml is still defined.

These are exactly the two shapes of omission we have hit before: a merged file
silently dropped, or a string whose implementation was covered by a later merge.
Fail closed: a missing plan file or an unresolvable commit is an error.
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PLAN = ROOT / "scripts" / "upstream_merge_plan.json"
DECISIONS = {"merged", "migrated"}
STRING_ADDED = re.compile(r'^\+\s*<string name="([^"]+)"', re.M)
STRING_DEFINED = re.compile(r'<string name="([^"]+)"')


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def main() -> int:
    if not PLAN.is_file():
        print(f"[FAIL] 缺少 {PLAN.relative_to(ROOT)}：上游同步登记是漏项检查的唯一依据，缺失即失败")
        return 1
    try:
        plan = json.loads(PLAN.read_text(encoding="utf-8"))
        commits = plan["previous_batch"]["commits"]
    except Exception as exc:  # noqa: BLE001 - 计划文件坏了就是检查不了，必须失败
        print(f"[FAIL] 无法解析上游同步登记：{exc}")
        return 1

    strings_show = git("show", "HEAD:app/src/main/res/values/strings.xml")
    if strings_show.returncode != 0:
        print("[FAIL] 无法读取 HEAD 的 strings.xml")
        return 1
    defined_strings = set(STRING_DEFINED.findall(strings_show.stdout))

    checked = 0
    gaps: list[str] = []
    for item in commits:
        if item.get("decision") not in DECISIONS:
            continue
        sha = item["sha"]
        short = sha[:8]
        names = git("show", "--name-only", "--format=", "--diff-filter=AM", sha).stdout.split()
        if not names:
            gaps.append(f"{short}: 取不到提交改动文件（提交不存在或为空）")
            continue
        checked += 1
        for path in names:
            if not path.startswith("app/src/main/"):
                continue
            if git("cat-file", "-e", f"HEAD:{path}").returncode != 0:
                gaps.append(f"{short}: 上游改动的文件在当前树中不存在：{path}")
        diff = git("show", sha, "--", "app/src/main/res/values/strings.xml").stdout
        for name in sorted(set(STRING_ADDED.findall(diff))):
            if name not in defined_strings:
                gaps.append(f"{short}: 上游新增的字符串在当前 strings.xml 中缺失：{name}")

    if gaps:
        print(f"[FAIL] 上游同步功能漏项 {len(gaps)} 处（已核对 {checked} 个合并/迁移提交）：")
        for gap in gaps:
            print(f"  - {gap}")
        print("  处理：补齐遗漏内容，或在 upstream_merge_plan.json 中把该提交重新分类并写明理由。")
        return 1
    print(f"[PASS] 上游同步无漏项：{checked} 个合并/迁移提交的改动文件与新增字符串均存在")
    return 0


if __name__ == "__main__":
    sys.exit(main())