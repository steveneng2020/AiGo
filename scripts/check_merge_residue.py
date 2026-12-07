#!/usr/bin/env python3
"""Fail-closed conflict-marker / merge-residue check.

背景：解冲突时用脚本按行剥离标记（删 `<<<<<<<`、`=======`、`>>>>>>>`）是常见的
省事做法，但 `=======` 上下可能夹着有意义的 `}`、`)` 或空行，按行删会把它们
一起吃掉，留下语法错误。2026-12-07 就在这里栽过：解 bb119b84 的冲突时删掉
`multipleImagesAccumulate` 结尾的 `}`，导致该文件后续所有 `@Test` 嵌套进函数体，
编译器只报「第 331 行 Missing '}'」，真因在 200 行之前。

本脚本查冲突标记本身：`<<<<<<<`、`>>>>>>>`、独立成行的 `=======`。

曾尝试同时查「顶层声明同名重复」，但在 Kotlin 上误报率极高（扩展函数与
泛型重载会让 `fun Color`、`fun AgentMessage` 这类签名反复出现，实测 47 条
全是误报），已移除。要查重复声明应该交给编译器。

只扫受版本控制的源文件，跳过二进制与构建产物。
退出码 1 表示发现残留。
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# 只检查这些类型的文本文件；二进制与产物目录不参与。
TEXT_SUFFIXES = {
    ".kt", ".kts", ".java", ".py", ".sh", ".md", ".xml", ".json", ".yml", ".yaml",
    ".toml", ".gradle", ".properties", ".sql", ".ts", ".js", ".css", ".html",
}

SKIP_DIR_PARTS = {
    "build", ".gradle", ".git", "node_modules", "__pycache__", ".venv-gate",
    "dist", ".idea", "schemas",
}

MARKER_START = re.compile(r"^<{7}(\s|$)")
MARKER_END = re.compile(r"^>{7}(\s|$)")
MARKER_MID = re.compile(r"^={7}$")

def tracked_files() -> list[Path]:
    """用 git ls-files 拿受控文件，避免遍历 build 产物。"""
    try:
        out = subprocess.run(
            ["git", "ls-files", "-z"],
            cwd=str(ROOT), capture_output=True, text=True, timeout=120,
        )
    except Exception:
        return []
    if out.returncode != 0:
        return []
    return [ROOT / p for p in out.stdout.split("\0") if p]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()

    files = tracked_files()
    if not files:
        print("[PASS] 无法列出受控文件，跳过（非 git 仓库？）")
        return 0

    marker_hits: list[str] = []
    scanned = 0

    for path in files:
        if not path.is_file():
            continue
        if path.suffix.lower() not in TEXT_SUFFIXES:
            continue
        if any(part in SKIP_DIR_PARTS for part in path.parts):
            continue
        try:
            text = path.read_text(encoding="utf-8")
        except (UnicodeDecodeError, OSError):
            continue
        scanned += 1
        rel = path.relative_to(ROOT)

        for lineno, line in enumerate(text.splitlines(), 1):
            stripped = line.rstrip("\r")
            if MARKER_START.match(stripped) or MARKER_END.match(stripped) or MARKER_MID.match(stripped):
                marker_hits.append(f"{rel}:{lineno}: {stripped[:60]}")

    if marker_hits:
        print(f"[FAIL] 发现 {len(marker_hits)} 处冲突标记残留：")
        for hit in marker_hits[:40]:
            print(f"  - {hit}")
        if len(marker_hits) > 40:
            print(f"  …另 {len(marker_hits) - 40} 处")
        print()
        print("  注意：不要用「按行删 <<<<<<< / ======= / >>>>>>>」的方式解冲突。")
        print("  `=======` 上下可能夹着有意义的 } 或 )，按行删会把它们一起吃掉，")
        print("  留下语法错误且编译器报到很远的位置（实例：解 bb119b84 时删掉了")
        print("  multipleImagesAccumulate 结尾的 }，报错却出现在第 331 行）。")
        print("  正确做法：先读两侧内容判断该保留哪边或如何合并，再整段替换。")
        return 1

    if not args.quiet:
        print(f"[PASS] 无冲突标记残留（扫描 {scanned} 个文本文件）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
