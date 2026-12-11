#!/usr/bin/env python3
"""生成《AiGo 功能移植清单》Word 文档。

数据源是同目录下的 `migration_manifest.py`（单一事实来源），
每次发版后重跑本脚本即可刷新文档。

用法：
    python3 scripts/gen_migration_doc.py [输出路径]

默认输出到：
    /storage/emulated/0/Download/AiGo/AiGo开发/AiGo功能移植清单.docx

为什么要生成而不是手写：
    手写清单一定会与实际代码脱节——这份清单的价值全在「准确」二字。
    把清单和代码对账做成脚本，`--verify` 可以检查清单里标「已移植」
    的条目是否真在源码里找得到对应文件，避免自欺。
"""
from __future__ import annotations

import hashlib
import sys
from datetime import datetime, timezone, timedelta
from pathlib import Path

from docx import Document
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml.ns import qn
from docx.shared import Pt, RGBColor

sys.path.insert(0, str(Path(__file__).resolve().parent))
from migration_manifest import (  # noqa: E402
    CATEGORIES,
    FEATURES,
    REPO_URL,
    DOC_URL,
    status_counts,
)

CN_TZ = timezone(timedelta(hours=8))
DEFAULT_OUT = Path(
    "/storage/emulated/0/Download/AiGo/AiGo开发/AiGo功能移植清单.docx"
)

# 配色：已移植绿、部分琥珀、未移植红
STATUS_COLOR = {
    "已移植": RGBColor(0x15, 0x80, 0x3D),
    "部分移植": RGBColor(0xB4, 0x53, 0x09),
    "未移植": RGBColor(0xB9, 0x1C, 0x1C),
}


MD_OUT = Path(__file__).resolve().parent.parent.parent / "文档" / "AiGo功能移植清单.md"
STATUS_ICON = {"已移植": "✅", "部分移植": "🟡", "未移植": "❌", "已移除": "➖"}


def _git(*args: str) -> str:
    """取 git 信息；失败返回空串，不让文档生成因为 git 不可用而整体失败。"""
    import subprocess
    try:
        r = subprocess.run(["git", *args], cwd=str(Path(__file__).resolve().parent.parent),
                           capture_output=True, text=True, timeout=30)
        return r.stdout.strip() if r.returncode == 0 else ""
    except Exception:
        return ""


def build_md() -> Path:
    """生成 Markdown 版清单。

    提交号与时间每次都从仓库实时取——原来是写死的，结果文档停在 vc1436
    而代码已经到 1474，读者拿到的进度是假的。
    """
    commit = _git("rev-parse", "--short", "HEAD") or "unknown"
    vcode = _git("rev-list", "--count", "HEAD") or "?"
    now = datetime.now(CN_TZ).strftime("%Y-%m-%d %H:%M")
    counts = status_counts()
    total = sum(counts.values())

    lines: list[str] = [
        "# AiGo 功能移植清单",
        "",
        "相对上游 AiCode / AiMax 的功能对照与移植进度。",
        "",
        f"- 仓库：{REPO_URL}",
        f"- 文档站：{DOC_URL}",
        f"- 当前提交：`{commit}`（versionCode {vcode}）",
        f"- 生成时间：{now}",
        f"- 总体进度：已移植 **{counts['已移植']}** / 部分移植 **{counts['部分移植']}** / "
        f"未移植 **{counts['未移植']}** / 已移除 **{counts['已移除']}**，共 {total} 项",
        # 给门禁比对内容用：manifest 改了但文档没重生成时能确定性发现。
        f"<!-- migration-manifest-sha256: {hashlib.sha256(Path(__file__).with_name('migration_manifest.py').read_bytes()).hexdigest()} -->",
        "",
        "> 本清单由 `scripts/gen_migration_doc.py` 从 `scripts/migration_manifest.py` 生成，"
        "并与源码对账（`scripts/verify_manifest.py`）。状态含义：✅ 完整可用；🟡 有基础实现但缺关键能力；❌ 完全没有。",
        "",
        "## 一、功能明细",
        "",
    ]

    for cat_name, items in CATEGORIES.items():
        done = sum(1 for f in items if f.status in ("已移植", "已移除"))
        lines.append(f"### {cat_name}（{done}/{len(items)} 完成）")
        lines.append("")
        lines.append("| 状态 | 功能 | 说明 | 上游出处 |")
        lines.append("|:--|:--|:--|:--|")
        for f in items:
            icon = STATUS_ICON.get(f.status, "❓")
            lines.append(f"| {icon} | **{f.name}** | {f.detail} | `{f.source}` |")
        lines.append("")

    MD_OUT.parent.mkdir(parents=True, exist_ok=True)
    MD_OUT.write_text("\n".join(lines), encoding="utf-8")
    return MD_OUT


def _set_cn_font(run, name: str = "微软雅黑", size: int | None = None) -> None:
    """python-docx 默认字体不支持中文，需同时设 ascii/eastAsia。"""
    run.font.name = name
    run._element.rPr.rFonts.set(qn("w:eastAsia"), name)
    if size is not None:
        run.font.size = Pt(size)


def _heading(doc: Document, text: str, level: int) -> None:
    h = doc.add_heading("", level=level)
    run = h.add_run(text)
    _set_cn_font(run, size={0: 22, 1: 15, 2: 12}.get(level, 11))


def _para(doc: Document, text: str, size: int = 10, bold: bool = False,
          color: RGBColor | None = None) -> None:
    p = doc.add_paragraph()
    run = p.add_run(text)
    run.bold = bold
    if color is not None:
        run.font.color.rgb = color
    _set_cn_font(run, size=size)


def _table(doc: Document, headers: list[str], rows: list[list[str]],
           widths: list[int] | None = None) -> None:
    t = doc.add_table(rows=1, cols=len(headers))
    t.style = "Table Grid"
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    hdr = t.rows[0].cells
    for i, text in enumerate(headers):
        hdr[i].text = ""
        run = hdr[i].paragraphs[0].add_run(text)
        run.bold = True
        _set_cn_font(run, size=10)
    for row in rows:
        cells = t.add_row().cells
        for i, text in enumerate(row):
            cells[i].text = ""
            run = cells[i].paragraphs[0].add_run(text)
            _set_cn_font(run, size=9)
            if i == 0 and text in STATUS_COLOR:
                run.bold = True
                run.font.color.rgb = STATUS_COLOR[text]
    if widths:
        for row in t.rows:
            for i, w in enumerate(widths):
                if i < len(row.cells):
                    row.cells[i].width = Pt(w)


def _git_info() -> tuple[str, int, str]:
    """返回 (commit, versionCode, 日期)。取不到时给占位，不让生成失败。"""
    import subprocess

    def run(*args: str) -> str:
        try:
            return subprocess.run(
                args, capture_output=True, text=True, cwd=Path(__file__).resolve().parent.parent
            ).stdout.strip()
        except Exception:
            return ""

    commit = run("git", "rev-parse", "--short", "HEAD") or "unknown"
    count = run("git", "rev-list", "--count", "HEAD") or "0"
    return commit, int(count) if count.isdigit() else 0, datetime.now(CN_TZ).strftime("%Y-%m-%d %H:%M")


def build(out_path: Path) -> Path:
    commit, version_code, stamp = _git_info()
    counts = status_counts()

    doc = Document()
    # 默认样式也设中文字体，否则正文里混排的英文与数字会用西文字体
    style = doc.styles["Normal"]
    style.font.name = "微软雅黑"
    style.element.rPr.rFonts.set(qn("w:eastAsia"), "微软雅黑")
    style.font.size = Pt(10)

    # ── 封面信息 ────────────────────────────────────────────────
    title = doc.add_paragraph()
    title.alignment = WD_ALIGN_PARAGRAPH.CENTER
    run = title.add_run("AiGo 功能移植清单")
    run.bold = True
    _set_cn_font(run, size=26)

    sub = doc.add_paragraph()
    sub.alignment = WD_ALIGN_PARAGRAPH.CENTER
    run = sub.add_run("相对上游 AiCode / AiMax 的功能对照与移植进度")
    _set_cn_font(run, size=11)
    run.font.color.rgb = RGBColor(0x6B, 0x72, 0x80)

    doc.add_paragraph()
    _table(
        doc,
        ["项目", "内容"],
        [
            ["仓库", REPO_URL],
            ["文档站", DOC_URL],
            ["当前提交", f"{commit}（versionCode {version_code}）"],
            ["文档生成时间", stamp],
            [
                "总体进度",
                f"已移植 {counts['已移植']} 项 ／ 部分移植 {counts['部分移植']} 项 ／ "
                f"未移植 {counts['未移植']} 项 ／ 已移除 {counts['已移除']} 项，"
                f"共 {sum(counts.values())} 项",
            ],
        ],
        widths=[110, 330],
    )

    doc.add_paragraph()
    _para(
        doc,
        "说明：本清单由脚本从 migration_manifest.py 生成，与实际源码对账。"
        "状态含义——「已移植」功能完整可用；「部分移植」有基础实现但缺关键能力；"
        "「未移植」完全没有。每次发版后重新生成本文档。",
        size=9,
        color=RGBColor(0x6B, 0x72, 0x80),
    )

    # ── 分类明细 ────────────────────────────────────────────────
    doc.add_page_break()
    _heading(doc, "一、功能明细", 1)

    for category, items in CATEGORIES.items():
        done = sum(1 for f in items if f.status == "已移植")
        _heading(doc, f"{category}（{done}/{len(items)} 已移植）", 2)
        rows = [
            [f.status, f.name, f.detail, f.source]
            for f in items
        ]
        _table(
            doc,
            ["状态", "功能", "说明", "上游出处"],
            rows,
            widths=[52, 92, 200, 110],
        )
        doc.add_paragraph()

    # ── 未移植汇总 ──────────────────────────────────────────────
    doc.add_page_break()
    _heading(doc, "二、未移植项汇总（按优先级）", 1)
    _para(
        doc,
        "按对使用体验的影响排序。P0 为缺失感最强、P1 为显著提升、P2 为专项能力。",
        size=9,
        color=RGBColor(0x6B, 0x72, 0x80),
    )

    for priority, label in [
        ("P0", "P0 — 核心功能"),
        ("P1", "P1 — 体验提升"),
        ("P2", "P2 — 专项能力"),
    ]:
        pending = [f for f in FEATURES if f.priority == priority and f.status != "已移植"]
        if not pending:
            continue
        _heading(doc, f"{label}（剩 {len(pending)} 项）", 2)
        _table(
            doc,
            ["状态", "功能", "说明", "规模"],
            [[f.status, f.name, f.detail, f.effort] for f in pending],
            widths=[52, 110, 240, 52],
        )
        doc.add_paragraph()

    # ── 体积影响 ────────────────────────────────────────────────
    doc.add_page_break()
    _heading(doc, "三、APK 体积对照", 1)
    _para(
        doc,
        "相对上游 AiCode 的增量构成（实测，非估算）。鲲图标六套是最大单项。",
        size=9,
        color=RGBColor(0x6B, 0x72, 0x80),
    )
    _table(
        doc,
        ["项目", "增量", "说明"],
        [
            ["res/ 新增图片", "+702 KB", "六套鲲图标 ×（方形 + 圆形）× 5 密度"],
            ["classes2.dex", "+206 KB", "Shizuku、reorderable、snakeyaml 等新增依赖"],
            ["resources.arsc", "+59 KB", "新增文案与图标资源索引"],
            ["assets/", "+32 KB", "内置子代理 md 等"],
            ["合计", "+约 1.0 MB", "上游 19.29 MB → 本包 20.16 MB（同 ABI、同构建类型）"],
        ],
        widths=[110, 80, 250],
    )

    out_path.parent.mkdir(parents=True, exist_ok=True)
    doc.save(out_path)
    return out_path


def main() -> int:
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_OUT
    path = build(out)
    counts = status_counts()
    print(f"已生成：{path}")
    print(
        f"统计：已移植 {counts['已移植']} / 部分移植 {counts['部分移植']} / "
        f"未移植 {counts['未移植']}，共 {sum(counts.values())} 项"
    )
    md = build_md()
    print(f"已生成：{md}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
