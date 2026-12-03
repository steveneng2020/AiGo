#!/usr/bin/env python3
"""检查仓库里是否残留指向上游（jieapi/AiCode）的用户可见链接。

为什么需要这条门禁：本项目是 AiCode 的 fork，代码里天然带着大量上游痕迹。
批量改名时极容易漏掉 URL（曾经把 jieapi/AiCode 替换成 jieapi/AiGo，
指向了不存在的仓库，还抹掉了 GPL 署名）。漏掉的后果不是报错，而是
**用户被静默导向别人的仓库**——点「下载」装到上游的包，点「反馈」
发到别人的 issue 区，点「赞助」打钱给别人。

允许的上游提及（白名单，不算违规）：
- LICENSE / NOTICE：GPL-3.0 要求的来源声明，必须保留
- docs-site 的 privacy / terms：协议正文中的来源说明
- CHANGELOG 的「上游同步」节：记录改动来源，属于事实陈述
- 代码注释里解释「为什么不同于上游」的说明

检查范围限定为「用户可见的链接」：Markdown 正文链接、Vue/JSON 里的 href、
Kotlin 里的常量 URL。注释里提到上游不算违规。
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

# 白名单：这些文件/路径里的 jieapi 属于必须保留的来源声明
ALLOWLIST = [
    "LICENSE",
    "NOTICE",
    "docs-site/docs/privacy.md",
    "docs-site/docs/terms.md",
    "docs-site/docs/en/privacy.md",
    "docs-site/docs/en/terms.md",
    "CHANGELOG.md",
    # 本脚本自身：检测规则里必然包含违规字面量，不排除会自我误报
    "scripts/check_upstream_links.py",
]

# 只扫这些后缀（用户可见内容的载体）
SUFFIXES = {".md", ".vue", ".json", ".kt", ".kts", ".yml", ".yaml", ".mjs", ".ts", ".js", ".py", ".sh"}

# 上游仓库的地址特征。注意大小写变体与 aicode / AiCode 两种写法。
UPSTREAM_RE = re.compile(
    r"""(?:https?://)?(?:github\.com|raw\.githubusercontent\.com|qm\.qq\.com|ifdian\.net)/"""
    r"""(?:jieapi|aicode)(?:/|\b)""",
    re.IGNORECASE,
)

# 更精确的一批：这是「用户会被导走」的具体形式
ACTIONABLE_PATTERNS = [
    (re.compile(r"github\.com/jieapi/[Aa]i[Cc]ode/releases", re.IGNORECASE), "下载/发布页指向上游"),
    (re.compile(r"github\.com/jieapi/[Aa]i[Cc]ode/issues", re.IGNORECASE), "Issue 入口指向上游"),
    (re.compile(r"github\.com/jieapi/[Aa]i[Cc]ode/pulls", re.IGNORECASE), "PR 入口指向上游"),
    (re.compile(r"ifdian\.net/a/jieapi", re.IGNORECASE), "赞助打款指向他人"),
    (re.compile(r"qm\.qq\.com/q/ByvqODJdIs", re.IGNORECASE), "交流群指向他人"),
    (re.compile(r"github\.com/jieapi/[Aa]i[Cc]ode-?Plugins-?Store", re.IGNORECASE), "插件商店索引指向上游"),
    (re.compile(r"github\.com/jieapi/[Aa]i[Cc]ode-plugin", re.IGNORECASE), "示例插件仓库指向上游"),
]

# 组装/构建产物目录，不扫
SKIP_DIRS = {
    "build", ".git", "node_modules", ".gradle", ".venv-gate", ".aicode",
    "dist", ".vitepress/dist", ".vitepress/cache",
}


def tracked_files(tree: str | None) -> list[Path]:
    """列出受版本控制的文件。tree 为空时用 git ls-files。"""
    if tree:
        cmd = ["git", "ls-tree", "-r", "--name-only", tree]
    else:
        cmd = ["git", "ls-files"]
    out = subprocess.run(cmd, capture_output=True, text=True, check=True).stdout
    return [Path(line) for line in out.splitlines() if line]


def is_skipped(path: Path) -> bool:
    return any(part in SKIP_DIRS for part in path.parts)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--tree", default=None, help="git tree-ish，默认为工作区")
    args = ap.parse_args()

    violations: list[str] = []
    scanned = 0

    for rel in tracked_files(args.tree):
        if is_skipped(rel) or rel.suffix not in SUFFIXES:
            continue
        posix = rel.as_posix()
        if posix in ALLOWLIST:
            continue
        try:
            text = rel.read_text(encoding="utf-8", errors="ignore")
        except (OSError, FileNotFoundError):
            continue
        if "jieapi" not in text:
            continue
        scanned += 1

        for lineno, line in enumerate(text.splitlines(), 1):
            # 注释行不算用户可见（但 HTML 注释也排除，避免误报）
            stripped = line.strip()
            is_comment = (
                stripped.startswith("//")
                or stripped.startswith("#")
                or stripped.startswith("*")
                or stripped.startswith("/*")
                or stripped.startswith("<!--")
            )
            for pattern, reason in ACTIONABLE_PATTERNS:
                if pattern.search(line):
                    if is_comment:
                        continue
                    violations.append(f"{posix}:{lineno}: {reason}\n    {stripped[:120]}")

    if violations:
        print("[FAIL] 发现指向上游的用户可见链接：")
        for v in violations:
            print(f"  {v}")
        print()
        print("这些位置会把用户导向别人的仓库/账户。改成本项目地址，")
        print("或确认属 GPL 来源声明后加入脚本的 ALLOWLIST。")
        return 1

    print(f"[PASS] 未发现指向上游的用户可见链接（扫描 {scanned} 个含 jieapi 的文件）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
