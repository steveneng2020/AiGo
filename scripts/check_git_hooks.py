#!/usr/bin/env python3
"""检查 git 钩子是否真的会生效，以及权限问题是否被 core.filemode 掩盖。

【为什么有这条】

2026-12-08 审计 D 发现一个「三重静默」问题：

1. 本机根文件系统是 erofs（ro 挂载），`.githooks/*` 的 `chmod +x` 返回 0
   但 mode 位完全不变（实测仍是 660）。
2. git 因此打印 `hook was ignored because it's not set as executable` 并跳过全部钩子。
3. **而 `core.filemode=false` 让这个差异对 `git status` 完全隐形**——
   实际 660 vs 记录的 100755，`git status` 什么都不显示。

结果：钩子全部不生效，但没有任何信号提示这件事。门禁退化成「靠人记得手动跑」。

更糟的是：换一台机器重新 checkout，git 会按记录的 100755 恢复权限，
届时钩子又突然生效——行为随环境漂移，无法复现。

【判据】

本检查不试图修复权限（容器内修不了），只做两件事：
1. 报告钩子的**实际可执行性**（`os.access(X_OK)`）
2. 报告 `core.filemode` 的值，以及它是否掩盖了权限差异

退出码：钩子不可执行时返回 1（但支持 `--allow-no-hooks` 显式豁免）。
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HOOKS_DIR = ROOT / '.githooks'
# 必须生效的钩子（缺了就等于门禁失效）
REQUIRED = ['pre-commit', 'pre-push', 'commit-msg']


def git(*args: str) -> str:
    r = subprocess.run(['git', '-C', str(ROOT), *args],
                       capture_output=True, text=True)
    return r.stdout.strip()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--quiet', action='store_true')
    ap.add_argument('--allow-no-hooks', action='store_true',
                    help='明知本机不支持钩子时豁免（等价于 AIGO_ALLOW_NO_HOOKS=1）')
    args = ap.parse_args()

    if os.environ.get('AIGO_ALLOW_NO_HOOKS') == '1':
        args.allow_no_hooks = True

    if not HOOKS_DIR.is_dir():
        print(f'[FAIL] 找不到 {HOOKS_DIR}')
        return 1

    # 1) git 是否指向 .githooks
    hooks_path = git('config', 'core.hooksPath')
    # 2) core.filemode 状态
    filemode = git('config', 'core.filemode') or '(未设置，默认 true)'
    # 3) 实际可执行性
    not_exec = []
    for name in REQUIRED:
        p = HOOKS_DIR / name
        if not p.is_file():
            not_exec.append((name, '文件不存在'))
            continue
        if not os.access(p, os.X_OK):
            mode = oct(p.stat().st_mode & 0o777)
            recorded = git('ls-files', '-s', str(p.relative_to(ROOT)))
            rec_mode = recorded.split()[0] if recorded else '?'
            not_exec.append((name, f'实际 {mode}，git 记录 {rec_mode}'))

    problems = []
    if hooks_path != '.githooks':
        problems.append(f'core.hooksPath = "{hooks_path}"（应为 .githooks）'
                        '——钩子根本不会被调用')
    if not_exec:
        problems.append(f'{len(not_exec)} 个钩子不可执行——git 会静默跳过它们')
    if not_exec and filemode == 'false':
        problems.append(
            'core.filemode=false 掩盖了权限差异——实际不可执行，但 git status 看不到，'
            '换机器重新 checkout 时行为会漂移')

    if problems:
        print('[FAIL] git 钩子不会生效：')
        for p in problems:
            print(f'  ● {p}')
        if not_exec:
            print()
            for name, detail in not_exec:
                print(f'    {name}: {detail}')
        print()
        print('  影响：git commit / git push 不会自动跑任何检查。')
        print('  本机限制：根文件系统 erofs（ro 挂载），chmod +x 返回 0 但 mode 位不变。')
        print()
        print('  对策（三选一）：')
        print('    A. 把仓库放到支持权限位的文件系统重新检出（根治）')
        print('    B. 不依赖钩子，提交前手动跑：')
        print('         PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py')
        print('    C. 确认是本机限制并接受，显式豁免：')
        print('         AIGO_ALLOW_NO_HOOKS=1 python3 scripts/check_git_hooks.py')
        print()
        print('  为什么仍要报错而不是沉默：')
        print('    权限差异被 core.filemode 掩盖，换环境会突然生效，行为无法复现。')
        print('    必须让「钩子当前没在工作」这件事显式可见。')

        if args.allow_no_hooks:
            print()
            print('  [已豁免] AIGO_ALLOW_NO_HOOKS / --allow-no-hooks：')
            print('           钩子不可用，门禁必须手动执行。')
            return 0
        return 1

    if not args.quiet:
        print(f'[PASS] {len(REQUIRED)} 个钩子均可执行，core.hooksPath={hooks_path}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
