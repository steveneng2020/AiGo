#!/usr/bin/env python3
"""校验 `安装包/` 根目录的正式/RC 归档是否完整、唯一、命名合规。

教训（2027-01-01）：归档目录曾只保留少量包、缺 18 个已发布版本中的大部分，
且同一 RC 号混有多个 dev 测试包，用户无法从目录判断完整发布历史。门禁要求：
  1. 每个已发布 Git tag（v*）在根目录有且只有 1 个对应归档；
     显式豁免项必须写在 `scripts/archive_inventory_exemptions.json` 并写明原因
     （如 v1.0.0-rc2 的 GitHub Release 本身没有 APK 资产）。
  2. 根目录只放正式/RC 包：文件名必须以 `AiGo-` 开头，带日期与主要更新摘要；
     dev 测试包必须放在 `开发测试/`，不允许放根目录。
  3. 根目录归档的版本必须对应已有 Git tag，日期必须等于 CHANGELOG 该版本发布日期。

归档目录不存在（CI 检出无 `安装包/`）时输出明确 `[SKIP:CI]` 并返回 0。
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EXEMPTIONS = ROOT / "scripts" / "archive_inventory_exemptions.json"
HEADER_RE = re.compile(
    r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?) — (\d{4}-\d{2}-\d{2})\s*$", re.M
)
ARCHIVE_RE = re.compile(
    r"^AiGo-(?:(?:arm64-v8a|arm64|universal|x86_64)(?:\+[a-z0-9_-]+)*)-"
    r"v?(\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)-vc(\d+)-(?P<date>\d{8})-(?P<summary>[^/]+)\.apk$"
)


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def changelog_dates(tree: str | None) -> dict[str, str]:
    if tree:
        proc = git("show", f"{tree}:CHANGELOG.md")
        text = proc.stdout if proc.returncode == 0 else ""
    else:
        path = ROOT / "CHANGELOG.md"
        text = path.read_text(encoding="utf-8") if path.exists() else ""
    return {
        m.group(1).removeprefix("v"): m.group(2).replace("-", "")
        for m in HEADER_RE.finditer(text)
    }


def released_tags() -> set[str]:
    proc = git("tag", "--list", "v*")
    return {
        line.strip().removeprefix("v")
        for line in proc.stdout.splitlines()
        if re.fullmatch(r"v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?", line.strip())
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("archive_dir", nargs="?", default=str(ROOT.parent / "安装包"))
    parser.add_argument("--tree", help="读取指定 git 快照中的 CHANGELOG.md")
    args = parser.parse_args()

    archive_root = Path(args.archive_dir)
    if not archive_root.is_dir():
        print("[SKIP:CI] 归档目录不存在（CI 检出无 安装包/），跳过官方归档完整性校验")
        return 0

    if EXEMPTIONS.is_file():
        try:
            exemptions = json.loads(EXEMPTIONS.read_text(encoding="utf-8"))
        except json.JSONDecodeError as exc:
            print(f"[FAIL] 豁免清单 {EXEMPTIONS} 不是合法 JSON：{exc}")
            return 1
    else:
        exemptions = {}
    bad_exemptions = [
        tag for tag, reason in exemptions.items()
        if not isinstance(reason, str) or not reason.strip()
    ]
    if bad_exemptions:
        print(f"[FAIL] 豁免清单缺少原因：{', '.join(bad_exemptions)}")
        return 1

    tags = released_tags()
    dates = changelog_dates(args.tree)
    errors: list[str] = []
    counts: dict[str, list[str]] = {}

    for apk in sorted(archive_root.glob("*.apk")):
        if apk.name.startswith("dev-") or "-dev" in apk.name:
            errors.append(f"{apk.name} 是 dev 测试包，必须放在 开发测试/，不能放根目录")
            continue
        match = ARCHIVE_RE.match(apk.name)
        if not match:
            errors.append(
                f"{apk.name} 不符合根归档命名："
                "AiGo-<abi>-<version>-vc<code>-<YYYYMMDD>-<主要更新>.apk"
            )
            continue
        version, _vc, asset_date, summary = match.group(1, 2, "date", "summary")
        counts.setdefault(version, []).append(apk.name)
        if not summary.strip():
            errors.append(f"{apk.name} 缺少主要更新摘要")
        if version not in tags:
            errors.append(f"{apk.name} 的版本 {version} 没有对应 Git tag（根目录只放已发布版本）")
        expected_date = dates.get(version)
        if expected_date is None:
            errors.append(f"{apk.name} 的版本 {version} 不在 CHANGELOG 中")
        elif asset_date != expected_date:
            errors.append(
                f"{apk.name} 日期 {asset_date} ≠ CHANGELOG 对应版本发布日 {expected_date}"
            )

    for version, names in sorted(counts.items()):
        if len(names) > 1:
            errors.append(f"版本 {version} 在根目录有 {len(names)} 份归档：{', '.join(names)}")

    for version in sorted(tags):
        tag = f"v{version}"
        if tag in exemptions:
            continue
        if version not in counts:
            errors.append(f"已发布版本 {tag} 缺少根目录归档（如需豁免请写入 {EXEMPTIONS.name} 并说明原因）")

    for tag, reason in sorted(exemptions.items()):
        if tag.removeprefix("v") in counts:
            errors.append(f"豁免项 {tag} 已有归档，应从豁免清单移除（原因：{reason}）")

    if errors:
        print("[FAIL] 官方归档完整性/唯一性校验未通过：")
        for error in errors:
            print(f"  - {error}")
        return 1

    print(
        f"[PASS] 官方归档完整：{len(tags)} 个发布 tag = {len(counts)} 份根归档"
        f" + {len(exemptions)} 个豁免（均含原因）；无重复、无 dev 混入"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
