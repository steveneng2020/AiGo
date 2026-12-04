#!/usr/bin/env python3
"""把清单与实际源码对账。

用途：清单里标「已移植」的条目，`verify` 列出的文件必须真的存在。
违反即报错退出，防止「功能没做但清单写做了」——这类错误比漏做更糟，
因为它会让后续判断全部建立在错误前提上。

用法：
    python3 scripts/verify_manifest.py

退出码 0 = 全部对账通过；1 = 有不一致。
"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from migration_manifest import FEATURES, status_counts  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent


def main() -> int:
    errors: list[str] = []
    warnings: list[str] = []

    for f in FEATURES:
        if f.status == "已移植":
            if not f.verify:
                errors.append(f"「{f.name}」标为已移植但没填 verify，无法对账")
                continue
            for rel in f.verify:
                if not (ROOT / rel).exists():
                    errors.append(f"「{f.name}」标为已移植，但文件不存在：{rel}")
        elif f.status == "部分移植":
            if not f.verify:
                warnings.append(f"「{f.name}」部分移植，建议填 verify 便于追进度")
            for rel in f.verify:
                if not (ROOT / rel).exists():
                    errors.append(f"「{f.name}」的 verify 路径不存在：{rel}")
        elif f.status in ("未移植", "已移除"):
            if f.verify:
                warnings.append(f"「{f.name}」未完成，却填了 verify（将被忽略）")

    counts = status_counts()
    total = sum(counts.values())
    print(f"清单共 {total} 项：", " / ".join(f"{k} {v}" for k, v in counts.items()))

    for w in warnings:
        print(f"[warn] {w}")
    if errors:
        print()
        for e in errors:
            print(f"[FAIL] {e}")
        print(f"\n对账失败：{len(errors)} 处不一致")
        return 1

    print("\n[PASS] 清单与源码一致")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
