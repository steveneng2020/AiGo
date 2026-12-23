#!/usr/bin/env python3
"""Fail closed when CHANGELOG release version-code anchors drift or disappear.

A published section must carry exactly one ``aigo-release-vc`` anchor. The anchor is
not cosmetic: the app uses it to distinguish a published history entry from the
current draft. If an old published section loses its anchor, the parser can mistake
it for the current draft and display the current APK versionCode on an old release.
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
HEADER = re.compile(r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)\s*[—-]?\s*(?:\d{4}-\d{2}-\d{2})?\s*$", re.M)
ANCHOR = re.compile(r"^<!--\s*aigo-release-vc:(\d+)\s*-->\s*$", re.M)


def git_show(tree: str, path: str) -> str:
    proc = subprocess.run(
        ["git", "show", f"{tree}:{path}"], cwd=ROOT, text=True, capture_output=True
    )
    if proc.returncode:
        raise RuntimeError(proc.stderr.strip() or f"无法读取 {tree}:{path}")
    return proc.stdout


def commit_count() -> int:
    proc = subprocess.run(
        ["git", "rev-list", "--count", "HEAD"], cwd=ROOT, text=True, capture_output=True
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


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tree", default="HEAD")
    args = parser.parse_args()

    errors: list[str] = []
    try:
        markdown = git_show(args.tree, "CHANGELOG.md")
        baseline = json.loads(BASELINE.read_text(encoding="utf-8"))
        if not isinstance(baseline, dict):
            raise ValueError("release_version_codes.json 必须是对象")
        current_vc = commit_count()
    except (OSError, RuntimeError, ValueError, json.JSONDecodeError) as exc:
        print(f"[FAIL] 无法读取发布版本码基线：{exc}")
        return 1

    parsed = sections(markdown)
    by_version: dict[str, list[int]] = {}
    for version, body in parsed:
        values = [int(value) for value in ANCHOR.findall(body)]
        by_version[version] = values
        if len(values) > 1:
            errors.append(f"{version} 有多个 aigo-release-vc 锚点：{values}")

    for version, expected in baseline.items():
        values = by_version.get(version)
        if values is None:
            errors.append(f"已发布版本 {version} 在 CHANGELOG 中缺失")
        elif values != [int(expected)]:
            errors.append(f"{version} 的发布 vc={values or 'MISSING'}，基线应为 {expected}")

    anchored: list[tuple[str, int]] = []
    for version, values in by_version.items():
        if values:
            anchored.append((version, values[0]))
    seen: dict[int, str] = {}
    for version, value in anchored:
        previous = seen.get(value)
        if previous is not None:
            errors.append(f"versionCode {value} 被 {previous} 与 {version} 重复使用")
        else:
            seen[value] = version

    if parsed:
        top_version, top_body = parsed[0]
        top_values = [int(value) for value in ANCHOR.findall(top_body)]
        if top_values != [current_vc]:
            errors.append(
                f"顶部版本 {top_version} 的发布 vc={top_values or 'MISSING'}，"
                f"必须等于当前 HEAD 提交数 {current_vc}"
            )

    if errors:
        print("[FAIL] CHANGELOG 发布 versionCode 锚点校验：")
        for error in errors:
            print(f"  - {error}")
        return 1

    print(
        f"[PASS] CHANGELOG 发布 vc 锚点有效：{len(anchored)} 个版本、"
        f"无重复，顶部 vc={current_vc} 与 HEAD 提交数一致"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
