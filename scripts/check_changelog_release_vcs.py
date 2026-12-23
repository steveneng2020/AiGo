#!/usr/bin/env python3
"""Fail closed when CHANGELOG release version-code anchors drift or disappear.

Every numeric version section is a release candidate or a published release and
must carry exactly one ``aigo-release-vc`` anchor. The anchor is not cosmetic:
the app uses it to distinguish a published history entry from the current draft.
If an old section loses its anchor, the parser could otherwise display the current
APK versionCode on that old release.
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASELINE = ROOT / "scripts/release_version_codes.json"
HEADER = re.compile(
    r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)\s*[—-]?\s*(?:\d{4}-\d{2}-\d{2})?\s*$",
    re.M,
)
ANCHOR = re.compile(r"^<!--\s*aigo-release-vc:(\d+)\s*-->\s*$", re.M)


def git_show(tree: str, path: str) -> str:
    proc = subprocess.run(
        ["git", "show", f"{tree}:{path}"], cwd=ROOT, text=True, capture_output=True
    )
    if proc.returncode:
        raise RuntimeError(proc.stderr.strip() or f"无法读取 {tree}:{path}")
    return proc.stdout


def commit_count(tree: str) -> int:
    commit = subprocess.run(
        ["git", "rev-parse", "--verify", f"{tree}^{{commit}}"],
        cwd=ROOT,
        text=True,
        capture_output=True,
    )
    revision = commit.stdout.strip() if commit.returncode == 0 else "HEAD"
    proc = subprocess.run(
        ["git", "rev-list", "--count", revision], cwd=ROOT, text=True, capture_output=True
    )
    if proc.returncode or not proc.stdout.strip().isdigit():
        raise RuntimeError("无法读取 HEAD 的 git 提交数")
    return int(proc.stdout.strip())


def sections(markdown: str) -> list[tuple[str, str]]:
    matches = list(HEADER.finditer(markdown))
    result: list[tuple[str, str]] = []
    for index, match in enumerate(matches):
        end = matches[index + 1].start() if index + 1 < len(matches) else len(markdown)
        result.append((match.group(1), markdown[match.end():end]))
    return result


def validate(
    markdown: str,
    baseline: dict[str, int],
    current_vc: int,
    tag_commits: dict[str, str | None] | None = None,
    tag_commit_counts: dict[str, int] | None = None,
) -> list[str]:
    errors: list[str] = []
    parsed = sections(markdown)
    version_counts: dict[str, int] = {}
    by_version: dict[str, list[int]] = {}
    for index, (version, body) in enumerate(parsed):
        version_counts[version] = version_counts.get(version, 0) + 1
        values = [int(value) for value in ANCHOR.findall(body)]
        by_version.setdefault(version, []).extend(values)
        if index == 0:
            if len(values) > 1:
                errors.append(f"{version} 有多个 aigo-release-vc 锚点：{values}")
        elif len(values) != 1:
            errors.append(
                f"历史版本 {version} 必须有且只有一个 aigo-release-vc 锚点，"
                f"实际为 {values or 'MISSING'}"
            )

    for version, count in version_counts.items():
        if count > 1:
            errors.append(f"CHANGELOG 重复版本标题：{version}")

    for version, expected in baseline.items():
        values = by_version.get(version)
        if values != [int(expected)]:
            errors.append(f"{version} 的发布 vc={values or 'MISSING'}，基线应为 {expected}")

    # 基线必须覆盖所有非顶部章节。顶部可以是尚未发布的草稿/候选；一旦新版本
    # 章节压到顶部以下，就必须把已发布 versionCode 写入基线，防止基线长期静默陈旧。
    for version in by_version:
        if parsed and version != parsed[0][0] and version not in baseline:
            errors.append(f"历史版本 {version} 未纳入 release_version_codes.json 基线")

    anchored: list[tuple[str, int]] = [
        (version, values[0])
        for version, values in by_version.items()
        if len(values) == 1
    ]
    by_vc: dict[int, list[str]] = {}
    for version, value in anchored:
        by_vc.setdefault(value, []).append(version)
    for value, versions in by_vc.items():
        if len(versions) > 1:
            commits = {tag_commits.get(version) for version in versions} if tag_commits else {None}
            if None in commits or len(commits) != 1:
                errors.append(
                    f"versionCode {value} 被 {', '.join(versions)} 重复使用，"
                    "仅允许同一提交上的 RC/正式 tag 共用"
                )

    if not parsed:
        errors.append("CHANGELOG 没有可解析的数字版本章节")
    else:
        top_version, top_body = parsed[0]
        top_values = [int(value) for value in ANCHOR.findall(top_body)]
        if top_values:
            top_sha = tag_commits.get(top_version) if tag_commits else None
            top_count = tag_commit_counts.get(top_version) if tag_commit_counts else None
            if top_sha is not None and top_count is not None:
                if top_values != [top_count]:
                    errors.append(
                        f"顶部已发布版本 {top_version} 的锚点 vc={top_values}，"
                        f"必须等于该 tag 的提交数 {top_count}"
                    )
            elif top_values != [current_vc]:
                errors.append(
                    f"顶部版本 {top_version} 的候选 vc={top_values}，"
                    f"必须等于当前 HEAD 提交数 {current_vc}"
                )

    return errors


def resolve_tag_commits(versions: list[str]) -> dict[str, str | None]:
    result: dict[str, str | None] = {}
    for version in versions:
        proc = subprocess.run(
            ["git", "rev-parse", "--verify", f"refs/tags/{version}^{{commit}}"],
            cwd=ROOT,
            text=True,
            capture_output=True,
        )
        result[version] = proc.stdout.strip() if proc.returncode == 0 else None
    return result


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tree", default="HEAD")
    args = parser.parse_args()

    try:
        markdown = git_show(args.tree, "CHANGELOG.md")
        baseline = json.loads(BASELINE.read_text(encoding="utf-8"))
        if not isinstance(baseline, dict):
            raise ValueError("release_version_codes.json 必须是对象")
        baseline = {str(version): int(value) for version, value in baseline.items()}
        current_vc = commit_count(args.tree)
    except (OSError, RuntimeError, ValueError, json.JSONDecodeError) as exc:
        print(f"[FAIL] 无法读取发布版本码基线：{exc}")
        return 1

    parsed = sections(markdown)
    tag_commits = resolve_tag_commits([version for version, _ in parsed])
    tag_commit_counts = {
        version: commit_count(sha)
        for version, sha in tag_commits.items()
        if sha is not None
    }
    errors = validate(markdown, baseline, current_vc, tag_commits, tag_commit_counts)
    if errors:
        print("[FAIL] CHANGELOG 发布 versionCode 锚点校验：")
        for error in errors:
            print(f"  - {error}")
        return 1

    print(
        f"[PASS] CHANGELOG 发布 vc 锚点有效：{len(sections(markdown))} 个版本，"
        f"历史章节锚点完整，顶部锚点校验通过（当前 HEAD 提交数 {current_vc}）"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
