#!/usr/bin/env python3
"""Validate release-calendar dates in CHANGELOG.md.

These dates are the version's first public release/build calendar date. They are not
commit dates, current build dates, GitHub edited_at values, or later re-release dates.
"""
import argparse
import os
import re
import subprocess
import sys
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

ROOT = Path(__file__).resolve().parent.parent
CHANGELOG = "CHANGELOG.md"
HEADER = re.compile(r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?) — (\d{4}-\d{2}-\d{2})\s*$", re.M)


def parse_headers(text: str):
    result = []
    seen = set()
    for match in HEADER.finditer(text):
        tag, raw_date = match.groups()
        if tag in seen:
            raise ValueError(f"版本章节重复：{tag}")
        seen.add(tag)
        result.append((tag, date.fromisoformat(raw_date)))
    if not result:
        raise ValueError("没有 `## vX.Y.Z — YYYY-MM-DD` 版本章节")
    return result


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--quiet", action="store_true")
    parser.add_argument("--tree", help="validate the exact staged/CI tree")
    args = parser.parse_args()
    try:
        if args.tree:
            out = subprocess.run(["git", "show", f"{args.tree}:{CHANGELOG}"], cwd=ROOT, text=True, capture_output=True)
            if out.returncode:
                raise ValueError(f"{args.tree} 中找不到 {CHANGELOG}")
            text = out.stdout
        else:
            text = open(CHANGELOG, encoding="utf-8").read()
        versions = parse_headers(text)
    except (OSError, ValueError) as exc:
        print(f"[FAIL] CHANGELOG 发布日期无效：{exc}")
        return 1

    problems = []
    try:
        today = datetime.now(ZoneInfo("Asia/Shanghai")).date()
    except ZoneInfoNotFoundError:
        # Minimal containers may omit tzdata. China has been fixed at UTC+8 since 1991.
        today = (datetime.now(timezone.utc) + timedelta(hours=8)).date()
    for (tag, release_day), (older_tag, older_day) in zip(versions, versions[1:]):
        if release_day < older_day:
            problems.append(f"版本顺序错误：{tag} 日期 {release_day} 早于旧版本 {older_tag} 日期 {older_day}")
    scheduled = None
    raw_scheduled = os.environ.get("AIGO_SCHEDULED_PUBLISH_AT", "").strip()
    if raw_scheduled:
        try:
            parsed = datetime.fromisoformat(raw_scheduled.replace("Z", "+00:00"))
            if parsed.tzinfo is None:
                raise ValueError("必须带时区")
            scheduled = parsed.astimezone(ZoneInfo("Asia/Shanghai"))
        except ValueError as exc:
            problems.append(f"AIGO_SCHEDULED_PUBLISH_AT 无效（需带时区的 ISO-8601）：{exc}")

    for index, (tag, release_day) in enumerate(versions):
        if release_day > today:
            if index == 0 and scheduled is not None:
                now_cn = datetime.now(ZoneInfo("Asia/Shanghai"))
                delta = (scheduled - now_cn).total_seconds()
                if release_day == scheduled.date() and 0 < delta <= 24 * 3600:
                    continue
                problems.append(
                    f"{tag} 计划发布日期与 AIGO_SCHEDULED_PUBLISH_AT 不匹配或不在 24 小时窗口内："
                    f"release={release_day}, scheduled={scheduled.isoformat()}"
                )
            else:
                problems.append(f"{tag} 发布日 {release_day} 晚于今天 {today}")

    if problems:
        print("[FAIL] 版本标题日期不是合法的首次发布日期：")
        for problem in problems:
            print(f"  - {problem}")
        print("不得用 Git commit 日期推算已发布版本日期。改后需核对正式 Release 首次发布时间。")
        return 1

    if not args.quiet:
        suffix = f"；计划发布 {scheduled.isoformat()}" if scheduled is not None else ""
        print(f"[PASS] {len(versions)} 个版本日期合法且按版本倒序排列；最新 {versions[0][0]}={versions[0][1]}{suffix}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
