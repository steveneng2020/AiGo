#!/usr/bin/env python3
from __future__ import annotations

import sys
import unittest

from check_upstream_merge_plan import validate_classifications

SHA_A = "a" * 40
SHA_B = "b" * 40


def entry(sha: str, decision: str = "merged") -> dict[str, str]:
    return {"sha": sha, "decision": decision, "reason": "Reviewed against the final product tree.", "evidence": "app/src/main"}


class UpstreamMergePlanTests(unittest.TestCase):
    def test_accepts_exact_three_way_decision_list(self) -> None:
        rows = [entry(SHA_A, "merged"), entry(SHA_B, "excluded")]
        self.assertEqual([], validate_classifications([SHA_A, SHA_B], rows, "batch"))

    def test_rejects_unclassified_commit(self) -> None:
        self.assertTrue(validate_classifications([SHA_A, SHA_B], [entry(SHA_A)], "batch"))

    def test_rejects_unexplained_decision(self) -> None:
        row = entry(SHA_A)
        row["reason"] = "short"
        row["evidence"] = ""
        self.assertGreaterEqual(len(validate_classifications([SHA_A], [row], "batch")), 2)

    def test_rejects_unknown_decision_and_duplicate_hash(self) -> None:
        self.assertTrue(
            validate_classifications(
                [SHA_A],
                [entry(SHA_A, "keep-in-mind"), entry(SHA_A, "merged")],
                "batch",
            )
        )

    def test_rejects_wrong_order(self) -> None:
        self.assertTrue(validate_classifications([SHA_A, SHA_B], [entry(SHA_B), entry(SHA_A)], "batch"))


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromModule(sys.modules[__name__])
    suite_result = unittest.TextTestRunner(stream=sys.stdout, verbosity=1).run(suite)
    if suite_result.wasSuccessful():
        print("[PASS] upstream merge plan unit tests")
    raise SystemExit(0 if suite_result.wasSuccessful() else 1)
