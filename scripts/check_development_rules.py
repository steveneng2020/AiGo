#!/usr/bin/env python3
"""开发规则门禁：自研独立成块、上游最小改动、AI 规范手册遵循。

【为什么有这条】（用户 2026-12-11 明确要求）

1. 自研功能独立成块，防止与上游代码冲突；
2. 合并上游优先复用上游代码，冲突处最小化改动；
3. 开发过程严格遵循设置项「AI 规范手册」。

前两条分别由 check_selfdev_placement.py 与 check_upstream_reuse.py 执行；
本脚本负责三件事：
- 元检查：上面两个检查器必须仍在门禁清单里，防止被误删；
- 手册存在性：内置规范种子必须仍包含「上游同步 / 门禁与规范 / 工具使用」条目，
  且正文保留「自研独立成块」与「上游 fork 祖先」铁律；
- 提交声明：非合并提交必须带 `Standards-Checked: <手册条目>`，条目必须真实存在于
  DefaultStandards.kt；没有声明就说明作者没对照手册。

用法：
    python3 scripts/check_development_rules.py [--rev HEAD]

退出码 0 = 通过；1 = 有违规。
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GATE = ROOT / "scripts" / "run_quality_gate.py"
STANDARDS = ROOT / "app/src/main/java/com/aicode/feature/agent/domain/memory/DefaultStandards.kt"

REQUIRED_CHECKERS = (
    "scripts/check_selfdev_placement.py",
    "scripts/check_upstream_reuse.py",
)
REQUIRED_STANDARDS = ("上游同步", "门禁与规范", "工具使用")
# 已并入「上游同步」正文的关键约束：删了它们等于把两条铁律退回原点。
REQUIRED_BODY_TEXTS = ("自研独立成块", "永不丢失与上游的 fork 祖先关系")
NAME_RE = re.compile(r'name\s*=\s*"([^"]+)"')
TRAILER_RE = re.compile(r"^Standards-Checked:\s*(.+)$", re.M)


def git(*args: str) -> str:
    return subprocess.run(
        ["git", *args], cwd=ROOT, capture_output=True, text=True
    ).stdout


def standards_names() -> set[str]:
    if not STANDARDS.is_file():
        return set()
    return set(NAME_RE.findall(STANDARDS.read_text(encoding="utf-8")))


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--rev", default="HEAD")
    args = parser.parse_args()

    errors: list[str] = []

    gate_text = GATE.read_text(encoding="utf-8") if GATE.is_file() else ""
    for checker in REQUIRED_CHECKERS:
        if checker not in gate_text:
            errors.append(f"门禁清单缺少 {checker}（自研成块/上游复用检查被移除）")

    names = standards_names()
    for required in REQUIRED_STANDARDS:
        if required not in names:
            errors.append(f"AI 规范手册种子缺少「{required}」条目")
    standards_text = STANDARDS.read_text(encoding="utf-8") if STANDARDS.is_file() else ""
    for marker in REQUIRED_BODY_TEXTS:
        if marker not in standards_text:
            errors.append(f"AI 规范手册种子正文缺少关键约束「{marker}」")

    parents = git("rev-list", "--parents", "-n", "1", args.rev).split()
    is_merge = len(parents) > 2
    subject = git("log", "-1", "--format=%s", args.rev).strip()
    if not is_merge:
        body = git("log", "-1", "--format=%B", args.rev)
        match = TRAILER_RE.search(body)
        if not match:
            errors.append(
                "提交缺少 `Standards-Checked: <手册条目>`；"
                "请对照设置项「AI 规范手册」并在提交信息中声明所用条目"
            )
        else:
            declared = [part.strip() for part in re.split(r"[,，]", match.group(1)) if part.strip()]
            unknown = [part for part in declared if part not in names]
            if unknown:
                errors.append(
                    "`Standards-Checked` 引用了手册中不存在的条目："
                    + "、".join(unknown)
                )

    print(f"开发规则检查：rev={args.rev} subject={subject!r}")
    if errors:
        for error in errors:
            print(f"[FAIL] {error}")
        print(f"\n共 {len(errors)} 处违规")
        return 1
    print("[PASS] 自研成块/上游复用检查器在位，规范条目齐全，提交已声明遵循的规范")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
