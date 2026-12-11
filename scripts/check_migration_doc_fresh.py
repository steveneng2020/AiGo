#!/usr/bin/env python3
"""移植清单文档新鲜度：manifest 改了但文档没重生成 → 失败。

【为什么有这条】（用户 2026-12-11 要求）

`migration_manifest.py` 是唯一事实源，`gen_migration_doc.py` 生成
`文档/AiGo功能移植清单.md`。此前两者全靠人工同步：功能做完了、状态改了，
文档没重跑，读者看到的还是旧结论。

判定用内容指纹而不是 mtime：git checkout 会把所有文件 mtime 刷成当前时间，
mtime 比对在 clone/CI 环境里完全失效。生成器会把 manifest 的 SHA-256 写进
文档的 HTML 注释，这里只比较这两个值。

文档不存在（CI 检出路径没有 ../文档）时打印 [SKIP:CI] 并以 0 退出。
"""
from __future__ import annotations

import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "scripts" / "migration_manifest.py"
DOC = ROOT.parent / "文档" / "AiGo功能移植清单.md"
MARKER = re.compile(r"<!--\s*migration-manifest-sha256:\s*([0-9a-f]{64})\s*-->")


def manifest_sha() -> str:
    return hashlib.sha256(MANIFEST.read_bytes()).hexdigest()


def main() -> int:
    if not DOC.is_file():
        print(f"[SKIP:CI] 未找到清单文档：{DOC}（CI 检出路径通常没有 ../文档）")
        return 0

    expected = manifest_sha()
    text = DOC.read_text(encoding="utf-8", errors="replace")
    match = MARKER.search(text)
    if match is None:
        print("[FAIL] 清单文档缺少 manifest 指纹，说明不是当前生成器产出的版本")
        print("  处理：python3 scripts/gen_migration_doc.py <docx 输出路径>")
        return 1

    actual = match.group(1)
    if actual != expected:
        print("[FAIL] 移植清单文档已过期：migration_manifest.py 改过，但文档没重生成")
        print(f"  文档指纹: {actual[:12]}…  当前 manifest: {expected[:12]}…")
        print("  处理：python3 scripts/gen_migration_doc.py <docx 输出路径>")
        return 1

    print(f"[PASS] 移植清单文档与 manifest 一致（sha256 {expected[:12]}…）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
