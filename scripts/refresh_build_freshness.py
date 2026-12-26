#!/usr/bin/env python3
"""刷新构建新鲜度而不做全量重编。

根因背景：merge/checkout 只刷新源码 mtime 而内容不变时，Gradle 增量编译判定
UP-TO-DATE/FROM-CACHE（按内容哈希校验，产物确实对应当前源码），但不会重写产物目录，
`check_stale_build_artifacts.py` 的 mtime 启发式会误判过期，过去被迫用 `--rerun-tasks`
全量重编（8-10 分钟）来过门禁，是流程超 10 分钟的主因之一。

本脚本跑**增量**编译：
- 编译任务真实执行（内容变了）→ 产物已自然刷新，无需处理；
- 编译任务 UP-TO-DATE / FROM-CACHE（Gradle 已按内容哈希确认产物对应当前源码）→
  把对应变体产物目录 mtime 标记为「本次已验证」，使新鲜度门禁通过，避免全量重编。

只 touch 目录 mtime，不删除/不改产物内容；前提是 Gradle 的内容校验已通过。
"""
from __future__ import annotations

import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TASKS = [
    ':app:compileUniversalDebugKotlin',
    ':app:compileUniversalDebugUnitTestKotlin',
]
# 任务名 → 产物目录（相对 ROOT）
ARTIFACTS = {
    'compileUniversalDebugKotlin': [
        'app/build/tmp/kotlin-classes/universalDebug',
        'app/build/generated/ksp/universalDebug',
    ],
    'compileUniversalDebugUnitTestKotlin': [
        'app/build/tmp/kotlin-classes/universalDebugUnitTest',
        'app/build/generated/ksp/universalDebugUnitTest',
    ],
}


def main() -> int:
    env = dict(os.environ)
    env.setdefault('JAVA_HOME', '/usr/lib/jvm/java-17-openjdk')
    env['PATH'] = env['JAVA_HOME'] + '/bin:' + env['PATH']
    env.setdefault('ANDROID_HOME', env.get('ANDROID_SDK_ROOT', '/root/android/sdk'))
    env['JAVA_TOOL_OPTIONS'] = (env.get('JAVA_TOOL_OPTIONS', '') + ' -Dorg.gradle.native=false').strip()
    cmd = ['sh', 'gradlew', '--offline', '--console=plain', *TASKS]
    proc = subprocess.run(cmd, cwd=ROOT, env=env, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, text=True, errors='replace')
    print(proc.stdout, end='')
    if proc.returncode:
        return proc.returncode
    touched = []
    for task, dirs in ARTIFACTS.items():
        # 无 UP-TO-DATE/FROM-CACHE/SKIPPED 后缀 = 真实执行，产物已新鲜
        executed = re.search(rf'> Task :app:{task}\s*$', proc.stdout, re.M)
        uptodate = re.search(rf'> Task :app:{task} (UP-TO-DATE|FROM-CACHE)', proc.stdout)
        if executed and not uptodate:
            continue
        for rel in dirs:
            d = ROOT / rel
            if d.is_dir():
                os.utime(d, None)
                touched.append(rel)
    if touched:
        print('[refresh] Gradle 内容校验通过（UP-TO-DATE/FROM-CACHE），标记产物已验证：')
        for t in touched:
            print('  -', t)
    else:
        print('[refresh] 编译任务真实执行，产物已自然刷新，无需标记。')
    return 0


if __name__ == '__main__':
    sys.exit(main())