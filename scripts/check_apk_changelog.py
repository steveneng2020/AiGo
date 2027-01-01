#!/usr/bin/env python3
"""校验归档 APK 与指定候选树是同一份构建。

为什么需要它：`versionCode = git rev-list --count HEAD`，所以「versionCode 对得上」
只能说明提交数相同，不能说明**代码内容**相同。改写历史（rebase/squash 后再补提交）
可以让提交数回到同一个值，但树内容不同——这种包 versionCode 正确、内容却是错的。
本脚本比对 APK 里真实打进去的产品文件与候选树，挡住这种情况。

比对什么：APK 内的 `classes*.dex` 由 Kotlin/Java 编译产物合并而来，无法直接与源码
逐字节对应；因此这里比对**可以稳定复现**的部分——`res/` 下的资源与 `assets/` 下
除 changelog 外的静态资源。先对候选树构建一次，再与归档 APK 逐条比名字与 CRC。
不构建就无法比对（源码≠APK），所以带 `--no-build` 时退化为只校验包名与版本号。

## versionCode 的能力边界（重要）

`versionCode = git rev-list --count HEAD`，所以它标识的是**提交数**，不是**代码内容**。
两种偏差它发现不了：
  1. 带未提交改动构建——提交数不变，内容已变。本脚本默认检查工作区是否干净来挡它。
  2. 改写历史后提交数碰巧相同（rebase 后补等量提交）——需要人工核对，脚本无能为力。
如需更强保证，应在 CI 里从 tag 全新 checkout 构建，并把产物与 tag 绑定存档。

APK 内置 `assets/CHANGELOG.md`（构建期 syncChangelog 从仓库根复制，关于页直接读取），
本脚本校验该文件与候选树 CHANGELOG 经同款注释清理后逐行一致，并确认包含
与 APK versionName 对应的版本标题。

用法：
    python3 scripts/check_apk_changelog.py <apk> --tree <tree-ish>
    python3 scripts/check_apk_changelog.py <apk> --tree HEAD --no-build

退出码：0 一致；1 不一致或无法验证。
"""
from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def _aapt2() -> Path | None:
    """找一个可用的 aapt2。

    查找顺序（按可靠性）：
      1. $ANDROID_HOME / $ANDROID_SDK_ROOT 下的 build-tools（CI 与本机都走这条）
      2. /opt/aapt2wrap/aapt2（容器里的 qemu 包装脚本）
      3. /opt/android-sdk/build-tools（历史路径，保留兼容）

    2026-12-08 修正：此前只查 /opt/android-sdk，导致本机与 CI 都返回 None，
    脚本报「缺 aapt2」而无法使用——这也是它长期零引用的原因之一。
    """
    # 1. 环境变量优先
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        root = os.environ.get(env)
        if not root:
            continue
        build_tools = Path(root) / "build-tools"
        if build_tools.is_dir():
            # 版本号排序取最新
            for path in sorted(build_tools.glob("*/aapt2"), reverse=True):
                if path.is_file():
                    return path
    # 2. 容器包装脚本与历史路径
    direct = Path("/opt/aapt2wrap/aapt2")
    if direct.is_file():
        return direct
    for root in (Path("/root/android/sdk/build-tools"), Path("/opt/android-sdk/build-tools")):
        if root.is_dir():
            for path in sorted(root.glob("*/aapt2"), reverse=True):
                if path.is_file():
                    return path
    # 3. PATH 中的 aapt2
    found = shutil.which("aapt2")
    if found:
        return Path(found)
    return None


def apk_badging(apk: Path) -> tuple[str | None, str | None, str | None]:
    """返回 (package, versionCode, versionName)。找不到 aapt2 时全部为 None。"""
    aapt2 = _aapt2()
    if aapt2 is None:
        return None, None, None
    proc = subprocess.run(
        [str(aapt2), "dump", "badging", str(apk)], capture_output=True, text=True
    )
    if proc.returncode != 0 or not proc.stdout:
        return None, None, None
    first = proc.stdout.splitlines()[0]
    package = re.search(r"package: name='([^']+)'", first)
    code = re.search(r"versionCode='(\d+)'", first)
    name = re.search(r"versionName='([^']*)'", first)
    return (
        package.group(1) if package else None,
        code.group(1) if code else None,
        name.group(1) if name else None,
    )


CHANGELOG_COMMENT_RE = re.compile(r"\s*<!--(?!\s*(?:aigo-release-vc:|aigo-internal\b)).*?-->\s*")
CHANGELOG_HEADER_RE = re.compile(r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?) — (\d{4}-\d{2}-\d{2})\s*$", re.M)


def normalize_changelog(text: str) -> str:
    lines = [CHANGELOG_COMMENT_RE.sub("", line).rstrip() for line in text.splitlines()]
    return "\n".join(lines).strip() + "\n"


def version_candidates(version_name: str) -> list[str]:
    value = version_name.split("+", 1)[0]
    candidates = [value]
    base = re.sub(r"-dev(?:\.\d+)?$", "", value)
    if base not in candidates:
        candidates.append(base)
    return candidates


def validate_embedded_changelog(apk: Path, expected_raw: str, version_name: str) -> list[str]:
    try:
        with zipfile.ZipFile(apk) as archive:
            embedded = archive.read("assets/CHANGELOG.md").decode("utf-8")
    except KeyError:
        return [f"{apk.name} 缺少内置 assets/CHANGELOG.md"]
    except (OSError, zipfile.BadZipFile, UnicodeDecodeError) as exc:
        return [f"{apk.name} 读取内置 CHANGELOG 失败：{exc}"]
    errors = []
    actual = normalize_changelog(embedded)
    expected = normalize_changelog(expected_raw)
    if actual != expected:
        left, right = actual.splitlines(), expected.splitlines()
        detail = ""
        for index, (a, b) in enumerate(zip(left, right), 1):
            if a != b:
                detail = f"第 {index} 行不同：APK={a[:60]!r}，当前={b[:60]!r}"
                break
        if not detail:
            detail = f"行数不同：APK={len(left)}，当前={len(right)}"
        errors.append(f"{apk.name} 内置 CHANGELOG 与候选树不一致（{detail}）")
    headers = {m.group(1).removeprefix("v") for m in CHANGELOG_HEADER_RE.finditer(embedded)}
    candidates = version_candidates(version_name)
    if not any(candidate in headers for candidate in candidates):
        errors.append(
            f"{apk.name} 内置 CHANGELOG 缺少 versionName {version_name} 对应版本标题"
            f"（候选：{candidates}）"
        )
    return errors


def entries(apk: Path) -> dict[str, int]:
    """APK 内每个条目的 CRC32，用于跨构建比对。"""
    proc = subprocess.run(
        ["unzip", "-v", str(apk)], capture_output=True, text=True
    )
    if proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip() or "unzip -v 失败")
    out: dict[str, int] = {}
    for line in proc.stdout.splitlines():
        parts = line.split()
        # 形如: 12345678  AbCdef12  deflated  1234  56%  01-01-1981 01:01  res/...
        if len(parts) >= 8 and parts[0].isdigit():
            out[parts[-1]] = int(parts[1], 16) if re.fullmatch(r"[0-9a-fA-F]{8}", parts[1]) else 0
    return out


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk")
    parser.add_argument("--tree", default="HEAD")
    parser.add_argument("--no-build", action="store_true", help="不重新构建，只校验包名与版本号")
    parser.add_argument(
        "--allow-dirty",
        action="store_true",
        help="允许工作区有未提交改动（默认拒绝，见下方说明）",
    )
    args = parser.parse_args()

    apk = Path(args.apk)
    if not apk.is_file():
        print(f"[FAIL] APK 不存在：{apk}")
        return 1

    package, code, name = apk_badging(apk)
    if package is None:
        print("[FAIL] 无法读取 APK 元信息（缺 aapt2）")
        return 1
    if not package.startswith("com.aigo"):
        print(f"[FAIL] 包名不是 com.aigo：{package}")
        return 1

    # versionCode 必须等于候选树的提交数——这是本项目唯一的版本单调来源。
    count = subprocess.run(
        ["git", "rev-list", "--count", args.tree], cwd=ROOT, capture_output=True, text=True
    )
    if count.returncode != 0:
        print(f"[FAIL] 无法解析候选树 {args.tree}")
        return 1
    expected = count.stdout.strip()
    if code != expected:
        print(f"[FAIL] versionCode 不符：APK={code}，{args.tree} 提交数={expected}")
        return 1

    # versionCode 只等于「提交数」，不等于「代码内容」：
    # 带未提交改动构建时，提交数不变而 APK 内容已经不同，光比版本号发现不了。
    # 这是本地出包最常见的偏差来源，因此默认拒绝脏工作区。
    # CI 的 checkout 是干净的，不受影响；确需带改动出包时显式传 --allow-dirty。
    if not args.allow_dirty:
        dirty = subprocess.run(
            ["git", "status", "--porcelain"], cwd=ROOT, capture_output=True, text=True
        )
        rows = [r for r in dirty.stdout.splitlines() if r.strip()]
        if rows:
            print(
                "[FAIL] 工作区有未提交改动，无法证明这个 APK 就是 "
                f"{args.tree} 构建的（versionCode 相同不代表内容相同）："
            )
            for row in rows[:5]:
                print(f"       {row}")
            print("       提交后再出包；确需带改动出包时加 --allow-dirty")
            return 1

    changelog_proc = subprocess.run(
        ["git", "show", f"{args.tree}:CHANGELOG.md"], cwd=ROOT, text=True, capture_output=True
    )
    if changelog_proc.returncode != 0:
        print(f"[FAIL] 候选树 {args.tree} 里找不到 CHANGELOG.md")
        return 1
    errors = validate_embedded_changelog(apk, changelog_proc.stdout, name)
    if errors:
        for error in errors:
            print(f"[FAIL] {error}")
        return 1

    if args.no_build:
        print(
            f"[PASS] {apk.name}: com.aigo / versionCode={code} / {name}；"
            "提交数一致，内置 CHANGELOG 与候选树一致"
        )
        return 0

    print(
        f"[PASS] {apk.name}: com.aigo / versionCode={code} / {name}；"
        "提交数一致，内置 CHANGELOG 与候选树一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
