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
import os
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


def newest_source_mtime(bases: tuple[str, ...], skip_dirs: set[str]) -> tuple[float, str] | None:
    """返回指定 source set 中最新源文件的 (mtime, 相对路径)。"""
    newest: tuple[float, str] | None = None
    for base in bases:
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
    """返回 (目录 mtime, 文件数)。目录不存在返回 None。

    用**目录自身的 mtime**，而不是目录内最旧的那个文件：
    增量构建只重写发生变化的文件，未变文件的时间戳会保留成很久以前——
    KSP 生成的 DAO Impl 就是这样，内容没变就一直是上周的时间。
    拿「最旧文件」去比会永远误报，真正能说明「这批产物是刚跑过的」
    是目录条目被写过的时刻。
    """
    root = ROOT / rel_dir
    if not root.is_dir():
        return None
    count = sum(1 for p in root.rglob("*") if p.is_file())
    if count == 0:
        return None
    return root.stat().st_mtime, count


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

    # CI 恒无信息量，直接跳过（2026-12-08 审计 D 的 P1-3）：
    # 干净检出时产物目录不存在，这项检查永远 PASS；而门禁的每一项
    # 都应有「可构造的失败输入」与「 CI 上可能失败」两个属性，它两个都不满足。
    # 本地开发时它是有价值的（防止增量编译假通过），所以只在本地跑。
    if os.environ.get("CI") in ("true", "1"):
        print("[SKIP:CI] CI 环境：干净检出无历史产物，本项无信息量（本地开发时才生效）")
        return 0

    # 只检查「最近构建的那个变体」。
    #
    # 原实现要求 universalDebug 与 universalRelease 同时新鲜：任何改动都要把
    # 同一份源码编两遍（Debug 15~17 分钟 + Release 17 分钟 + R8 10 分钟），
    # 一轮改动 40 分钟以上，这是纯流程浪费。门禁的目的是「BUILD SUCCESSFUL 不是
    # 旧产物假通过」——只要最近一次构建覆盖了当前源码，签名/调用点错误就会在
    # 那次编译里暴露，单变体即可达成。需要强制双变体时显式传 --build-variant。
    variants = args.build_variant or ["universalDebug", "universalRelease"]
    if args.build_variant is None:
        built = []
        for variant in variants:
            artifact = oldest_artifact_mtime(f"app/build/tmp/kotlin-classes/{variant}")
            if artifact is not None:
                built.append((variant, artifact[0]))
        if built:
            latest_variant = max(built, key=lambda item: item[1])[0]
            variants = [latest_variant]

    skip_dirs = {"build", ".gradle", "__pycache__"}

    def source_bases(variant: str) -> tuple[str, ...]:
        build_type = "Debug" if variant.endswith("Debug") else "Release"
        flavor = variant[:-len(build_type)]
        return tuple(dict.fromkeys((
            "app/src/main",
            f"app/src/{flavor}",
            f"app/src/{build_type.lower()}",
            f"app/src/{flavor}{build_type}",
        )))

    wrapper_mtime = max(
        ((ROOT / rel).stat().st_mtime for rel in GRADLE_WRAPPER if (ROOT / rel).is_file()),
        default=0.0,
    )

    def newest_with_build_inputs(bases: tuple[str, ...]) -> tuple[float, str] | None:
        newest = newest_source_mtime(bases, skip_dirs)
        if newest is None:
            return None
        return (wrapper_mtime, "build configuration") if wrapper_mtime > newest[0] else newest

    targets: list[tuple[str, tuple[float, str] | None]] = []
    for variant in variants:
        newest_variant = newest_with_build_inputs(source_bases(variant))
        targets.extend((
            (f"app/build/tmp/kotlin-classes/{variant}", newest_variant),
            (f"app/build/generated/ksp/{variant}", newest_variant),
        ))

    # Unit-test classes compile against the debug app variant plus test sources; they
    # must not make an otherwise current Release production artifact appear stale.
    # 只在 Debug 变体被选中时检查（Release 出包不需要单测产物）。
    if "universalDebug" in variants:
        test_variant = "universalDebug"
        newest_test = newest_with_build_inputs(source_bases(test_variant) + (
            "app/src/test",
            "app/src/testUniversal",
            "app/src/testDebug",
            "app/src/testUniversalDebug",
        ))
        targets.extend((
            ("app/build/tmp/kotlin-classes/universalDebugUnitTest", newest_test),
            ("app/build/generated/ksp/universalDebugUnitTest", newest_test),
        ))

    if not any(newest is not None for _, newest in targets):
        print("[PASS] 未找到源文件，跳过新鲜度检查")
        return 0

    problems: list[str] = []
    checked = 0
    for rel, newest_src in targets:
        if newest_src is None:
            continue
        artifact = oldest_artifact_mtime(rel)
        if artifact is None:
            if not args.quiet:
                print(f"-- {rel}: 不存在（该变体尚未编译过）")
            continue
        checked += 1
        dir_mtime, count = artifact
        if newest_src[0] > dir_mtime:
            delta = newest_src[0] - dir_mtime
            problems.append(
                f"{rel} 比对应源码旧 {delta/60:.1f} 分钟"
                f"（{count} 个文件，最新输入 {newest_src[1]}）"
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
        print("  旧产物会让这类错误到出包才暴露（实例：8f4a17c5 删除 LazyGroupItem 的 index/lastIndex 参数；")
        print("  DefaultModelsSection 后续调用改为无参。上游签名或调用点变动必须全仓核对）。")
        return 1

    if checked == 0 and not args.quiet:
        print("[PASS] 尚未生成编译产物，无陈旧风险（请确认确实编译过再宣称验证通过）")
    elif not args.quiet:
        print(f"[PASS] 编译产物比源码新（检查 {checked} 个产物目录：{', '.join(variants)}）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
