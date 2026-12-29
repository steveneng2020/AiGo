#!/usr/bin/env python3
"""Fail-closed CHANGELOG reverse coverage and commit declaration checker.

`check_changelog_claims.py` proves that entries which already exist are backed by
production code. This checker closes the opposite gap: production changes which
never made it into CHANGELOG.

Checks
------
1. New production Kotlin/Java files under `app/src/main` must be covered by an
   evidence symbol in the top CHANGELOG version, or by a version-scoped waiver
   with a reason.
2. New files containing `@Composable` must be covered by an entry under
   `### 新增` (unless waived), so a new user-visible capability cannot silently
   hide under `### 修复`.
3. Commits after `scripts/changelog_coverage_baseline.json` that touch
   `app/src/main` must carry a `Changelog: 新增|改进|优化|修复|变更|无` trailer.
   `Changelog: 无` requires `Changelog-Reason: <reason>`.
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

from check_changelog_claims import (
    ITEM_ANY,
    ITEM_HIDDEN_SYMBOL,
    ITEM_WITH_SYMBOL,
    ROOT,
    SELF_SECTIONS,
    _read_tree_file,
    previous_release_tag,
    versions,
)

BASELINE_FILE = ROOT / "scripts" / "changelog_coverage_baseline.json"
WAIVER_FILE = ROOT / "scripts" / "changelog_coverage_waivers.json"
SECTION_RE = re.compile(r"^###\s+(.+?)\s*$")
TRAILER_RE = re.compile(
    r"^Changelog:\s*(新增|改进|优化|修复|变更|取消|无)(?:\s*[：:—-]\s*(.*?))?\s*$",
    re.M,
)
REASON_RE = re.compile(r"^Changelog-Reason:\s*(\S.*?)\s*$", re.M)
COMPOSABLE_RE = re.compile(r"^\s*@Composable\b", re.M)


@dataclass(frozen=True)
class Entry:
    section: str
    title: str
    symbols: tuple[str, ...]


def _git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def parse_entries(markdown: str) -> tuple[str | None, list[Entry], list[str]]:
    all_versions = versions(markdown)
    if not all_versions:
        return None, [], ["CHANGELOG 没有合法 SemVer 版本章节"]
    header, body = all_versions[0]
    version = header.group(1)
    entries: list[Entry] = []
    section: str | None = None
    for line in body.splitlines():
        heading = SECTION_RE.match(line)
        if heading:
            section = heading.group(1).strip()
            continue
        if section not in SELF_SECTIONS:
            continue
        item = ITEM_ANY.match(line)
        if not item:
            continue
        with_symbol = ITEM_WITH_SYMBOL.match(line)
        hidden = ITEM_HIDDEN_SYMBOL.search(line)
        if with_symbol:
            symbols = tuple(with_symbol.group(2).split(","))
        elif hidden:
            symbols = tuple(hidden.group(1).split(","))
        else:
            continue
        entries.append(Entry(section=section, title=item.group(1), symbols=symbols))
    return version, entries, []


def _contains_symbol(content: str, symbol: str) -> bool:
    return re.search(
        rf"(?<![A-Za-z0-9_]){re.escape(symbol)}(?![A-Za-z0-9_])", content
    ) is not None


def _waiver_index(waivers: list[dict], version: str) -> tuple[dict[str, str], list[str]]:
    mapping: dict[str, str] = {}
    problems: list[str] = []
    for index, waiver in enumerate(waivers):
        if waiver.get("version") != version:
            continue
        path = str(waiver.get("path", "")).strip()
        reason = str(waiver.get("reason", "")).strip()
        if not path:
            problems.append(f"豁免第 {index + 1} 项缺少 path（版本 {version}）")
            continue
        if not reason:
            problems.append(f"豁免 {path} 缺少 reason（版本 {version}）")
            continue
        if path in mapping:
            problems.append(f"豁免 {path} 重复登记（版本 {version}）")
            continue
        mapping[path] = reason
    return mapping, problems


def evaluate_new_files(
    new_files: dict[str, str],
    entries: list[Entry],
    waivers: list[dict],
    version: str,
) -> list[str]:
    problems: list[str] = []
    waived, waiver_problems = _waiver_index(waivers, version)
    problems.extend(waiver_problems)

    for path in sorted(new_files):
        if path in waived:
            continue
        content = new_files[path]
        covering = [
            entry
            for entry in entries
            if any(_contains_symbol(content, symbol) for symbol in entry.symbols)
        ]
        if not covering:
            problems.append(
                f"新增生产文件 {path} 未被任何 CHANGELOG 条目证据覆盖，"
                "且没有在 scripts/changelog_coverage_waivers.json 登记原因"
            )
            continue
        is_ui = COMPOSABLE_RE.search(content) is not None
        if is_ui and not any(entry.section == "新增" for entry in covering):
            sections = "/".join(sorted({entry.section for entry in covering}))
            problems.append(
                f"新增 UI 文件 {path} 只被「{sections}」章节覆盖；"
                "用户可见新能力必须写入 `### 新增`，或在白名单中说明为何按其它分类处理"
            )
    return problems


def validate_commit_message(sha: str, subject: str, message: str) -> list[str]:
    matches = list(TRAILER_RE.finditer(message))
    short = sha[:10]
    if not matches:
        return [
            f"提交 {short}（{subject}）改动了 app/src/main，但缺少 "
            "`Changelog: 新增|改进|优化|修复|变更|取消|无` 尾注"
        ]
    if len(matches) > 1:
        return [f"提交 {short}（{subject}）出现多个 `Changelog:` 尾注，只能保留一个"]
    category = matches[0].group(1)
    if category == "无":
        reason = REASON_RE.search(message)
        if reason is None or not reason.group(1).strip():
            return [
                f"提交 {short}（{subject}）声明 `Changelog: 无`，"
                "必须附 `Changelog-Reason: <原因>`"
            ]
    return []


def _load_json(path: Path, label: str) -> tuple[object | None, list[str]]:
    if not path.is_file():
        return None, [f"找不到 {label}：{path.relative_to(ROOT)}"]
    try:
        return json.loads(path.read_text(encoding="utf-8")), []
    except Exception as exc:
        return None, [f"无法解析 {label}：{exc}"]


def check_commit_declarations(tree: str, baseline_path: Path = BASELINE_FILE) -> tuple[list[str], int]:
    baseline_data, problems = _load_json(baseline_path, "覆盖基配置")
    if problems:
        return problems, 0
    enforce_after = str(baseline_data.get("enforce_after", "")).strip() if isinstance(baseline_data, dict) else ""
    if not enforce_after:
        return ["覆盖基配置缺少 enforce_after"], 0
    if _git("rev-parse", "--verify", "-q", f"{enforce_after}^{{commit}}").returncode:
        return [f"覆盖基提交不存在：{enforce_after}"], 0
    commit_ref = _git("rev-parse", "--verify", f"{tree}^{{commit}}")
    revision = tree if commit_ref.returncode == 0 else "HEAD"
    if _git("merge-base", "--is-ancestor", enforce_after, revision).returncode:
        return [f"覆盖基提交 {enforce_after[:10]} 不是当前提交的祖先，无法校验提交尾注"], 0
    # 真实上游合并会把第二父历史带入区间；只沿主线第一父检查本地提交，
    # 上游历史由 upstream_merge_plan 门禁单独校验。
    commits = _git("rev-list", "--first-parent", "--no-merges", f"{enforce_after}..{revision}").stdout.splitlines()
    checked = 0
    for sha in commits:
        files = _git(
            "diff-tree", "--no-commit-id", "--name-only", "-r", "--root", sha, "--", "app/src/main"
        ).stdout
        if not files.strip():
            continue
        checked += 1
        subject = _git("show", "-s", "--format=%s", sha).stdout.strip()
        message = _git("show", "-s", "--format=%B", sha).stdout
        problems.extend(validate_commit_message(sha, subject, message))
    return problems, checked


def _new_production_files(base: str, tree: str) -> tuple[dict[str, str], list[str]]:
    diff = _git("diff", "--name-only", "--diff-filter=A", base, tree, "--", "app/src/main")
    if diff.returncode:
        return {}, [f"无法读取新增文件列表：{diff.stderr.strip()}"]
    files: dict[str, str] = {}
    for path in diff.stdout.splitlines():
        if not path.endswith((".kt", ".java")):
            continue
        content = _read_tree_file(tree, path)
        if content is None:
            return {}, [f"无法读取新增文件内容：{path}"]
        files[path] = content
    return files, []


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", help="发布基线 tag；默认取当前 CHANGELOG 版本之前最新的 release tag")
    parser.add_argument("--tree", default="HEAD", help="待检验的 Git tree-ish")
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()

    markdown = _read_tree_file(args.tree, "CHANGELOG.md")
    if markdown is None:
        print(f"[FAIL] 候选 tree {args.tree} 中没有 CHANGELOG.md")
        return 1
    version, entries, problems = parse_entries(markdown)
    if version is None:
        print("[FAIL] " + "; ".join(problems))
        return 1

    waiver_data, waiver_load_problems = _load_json(WAIVER_FILE, "更新日记覆盖白名单")
    problems.extend(waiver_load_problems)
    waivers: list[dict] = []
    if isinstance(waiver_data, dict):
        values = waiver_data.get("waivers", [])
        if isinstance(values, list):
            waivers = [item for item in values if isinstance(item, dict)]
        else:
            problems.append("更新日记覆盖白名单 waivers 必须是数组")
    elif waiver_data is not None:
        problems.append("更新日记覆盖白名单顶层必须是对象")

    base = args.base or previous_release_tag(version)
    new_files_count = 0
    if base is not None:
        if _git("rev-parse", "--verify", "-q", f"{base}^{{commit}}").returncode:
            problems.append(f"基线 tag 不存在：{base}")
        else:
            new_files, file_problems = _new_production_files(base, args.tree)
            problems.extend(file_problems)
            new_files_count = len(new_files)
            problems.extend(evaluate_new_files(new_files, entries, waivers, version))

    commit_problems, commit_count = check_commit_declarations(args.tree)
    problems.extend(commit_problems)

    if problems:
        print("[FAIL] 更新日记反向覆盖/提交声明检查：")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    if not args.quiet:
        base_label = base or "无历史基线"
        print(
            f"[PASS] 更新日记覆盖与提交声明：{version} 新增生产文件 {new_files_count} 个均已覆盖/豁免，"
            f"基线后生产提交尾注 {commit_count} 个均合规（基线 {base_label}）"
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
