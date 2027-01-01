#!/usr/bin/env python3
"""校验开发测试包的命名、更新日记与构建来源。

为什么需要它：dev 测试包用来在真机核对更新内容与缺口；若打包时未带入最新
CHANGELOG，关于页看到的还是旧版本内容，无法验证。门禁要求 `安装包/开发测试/`：
  1. 只保留 1 个最新 dev APK，文件名以 `dev-` 开头，可从文件名区分正式/RC 归档；
  2. 文件名里的 versionName / versionCode / 日期与 APK 实际值一致，日期取构建/归档
     当天（Asia/Shanghai），且版本号不得复用已发布的 Git tag（例如已发布的 rc5）；
  3. APK 内置 `assets/CHANGELOG.md`，与候选树 CHANGELOG（经构建期同款注释清理）
     逐行一致，并包含与 versionName 对应的版本标题；
  4. APK versionCode 等于当前 HEAD 提交数，且工作树干净，保证归档来源可追溯。

归档目录不存在（CI 检出无 `安装包/`）时输出明确 `[SKIP:CI]` 并返回 0。
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
from check_apk_changelog import (  # noqa: E402
    apk_badging,
    normalize_changelog,
    validate_embedded_changelog,
    version_candidates,
)

DEV_NAME_RE = re.compile(
    r"^dev-AiGo-(?:arm64|x86_64|universal)-"
    r"(?P<version>\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)-"
    r"vc(?P<vc>\d+)-(?P<date>\d{8})-(?P<summary>.+)\.apk$"
)


def china_tz():
    try:
        return ZoneInfo("Asia/Shanghai")
    except ZoneInfoNotFoundError:
        return timezone(timedelta(hours=8))


def git_wt(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def candidate_changelog(tree: str | None) -> str | None:
    if tree:
        proc = git_wt("show", f"{tree}:CHANGELOG.md")
        return proc.stdout if proc.returncode == 0 else None
    path = ROOT / "CHANGELOG.md"
    return path.read_text(encoding="utf-8") if path.exists() else None


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("archive_dir", nargs="?", default=str(ROOT.parent / "安装包"))
    parser.add_argument("--tree", help="校验指定 git 快照中的 CHANGELOG.md")
    args = parser.parse_args()

    dev_dir = Path(args.archive_dir) / "开发测试"
    if not dev_dir.is_dir():
        print("[SKIP:CI] 开发测试目录不存在，跳过 dev 测试包更新日记校验")
        return 0
    apks = sorted(dev_dir.glob("*.apk"))
    if not apks:
        print("[PASS] 开发测试/ 下无 dev 测试包（0 个）")
        return 0

    repo_text = candidate_changelog(args.tree)
    if repo_text is None:
        print("[FAIL] 无法读取候选树的 CHANGELOG.md")
        return 1
    expected = normalize_changelog(repo_text)

    errors: list[str] = []
    if len(apks) > 1:
        errors.append(
            f"开发测试/ 只允许保留 1 个最新 dev 包，当前有 {len(apks)} 个："
            + ", ".join(p.name for p in apks)
        )

    head_count_proc = git_wt("rev-list", "--count", "HEAD")
    head_count = head_count_proc.stdout.strip() if head_count_proc.returncode == 0 else ""
    dirty = git_wt("status", "--porcelain")
    if dirty.returncode == 0 and dirty.stdout.strip():
        errors.append("工作树不干净，无法证明 dev 测试包来自当前提交；归档前必须提交并重建")
    tags = {
        line.removeprefix("v")
        for line in git_wt("tag", "--list", "v*").stdout.splitlines()
        if line.strip()
    }

    for apk in apks:
        if not apk.name.startswith("dev-"):
            errors.append(f"{apk.name} 文件名未以 dev- 开头，无法与正式/RC 归档区分")
        match = DEV_NAME_RE.match(apk.name)
        if not match:
            errors.append(
                f"{apk.name} 不符合 dev 归档命名："
                "dev-AiGo-<abi>-<version>-vc<code>-<YYYYMMDD>-<主要更新>.apk"
            )

        package, code, version_name = apk_badging(apk)
        if package is None or code is None or version_name is None:
            errors.append(f"{apk.name} 无法读取 versionName/versionCode（缺 aapt2 或 APK 损坏）")
            continue
        if not package.startswith("com.aigo"):
            errors.append(f"{apk.name} 包名不是 com.aigo：{package}")

        if head_count.isdigit() and code != head_count:
            errors.append(
                f"{apk.name} versionCode={code}，当前 HEAD 提交数={head_count}（归档包必须来自当前提交）"
            )
        if match:
            f_version, f_vc, f_date, f_summary = match.group("version", "vc", "date", "summary")
            if not f_summary.strip():
                errors.append(f"{apk.name} 文件名缺少主要更新摘要")
            if f_version != version_name:
                errors.append(
                    f"{apk.name} 文件名版本 {f_version} 与 APK versionName {version_name} 不一致"
                )
            if f_vc != code:
                errors.append(f"{apk.name} 文件名 versionCode {f_vc} 与 APK {code} 不一致")
            mtime_date = datetime.fromtimestamp(apk.stat().st_mtime, china_tz()).strftime("%Y%m%d")
            if f_date != mtime_date:
                errors.append(
                    f"{apk.name} 文件名日期 {f_date} 与归档构建日期 {mtime_date} 不一致"
                )
            reused = [c for c in version_candidates(version_name) if c in tags]
            if reused:
                errors.append(
                    f"{apk.name} 版本号复用了已发布 tag {['v' + c for c in reused]}；"
                    "已发布 RC/正式版之后应使用下一轮未发布版本号"
                )

        errors.extend(validate_embedded_changelog(apk, repo_text, version_name))

    if errors:
        print("[FAIL] dev 测试包校验未通过：")
        for error in errors:
            print(f"  - {error}")
        print("  修正：更新 CHANGELOG.md 并提交 → 重新构建 → 归档到 开发测试/ 且仅保留最新一个。")
        return 1

    print(
        f"[PASS] dev 测试包校验通过（{len(apks)} 个：dev- 文件名、"
        "版本/日期/versionCode 一致、版本未复用已发布 tag、内置 CHANGELOG 与当前一致）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
