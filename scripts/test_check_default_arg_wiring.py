import importlib.util
import re
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock


MODULE_PATH = Path(__file__).resolve().parent / "check_default_arg_wiring.py"
spec = importlib.util.spec_from_file_location("check_default_arg_wiring", MODULE_PATH)
module = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(module)


class DefaultArgWiringParserTest(unittest.TestCase):
    def test_noop_accepts_parameterized_empty_lambda(self):
        for value in ("{ _ -> }", "{ _, _ -> }", "{ _, _ -> Unit }", "{}"):
            self.assertIsNotNone(re.fullmatch(module.NOOP, value), value)

    def test_noop_accepts_typed_lambda_params(self):
        self.assertIsNotNone(re.fullmatch(module.NOOP, "{ x: Int -> }"))
        self.assertIsNotNone(re.fullmatch(module.NOOP, "{ x: Int, y: String? -> Unit }"))

    def test_noop_rejects_lambda_with_statement(self):
        self.assertIsNone(re.fullmatch(module.NOOP, "{ _, _ -> save() }"))

    def test_strip_comments_keeps_url_inside_string(self):
        source = 'val url = "https://example.com/a//b" // comment with )\nval next = 1'
        cleaned = module.strip_comments(source)
        self.assertIn('"https://example.com/a//b"', cleaned)
        self.assertNotIn("comment with", cleaned)
        self.assertEqual(source.count("\n"), cleaned.count("\n"))

    def test_mask_literals_hides_string_punctuation(self):
        source = 'call(label = "a, ) (", enabled = true)'
        masked = module.mask_literals(module.strip_comments(source))
        self.assertEqual(len(source), len(masked))
        self.assertEqual(masked.count(","), 1)
        self.assertNotIn(")", masked.split("enabled")[0])
        self.assertIn("enabled = true", masked)

    def test_strip_comments_handles_nested_block_comments(self):
        source = 'call(/* outer /* inner */ still comment ) */ enabled = true)'
        cleaned = module.mask_literals(module.strip_comments(source))
        self.assertNotIn(")", cleaned.split("enabled")[0])
        self.assertIn("enabled = true", cleaned)

    def test_split_top_handles_comparison_expression(self):
        parts = module.split_top("y = if (p < q) 2 else 3, onClick = {}")
        self.assertEqual(2, len(parts))
        self.assertIn("onClick = {}", parts[1])

    def test_scan_ignores_comments_inside_args_and_reports_real_omission(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "Demo.kt"
            path.write_text(
                "fun f() {\n"
                "    Demo(\n"
                "        // comment with ) and ,\n"
                "        label = \"https://example.com/a,b)\",\n"
                "        onClick = {},\n"
                "    )\n"
                "}\n",
                encoding="utf-8",
            )
            with mock.patch.object(module, "kt_files", return_value=[str(path)]):
                found = module.scan({"Demo": {"onClick", "onSave"}})
            self.assertEqual(found, {f"{path}:0|Demo": ["onSave"]})


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromModule(sys.modules[__name__])
    result = unittest.TextTestRunner(stream=sys.stdout, verbosity=2).run(suite)
    if result.wasSuccessful():
        print("[PASS] default-arg wiring parser tests")
    raise SystemExit(0 if result.wasSuccessful() else 1)
