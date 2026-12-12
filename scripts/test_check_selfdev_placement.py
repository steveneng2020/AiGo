"""Focused tests for the self-development placement gate and audit view."""
import importlib.util
import sys
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("check_selfdev_placement.py")
spec = importlib.util.spec_from_file_location("check_selfdev_placement", SCRIPT)
module = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = module
spec.loader.exec_module(module)


class AuditRowsTest(unittest.TestCase):
    def build(self, **overrides):
        args = dict(
            since="2026-09-12",
            upstream_ref="fixed-ref",
            stats=[
                module.DiffStat("high-large", 20, 15),
                module.DiffStat("low-large", 40, 0),
                module.DiffStat("high-small", 10, 10),
                module.DiffStat("new-file", 40, 0),
            ],
            active={"high-large": 10, "high-small": 12, "low-large": 9},
            present={"high-large", "low-large", "high-small"},
            baseline={"exempt": {"classification": "reasonable_wiring"}},
            audit_only={"high-large": {"classification": "needs_split"}},
        )
        args.update(overrides)
        return module.build_audit_rows(**args)

    def test_classifies_full_diff_without_promoting_audit_only_to_exemption(self):
        rows = {row["path"]: row for row in self.build()}
        self.assertEqual(rows["high-large"]["gate"], "baseline_external")
        self.assertFalse(rows["high-large"]["baseline"])
        self.assertEqual(rows["high-large"]["classification"], "needs_split")
        self.assertEqual(rows["low-large"]["gate"], "low_frequency")
        self.assertEqual(rows["high-small"]["gate"], "small_diff")
        self.assertEqual(rows["new-file"]["gate"], "local_new")
        self.assertEqual(rows["exempt"]["gate"], "baseline")

    def test_binary_diff_is_kept_in_view(self):
        rows = self.build(stats=[module.DiffStat("asset", None, None)], active={}, present={})
        self.assertEqual(rows[0]["path"], "asset")
        self.assertTrue(rows[0]["in_diff"])
        self.assertIsNone(rows[0]["added"])
        self.assertEqual(rows[0]["changed_lines"], 0)

    def test_numstat_parser_preserves_non_ascii_paths(self):
        original = module.git
        try:
            module.git = lambda *args: "1\t2\t文档/基线.md\0"
            self.assertEqual(module.diff_stats("fixed-ref")[0].path, "文档/基线.md")
        finally:
            module.git = original

    def test_output_is_stable_and_includes_all_categories(self):
        rows = self.build()
        text = module.render_audit_text(rows, upstream_ref="fixed-ref", since="2026-09-12")
        self.assertIn("基线外高频大差异", text)
        self.assertIn("low-large", text)
        encoded = module.render_audit_json(rows, upstream_ref="fixed-ref", since="2026-09-12")
        self.assertEqual(encoded, module.render_audit_json(rows, upstream_ref="fixed-ref", since="2026-09-12"))


class ValidationTest(unittest.TestCase):
    def test_baseline_requires_plan_and_known_classification(self):
        problems = module._baseline_problems({
            "bad": {"plan": "reason", "classification": "unknown"},
            "missing": {"classification": "reasonable_wiring"},
        })
        self.assertEqual(len(problems), 2)

    def test_audit_only_cannot_overlap_exemption(self):
        problems = module._audit_only_problems(
            {"same": {"plan": "x", "classification": "reasonable_wiring"}},
            {"same": {"plan": "x", "classification": "needs_split"}},
        )
        self.assertTrue(any("不能同时" in item for item in problems))

    def test_reference_date_is_fixed_and_validation_is_strict(self):
        self.assertEqual(module.resolve_audit_since("ref", "2026-09-12"), "2026-09-12")
        with self.assertRaises(ValueError):
            module.resolve_audit_since("ref", "2026-9-12")


if __name__ == "__main__":
    unittest.main()
