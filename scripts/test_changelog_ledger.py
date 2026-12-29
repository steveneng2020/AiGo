#!/usr/bin/env python3
"""Regression tests for automatic CHANGELOG ledger and feature coordination."""
from __future__ import annotations

import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import changelog_record as changelog_record_module
from changelog_record import match_feature, parse_diff_facts, reconcile_records
from check_changelog_ledger import detect_feature_conflicts, validate_ledger_records


class ChangelogLedgerTest(unittest.TestCase):
    def test_record_commits_only_walks_first_parent_history(self) -> None:
        def run(root: Path, *args: str) -> str:
            return subprocess.run(
                ["git", *args], cwd=root, check=True, capture_output=True, text=True
            ).stdout.strip()

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            run(root, "init", "-q")
            run(root, "config", "user.email", "test@example.com")
            run(root, "config", "user.name", "Test")
            main_dir = root / "app/src/main/java/com/aicode"
            main_dir.mkdir(parents=True)
            (root / "README.md").write_text("base\n", encoding="utf-8")
            run(root, "add", ".")
            run(root, "commit", "-q", "-m", "base")
            base = run(root, "rev-parse", "HEAD")
            main_branch = run(root, "symbolic-ref", "--short", "HEAD")

            run(root, "checkout", "-q", "-b", "side")
            (main_dir / "Side.kt").write_text("class Side\n", encoding="utf-8")
            run(root, "add", ".")
            run(root, "commit", "-q", "-m", "side change\n\nChangelog: 新增 — side")
            side_commit = run(root, "rev-parse", "HEAD")

            run(root, "checkout", "-q", main_branch)
            main_dir.mkdir(parents=True, exist_ok=True)
            (main_dir / "Main.kt").write_text("class Main\n", encoding="utf-8")
            run(root, "add", ".")
            run(root, "commit", "-q", "-m", "main change\n\nChangelog: 新增 — main")
            main_commit = run(root, "rev-parse", "HEAD")
            run(root, "merge", "-q", "--no-ff", "side", "-m", "merge side")

            ledger = root / "ledger.jsonl"
            baseline = root / "baseline.json"
            baseline.write_text(json.dumps({"enforce_after": base}), encoding="utf-8")
            with patch.object(changelog_record_module, "ROOT", root), patch.object(
                changelog_record_module, "LEDGER_FILE", ledger
            ), patch.object(changelog_record_module, "BASELINE_FILE", baseline):
                code = changelog_record_module.record_commits(SimpleNamespace(since=None))

            self.assertEqual(0, code)
            records = [
                json.loads(line)
                for line in ledger.read_text(encoding="utf-8").splitlines()
                if line.strip()
            ]
            self.assertEqual(1, len(records))
            self.assertEqual(main_commit, records[0]["commit"])
            self.assertNotEqual(side_commit, records[0]["commit"])

    def test_parse_diff_facts_extracts_files_symbols_and_strings(self) -> None:
        diff = (
            "diff --git a/app/src/main/java/com/aicode/Foo.kt b/app/src/main/java/com/aicode/Foo.kt\n"
            "--- a/app/src/main/java/com/aicode/Foo.kt\n"
            "+++ b/app/src/main/java/com/aicode/Foo.kt\n"
            "@@ -1 +1,2 @@\n"
            "+internal fun newEntry() {}\n"
            "+data class NewCard(val id: String)\n"
            "diff --git a/app/src/main/res/values/strings.xml b/app/src/main/res/values/strings.xml\n"
            "--- a/app/src/main/res/values/strings.xml\n"
            "+++ b/app/src/main/res/values/strings.xml\n"
            "@@ -1 +1 @@\n"
            "-    <string name=\"old_label\">旧</string>\n"
            "+    <string name=\"new_label\">新</string>\n"
        )
        facts = parse_diff_facts(diff)
        self.assertIn("app/src/main/java/com/aicode/Foo.kt", facts["files"])
        self.assertIn("app/src/main/res/values/strings.xml", facts["files"])
        self.assertIn("newEntry", facts["symbols"])
        self.assertIn("NewCard", facts["symbols"])
        self.assertEqual(["new_label"], facts["strings_added"])
        self.assertEqual(["old_label"], facts["strings_removed"])

    def test_generic_local_symbols_are_ignored_as_evidence(self) -> None:
        diff = (
            "diff --git a/app/src/main/java/com/aicode/A.kt b/app/src/main/java/com/aicode/A.kt\n"
            "--- a/app/src/main/java/com/aicode/A.kt\n"
            "+++ b/app/src/main/java/com/aicode/A.kt\n"
            "@@ -1 +1,2 @@\n"
            "+    val result = compute()\n"
            "+    val parent = File(file).parentFile\n"
            "+fun stableEvidence() {}\n"
        )
        facts = parse_diff_facts(diff)
        self.assertEqual(["stableEvidence"], facts["symbols"])

    def test_match_feature_uses_symbol_or_high_file_overlap(self) -> None:
        records = [{
            "feature_id": "credential-recovery",
            "files": ["app/src/main/java/com/aicode/CredentialScreen.kt"],
            "symbols": ["resetUnreadableCredentialStore"],
            "strings_added": [],
            "strings_removed": [],
        }]
        fid, related = match_feature(
            records,
            ["app/src/main/java/com/aicode/CredentialScreen.kt"],
            ["otherSymbol"],
            [],
        )
        self.assertEqual("credential-recovery", fid)
        self.assertEqual([], related)

        fid, _ = match_feature(
            records,
            ["app/src/main/java/com/aicode/OtherScreen.kt"],
            ["resetUnreadableCredentialStore"],
            [],
        )
        self.assertEqual("credential-recovery", fid)

        fid, related = match_feature(
            records,
            ["app/src/main/java/com/aicode/OtherScreen.kt"],
            ["unrelated"],
            [],
        )
        self.assertIsNone(fid)
        self.assertEqual([], related)

    def test_reconcile_collapses_repeated_changes_into_one_feature(self) -> None:
        records = [
            {
                "feature_id": "credential-recovery",
                "action": "新增",
                "summary": "新增凭据恢复入口",
                "commit": "a1",
                "source_tree": "t1",
                "files": ["A.kt"],
                "symbols": ["X"],
            },
            {
                "feature_id": "credential-recovery",
                "action": "优化",
                "summary": "优化凭据恢复交互",
                "commit": "a2",
                "source_tree": "t2",
                "files": ["A.kt"],
                "symbols": ["X", "Y"],
            },
            {
                "feature_id": "credential-recovery",
                "action": "修复",
                "summary": "修复凭据恢复问题",
                "commit": "a3",
                "source_tree": "t3",
                "files": ["A.kt"],
                "symbols": ["X", "Y"],
            },
        ]
        summaries = reconcile_records(records)
        self.assertEqual(1, len(summaries))
        item = summaries[0]
        self.assertEqual("active", item["status"])
        self.assertEqual("新增", item["category"])
        self.assertEqual(["新增", "优化", "修复"], item["actions"])
        self.assertEqual(["a1", "a2", "a3"], item["commits"])
        self.assertEqual(3, item["history"])
        self.assertEqual("修复凭据恢复问题", item["summary"])

    def test_reconcile_canceled_feature_is_excluded_and_reactivation_tracked(self) -> None:
        records = [
            {
                "feature_id": "feature-x",
                "action": "新增",
                "summary": "入口",
                "commit": "b1",
                "source_tree": "t1",
                "files": ["X.kt"],
                "symbols": ["X"],
            },
            {
                "feature_id": "feature-x",
                "action": "取消",
                "summary": "取消入口",
                "commit": "b2",
                "source_tree": "t2",
                "files": ["X.kt"],
                "symbols": ["X"],
            },
        ]
        summaries = reconcile_records(records)
        self.assertEqual("已取消", summaries[0]["status"])
        self.assertIsNone(summaries[0]["category"])

        records.append({
            "feature_id": "feature-x",
            "action": "改进",
            "summary": "恢复入口并改进",
            "commit": "b3",
            "source_tree": "t3",
            "files": ["X.kt"],
            "symbols": ["X"],
        })
        summaries = reconcile_records(records)
        self.assertEqual("active", summaries[0]["status"])
        self.assertEqual("改进", summaries[0]["category"])

    def test_validate_ledger_rejects_missing_record_and_bad_files(self) -> None:
        expected = [{
            "sha": "abcdef123456",
            "source_tree": "tree-1",
            "files": ["app/src/main/java/Foo.kt"],
            "subject": "feat: x",
        }]
        errors = validate_ledger_records([], expected)
        self.assertTrue(any("没有对应记录" in error for error in errors))

        record = {
            "feature_id": "feature-x",
            "action": "新增",
            "source_tree": "tree-1",
            "files": ["app/src/main/java/Foo.kt"],
            "reason": "",
        }
        self.assertEqual([], validate_ledger_records([record], expected))

        bad_file = dict(record, files=[])
        errors = validate_ledger_records([bad_file], expected)
        self.assertTrue(any("文件清单缺少" in error for error in errors))

        bad_none = dict(record, action="无", reason="")
        errors = validate_ledger_records([bad_none], expected)
        self.assertTrue(any("缺少 reason" in error for error in errors))

        unclassified = dict(record, action="未分类")
        errors = validate_ledger_records([unclassified], expected)
        self.assertTrue(any("action='未分类'" in error for error in errors))

    def test_detect_feature_conflicts_flags_only_active_symbol_overlap(self) -> None:
        summaries = [
            {
                "feature_id": "feature-a",
                "status": "active",
                "category": "新增",
                "symbols": ["SharedSymbol", "A"],
            },
            {
                "feature_id": "feature-b",
                "status": "active",
                "category": "修复",
                "symbols": ["SharedSymbol", "B"],
            },
            {
                "feature_id": "feature-c",
                "status": "已取消",
                "category": None,
                "symbols": ["SharedSymbol"],
            },
        ]
        errors = detect_feature_conflicts(summaries)
        self.assertEqual(1, len(errors))
        self.assertIn("feature-a", errors[0])
        self.assertIn("feature-b", errors[0])
        self.assertIn("SharedSymbol", errors[0])


if __name__ == "__main__":
    result = unittest.main(exit=False).result
    if not result.wasSuccessful():
        raise SystemExit(1)
    import sys

    print("[PASS] changelog ledger tests", file=sys.stderr)
