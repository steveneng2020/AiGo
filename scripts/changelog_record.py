#!/usr/bin/env python3
"""Automatically record user-facing change facts into the CHANGELOG ledger.

Two entry modes:
  --staged    Before commit: scan staged `app/src/main` diff, append a record
              keyed by the staged app/src/main subtree hash, then stage ledger.
  --commits   After commit: record all missing commits touching `app/src/main`
              since `scripts/changelog_coverage_baseline.json`'s `enforce_after`.
  --reconcile Print merged feature summaries (repeated changes/cancellations).

The record captures facts from git diff; category and optional Feature-ID are
explicit metadata. When Feature-ID is omitted, matching uses changed files and
symbols so iterating on the same code area lands in the same feature.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LEDGER_FILE = ROOT / "scripts" / "changelog_ledger.jsonl"
BASELINE_FILE = ROOT / "scripts" / "changelog_coverage_baseline.json"

ALLOWED_ACTIONS = ("新增", "改进", "优化", "修复", "变更", "取消", "无")
ACTION_SET = set(ALLOWED_ACTIONS)
TRAILER_RE = re.compile(
    r"^Changelog:\s*(新增|改进|优化|修复|变更|取消|无)(?:\s*[：:—-]\s*(.*?))?\s*$",
    re.M,
)
FEATURE_RE = re.compile(r"^Feature-ID:\s*(\S.*?)\s*$", re.M)
REASON_RE = re.compile(r"^Changelog-Reason:\s*(\S.*?)\s*$", re.M)
DECL_RE = re.compile(
    r"(?:"
    r"(?:data\s+|sealed\s+|enum\s+)?class\s+([A-Za-z_][A-Za-z0-9_]*)"
    r"|object\s+([A-Za-z_][A-Za-z0-9_]*)"
    r"|interface\s+([A-Za-z_][A-Za-z0-9_]*)"
    r"|typealias\s+([A-Za-z_][A-Za-z0-9_]*)"
    r"|(?:suspend\s+)?fun\s+(?:<[^>]+>\s*)?(?:[A-Za-z_][A-Za-z0-9_.?]*\.)?([A-Za-z_][A-Za-z0-9_]*)"
    r"|(?:const\s+)?(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)"
    r")"
)
STRING_RE = re.compile(r'<string\b[^>]*\bname="([A-Za-z_][A-Za-z0-9_]*)"')
SLUG_RE = re.compile(r"[^a-z0-9]+")
# 局部变量/通用中间名不是稳定证据，跨功能共享会造成误归并或冲突误报。
GENERIC_SYMBOLS = frozenset({
    "result", "state", "step", "event", "now", "parent", "temp", "tmp", "cfg", "pid", "proc",
    "remaining", "summary", "description", "exhausted",
    "text", "name", "context", "id", "index",
    "bytes", "kind", "capabilities", "entry", "snapshot", "target", "total",
    "self", "entries", "tokens", "stat", "path", "input", "reason", "keywords",
    "key", "names", "ok", "model", "body", "dir", "obj", "parsed", "parse", "payload", "stored"
})


def _git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def _load_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def load_ledger(path: Path | None = None) -> list[dict]:
    path = path or LEDGER_FILE
    if not path.is_file():
        return []
    records: list[dict] = []
    for line_no, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip():
            continue
        try:
            item = json.loads(raw)
        except Exception as exc:
            raise ValueError(f"{path.name}:{line_no} 不是合法 JSON：{exc}") from exc
        if not isinstance(item, dict):
            raise ValueError(f"{path.name}:{line_no} 必须是 JSON 对象")
        records.append(item)
    return records


def save_ledger(records: list[dict], path: Path | None = None) -> None:
    path = path or LEDGER_FILE
    for record in records:
        if not isinstance(record, dict):
            raise ValueError("台账记录必须是对象")
    lines = [json.dumps(record, ensure_ascii=False, separators=(",", ":")) for record in records]
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")


def parse_diff_facts(diff_text: str) -> dict[str, list[str]]:
    files: set[str] = set()
    symbols: set[str] = set()
    strings_added: set[str] = set()
    strings_removed: set[str] = set()
    current = ""
    for raw in diff_text.splitlines():
        if raw.startswith("+++ b/"):
            path = raw[6:]
            if path.startswith("app/src/main/"):
                files.add(path)
            current = path
            continue
        if raw.startswith("--- a/"):
            path = raw[6:]
            if path.startswith("app/src/main/"):
                files.add(path)
            continue
        if raw.startswith("+++") or raw.startswith("---") or not current:
            continue
        if not (raw.startswith("+") or raw.startswith("-")):
            continue
        added = raw.startswith("+")
        line = raw[1:]
        if current.endswith((".kt", ".java")):
            stripped = line.lstrip()
            if stripped.startswith("//") or stripped.startswith("*") or stripped.startswith("/*"):
                continue
            for match in DECL_RE.finditer(line):
                symbol = next((group for group in match.groups() if group), None)
                if symbol and symbol not in GENERIC_SYMBOLS:
                    symbols.add(symbol)
        elif current.endswith(".xml"):
            names = STRING_RE.findall(line)
            if added:
                strings_added.update(names)
            else:
                strings_removed.update(names)
    return {
        "files": sorted(files),
        "symbols": sorted(symbols),
        "strings_added": sorted(strings_added),
        "strings_removed": sorted(strings_removed),
    }


def _feature_index(records: list[dict]) -> dict[str, dict]:
    index: dict[str, dict] = {}
    for position, record in enumerate(records):
        fid = str(record.get("feature_id", "")).strip()
        if not fid:
            continue
        item = index.setdefault(
            fid,
            {"files": set(), "symbols": set(), "last_position": position},
        )
        item["files"].update(record.get("files") or [])
        item["symbols"].update(
            symbol for symbol in record.get("symbols") or [] if symbol not in GENERIC_SYMBOLS
        )
        item["symbols"].update(record.get("strings_added") or [])
        item["symbols"].update(record.get("strings_removed") or [])
        item["last_position"] = position
    return index


def match_feature(
    records: list[dict], files: list[str], symbols: list[str], strings: list[str]
) -> tuple[str | None, list[str]]:
    new_files = set(files)
    new_symbols = set(symbols) | set(strings)
    if not new_files and not new_symbols:
        return None, []
    index = _feature_index(records)
    candidates: list[tuple[tuple[int, float, int], str]] = []
    for fid, item in index.items():
        symbol_overlap = len(new_symbols & item["symbols"])
        file_overlap = len(new_files & item["files"]) / max(1, len(new_files))
        if symbol_overlap or file_overlap >= 0.5:
            candidates.append(((symbol_overlap, file_overlap, item["last_position"]), fid))
    if not candidates:
        return None, []
    candidates.sort(key=lambda pair: pair[0], reverse=True)
    best_score = candidates[0][0][:2]
    winners = [fid for score, fid in candidates if score[:2] == best_score]
    related = [fid for _, fid in candidates if fid != winners[0]]
    return winners[0], related


def _new_feature_id(summary: str, files: list[str], symbols: list[str]) -> str:
    basis = symbols[0] if symbols else Path(files[0]).stem if files else summary
    slug = SLUG_RE.sub("-", basis.lower()).strip("-")[:32] or "feature"
    digest = hashlib.sha1(f"{summary}\n{files}\n{symbols}".encode("utf-8")).hexdigest()[:7]
    return f"feature-{slug}-{digest}"


def _parse_trailer_metadata(message: str, subject: str) -> tuple[str, str, str, str]:
    trailer = TRAILER_RE.search(message)
    if trailer:
        action = trailer.group(1)
        summary = (trailer.group(2) or "").strip() or subject
    else:
        action = "未分类"
        summary = subject
    feature_match = FEATURE_RE.search(message)
    feature_id = feature_match.group(1).strip() if feature_match else ""
    reason_match = REASON_RE.search(message)
    reason = reason_match.group(1).strip() if reason_match else ""
    return action, summary, feature_id, reason


def _source_tree_for_index() -> str:
    tree = _git("write-tree")
    if tree.returncode:
        raise RuntimeError(tree.stderr.strip() or "git write-tree 失败")
    tree_hash = tree.stdout.strip()
    sub = _git("rev-parse", f"{tree_hash}:app/src/main")
    return sub.stdout.strip() if sub.returncode == 0 else tree_hash


def _commit_source_tree(sha: str) -> str:
    sub = _git("rev-parse", f"{sha}:app/src/main")
    if sub.returncode == 0 and sub.stdout.strip():
        return sub.stdout.strip()
    head = _git("rev-parse", f"{sha}^{{tree}}")
    return head.stdout.strip()


def _new_record(
    *,
    commit: str | None,
    source_tree: str,
    action: str,
    summary: str,
    reason: str,
    feature_id: str | None,
    related: list[str],
    facts: dict[str, list[str]],
    recorded_at: str | None = None,
) -> dict:
    return {
        "schema": 1,
        "recorded_at": recorded_at or datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "commit": commit,
        "source_tree": source_tree,
        "feature_id": feature_id,
        "action": action,
        "summary": summary,
        "reason": reason,
        "files": facts.get("files", []),
        "symbols": facts.get("symbols", []),
        "strings_added": facts.get("strings_added", []),
        "strings_removed": facts.get("strings_removed", []),
        "related_features": sorted(set(related)),
    }


def record_staged(args: argparse.Namespace) -> int:
    action = args.category
    if action not in ACTION_SET:
        print(f"[FAIL] 非法分类：{action}；允许：{'/'.join(ALLOWED_ACTIONS)}")
        return 1
    if action == "无" and not (args.reason or "").strip():
        print("[FAIL] `--category 无` 必须同时提供 `--reason <原因>`")
        return 1
    summary = (args.summary or "").strip()
    if not summary:
        print("[FAIL] `--staged` 必须提供 `--summary <摘要>`")
        return 1
    diff = _git("diff", "--cached", "--unified=0", "HEAD", "--", "app/src/main")
    if diff.returncode:
        print(f"[FAIL] 无法读取 staged diff：{diff.stderr.strip()}")
        return 1
    facts = parse_diff_facts(diff.stdout)
    if not facts["files"]:
        print("[FAIL] 没有暂存的 app/src/main 改动；先 git add 再运行本命令")
        return 1
    records = load_ledger()
    existing_ids = {str(r.get("feature_id", "")) for r in records if r.get("feature_id")}
    explicit = (args.feature_id or "").strip()
    related: list[str] = []
    if explicit:
        feature_id = explicit
    else:
        feature_id, related = match_feature(
            records, facts["files"], facts["symbols"],
            facts["strings_added"] + facts["strings_removed"],
        )
        if not feature_id:
            feature_id = _new_feature_id(summary, facts["files"], facts["symbols"])
    if action == "取消" and feature_id not in existing_ids:
        print("[FAIL] `--category 取消` 必须匹配已有 Feature-ID 或显式提供已有 `--feature-id`")
        return 1
    source_tree = _source_tree_for_index()
    record = _new_record(
        commit=None,
        source_tree=source_tree,
        action=action,
        summary=summary,
        reason=(args.reason or "").strip(),
        feature_id=feature_id,
        related=related,
        facts=facts,
    )
    records.append(record)
    save_ledger(records)
    print(
        f"[RECORDED] feature={feature_id} action={action} source_tree={source_tree[:12]} "
        f"files={len(facts['files'])} symbols={len(facts['symbols'])}"
    )
    if related:
        print(f"  related_features={','.join(related)}（如确认同一功能请下次显式使用 Feature-ID）")
    print("下一步：git add scripts/changelog_ledger.jsonl 并一并提交")
    return 0


def _diff_for_commit(sha: str) -> str:
    parent = _git("rev-parse", f"{sha}^")
    if parent.returncode == 0:
        diff = _git("diff", "--unified=0", parent.stdout.strip(), sha, "--", "app/src/main")
        if diff.returncode == 0:
            return diff.stdout
    fallback = _git(
        "show", "--format=", "--unified=0", "--no-color", sha, "--", "app/src/main"
    )
    return fallback.stdout


def record_commits(args: argparse.Namespace) -> int:
    if args.since:
        since = args.since
    else:
        baseline = _load_json(BASELINE_FILE)
        since = str(baseline.get("enforce_after", "")).strip()
    if not since:
        print("[FAIL] 找不到台账基线 enforce_after")
        return 1
    if _git("rev-parse", "--verify", "-q", f"{since}^{{commit}}").returncode:
        print(f"[FAIL] 基线提交不存在：{since}")
        return 1
    revs = _git("rev-list", "--first-parent", "--no-merges", f"{since}..HEAD").stdout.splitlines()
    if not revs:
        print("[OK] 基线后没有需要补录的提交")
        return 0
    records = load_ledger()
    recorded_commits = {str(r.get("commit")) for r in records if r.get("commit")}
    recorded_trees = {str(r.get("source_tree")) for r in records if r.get("source_tree")}
    added = 0
    for sha in revs:
        files_out = _git(
            "diff-tree", "--no-commit-id", "--name-only", "-r", "--root", sha, "--", "app/src/main"
        ).stdout.strip()
        if not files_out:
            continue
        source_tree = _commit_source_tree(sha)
        if sha in recorded_commits or source_tree in recorded_trees:
            continue
        subject = _git("show", "-s", "--format=%s", sha).stdout.strip()
        message = _git("show", "-s", "--format=%B", sha).stdout
        action, summary, trailer_fid, reason = _parse_trailer_metadata(message, subject)
        facts = parse_diff_facts(_diff_for_commit(sha))
        if trailer_fid:
            feature_id = trailer_fid
            related: list[str] = []
        else:
            feature_id, related = match_feature(
                records, facts["files"], facts["symbols"],
                facts["strings_added"] + facts["strings_removed"],
            )
            if not feature_id:
                feature_id = _new_feature_id(summary, facts["files"], facts["symbols"])
        if action == "取消":
            existing_ids = {str(r.get("feature_id", "")) for r in records if r.get("feature_id")}
            if feature_id not in existing_ids:
                print(f"[FAIL] {sha[:10]} 是取消记录但没有匹配到已有 Feature-ID")
                return 1
        records.append(
            _new_record(
                commit=sha,
                source_tree=source_tree,
                action=action,
                summary=summary,
                reason=reason,
                feature_id=feature_id,
                related=related,
                facts=facts,
            )
        )
        recorded_commits.add(sha)
        recorded_trees.add(source_tree)
        added += 1
    if added:
        save_ledger(records)
    print(f"[OK] 补录 {added} 个提交；台账共 {len(records)} 条")
    return 0


def reconcile_records(
    records: list[dict],
    allowed_commits: set[str] | None = None,
    allowed_source_trees: set[str] | None = None,
) -> list[dict]:
    if allowed_commits is not None or allowed_source_trees is not None:
        filtered: list[dict] = []
        for record in records:
            commit = record.get("commit")
            source_tree = record.get("source_tree")
            if (commit and allowed_commits and commit in allowed_commits) or (
                source_tree and allowed_source_trees and source_tree in allowed_source_trees
            ):
                filtered.append(record)
        records = filtered
    groups: dict[str, list[dict]] = {}
    for record in records:
        fid = str(record.get("feature_id", "")).strip() or "unknown-feature"
        groups.setdefault(fid, []).append(record)
    summaries: list[dict] = []
    for fid, group in groups.items():
        last_cancel = max(
            (i for i, record in enumerate(group) if record.get("action") == "取消"),
            default=-1,
        )
        if last_cancel == len(group) - 1:
            status = "已取消"
            category = None
            active = []
        else:
            status = "active"
            active = group[last_cancel + 1:] if last_cancel >= 0 else group
            categories = [
                record.get("action") for record in active
                if record.get("action") in ("新增", "改进", "优化", "修复", "变更")
            ]
            if "新增" in categories:
                category = "新增"
            elif categories:
                category = categories[-1]
            elif any(record.get("action") == "无" for record in active):
                category = "无"
            else:
                category = None
        summary = ""
        for record in active or group:
            candidate = str(record.get("summary", "")).strip()
            if candidate:
                summary = candidate
        files = sorted({path for record in group for path in record.get("files", [])})
        symbols = sorted({
            symbol for record in group
            for symbol in (
                list(record.get("symbols", []))
                + list(record.get("strings_added", []))
                + list(record.get("strings_removed", []))
            )
            if symbol not in GENERIC_SYMBOLS
        })
        summaries.append(
            {
                "feature_id": fid,
                "status": status,
                "category": category,
                "summary": summary,
                "commits": [record.get("commit") or record.get("source_tree", "")[:12] for record in group],
                "actions": [record.get("action") for record in group],
                "history": len(group),
                "files": files,
                "symbols": symbols,
            }
        )
    return summaries


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--staged", action="store_true", help="提交前从 staged diff 记录")
    parser.add_argument("--commits", action="store_true", help="补录基线后的提交（默认）")
    parser.add_argument("--reconcile", action="store_true", help="输出按 Feature-ID 归并后的摘要")
    parser.add_argument("--since", help="--commits 的基线提交；默认取配置 enforce_after")
    parser.add_argument("--category", choices=ALLOWED_ACTIONS, help="--staged 的分类")
    parser.add_argument("--feature-id", help="--staged 的稳定功能 ID；省略时自动按文件/符号匹配")
    parser.add_argument("--summary", help="--staged 的摘要")
    parser.add_argument("--reason", help="Changelog: 无 的原因")
    args = parser.parse_args()

    try:
        if args.reconcile:
            print(json.dumps(reconcile_records(load_ledger()), ensure_ascii=False, indent=2))
            return 0
        if args.staged:
            return record_staged(args)
        return record_commits(args)
    except Exception as exc:
        print(f"[FAIL] {exc}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
