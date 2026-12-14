#!/usr/bin/env python3
"""Fork 祖先关系铁律：main 必须始终与 upstream/main 有合并祖先。

【为什么有这条】（用户 2026-12-11 定为最高优先级铁律）

长期用 cherry-pick 同步上游，Git 不会记录“这些改动来自上游”，
祖先关系会停在最后一次真实 merge 上。一旦有人对 main 做 rebase、
filter-branch 或重新初始化历史，与上游的 fork 关系就彻底断了，
以后再也无法用 merge 计算差异、无法追溯归属。

本检查保证：
1. `upstream/main` 存在时，main 必须完整包含当前上游 tip，不能只靠 cherry-pick 或虚假 ours merge 抹掉差集；
2. main 上必须存在真实的双亲合并提交；
3. 若本地有 `sync/upstream` 书签分支，它必须是 upstream/main 的祖先。逐提交合入/排除/已移植决策由 `check_upstream_merge_plan.py` 单独校验。

CI 没有 upstream ref 时打印 [SKIP:CI] 并退出 0。
"""
from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=str(ROOT), capture_output=True, text=True)


def main() -> int:
    if git("rev-parse", "--verify", "upstream/main").returncode != 0:
        print("[SKIP:CI] 本地没有 upstream/main ref（CI 检出通常不配置上游远程）")
        return 0

    base = git("merge-base", "main", "upstream/main").stdout.strip()
    if not base:
        print("[FAIL] main 与 upstream/main 没有共同祖先：fork 关系已断")
        print("  这是最高优先级铁律。禁止 rebase/filter-branch/重建 main 历史。")
        return 1

    merges = git("rev-list", "--merges", "main").stdout.splitlines()
    if not merges:
        print("[FAIL] main 上没有任何合并提交：历史可能被重写成了纯线性，")
        print("  Git 已不再知道与上游的 fork 关系。")
        return 1

    sync_bookmark = git("rev-parse", "--verify", "sync/upstream")
    if sync_bookmark.returncode == 0:
        bookmark = sync_bookmark.stdout.strip()
        if git("merge-base", "--is-ancestor", bookmark, "upstream/main").returncode != 0:
            print("[FAIL] sync/upstream 不是 upstream/main 的祖先，书签已脱离上游历史")
            return 1

    ahead = git("rev-list", "--count", f"upstream/main..main").stdout.strip()
    behind = git("rev-list", "--count", f"main..upstream/main").stdout.strip()
    if int(behind or 0) != 0:
        print(f"[FAIL] main 落后 upstream/main {behind} 个提交")
        print("  先逐项审核 upstream_merge_plan.json，再完成真实 merge；不能用 merge -s ours 隐藏差集。")
        return 1
    if base != git("rev-parse", "upstream/main").stdout.strip():
        print("[FAIL] 当前 upstream/main 尚未成为 main 的祖先")
        return 1
    print(f"[PASS] fork 祖先保持：merge-base {base[:12]}，main 领先 {ahead}，落后上游 0")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
