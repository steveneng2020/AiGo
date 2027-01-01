#!/usr/bin/env python3
"""上游同步合规检查：优先复用上游代码，只在冲突处做最小修改。

【铁律】（用户 2026-12-07 定）
    本项目 fork 自 AiCode/AiMax。合上游更新时必须**优先直接复用上游代码**；
    只有真的冲突才改上游代码，且改动必须**最小化**。
    典型违规（都真实发生过）：
      - 顺手改上游的文档措辞、把整段描述重写；
      - 把上游的 `AiCode` 品牌名整段替换成 `AiGo`（只在必要时逐处改，不整段换）；
      - 在同步提交里夹带格式调整、重排 import、删除上游注释；
      - 把上游内容漏掉（合并时丢行）。

【怎么判】
    对每个 `chore(upstream): 同步 <hash>` 提交：
      1. 取上游该提交的新增/删除行集合；
      2. 取本提交的新增/删除行集合；
      3. 上游有而本地没有的行 = **丢失上游内容**，必须为 0（自动生成文件除外）；
      4. 本地有而上游没有的行 = **自主改动**，超过阈值要求提交信息里
         写明 `Upstream-Adapted: <原因>`。

【哪些不算违规】
    - 自动生成文件：Room schema JSON、迁移 SQL、构建产物。它们由工具生成，
      内容必然与上游不同（版本号顺延、列顺序等），不参与判定。
    - 纯新增文件：新增不需要「改动上游」，不参与判定。
    - 注释行与短行（< 20 字符）：噪声大，跳过。

退出码 1 表示发现违规。
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PLAN_FILE = ROOT / "scripts" / "upstream_merge_plan.json"

SUBJECT_RE = re.compile(r"^chore\(upstream\):\s*同步\s+([0-9a-f]{7,40})\b")

# 单文件允许的额外改动行数。品牌名逐处替换、import 增行这类不可避免。
MIN_ALLOWED_EXTRA = 5
# 允许缺失的上游行数。正常应为 0；给 1 是容忍尾随空行之类的噪声。
ALLOWED_MISSING = 1

# 自动生成 / 不参与判定的路径片段
GENERATED_PARTS = (
    "app/schemas/",                    # Room 导出的 schema JSON，由编译生成
    "app/src/main/assets/migrations/", # 迁移脚本编号会因撞号顺延
)

# 上游同步前，本地曾将 LspServerSpec 从 editor feature 迁到 core（审计 B 的 1.3），
# 后续上游仍会在旧路径修改同一模型。比较该文件的上游新增行时，也从新路径取本地新增行，
# 避免把已完成的架构迁移误报为「丢失上游内容」。
PATH_REMAPS = {
    "app/src/main/java/com/aicode/feature/editor/domain/lsp/LspModels.kt":
        "app/src/main/java/com/aicode/core/lsp/LspServerSpec.kt",
}
RELOCATED_SYMBOLS = {
    "LspServerSpec": ("pluginRevision", "install"),
}

SKIP_SUFFIX = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".jar", ".so", ".zip", ".apk", ".json"}
SKIP_PARTS = {"build", ".gradle", "node_modules", "__pycache__", ".venv-gate"}


def git(*args: str) -> str:
    r = subprocess.run(["git", *args], cwd=str(ROOT),
                       capture_output=True, text=True, timeout=180)
    return r.stdout if r.returncode == 0 else ""


def is_generated(path: str) -> bool:
    return any(part in path for part in GENERATED_PARTS)


def should_skip(path: str) -> bool:
    if is_generated(path):
        return True
    if any(p in path.split("/") for p in SKIP_PARTS):
        return True
    if Path(path).suffix.lower() in SKIP_SUFFIX:
        return True
    return False


def parse_diff(diff_text: str) -> dict[str, tuple[set[str], set[str]]]:
    """返回 {文件: (新增行集合, 删除行集合)}。"""
    result: dict[str, tuple[set[str], set[str]]] = {}
    current = None
    for line in diff_text.split("\n"):
        if line.startswith("diff --git "):
            m = re.match(r"diff --git a/(.+?) b/(.+)$", line)
            current = m.group(2) if m else None
            if current:
                result.setdefault(current, (set(), set()))
        elif line.startswith(("+++", "---", "index ", "@@", "new file", "deleted file",
                              "similarity", "rename ", "old mode", "new mode")):
            continue
        elif current and line.startswith("+"):
            result[current][0].add(line[1:].strip())
        elif current and line.startswith("-"):
            result[current][1].add(line[1:].strip())
    return result


def meaningful(lines: set[str]) -> set[str]:
    """过滤噪声：空行、纯注释、过短的行。"""
    out = set()
    for ln in lines:
        s = ln.strip()
        if not s or len(s) < 20:
            continue
        if s.startswith(("//", "*", "/*", "#")) and "AiGo" not in s and "AiCode" not in s:
            continue
        out.add(s)
    return out


def _migrated_upstreams() -> set[str]:
    """按 `upstream_merge_plan.json` 标记为 migrated 的上游提交允许按本地适配落地。"""
    if not PLAN_FILE.is_file():
        return set()
    try:
        data = json.loads(PLAN_FILE.read_text(encoding="utf-8"))
        migrated = {
            str(item.get("sha", ""))
            for item in data.get("previous_batch", {}).get("commits", [])
            if item.get("decision") == "migrated" and item.get("sha")
        }
        for item in data.get("historical_migrated", []):
            sha = item.get("sha") if isinstance(item, dict) else item
            if sha:
                migrated.add(str(sha))
        return migrated
    except Exception:
        return set()


def check_commit(commit: str, verbose: bool, migrated: set[str] | None = None) -> list[str]:
    subject = git("show", "-s", "--format=%s", commit).strip()
    m = SUBJECT_RE.match(subject)
    if not m:
        return []
    upstream = m.group(1)
    migrated = migrated if migrated is not None else _migrated_upstreams()
    if any(sha.startswith(upstream) or upstream.startswith(sha) for sha in migrated):
        # migrated 的差异原因与证据由 upstream_merge_plan 审核，不按原样复用门禁计丢失行。
        if verbose:
            print(f"  [migrated] {commit[:8]} ← {upstream[:8]}（按计划迁移适配）")
        return []

    up_raw = git("show", "--format=", "--no-renames", upstream)
    if not up_raw.strip():
        return [f"{commit[:8]}：找不到上游提交 {upstream}，请先 git fetch upstream"]

    body = git("show", "-s", "--format=%B", commit)
    has_adapt_note = "Upstream-Adapted:" in body

    up = parse_diff(up_raw)
    loc = parse_diff(git("show", "--format=", "--no-renames", commit))

    problems: list[str] = []

    for path, (up_added, _) in up.items():
        if should_skip(path):
            continue
        # 纯新增文件：上游整份新增，本地也同样有就行，不算「改动上游」
        if (ROOT / path).exists() is False and path not in loc:
            continue
        loc_added = loc.get(path, (set(), set()))[0]
        up_set = meaningful(up_added)
        loc_set = meaningful(loc_added)
        missing = up_set - loc_set
        remapped = PATH_REMAPS.get(path)
        if remapped:
            # 上游仍在旧路径编辑的模型已迁到新路径，只对点名迁移的属性做最终目标核验。
            target_text = git("show", f"{commit}:{remapped}")
            for symbol in RELOCATED_SYMBOLS.get("LspServerSpec", ()):
                if any(symbol in line for line in target_text.splitlines()):
                    missing = {line for line in missing if symbol not in line}
        extra = loc_set - up_set

        if len(missing) > ALLOWED_MISSING:
            sample = sorted(missing)[:3]
            problems.append(
                f"{commit[:8]}（上游 {upstream[:8]}）{path}："
                f"丢失 {len(missing)} 行上游内容，例如 {sample[0][:60] if sample else ''}"
            )
        if len(extra) > MIN_ALLOWED_EXTRA and not has_adapt_note:
            sample = sorted(extra)[:3]
            problems.append(
                f"{commit[:8]}（上游 {upstream[:8]}）{path}："
                f"复用之外多改 {len(extra)} 行（阈值 {MIN_ALLOWED_EXTRA}），"
                f"例如 {sample[0][:60] if sample else ''}。"
                f"确属必要请在提交信息加 `Upstream-Adapted: <原因>`"
            )

    if verbose and not problems:
        print(f"  [ok] {commit[:8]} ← {upstream[:8]}")
    return problems


def sync_commits(limit: int | None) -> list[str]:
    out = git("log", "--format=%H|%s")
    result = []
    for line in out.split("\n"):
        if "|" not in line:
            continue
        h, s = line.split("|", 1)
        if SUBJECT_RE.match(s):
            result.append(h)
    return result[:limit] if limit else result


def main() -> int:
    p = argparse.ArgumentParser()
    p.add_argument("--all", action="store_true")
    p.add_argument("--limit", type=int, default=10)
    p.add_argument("--commit")
    p.add_argument("--quiet", action="store_true")
    args = p.parse_args()

    targets = [args.commit] if args.commit else sync_commits(None if args.all else args.limit)
    if not targets:
        print("[PASS] 没有上游同步提交需要检查")
        return 0

    if not args.quiet:
        print(f"检查 {len(targets)} 个上游同步提交……")

    problems: list[str] = []
    migrated = _migrated_upstreams()
    for c in targets:
        problems.extend(check_commit(c, verbose=not args.quiet, migrated=migrated))

    if problems:
        print(f"\n[FAIL] {len(problems)} 处不符合「优先复用上游、最小化修改」：")
        for x in problems:
            print(f"  - {x}")
        print()
        print("  铁律：优先直接复用上游代码；只在真冲突处改，且改动最小化。")
        print("  不要顺手改上游措辞、不要整段替换品牌名、不要夹带格式调整。")
        return 1

    if not args.quiet:
        print(f"[PASS] {len(targets)} 个同步提交符合「优先复用、最小修改」")
    return 0


if __name__ == "__main__":
    sys.exit(main())
