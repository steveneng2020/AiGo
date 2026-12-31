#!/usr/bin/env python3
"""Release/build preflight checks.

Default mode checks repository identity, complete history, and whitespace errors.
``--release-ready`` additionally requires a clean worktree and a named branch. The
release build entry point uses the strict mode so a package cannot silently contain
uncommitted files.
"""
from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def fail(message: str) -> int:
    print(f"[FAIL] {message}")
    return 1


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--release-ready",
        action="store_true",
        help="要求工作树干净且位于命名分支，供正式签名本地出包使用",
    )
    args = parser.parse_args()

    root = git("rev-parse", "--show-toplevel")
    if root.returncode != 0:
        return fail("当前目录不是 Git 仓库")
    try:
        actual_root = Path(root.stdout.strip()).resolve()
    except OSError as exc:
        return fail(f"无法解析 Git 根目录：{exc}")
    if actual_root != ROOT.resolve():
        return fail(f"Git 根目录错误：实际为 {actual_root}，预期为 {ROOT}")

    head = git("rev-parse", "--verify", "HEAD")
    if head.returncode != 0 or len(head.stdout.strip()) != 40:
        return fail("无法解析完整 HEAD，拒绝构建")

    shallow = git("rev-parse", "--is-shallow-repository")
    if shallow.returncode != 0 or shallow.stdout.strip().lower() == "true":
        return fail("仓库是 shallow clone，versionCode/上游祖先关系不可信；请使用完整 Git 历史")

    branch = git("symbolic-ref", "--short", "HEAD")
    branch_name = branch.stdout.strip() if branch.returncode == 0 else ""
    if args.release_ready and not branch_name:
        return fail("当前处于 detached HEAD，release APK 必须从命名分支构建")

    diff_check = git("diff", "--check", "HEAD")
    if diff_check.returncode != 0:
        details = (diff_check.stdout + diff_check.stderr).strip()
        return fail(f"工作树存在空白错误：{details}")

    status = git("status", "--porcelain=v1", "--untracked-files=all")
    if status.returncode != 0:
        return fail(f"无法读取工作树状态：{status.stderr.strip()}")
    dirty = status.stdout.strip()
    if args.release_ready and dirty:
        print("[FAIL] release 出包要求工作树干净，发现未提交改动：")
        print(dirty)
        print("请先提交并重新核对；不要用 --no-verify 或删除改动绕过此检查。")
        return 1

    upstream = git("rev-parse", "--verify", "upstream/main")
    if upstream.returncode == 0:
        ancestry = subprocess.run(
            [sys.executable, str(ROOT / "scripts/check_upstream_ancestry.py")],
            cwd=ROOT,
            text=True,
            capture_output=True,
        )
        if ancestry.returncode != 0:
            print(ancestry.stdout + ancestry.stderr, end="")
            return fail("upstream/main 祖先关系检查失败，拒绝 release 出包")

    mode = "release-ready" if args.release_ready else "repository"
    state = "clean" if not dirty else "dirty（仅仓库预检允许）"
    print(f"[PASS] {mode} 预检：root={ROOT} branch={branch_name or 'detached'} head={head.stdout.strip()[:12]} worktree={state}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
