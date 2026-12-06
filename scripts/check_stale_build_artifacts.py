#!/usr/bin/env python3
"""Fail-closed stale-build-artifact check.

背景：`gradlew compileUniversalDebugKotlin` 在源码未变时是 UP-TO-DATE，直接打印
BUILD SUCCESSFUL 而不真正编译。如果工作区里有「签名变了但调用点没改」这类错误
（合并上游后最常见：上游改了函数签名却漏改全部调用点），旧产物会让构建假通过，
等到出 release 包才炸。

本脚本不编译任何东西，只比对「最旧的编译产物」与「最新的源文件/构建脚本」的
mtime：产物比源码旧，说明上次编译没有覆盖当前源码，此时任何 BUILD SUCCESSFUL
都不能当作验证证据。

退出码 1（失败）的条件：
  - 存在源码/构建脚本比 kotlin-classes 产物新
  - 存在源码/构建脚本比 ksp 生成产物新
产物目录整体不存在时不算失败（干净工作区，从未编译过），只提示。
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# 参与「新旧比较」的源文件类型：只有这些变了才需要重新编译。
SOURCE_SUFFIXES = {".kt", ".java", ".kts"}
GRADLE_WRAPPER = [
    "app/build.gradle.kts",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "gradle/libs.versions.toml",
]


def newest_source_mtime(skip_dirs: set[str]) -> tuple[float, str] | None:
    """返回 (mtime, 相对路径) —— 工作区里最新的源文件。"""
    newest: tuple[float, str] | None = None
    for base in ("app/src", "terminal-emulator/src", "terminal-view/src"):
        root = ROOT / base
        if not root.is_dir():
            continue
        for path in root.rglob("*"):
            if not path.is_file():
                continue
            if path.suffix not in SOURCE_SUFFIXES:
                continue
            if any(part in skip_dirs for part in path.parts):
                continue
            mtime = path.stat().st_mtime
            if newest is None or mtime > newest[0]:
                newest = (mtime, str(path.relative_to(ROOT)))
    return newest


def oldest_artifact_mtime(rel_dir: str) -> tuple[float, int] | None:
    """返回 (最旧文件 mtime, 文件数)。目录不存在返回 None。"""
    root = ROOT / rel_dir
    if not root.is_dir():
        return None
    oldest: float | None = None
    count = 0
    for path in root.rglob("*"):
        if not path.is_file():
            continue
        count += 1
        mtime = path.stat().st_mtime
        if oldest is None or mtime < oldest:
            oldest = mtime
    if oldest is None:
        return None
    return oldest, count


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--build-variant",
        action="append",
        help="要检查的构建变体目录名，可重复传。默认同时检查 universalDebug 与 universalRelease。",
    )
    parser.add_argument(
        "--quiet", action="store_true", help="通过时不打印详情"
    )
    args = parser.parse_args()

    # 两个变体都要查：只编译 debug 验证过不代表 release 产物是新的，
    # 反之亦然。出包用的是 release，验证用的是 debug，任一陈旧都可能藏住
    # 「签名变了但调用点没改」这类错误。
    variants = args.build_variant or ["universalDebug", "universalRelease"]

    skip_dirs = {"build", ".gradle", "__pycache__"}
    newest_src = newest_source_mtime(skip_dirs)
    if newest_src is None:
        print("[PASS] 未找到源文件，跳过新鲜度检查")
        return 0

    targets = [
        f"app/build/tmp/kotlin-classes/{v}" for v in variants
    ] + [
        f"app/build/generated/ksp/{v}" for v in variants
    ]

    problems: list[str] = []
    checked = 0
    for rel in targets:
        artifact = oldest_artifact_mtime(rel)
        if artifact is None:
            if not args.quiet:
                print(f"-- {rel}: 不存在（该变体尚未编译过）")
            continue
        checked += 1
        oldest, count = artifact
        if newest_src[0] > oldest:
            delta = newest_src[0] - oldest
            problems.append(
                f"{rel} 比源码旧 {delta/60:.1f} 分钟"
                f"（最旧产物 {count} 个文件中最旧的一个，最新源码 {newest_src[1]}）"
            )

    if problems:
        print("[FAIL] 编译产物已过期：上次编译早于当前源码，BUILD SUCCESSFUL 不能作为验证证据。")
        for p in problems:
            print(f"  - {p}")
        print()
        print("  处理：重跑一次真实编译前先删掉对应产物目录，例如")
        for v in variants:
            print(f"    rm -rf app/build/tmp/kotlin-classes/{v}")
            print(f"    rm -rf app/build/generated/ksp/{v}")
        print("  合并上游后尤其必须这样做：上游可能改了函数签名而漏改调用点，")
        print("  旧产物会让这类错误到出包才暴露（实例：8f4a17c5 给 LazyGroupItem 加参数，")
        print("  漏改 DefaultModelsSection 的调用点，本地编译一直假通过）。")
        return 1

    if checked == 0 and not args.quiet:
        print("[PASS] 尚未生成编译产物，无陈旧风险（请确认确实编译过再宣称验证通过）")
    elif not args.quiet:
        print(f"[PASS] 编译产物比源码新（检查 {checked} 个产物目录：{', '.join(variants)}）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
