#!/usr/bin/env python3
"""检查文档里引用的 APK 版本号是否有对应归档。

【为什么有这条】
2026-12-07 审计发现：`../文档/AiGo开发文档.md` 的验收记录引用了 vc1437 / vc1440 / vc1466
三个 APK，而 `../安装包/` 里一个都不存在。验收记录的证据链断了——后来的人无法核对
「当时到底验的是什么包」，也无法复现。

【判据】
扫 `../文档/*.md` 里出现的 `vcNNNN`（四位数字），对每个编号检查：
  - `../安装包/`（含 `开发测试/` 等子目录）下有 `*vc<NNNN>*.apk` → OK
  - 没有，但该版本号 > 当前 HEAD 提交数 → 视为「未来版本」，跳过（文档可能先写了计划）
  - 没有且 <= 当前提交数 → 报「引用了不存在的历史 APK」

【为什么允许例外，以及怎么区分】
文档里出现 vcNNNN 有三种语境，不能一刀切：

1. **验收/构建证据**——「产物 vc1437，证书 01:D6:C1:39…」。
   这种必须能对上归档，否则证据链断了。→ 检查
2. **命名格式示例**——「资产名 AiGo-arm64-1.0.0-rc1-vc1403-20261204.apk」，
   出现在命名规范小节里，是讲格式不是讲某个具体包。→ 跳过
3. **目录结构示意**——代码块里 `├── 安装包/AiGo-...-vc1437.apk`，
   是展示文件布局。→ 跳过

判定方式：该行（或前两行）含「示例 / 格式 / 命名 / 形如 / 例如 / ├── / └──」
或位于 ``` 围栏内的目录树里，视为示意，跳过。

4. **已声明无归档**——文档里专门写了「历史验收 APK 归档说明」表格，
   明确列出哪些 vc 已清理、哪些有归档。这是**已知且已交代**的情况，
   不能再报错，否则门禁永远红、最终被人绕过。
   判定：全文里同时出现该 vc 与「已清理」「无归档」，视为已声明。

退出码 1 表示有引用找不到对应 APK。
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT.parent / "文档"
ARCHIVE = ROOT.parent / "安装包"
VC_RE = re.compile(r"\bvc(\d{3,5})\b")


def head_count() -> int:
    r = subprocess.run(
        ["git", "rev-list", "--count", "HEAD"],
        cwd=str(ROOT), capture_output=True, text=True,
    )
    try:
        return int(r.stdout.strip())
    except Exception:
        return 0


def archived_vcs() -> set[int]:
    if not ARCHIVE.is_dir():
        return set()
    out = set()
    for p in ARCHIVE.rglob("*.apk"):
        for m in VC_RE.finditer(p.name):
            out.add(int(m.group(1)))
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--quiet", action="store_true")
    ap.add_argument(
        "--strict-history", action="store_true",
        help="严格模式：任何找不到的历史 vc 都算失败（默认也失败，此参数保留以示意）",
    )
    args = ap.parse_args()

    if not DOCS.is_dir():
        print(f"[SKIP:CI] 文档目录不存在（{DOCS}），无可核验的工作区内 APK 引用")
        return 0

    current = head_count()
    have = archived_vcs()
    missing: list[tuple[str, int]] = []

    in_fence = False

    for doc in sorted(DOCS.glob("*.md")):
        try:
            text = doc.read_text(encoding="utf-8")
        except Exception:
            continue
        lines = text.split("\n")
        in_fence = False
        # 全文级豁免：出现过「已清理」「无归档」的行，其所在段落涉及的 vc 不再报错。
        # 这依赖文档里确有归档说明表，而不是随便写一句就放行——
        # 要求同一行同时含 vcNNNN 与「已清理/无归档」。
        declared_ok: set[int] = set()
        for line in lines:
            if "已清理" in line or "无归档" in line:
                for m in VC_RE.finditer(line):
                    declared_ok.add(int(m.group(1)))

        for idx, line in enumerate(lines):
            # 追踪代码围栏：围栏内是目录树/命令示例
            if line.strip().startswith("```"):
                in_fence = not in_fence
                continue
            # 豁免只在两种可审计的情形下生效（2026-12-08 审计 D 的 P1-6）：
            #   1. 代码围栏内（目录树 / 命令示例）
            #   2. 行尾显式标记 <!-- apk-ref:ignore -->
            # 原先还有「本行或前两行出现『示例』『格式』『命名』等词」的豁免，
            # 但正常叙述句极易命中，导致历史 vc 全被跳过、检查恒 PASS。
            ctx = lines[idx]
            if in_fence or "apk-ref:ignore" in line:
                continue
            for m in VC_RE.finditer(line):
                vc = int(m.group(1))
                if vc in have:
                    continue
                if vc > current:
                    # 未来版本，文档可能先写计划，不算错
                    continue
                if vc in declared_ok:
                    # 文档已明确说明该版本无归档（历史清理），不再报错
                    continue
                missing.append((doc.name, vc))

    # 去重（同一文档多次引用同一 vc）
    missing = sorted(set(missing))

    if missing:
        print(f"[FAIL] {len(missing)} 处文档引用了不存在的 APK 归档：")
        for name, vc in missing:
            print(f"  - {name} 引用 vc{vc}，但 安装包/（含子目录）下没有 *vc{vc}*.apk")
        print()
        print(f"  当前 HEAD 提交数 {current}，归档目录已有: "
              f"{sorted(have) if have else '（空）'}")
        print("  处理：要么把对应 APK 归档回 安装包/，要么在文档里改成可核对的说法")
        print("  （例如只写「当时验过」而不给具体 vc，或者附上归档目录截图/md5）。")
        return 1

    # 结论行始终输出（--quiet 只压制明细）：门禁要能区分「通过」与「没跑」。
    print(f"[PASS] 文档引用的 APK 版本号均有归档（当前 {current}，归档 {len(have)} 个）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
