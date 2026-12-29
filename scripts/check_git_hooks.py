#!/usr/bin/env python3
"""检查 git 钩子是否真的会生效，以及权限问题是否被 core.filemode 掩盖。

本机工作区位于 Android FUSE 共享存储：文件固定 660、目录 2770，挂载带 noexec，
chmod 返回 0 但权限位不变，Git 无法直接执行 .githooks/*（会被静默跳过）。
现在支持两种合法模式：
1. direct：core.hooksPath=.githooks 且仓库内钩子文件实际可执行；
2. wrapper：core.hooksPath 指向应用私有目录（支持 exec），目录内 wrapper 可执行且
   内容指向当前仓库 .githooks 对应 hook；wrapper 用 `sh` 读取 FUSE 上的源脚本。

退出码：钩子不可用时返回 1（支持 --allow-no-hooks / AIGO_ALLOW_NO_HOOKS=1 显式豁免）。
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HOOKS_DIR = ROOT / ".githooks"
REQUIRED = ["pre-commit", "pre-push", "commit-msg"]


def git(*args: str) -> str:
    r = subprocess.run(["git", "-C", str(ROOT), *args], capture_output=True, text=True)
    return r.stdout.strip()


def _wrapper_problem(wrapper_dir: Path, name: str) -> str | None:
    source = HOOKS_DIR / name
    wrapper = wrapper_dir / name
    if not source.is_file():
        return f'源 hook 不存在: {source}'
    if not wrapper.is_file():
        return f'wrapper 不存在: {wrapper}'
    if not os.access(wrapper, os.X_OK):
        return f'wrapper 不可执行: {wrapper}'
    try:
        content = wrapper.read_text(encoding="utf-8", errors="replace")
    except Exception as exc:
        return f'无法读取 wrapper {wrapper}: {exc}'
    if str(source) not in content:
        return f'wrapper {wrapper} 未指向 {source}'
    return None


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--quiet", action="store_true")
    ap.add_argument(
        "--allow-no-hooks",
        action="store_true",
        help="明知本机不支持钩子时豁免（等价于 AIGO_ALLOW_NO_HOOKS=1）",
    )
    args = ap.parse_args()

    if os.environ.get("AIGO_ALLOW_NO_HOOKS") == "1":
        args.allow_no_hooks = True

    if not HOOKS_DIR.is_dir():
        print(f"[FAIL] 找不到 {HOOKS_DIR}")
        return 1

    hooks_path = git("config", "core.hooksPath")
    filemode = git("config", "core.filemode") or "(未设置，默认 true)"
    problems: list[str] = []
    details: list[str] = []

    if hooks_path == ".githooks":
        mode = "direct"
        for name in REQUIRED:
            p = HOOKS_DIR / name
            if not p.is_file():
                details.append(f"{name}: 文件不存在")
                continue
            if not os.access(p, os.X_OK):
                mode_bits = oct(p.stat().st_mode & 0o777)
                recorded = git("ls-files", "-s", str(p.relative_to(ROOT)))
                rec_mode = recorded.split()[0] if recorded else "?"
                details.append(f"{name}: 实际 {mode_bits}，git 记录 {rec_mode}，不可执行")
        if details:
            problems.append(f"{len(details)} 个钩子不可执行——git 会静默跳过它们")
        if details and filemode == "false":
            problems.append("core.filemode=false 掩盖了权限差异，换环境后行为会漂移")
    elif hooks_path:
        mode = "wrapper"
        wrapper_dir = Path(hooks_path).expanduser()
        for name in REQUIRED:
            problem = _wrapper_problem(wrapper_dir, name)
            if problem:
                details.append(f"{name}: {problem}")
        if details:
            problems.append(f"wrapper 钩子配置无效：{len(details)} 个问题")
    else:
        mode = "unset"
        problems.append("core.hooksPath 未设置——git 钩子不会被调用")

    if problems:
        print("[FAIL] git 钩子不会生效：")
        for p in problems:
            print(f"  ● {p}")
        if details:
            print()
            for name, detail in ((item.split(":", 1)[0], item.split(":", 1)[1].strip()) for item in details):
                print(f"    {name}: {detail}")
        print()
        print("  影响：git commit / git push 不会自动跑任何检查。")
        print("  本机原因：工作区在 Android FUSE 共享存储（noexec，chmod 不改权限位）。")
        print()
        print("  解决：运行 `sh scripts/install-hooks.sh`，脚本会在应用私有目录生成 wrapper；")
        print("        也可手动把 core.hooksPath 指向可执行的 wrapper 目录。")
        print("  豁免：AIGO_ALLOW_NO_HOOKS=1 python3 scripts/check_git_hooks.py")
        if args.allow_no_hooks:
            print()
            print("  [已豁免] 钩子不可用，门禁必须手动执行。")
            return 0
        return 1

    if not args.quiet:
        if mode == "wrapper":
            print(
                f"[PASS] {len(REQUIRED)} 个钩子均通过 wrapper 生效，"
                f"core.hooksPath={hooks_path}（源 .githooks，FUSE/noexec 安全）"
            )
        else:
            print(f"[PASS] {len(REQUIRED)} 个钩子均可执行，core.hooksPath={hooks_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
