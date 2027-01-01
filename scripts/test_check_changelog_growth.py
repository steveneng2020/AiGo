#!/usr/bin/env python3
"""Regression tests for CHANGELOG append-only growth gate."""
from __future__ import annotations

import unittest

from check_changelog_growth import validate_growth


BASE = """# 更新日记

## v1.0.3-rc1 — 2027-01-01

### 修复

- **旧条目 A**：说明 A。
- **旧条目 B**：说明 B。
"""


class ChangelogGrowthTest(unittest.TestCase):
    def test_same_version_append_passes(self) -> None:
        current = BASE + "- **新条目 C**：说明 C。\n"
        self.assertEqual([], validate_growth(BASE, current))

    def test_same_version_deleting_entry_fails(self) -> None:
        current = """# 更新日记

## v1.0.3-rc1 — 2027-01-01

### 修复

- **旧条目 A**：说明 A。
"""
        errors = validate_growth(BASE, current)
        self.assertTrue(any("旧条目 B" in error for error in errors))

    def test_explicit_removal_marker_allows_deletion(self) -> None:
        current = """# 更新日记

## v1.0.3-rc1 — 2027-01-01

<!-- aigo-changelog-removed: 旧条目 B | 已合并到新条目 A -->

### 修复

- **旧条目 A**：说明 A。
"""
        self.assertEqual([], validate_growth(BASE, current))

    def test_explicit_removal_marker_requires_reason(self) -> None:
        current = """# 更新日记

## v1.0.3-rc1 — 2027-01-01

<!-- aigo-changelog-removed: 旧条目 B |   -->

### 修复

- **旧条目 A**：说明 A。
"""
        errors = validate_growth(BASE, current)
        self.assertTrue(any("删除说明" in error or "旧条目 B" in error for error in errors))

    def test_new_version_must_keep_previous_section(self) -> None:
        current = """# 更新日记

## v1.0.4-rc1 — 2027-01-02

- **新条目**：说明。
"""
        errors = validate_growth(BASE, current)
        self.assertTrue(any("历史版本 v1.0.3-rc1" in error for error in errors))


if __name__ == "__main__":
    import sys
    result = unittest.main(exit=False).result
    if result.wasSuccessful():
        print("[PASS] changelog growth tests passed", file=sys.stderr)
        sys.exit(0)
    print("[FAIL] changelog growth tests failed", file=sys.stderr)
    sys.exit(1)
