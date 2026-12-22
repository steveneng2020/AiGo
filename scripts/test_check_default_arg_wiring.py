import importlib.util
import re
import unittest
from pathlib import Path


MODULE_PATH = Path(__file__).resolve().parent / "check_default_arg_wiring.py"
spec = importlib.util.spec_from_file_location("check_default_arg_wiring", MODULE_PATH)
module = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(module)


class DefaultArgWiringParserTest(unittest.TestCase):
    def test_noop_accepts_parameterized_empty_lambda(self):
        for value in ("{ _ -> }", "{ _, _ -> }", "{ _, _ -> Unit }", "{}"):
            self.assertIsNotNone(re.fullmatch(module.NOOP, value), value)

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


if __name__ == "__main__":
    unittest.main()
