#!/usr/bin/env python3
"""把移植清单渲染成 Markdown（不依赖 python-docx）。

Word 版由 `gen_migration_doc.py` 生成；本脚本产出同内容的纯文本版本。
两个版本都有用的原因：docx 是二进制，走 adb / Shizuku 这类受限通道时
要 base64 分块传输，纯文本不用。发版后两个都刷新即可。
"""
from __future__ import annotations

import subprocess
import sys
from datetime import datetime, timezone, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from migration_manifest import (  # noqa: E402
    CATEGORIES,
    FEATURES,
    REPO_URL,
    DOC_URL,
    status_counts,
)

CN = timezone(timedelta(hours=8))
ICON = {"已移植": "✅", "部分移植": "🟡", "未移植": "❌", "已移除": "🗑️"}
ROOT = Path(__file__).resolve().parent.parent


def _git(*args: str) -> str:
    try:
        return subprocess.run(
            args, capture_output=True, text=True, cwd=ROOT
        ).stdout.strip()
    except Exception:
        return ""


def render() -> str:
    commit = _git("git", "rev-parse", "--short", "HEAD") or "unknown"
    count = _git("git", "rev-list", "--count", "HEAD")
    version_code = count if count.isdigit() else "0"
    stamp = datetime.now(CN).strftime("%Y-%m-%d %H:%M")
    counts = status_counts()
    total = sum(counts.values())

    out: list[str] = []
    out.append("# AiGo 功能移植清单")
    out.append("")
    out.append("相对上游 AiCode / AiMax 的功能对照与移植进度。")
    out.append("")
    out.append(f"- 仓库：{REPO_URL}")
    out.append(f"- 文档站：{DOC_URL}")
    out.append(f"- 当前提交：`{commit}`（versionCode {version_code}）")
    out.append(f"- 生成时间：{stamp}")
    out.append(
        f"- 总体进度：已移植 **{counts['已移植']}** / 部分移植 **{counts['部分移植']}** / "
        f"未移植 **{counts['未移植']}**，共 {total} 项"
    )
    out.append("")
    out.append(
        "> 本清单由 `scripts/gen_migration_doc.py` 从 `scripts/migration_manifest.py` 生成，"
        "并与源码对账（`scripts/verify_manifest.py`）。"
        "状态含义：✅ 完整可用；🟡 有基础实现但缺关键能力；❌ 完全没有。"
    )
    out.append("")

    out.append("## 一、功能明细")
    out.append("")
    for category, items in CATEGORIES.items():
        done = sum(1 for f in items if f.status in ("已移植", "已移除"))
        out.append(f"### {category}（{done}/{len(items)} 完成）")
        out.append("")
        out.append("| 状态 | 功能 | 说明 | 上游出处 |")
        out.append("|:--|:--|:--|:--|")
        for f in items:
            out.append(f"| {ICON.get(f.status, '❓')} | **{f.name}** | {f.detail} | `{f.source}` |")
        out.append("")

    out.append("## 二、未移植项汇总（按优先级）")
    out.append("")
    out.append("按对使用体验的影响排序：P0 缺失感最强，P1 显著提升，P2 专项能力。")
    out.append("")
    for priority, label in [
        ("P0", "P0 — 核心功能"),
        ("P1", "P1 — 体验提升"),
        ("P2", "P2 — 专项能力"),
    ]:
        pending = [f for f in FEATURES if f.priority == priority and f.status not in ("已移植", "已移除")]
        if not pending:
            continue
        out.append(f"### {label}（剩 {len(pending)} 项）")
        out.append("")
        out.append("| 状态 | 功能 | 说明 | 规模 |")
        out.append("|:--|:--|:--|:--|")
        for f in pending:
            out.append(f"| {ICON.get(f.status, '❓')} | **{f.name}** | {f.detail} | {f.effort} |")
        out.append("")

    out.append("## 三、APK 体积对照")
    out.append("")
    out.append("相对上游 AiCode 的增量构成（实测，非估算）。")
    out.append("")
    out.append("| 项目 | 增量 | 说明 |")
    out.append("|:--|--:|:--|")
    out.append("| `res/` 新增图片 | +702 KB | 六套鲲图标 ×（方形 + 圆形）× 5 密度 |")
    out.append("| `classes2.dex` | +206 KB | Shizuku、reorderable、snakeyaml 等新增依赖 |")
    out.append("| `resources.arsc` | +59 KB | 新增文案与图标资源索引 |")
    out.append("| `assets/` | +32 KB | 内置子代理 md 等 |")
    out.append("| **合计** | **+约 1.0 MB** | 上游 19.29 MB → 本包 20.16 MB（同 ABI、同构建类型） |")
    out.append("")

    return "\n".join(out)


def main() -> int:
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else None
    text = render()
    if out is None:
        print(text)
    else:
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(text, encoding="utf-8")
        counts = status_counts()
        print(f"已生成：{out}")
        print(f"统计：已移植 {counts['已移植']} / 未移植 {counts['未移植']}，共 {sum(counts.values())} 项")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
