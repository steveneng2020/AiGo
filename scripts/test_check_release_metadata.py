#!/usr/bin/env python3
"""Regression tests for archive metadata validation."""
from __future__ import annotations

import tempfile
import unittest
from datetime import date
from pathlib import Path

from check_release_metadata import ARCHIVE, validate_archive


ITEMS = [("v1.0.2", date(2027, 1, 1)), ("v1.0.2-rc5", date(2026, 12, 31))]


class ReleaseMetadataArchiveTest(unittest.TestCase):
    def _check(self, name: str) -> list[str]:
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / name).write_bytes(b"")
            errors, checked = validate_archive(ITEMS, Path(tmp))
            self.assertTrue(checked)
            return errors

    def test_official_archive_with_release_date_and_summary_passes(self) -> None:
        self.assertEqual(
            [],
            self._check("AiGo-arm64-1.0.2-vc2202-20270101-受保护文件删除与恢复冲突保护.apk"),
        )

    def test_wrong_date_fails(self) -> None:
        errors = self._check("AiGo-arm64-1.0.2-vc2202-20261231-受保护文件删除与恢复冲突保护.apk")
        self.assertTrue(any("日期" in error for error in errors))

    def test_missing_summary_fails(self) -> None:
        errors = self._check("AiGo-arm64-1.0.2-vc2202-20270101.apk")
        self.assertTrue(any("主要更新摘要" in error for error in errors))

    def test_missing_date_fails(self) -> None:
        errors = self._check("AiGo-arm64-1.0.2-vc2202-主要更新.apk")
        self.assertTrue(any("缺少发布日期段" in error for error in errors))

    def test_unknown_version_fails(self) -> None:
        errors = self._check("AiGo-arm64-1.0.3-vc2207-20270101-未知版本.apk")
        self.assertTrue(any("不在 CHANGELOG" in error for error in errors))

    def test_archive_pattern_captures_summary(self) -> None:
        m = ARCHIVE.match("AiGo-arm64-1.0.2-vc2202-20270101-受保护文件删除与恢复冲突保护.apk")
        self.assertIsNotNone(m)
        self.assertEqual("受保护文件删除与恢复冲突保护", m.group(4))


if __name__ == "__main__":
    import sys
    result = unittest.main(exit=False)
    if result.result.wasSuccessful():
        print("[PASS] release metadata archive tests passed", file=sys.stderr)
        sys.exit(0)
    print("[FAIL] release metadata archive tests failed", file=sys.stderr)
    sys.exit(1)
