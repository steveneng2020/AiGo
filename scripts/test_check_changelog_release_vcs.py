#!/usr/bin/env python3
"""Regression tests for the fail-closed CHANGELOG version-code contract."""
from __future__ import annotations

import unittest
from textwrap import dedent

from check_changelog_release_vcs import validate


BASELINE = {
    "v1.0.1-rc4": 1931,
}
BASELINE_WITH_RC5 = {
    "v1.0.1-rc5": 1933,
    "v1.0.1-rc4": 1931,
}


class ChangelogReleaseVersionCodeTest(unittest.TestCase):
    def test_top_draft_is_allowed_but_history_must_stay_anchored(self) -> None:
        markdown = dedent("""
            ## v1.0.1-rc6 — 2026-12-24
            当前草稿。

            ## v1.0.1-rc5 — 2026-12-23
            <!-- aigo-release-vc:1933 -->
            已发布 rc5。

            ## v1.0.1-rc4 — 2026-12-23
            <!-- aigo-release-vc:1931 -->
            已发布 rc4。
        """).strip()
        self.assertEqual([], validate(markdown, BASELINE_WITH_RC5, 1934, {
            "v1.0.1-rc5": "commit-1933",
            "v1.0.1-rc4": "commit-1931",
        }))

    def test_missing_non_top_anchor_fails_even_when_version_is_in_baseline(self) -> None:
        markdown = dedent("""
            ## v1.0.1-rc6 — 2026-12-24
            <!-- aigo-release-vc:1934 -->
            当前候选。

            ## v1.0.1-rc5 — 2026-12-23
            历史章节丢了锚点。

            ## v1.0.1-rc4 — 2026-12-23
            <!-- aigo-release-vc:1931 -->
            已发布 rc4。
        """).strip()
        errors = validate(markdown, BASELINE_WITH_RC5, 1934, {
            "v1.0.1-rc6": None,
            "v1.0.1-rc5": "commit-1933",
            "v1.0.1-rc4": "commit-1931",
        })
        self.assertTrue(any("v1.0.1-rc5" in error and "MISSING" in error for error in errors))

    def test_unbaselined_historical_version_fails_even_with_anchor(self) -> None:
        markdown = dedent("""
            ## v1.0.1-rc6 — 2026-12-24
            <!-- aigo-release-vc:1934 -->
            当前候选。

            ## v1.0.1-rc5 — 2026-12-23
            <!-- aigo-release-vc:1933 -->
            已发布 rc5。

            ## v1.0.1-rc4 — 2026-12-23
            <!-- aigo-release-vc:1931 -->
            已发布 rc4。
        """).strip()
        errors = validate(markdown, {"v1.0.1-rc4": 1931}, 1934, {
            "v1.0.1-rc6": None,
            "v1.0.1-rc5": "commit-1933",
            "v1.0.1-rc4": "commit-1931",
        })
        self.assertTrue(any("v1.0.1-rc5" in error and "未纳入" in error for error in errors))

    def test_duplicate_code_requires_same_tag_commit(self) -> None:
        markdown = dedent("""
            ## v1.0.1 — 2026-12-24
            <!-- aigo-release-vc:1934 -->
            正式版。

            ## v1.0.1-rc5 — 2026-12-23
            <!-- aigo-release-vc:1934 -->
            RC。
        """).strip()
        duplicate_baseline = {"v1.0.1": 1934, "v1.0.1-rc5": 1934}
        self.assertEqual([], validate(markdown, duplicate_baseline, 1934, {
            "v1.0.1": "same-commit",
            "v1.0.1-rc5": "same-commit",
        }))
        errors = validate(markdown, duplicate_baseline, 1934, {
            "v1.0.1": "commit-final",
            "v1.0.1-rc5": "commit-rc",
        })
        self.assertTrue(any("重复使用" in error for error in errors))

    def test_published_top_anchor_must_match_tag_commit_count(self) -> None:
        markdown = dedent("""
            ## v1.0.1-rc5 — 2026-12-23
            <!-- aigo-release-vc:1934 -->
            已发布 rc5。

            ## v1.0.1-rc4 — 2026-12-23
            <!-- aigo-release-vc:1931 -->
            历史。
        """).strip()
        self.assertEqual([], validate(markdown, BASELINE, 2200,
            {"v1.0.1-rc5": "tag-1934", "v1.0.1-rc4": "tag-1931"},
            {"v1.0.1-rc5": 1934, "v1.0.1-rc4": 1931},
        ))
        errors = validate(markdown, BASELINE, 2200,
            {"v1.0.1-rc5": "tag-1935", "v1.0.1-rc4": "tag-1931"},
            {"v1.0.1-rc5": 1935, "v1.0.1-rc4": 1931},
        )
        self.assertTrue(any("该 tag 的提交数" in error for error in errors))

    def test_top_anchor_must_match_head(self) -> None:
        markdown = dedent("""
            ## v1.0.1-rc5 — 2026-12-23
            <!-- aigo-release-vc:1932 -->
            候选。

            ## v1.0.1-rc4 — 2026-12-23
            <!-- aigo-release-vc:1931 -->
            历史。
        """).strip()
        errors = validate(markdown, BASELINE, 1933, {
            "v1.0.1-rc5": None,
            "v1.0.1-rc4": "commit-1931",
        })
        self.assertTrue(any("必须等于当前 HEAD" in error for error in errors))


if __name__ == "__main__":
    result = unittest.main(exit=False).result
    if not result.wasSuccessful():
        raise SystemExit(1)
    import sys
    print("[PASS] changelog release version-code tests", file=sys.stderr)
