#!/usr/bin/env python3
"""Check that upstream-synced features are not missing pieces in the current tree.

For every upstream commit classified as `merged` or `migrated` in
`scripts/upstream_merge_plan.json`, verify that:
  - every source file it added or modified under app/src/main still exists
    (following renames made later in the same batch);
  - every string resource it added to values/strings.xml is still defined.

These are exactly the two shapes of omission we have hit before: a merged file
silently dropped, or a string whose implementation was covered by a later merge.
Fail closed: a missing plan file or an unresolvable commit is an error.

Merge commits are checked against their first parent (`-m --first-parent`)
instead of being skipped. `--tree` selects the tree snapshot to verify.
"""
from __future__ import annotations

import argparse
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
CHUNK = re.compile(r'^@@@([0-9a-f]{40})$', re.M)

# AiGo 已下掉赞助入口，这些上游文件按产品决策不保留，不属于漏搬。
EXCLUDED_PATHS = {
    "app/src/main/java/com/aicode/feature/settings/presentation/component/SponsorSection.kt",
    "app/src/main/java/com/aicode/feature/settings/data/remote/SponsorCatalog.kt",
    "app/src/main/java/com/aicode/feature/settings/presentation/SponsorViewModel.kt",
}


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def parse_name_sections(text: str) -> dict[str, list[str]]:
    out: dict[str, list[str]] = {}
    current = None
    for line in text.splitlines():
        if line.startswith("@@@"):
            current = line[3:].strip()
            out.setdefault(current, [])
        elif current and line.strip():
            out[current].append(line.strip())
    return out


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tree", default="HEAD", help="git tree-ish，默认为 HEAD")
    args = parser.parse_args()
    tree = args.tree

    if not PLAN.is_file():
        print(f"[FAIL] 缺少 {PLAN.relative_to(ROOT)}：上游同步登记是漏项检查的唯一依据，缺失即失败")
        return 1
    try:
        plan = json.loads(PLAN.read_text(encoding="utf-8"))
        commits = plan["previous_batch"]["commits"]
    except Exception as exc:  # noqa: BLE001 - 计划文件坏了就是检查不了，必须失败
        print(f"[FAIL] 无法解析上游同步登记：{exc}")
        return 1

    strings_show = git("show", f"{tree}:app/src/main/res/values/strings.xml")
    if strings_show.returncode != 0:
        print(f"[FAIL] 无法读取 {tree} 的 strings.xml")
        return 1
    defined_strings = set(STRING_DEFINED.findall(strings_show.stdout))

    head_paths = set(git("ls-tree", "-r", "--name-only", tree).stdout.splitlines())
    rename_map: dict[str, str] = {}
    renames = git(
        "log", "--diff-filter=R", "--name-status", "--format=",
        "--find-renames", "-m", "HEAD"
    )
    for line in renames.stdout.splitlines():
        parts = line.split("\t")
        if len(parts) >= 3 and parts[0].startswith("R"):
            rename_map[parts[1]] = parts[2]
    # 工作树/目标快照相对 HEAD 的未提交重命名也纳入映射，保证 --tree 口径一致。
    pending_renames = git("diff", "--name-status", "-M", "HEAD", tree)
    for line in pending_renames.stdout.splitlines():
        parts = line.split("\t")
        if len(parts) >= 3 and parts[0].startswith("R"):
            rename_map[parts[1]] = parts[2]

    def current_path(path: str) -> str | None:
        seen: set[str] = set()
        while path not in seen:
            seen.add(path)
            if path in head_paths:
                return path
            if path not in rename_map:
                return None
            path = rename_map[path]
        return None

    selected = [item["sha"] for item in commits if item.get("decision") in DECISIONS]
    if not selected:
        print("[PASS] 上游同步无漏项：没有需要核对的合并/迁移提交")
        return 0

    show_text = git(
        "log", "--no-walk=unsorted", "-m", "--first-parent", "--name-only",
        "--format=@@@%H", "--diff-filter=AM", *selected
    ).stdout
    names_by_sha = parse_name_sections(show_text)
    diff_text = git(
        "log", "--no-walk=unsorted", "-m", "--first-parent", "-p", "--format=@@@%H",
        *selected, "--", "app/src/main/res/values/strings.xml"
    ).stdout
    sections: dict[str, str] = {}
    heads = list(CHUNK.finditer(diff_text))
    for index, match in enumerate(heads):
        end = heads[index + 1].start() if index + 1 < len(heads) else len(diff_text)
        sections[match.group(1)] = diff_text[match.end():end]

    checked = 0
    gaps: list[str] = []
    for item in commits:
        if item.get("decision") not in DECISIONS:
            continue
        sha = item["sha"]
        short = sha[:8]
        names = names_by_sha.get(sha, [])
        if not names:
            # 纯删除/重命名提交没有 AM 文件：提交存在就不算缺失；只有查不到提交才报错。
            exists = git("cat-file", "-e", f"{sha}^{{commit}}")
            if exists.returncode != 0:
                gaps.append(f"{short}: 取不到提交改动文件（提交不存在或为空）")
            else:
                checked += 1
            continue
        checked += 1
        for path in names:
            if path in EXCLUDED_PATHS:
                continue
            if current_path(path) is None:
                gaps.append(f"{short}: 上游改动的文件在当前树中不存在：{path}")
        diff = sections.get(sha, "")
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
