#!/usr/bin/env python3
"""Fail-closed gate for the automatic CHANGELOG change ledger.

Verifies:
- every commit after the configured baseline touching `app/src/main` has a
  ledger record matching its source subtree and changed files;
- every record has a legal category and `无` has a reason;
- records for the current release form coherent feature groups: repeated
  changes merge by Feature-ID, cancelled features stay cancelled, and two
  different active Feature-IDs sharing evidence symbols are rejected.
"""
from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

from changelog_record import ALLOWED_ACTIONS, reconcile_records
from check_changelog_claims import _read_tree_file, previous_release_tag, versions

ROOT = Path(__file__).resolve().parent.parent
LEDGER_PATH = "scripts/changelog_ledger.jsonl"
BASELINE_PATH = "scripts/changelog_coverage_baseline.json"


def _git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def parse_ledger_text(text: str) -> tuple[list[dict], list[str]]:
    records: list[dict] = []
    problems: list[str] = []
    for line_no, raw in enumerate(text.splitlines(), 1):
        if not raw.strip():
            continue
        try:
            item = json.loads(raw)
        except Exception as exc:
            problems.append(f"台账第 {line_no} 行不是合法 JSON：{exc}")
            continue
        if not isinstance(item, dict):
            problems.append(f"台账第 {line_no} 行必须是 JSON 对象")
            continue
        records.append(item)
    return records, problems


def validate_ledger_records(records: list[dict], expected_commits: list[dict]) -> list[str]:
    problems: list[str] = []
    for index, record in enumerate(records, 1):
        action = record.get("action")
        if action not in ALLOWED_ACTIONS or action == "未分类":
            problems.append(
                f"台账第 {index} 条 action={action!r} 非法；"
                "必须明确为 新增/改进/优化/修复/变更/取消/无"
            )
        if action == "无" and not str(record.get("reason", "")).strip():
            problems.append(f"台账第 {index} 条 action=无 缺少 reason")
        if not str(record.get("feature_id", "")).strip():
            problems.append(f"台账第 {index} 条缺少 feature_id")
        if not str(record.get("source_tree", "")).strip():
            problems.append(f"台账第 {index} 条缺少 source_tree")

    for expected in expected_commits:
        sha = expected["sha"]
        source_tree = expected["source_tree"]
        files = set(expected.get("files") or [])
        matches = [
            record
            for record in records
            if record.get("commit") == sha
            or record.get("source_tree") == source_tree
        ]
        if not matches:
            problems.append(
                f"提交 {sha[:10]}（{expected.get('subject', '')[:60]}）修改了 app/src/main，"
                "但 scripts/changelog_ledger.jsonl 没有对应记录；"
                "提交前运行 `python3 scripts/changelog_record.py --staged --category ... --summary ...`，"
                "或提交后运行 `python3 scripts/changelog_record.py --commits`"
            )
            continue
        for record in matches:
            if record.get("source_tree") != source_tree:
                problems.append(
                    f"提交 {sha[:10]} 的台账 source_tree 不符："
                    f"{record.get('source_tree')} != {source_tree}"
                )
            missing = files - set(record.get("files") or [])
            if missing:
                problems.append(
                    f"提交 {sha[:10]} 的台账文件清单缺少实际改动：{', '.join(sorted(missing))}"
                )
    return problems


def detect_feature_conflicts(summaries: list[dict]) -> list[str]:
    problems: list[str] = []
    active = [
        summary
        for summary in summaries
        if summary.get("status") == "active"
        and summary.get("category") not in (None, "无")
    ]
    for i in range(len(active)):
        for j in range(i + 1, len(active)):
            first, second = active[i], active[j]
            overlap = set(first.get("symbols") or []) & set(second.get("symbols") or [])
            if overlap:
                problems.append(
                    f"Feature-ID `{first['feature_id']}` 与 `{second['feature_id']}` "
                    f"共享证据符号 {', '.join(sorted(overlap)[:8])}；"
                    "如果它们是同一功能的反复修改，请使用相同 Feature-ID 归并"
                )
    return problems


def _expected_commits(since: str, revision: str) -> tuple[list[dict], list[str]]:
    problems: list[str] = []
    if _git("rev-parse", "--verify", "-q", f"{since}^{{commit}}").returncode:
        return [], [f"台账基线提交不存在：{since}"]
    if _git("merge-base", "--is-ancestor", since, revision).returncode:
        return [], [f"台账基线 {since[:10]} 不是当前提交的祖先"]
    result: list[dict] = []
    # 只检查主线第一父提交；真实上游合并带入的第二父历史由 upstream_merge_plan 门禁负责。
    for sha in _git("rev-list", "--first-parent", "--no-merges", f"{since}..{revision}").stdout.splitlines():
        files_out = _git(
            "diff-tree", "--no-commit-id", "--name-only", "-r", "--root", sha, "--", "app/src/main"
        ).stdout.strip()
        if not files_out:
            continue
        files = [line for line in files_out.splitlines() if line.strip()]
        sub = _git("rev-parse", f"{sha}:app/src/main")
        source_tree = sub.stdout.strip() if sub.returncode == 0 else ""
        if not source_tree:
            source_tree = _git("rev-parse", f"{sha}^{{tree}}").stdout.strip()
        subject = _git("show", "-s", "--format=%s", sha).stdout.strip()
        result.append(
            {"sha": sha, "source_tree": source_tree, "files": files, "subject": subject}
        )
    return result, problems


def _allowed_source_trees(base: str | None, revision: str) -> tuple[set[str], set[str] | None]:
    if not base:
        return set(), None
    commits = _git("rev-list", f"{base}..{revision}").stdout.splitlines()
    trees: set[str] = set()
    for sha in commits:
        sub = _git("rev-parse", f"{sha}:app/src/main")
        if sub.returncode == 0 and sub.stdout.strip():
            trees.add(sub.stdout.strip())
    return set(commits), trees


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tree", default="HEAD")
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()

    ledger_text = _read_tree_file(args.tree, LEDGER_PATH)
    if ledger_text is None:
        print(f"[FAIL] 候选 tree 中缺少 {LEDGER_PATH}")
        return 1
    records, problems = parse_ledger_text(ledger_text)

    baseline_text = _read_tree_file(args.tree, BASELINE_PATH)
    if baseline_text is None:
        print(f"[FAIL] 候选 tree 中缺少 {BASELINE_PATH}")
        return 1
    try:
        enforce_after = str(json.loads(baseline_text).get("enforce_after", "")).strip()
    except Exception as exc:
        print(f"[FAIL] 无法解析 {BASELINE_PATH}：{exc}")
        return 1
    if not enforce_after:
        print(f"[FAIL] {BASELINE_PATH} 缺少 enforce_after")
        return 1

    commit_check = _git("rev-parse", "--verify", f"{args.tree}^{{commit}}")
    revision = args.tree if commit_check.returncode == 0 else "HEAD"
    expected, expected_problems = _expected_commits(enforce_after, revision)
    problems.extend(expected_problems)
    problems.extend(validate_ledger_records(records, expected))

    changelog_text = _read_tree_file(args.tree, "CHANGELOG.md")
    version = None
    if changelog_text:
        parsed_versions = versions(changelog_text)
        if parsed_versions:
            version = parsed_versions[0][0].group(1)
    base_tag = previous_release_tag(version) if version else None
    allowed_commits, allowed_trees = _allowed_source_trees(base_tag, revision)
    summaries = reconcile_records(
        records,
        allowed_commits=allowed_commits if base_tag else None,
        allowed_source_trees=allowed_trees if base_tag else None,
    )
    problems.extend(detect_feature_conflicts(summaries))

    if problems:
        print("[FAIL] 更新日记台账检查：")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    if not args.quiet:
        print(
            f"[PASS] 更新日记台账：基线后生产提交 {len(expected)} 个均有记录且分类合规，"
            f"当前发布区间归并 Feature {len(summaries)} 个，无冲突"
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
