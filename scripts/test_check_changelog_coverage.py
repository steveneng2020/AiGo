#!/usr/bin/env python3
"""Regression tests for CHANGELOG reverse coverage and commit declarations."""
from __future__ import annotations

import unittest

from check_changelog_coverage import (
    Entry,
    evaluate_new_files,
    parse_entries,
    validate_commit_message,
)

VERSION = "v1.0.2-rc3"
UI_PATH = "app/src/main/java/com/aicode/feature/settings/presentation/component/SelfDevProviderDecryptHints.kt"
INTERNAL_PATH = "app/src/main/java/com/aicode/feature/agent/presentation/selfdev/SelfDevAgentPresentation.kt"


class ChangelogCoverageTest(unittest.TestCase):
    def test_new_ui_file_requires_new_section(self) -> None:
        files = {
            UI_PATH: "@Composable\ninternal fun SelfDevProviderDecryptBanner() {}\n",
        }
        entries = [Entry("修复", "错误提示", ("SelfDevProviderDecryptBanner",))]
        errors = evaluate_new_files(files, entries, [], VERSION)
        self.assertTrue(any("新增 UI 文件" in error for error in errors))

        entries = [Entry("新增", "凭据恢复", ("SelfDevProviderDecryptBanner",))]
        self.assertEqual([], evaluate_new_files(files, entries, [], VERSION))

    def test_new_internal_file_requires_evidence_or_waiver(self) -> None:
        files = {INTERNAL_PATH: "internal object SelfDevAgentPresentation {}\n"}
        errors = evaluate_new_files(files, [], [], VERSION)
        self.assertTrue(any("新增生产文件" in error for error in errors))

        waiver = [{
            "version": VERSION,
            "path": INTERNAL_PATH,
            "reason": "内部状态接线拆出，无用户可见变化",
        }]
        self.assertEqual([], evaluate_new_files(files, [], waiver, VERSION))

    def test_waiver_must_have_reason_and_matching_version(self) -> None:
        files = {INTERNAL_PATH: "internal object SelfDevAgentPresentation {}\n"}
        no_reason = [{"version": VERSION, "path": INTERNAL_PATH, "reason": ""}]
        errors = evaluate_new_files(files, [], no_reason, VERSION)
        self.assertTrue(any("缺少 reason" in error for error in errors))
        self.assertTrue(any("新增生产文件" in error for error in errors))

        wrong_version = [{"version": "v9.9.9", "path": INTERNAL_PATH, "reason": "x"}]
        errors = evaluate_new_files(files, [], wrong_version, VERSION)
        self.assertTrue(any("新增生产文件" in error for error in errors))

    def test_new_non_ui_file_can_be_covered_by_fix_entry(self) -> None:
        files = {
            "app/src/main/java/com/aicode/feature/device/a11y/Example.kt": "object Example\n",
        }
        entries = [Entry("修复", "保护", ("Example",))]
        self.assertEqual([], evaluate_new_files(files, entries, [], VERSION))

    def test_commit_message_requires_category_and_reason(self) -> None:
        missing = validate_commit_message("abcdef123456", "feat: x", "chore: x\n")
        self.assertTrue(any("缺少 `Changelog:" in error for error in missing))

        no_reason = validate_commit_message(
            "abcdef123456", "refactor: x", "refactor: x\n\nChangelog: 无\n"
        )
        self.assertTrue(any("Changelog-Reason" in error for error in no_reason))

        valid_none = validate_commit_message(
            "abcdef123456",
            "refactor: x",
            "refactor: x\n\nChangelog: 无\nChangelog-Reason: 内部重构\n",
        )
        self.assertEqual([], valid_none)

        valid_new = validate_commit_message(
            "abcdef123456",
            "feat: x",
            "feat: x\n\nChangelog: 新增 — 新入口\n",
        )
        self.assertEqual([], valid_new)

        valid_cancel = validate_commit_message(
            "abcdef123456",
            "revert: x",
            "revert: x\n\nChangelog: 取消 — 取消未发布入口\nFeature-ID: feature-x\n",
        )
        self.assertEqual([], valid_cancel)

    def test_parse_entries_reads_sections_and_hidden_symbols(self) -> None:
        markdown = (
            "## v9.9.9-rc1 — 2026-12-29\n"
            "<!-- aigo-release-vc:1 -->\n"
            "### 新增\n"
            "- **入口**：说明。 <!-- Foo,Bar -->\n"
            "### 修复\n"
            "- **修复**：说明。 <!-- Baz -->\n"
        )
        version, entries, problems = parse_entries(markdown)
        self.assertEqual("v9.9.9-rc1", version)
        self.assertEqual([], problems)
        self.assertEqual(
            [
                ("新增", "入口", ("Foo", "Bar")),
                ("修复", "修复", ("Baz",)),
            ],
            [(entry.section, entry.title, entry.symbols) for entry in entries],
        )


if __name__ == "__main__":
    result = unittest.main(exit=False).result
    if not result.wasSuccessful():
        raise SystemExit(1)
    import sys

    print("[PASS] changelog coverage tests", file=sys.stderr)
