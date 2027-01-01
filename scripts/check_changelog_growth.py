#!/usr/bin/env python3
"""校验同一 RC/版本的更新日记条目只增不减。

教训：dev 测试包每轮都会把当前 CHANGELOG 打进 APK，如果新一轮改日记时误删了旧条目，
最新包内置内容仍与当前 CHANGELOG 自洽，原 `dev apk changelog` 门禁发现不了——用户
安装后就看不到前面测试版已经验证过的更新内容。本门禁与上一提交比较：
  - 上一版本章节里的所有 `- **标题**` 条目，在当前 CHANGELOG 中必须仍然存在；
  - 同版本新增条目允许；
  - 确需删除条目时，必须在 CHANGELOG 写显式说明注释：
      <!-- aigo-changelog-removed: 旧标题 | 删除原因 -->
    （标题与原因都不能为空；该注释会被 syncChangelog 过滤，不会展示给用户）。

用法：python3 scripts/check_changelog_growth.py --tree <commit-or-tree>
归档目录/CI 无关；始终检查候选树相对上一提交的增长。
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HEADER_RE = re.compile(
    r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?) — (\d{4}-\d{2}-\d{2})\s*$", re.M
)
ITEM_RE = re.compile(r"^- \*\*(.+?)\*\*")
REMOVED_RE = re.compile(r"<!--\s*aigo-changelog-removed:\s*(.*?)\s*-->")


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def sections(text: str) -> dict[str, str]:
    headers = list(HEADER_RE.finditer(text))
    out: dict[str, str] = {}
    for index, header in enumerate(headers):
        end = headers[index + 1].start() if index + 1 < len(headers) else len(text)
        out[header.group(1)] = text[header.end():end]
    return out


def item_titles(body: str) -> list[str]:
    titles = []
    for line in body.splitlines():
        if not line.startswith("- **"):
            continue
        match = ITEM_RE.match(line)
        if match:
            titles.append(match.group(1).strip())
    return titles


def removed_allowlist(text: str) -> tuple[set[str], list[str]]:
    allowed: set[str] = set()
    errors: list[str] = []
    for match in REMOVED_RE.finditer(text):
        raw = match.group(1)
        if "|" not in raw:
            errors.append(
                "删除说明格式错误（需要 `<!-- aigo-changelog-removed: 旧标题 | 原因 -->`）："
                + raw[:60]
            )
            continue
        title, reason = raw.split("|", 1)
        if not title.strip() or not reason.strip():
            errors.append("删除说明的标题或原因不能为空：" + raw[:60])
            continue
        allowed.add(title.strip())
    return allowed, errors


def validate_growth(previous: str, current: str) -> list[str]:
    prev_sections = sections(previous)
    cur_sections = sections(current)
    if not cur_sections:
        return ["当前 CHANGELOG 没有任何版本章节"]
    allowed, errors = removed_allowlist(current)
    for version, prev_body in prev_sections.items():
        if version not in cur_sections:
            errors.append(f"历史版本 {version} 被从 CHANGELOG 删除")
            continue
        cur_titles = set(item_titles(cur_sections[version]))
        for title in item_titles(prev_body):
            if title not in cur_titles and title not in allowed:
                errors.append(
                    f"{version} 的更新条目被删除：{title}（如确需删除，请加 "
                    "<!-- aigo-changelog-removed: 标题 | 原因 -->）"
                )
    return errors


def refs_for_tree(tree: str | None) -> tuple[str, str | None]:
    if not tree:
        return "HEAD", "HEAD^"
    obj_type = git("cat-file", "-t", tree).stdout.strip()
    if obj_type == "commit":
        return tree, f"{tree}^"
    head_tree = git("rev-parse", "HEAD^{tree}").stdout.strip()
    if tree == head_tree:
        return tree, "HEAD^"
    return tree, "HEAD"


def show_changelog(ref: str) -> str | None:
    proc = git("show", f"{ref}:CHANGELOG.md")
    return proc.stdout if proc.returncode == 0 else None


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tree", help="候选 commit/tree；缺省用当前工作区 CHANGELOG")
    args = parser.parse_args()

    if args.tree:
        current_ref, prev_ref = refs_for_tree(args.tree)
    else:
        current_ref, prev_ref = "WORKTREE", "HEAD"
    if prev_ref and git("rev-parse", "--verify", "-q", f"{prev_ref}^{{commit}}").returncode:
        print(f"[SKIP] 没有上一提交 {prev_ref}（首个提交），跳过 append-only 校验")
        return 0
    current = (
        Path(ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
        if current_ref == "WORKTREE"
        else show_changelog(current_ref)
    )
    if current is None:
        print(f"[FAIL] 候选 {current_ref} 没有 CHANGELOG.md")
        return 1
    previous = show_changelog(prev_ref) if prev_ref else None
    if previous is None:
        print(f"[SKIP] {prev_ref} 没有 CHANGELOG.md，跳过 append-only 校验")
        return 0

    errors = validate_growth(previous, current)
    if errors:
        print("[FAIL] CHANGELOG append-only 校验未通过（同 RC/历史条目只增不减）：")
        for error in errors:
            print(f"  - {error}")
        return 1
    current_versions = list(sections(current))
    previous_titles = sum(len(item_titles(body)) for body in sections(previous).values())
    print(
        f"[PASS] CHANGELOG append-only 校验通过：上一提交 {previous_titles} 条历史/同版本条目全部保留，"
        f"当前顶部 {current_versions[0] if current_versions else '-'}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
