#!/usr/bin/env python3
"""确保更新检查回归测试存在且覆盖本地 dev 包不被误报新版。

案例（2027-01-01）：本机 vc2203 / `1.0.2-dev.1+ae848725` 比线上 v1.0.2 / vc2202
更新，但旧逻辑先比较 versionName，稳定版 `1.0.2` > dev 版，误报有新版本。
本门禁只做静态契约检查，真正的单元测试由 CI verify 的
`:app:testUniversalDebugUnitTest` 全量执行（含 UpdateCheckFallbackTest）。
"""
from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PRODUCTION = ROOT / "app/src/main/java/com/aicode/feature/settings/data/remote/UpdateCheckService.kt"
TEST = ROOT / "app/src/test/java/com/aicode/feature/settings/data/remote/UpdateCheckFallbackTest.kt"


def main() -> int:
    if not PRODUCTION.is_file() or not TEST.is_file():
        print("[FAIL] 找不到 UpdateCheckService.kt 或 UpdateCheckFallbackTest.kt")
        return 1
    prod = PRODUCTION.read_text(encoding="utf-8")
    test = TEST.read_text(encoding="utf-8")
    errors = []
    if "releaseVersionCode > currentVersionCode" not in prod:
        errors.append("UpdateCheckService.isNewerRelease 不再优先按 versionCode 判断新旧")
    if (
        'isNewerRelease("1.0.2", 2202L, "1.0.2-dev.1+ae848725", 2203L)' not in test
        or 'assertFalse(isNewerRelease("1.0.2", 2202L, "1.0.2-dev.1+ae848725", 2203L))' not in test
    ):
        errors.append("UpdateCheckFallbackTest 缺少 dev 包 versionCode 更高时不提示更新的回归用例")
    if (
        "isAheadOfRelease" not in prod
        or 'assertTrue(isAheadOfRelease("1.0.2", 2202L, "1.0.3-rc1", 2209L))' not in test
    ):
        errors.append("缺少领先于最新 Release 的判定或回归用例")
    if errors:
        print("[FAIL] 更新检查版本比较回归契约失效：")
        for error in errors:
            print(f"  - {error}")
        return 1
    print("[PASS] 更新检查版本比较：优先 versionCode 且 dev 包回归用例在位（CI 单测全量执行）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
