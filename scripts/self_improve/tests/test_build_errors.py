import tempfile
import unittest
from pathlib import Path

from scripts.self_improve import build_errors as b

LOG = """
> Task :app:compileDebugKotlin FAILED
e: file:///home/runner/work/x/x/app/src/main/java/com/jarvis/assistant/util/Clamp.kt:7:20 Unresolved reference: foo
e: file:///home/runner/work/x/x/app/src/main/java/com/jarvis/assistant/util/Clamp.kt:7:20 Unresolved reference: foo
e: /home/runner/work/x/x/app/src/test/java/com/jarvis/assistant/util/ClampTest.kt:9:5: Type mismatch: inferred type is String but Int was expected

FAILURE: Build failed with an exception.

* What went wrong:
Execution failed for task ':app:compileDebugKotlin'.
> Compilation error. See log for more details

* Try:
> Run with --stacktrace
"""

JUNIT = """<?xml version="1.0"?><testsuite><testcase classname="a.ClampTest" name="negative"><failure message="expected:&lt;0&gt; but was:&lt;-1&gt;">trace line</failure></testcase><testcase classname="a.ClampTest" name="ok"/></testsuite>"""


class BuildErrorTests(unittest.TestCase):
    def test_compile_errors_are_deduplicated_and_paths_shortened(self):
        errs = b.compile_errors(LOG)
        self.assertEqual(len(errs), 2)
        self.assertTrue(errs[0].startswith("app/src/main/java/com/jarvis/assistant/util/Clamp.kt:7:"))
        self.assertIn("Unresolved reference: foo", errs[0])
        self.assertIn("Type mismatch", errs[1])

    def test_went_wrong(self):
        self.assertIn("Execution failed for task", b.went_wrong(LOG))
        self.assertEqual(b.went_wrong("all good"), "")

    def test_failing_tests_and_summary(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "r.xml").write_text(JUNIT)
            tests = b.failing_tests(tmp)
            self.assertEqual(len(tests), 1)
            self.assertIn("a.ClampTest.negative", tests[0])
            text = b.summarize("", tmp)
            self.assertIn("Failing unit tests", text)

    def test_unknown_failure_still_says_something(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertIn("The build failed", b.summarize("nothing useful", tmp))

    def test_output_is_capped(self):
        huge = "\n".join(f"e: /x/app/src/main/A.kt:{i}:1 Unresolved reference: r{i}" for i in range(500))
        with tempfile.TemporaryDirectory() as tmp:
            self.assertLessEqual(len(b.summarize(huge, tmp)), b.MAX_CHARS)
        self.assertEqual(len(b.compile_errors(huge)), 15)

    def test_missing_log_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertIn("The build failed", b.summarize_files(str(Path(tmp) / "none.log"), tmp))


if __name__ == "__main__":
    unittest.main()
