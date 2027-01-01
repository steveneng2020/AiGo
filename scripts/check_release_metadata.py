#!/usr/bin/env python3
"""Validate the single source of truth for release dates and archived APK names.

The current published build date is stored in CHANGELOG.md. CI asset names and the in-app
history derive from this date, never the runner UTC clock or a later commit date. Republishing
one version updates only that version's date.
"""
from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

ROOT = Path(__file__).resolve().parent.parent
CHANGELOG = ROOT / "CHANGELOG.md"
BUILD_GRADLE = ROOT / "app/build.gradle.kts"
HEADER = re.compile(r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?) — (\d{4}-\d{2}-\d{2})\s*$", re.M)
# 与实际产物名对齐：AiGo-<abi>-<versionName>-vc<versionCode>-<YYYYMMDD>.apk
# CI 的命名见 .github/workflows/android-release.yml:376。
# abi 的取值就是 workflow 矩阵里的 `abi` 字段：universal / arm64 / x86_64
# （见 android-release.yml:205-207，armsolo 的 abi 是 `arm64` 而不是 `arm64-v8a`）。
# 旧正则写 `arm64-v8a`，与 CI 产物永久背离，那一分支永远不会命中。
# 归档命名（2026-12-08 审计 D 的 P1-4 修正）：
#
# 原正则要求 `AiGo-<abi>-<version>-vc<n>-<date>.apk`，但实际归档是
# `AiGo-v1.0.0-rc2-vc1528.apk`——**没有 abi 段、也没有日期段**。
# 正则与实际产物名背离后，`matched` 恒为 0，校验形同虚设（接入时立刻报出）。
#
# 现接受的实际形态：
#   1. `AiGo-<version>-vc<n>.apk`（最小可用）
#   2. `AiGo-<abi>-<version>-vc<n>-<date>.apk`（CI 产物，android-release.yml 的 Rename 步骤）
#   3. `AiGo-<abi>-<version>-vc<n>-<date>-<主要更新>.apk`（本地归档，用户 2026-12-11 要求带主要更新与日期）
#
# 日期段与尾部摘要段均可选：版本号已唯一时只靠 version+vc 也能识别。
# 根归档只放正式/RC 发布包：必须有日期段与主要更新摘要段；dev 测试包在 开发测试/。
ARCHIVE = re.compile(
    r"^AiGo-(?:(?:arm64-v8a|arm64|universal|x86_64)(?:\+[a-z0-9_-]+)*\-)?"
    r"v?(\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)-vc(\d+)(?:-(\d{8}))?(?:-([^/]+))?\.apk$"
)


def entries(text: str):
    out = []
    seen = set()
    for m in HEADER.finditer(text):
        tag, raw_date = m.groups()
        if tag in seen:
            raise ValueError(f"CHANGELOG 重复版本标题：{tag}")
        seen.add(tag)
        try:
            parsed = date.fromisoformat(raw_date)
        except ValueError as exc:
            raise ValueError(f"{tag} 日期非法：{raw_date}") from exc
        out.append((tag, parsed))
    if not out:
        raise ValueError("CHANGELOG 没有可解析的正式版本标题")
    return out


def validate_changelog_bundle_filter(tree: str | None) -> list[str]:
    """syncChangelog 必须保留 aigo-release-vc 锚点，否则已发版内容会被当成草稿展示。"""
    try:
        if tree:
            proc = subprocess.run(["git", "show", f"{tree}:app/build.gradle.kts"],
                                  cwd=ROOT, text=True, capture_output=True)
            if proc.returncode:
                return [f"{tree} 中找不到 app/build.gradle.kts"]
            source = proc.stdout
        else:
            source = BUILD_GRADLE.read_text(encoding="utf-8")
    except OSError as exc:
        return [f"读取 app/build.gradle.kts 失败：{exc}"]
    match = re.search(r'val syncChangelog = tasks\.register<Sync>\("syncChangelog"\)\s*\{(.*?)\n\}', source, re.S)
    if not match:
        return ["app/build.gradle.kts 中找不到 syncChangelog 任务"]
    if "aigo-release-vc:" not in match.group(1):
        return ["syncChangelog 过滤会剥离 aigo-release-vc 发布锚点，导致关于页不当显示已发版章节"]
    return []


def validate_archive(items, archive_dir: Path, require: bool = False) -> tuple[list[str], bool]:
    """返回 (errors, checked)。checked=False 表示目录不存在、未开启归档校验。

    门禁从 run_quality_gate.py 传入归档目录后，目录不存在时**不再报错而是降级**：
    CI 的检出路径（/home/runner/work/AiGo/AiGo）下没有 ../安装包，那是本机
    归档位置；报错会让 CI 必红。降级时必须输出明确结论（[SKIP]），
    门禁的 fail-closed 校验（P1-2）不接受无结论的输出。
    目录存在时照旧全量校验：改名/换机器后这仍是真实校验而非空集上的 PASS。
    """
    if not archive_dir.is_dir():
        return [], False
    dates = {tag.removeprefix("v"): day.strftime("%Y%m%d") for tag, day in items}
    errors = []
    matched = 0
    for apk in sorted(archive_dir.glob("*.apk")):
        match = ARCHIVE.match(apk.name)
        if not match:
            continue
        matched += 1
        version, _vc, asset_date, summary = match.groups()
        expected = dates.get(version)
        if expected is None:
            errors.append(f"归档包 {apk.name} 的版本不在 CHANGELOG 中")
        else:
            if asset_date is None:
                errors.append(f"{apk.name} 缺少发布日期段（YYYYMMDD）")
            elif asset_date != expected:
                errors.append(
                    f"{apk.name} 日期为 {asset_date}，CHANGELOG 对应 {version} 发布日为 {expected}"
                )
            if not summary or not summary.strip():
                errors.append(f"{apk.name} 缺少主要更新摘要段（-<YYYYMMDD>-<主要更新>.apk）")
    if require and matched == 0:
        # 目录在、但没有一个文件名能被 ARCHIVE 识别，说明正则与实际产物名已背离。
        errors.append(
            f"{archive_dir} 下有 APK 但无一个匹配归档命名规则，"
            f"实际文件名与 ARCHIVE 正则已背离，校验形同虚设："
            + ", ".join(p.name for p in sorted(archive_dir.glob("*.apk"))[:3])
        )
    return errors, True


def china_tz():
    try:
        return ZoneInfo("Asia/Shanghai")
    except ZoneInfoNotFoundError:
        return timezone(timedelta(hours=8))


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("archive_dir", nargs="?", default=None)
    parser.add_argument("--tree", help="validate the exact staged/CI tree")
    args = parser.parse_args()
    try:
        if args.tree:
            proc = subprocess.run(["git", "show", f"{args.tree}:{CHANGELOG.name}"], cwd=ROOT, text=True, capture_output=True)
            if proc.returncode:
                raise ValueError(f"{args.tree} 中找不到 {CHANGELOG.name}")
            text = proc.stdout
        else:
            text = CHANGELOG.read_text(encoding="utf-8")
        items = entries(text)
    except (OSError, ValueError) as exc:
        print(f"[FAIL] 发布日期数据无效：{exc}")
        return 1

    errors = validate_changelog_bundle_filter(args.tree)
    tz = china_tz()
    today = datetime.now(tz).date()
    scheduled = None
    raw_scheduled = os.environ.get("AIGO_SCHEDULED_PUBLISH_AT", "").strip()
    if raw_scheduled:
        try:
            parsed = datetime.fromisoformat(raw_scheduled.replace("Z", "+00:00"))
            if parsed.tzinfo is None:
                raise ValueError("必须带时区")
            scheduled = parsed.astimezone(tz)
        except ValueError as exc:
            errors.append(f"AIGO_SCHEDULED_PUBLISH_AT 无效（需带时区的 ISO-8601）：{exc}")
    for index, (tag, day) in enumerate(items):
        if day > today:
            if index == 0 and scheduled is not None:
                now_cn = datetime.now(tz)
                delta = (scheduled - now_cn).total_seconds()
                if day == scheduled.date() and 0 < delta <= 24 * 3600:
                    continue
                errors.append(f"{tag} 计划发布日期与 AIGO_SCHEDULED_PUBLISH_AT 不匹配或不在 24 小时窗口内")
            else:
                errors.append(f"{tag} 发布日 {day} 晚于今天 {today}")

    if args.archive_dir is None:
        # 未传目录：不开启归档校验，只查发布日期。
        pass
    else:
        archive_errors, checked = validate_archive(items, Path(args.archive_dir), require=True)
        errors.extend(archive_errors)
        if not checked and not errors:
            # 归档目录不存在（CI 检出路径下没有 ../安装包）：降级为明确的 SKIP
            # 结论，而不是报错必红——归档目录是本机资产，不在仓库里。
            print(
                f"[SKIP:CI] 归档目录 {args.archive_dir} 不存在（CI 检出无归档资产），"
                "归档校验仅在有归档目录的环境执行"
            )
            return 0
    if errors:
        print("[FAIL] 发布日期/归档名不一致：")
        for error in errors:
            print(f"  - {error}")
        print("根目录只归档正式/RC 发布包：日期取 CHANGELOG 对应版本发布日期并带主要更新摘要；dev 测试包放 开发测试/ 由 dev 门禁校验。")
        return 1

    print(f"[PASS] {len(items)} 个版本发布日期有效" + ("；归档 APK 日期与 CHANGELOG 一致" if args.archive_dir else "；未校验归档目录（未传参）"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
