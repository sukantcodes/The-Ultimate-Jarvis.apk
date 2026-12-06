"""Runs the whole pipeline against a copy of the real project, with a scripted model.

It proves the parts toy repositories can not: the file index at real size, the reference checker on real code, the prompts
staying a sensible size, and the guard accepting a genuine, tiny, well-formed change to a real file."""

import json
import re
import shutil
import subprocess
import tempfile
import time
import unittest
from pathlib import Path

from scripts.self_improve import guard, pipeline
from scripts.self_improve.rules import load

REPO = Path(__file__).resolve().parents[3]
RULES = load(REPO / ".jarvis" / "rules.yml")


class Scripted:
    def __init__(self, replies):
        self.replies, self.seen = list(replies), []

    def complete(self, messages, *, model, temperature, max_tokens):
        self.seen.append([dict(m) for m in messages])
        return self.replies.pop(0)


class RealRepoSmoke(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not (REPO / "app" / "src" / "main" / "java").is_dir():
            raise unittest.SkipTest("project sources are not available")
        cls.tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.tmp.name)
        for sub in ("main/java", "test/java"):
            shutil.copytree(REPO / "app" / "src" / sub, cls.root / "app" / "src" / sub)
        run = lambda *a: subprocess.run(["git", "-C", str(cls.root), *a], check=True, capture_output=True)
        run("init", "-q"); run("config", "user.email", "t@t"); run("config", "user.name", "t")
        run("add", "."); run("commit", "-qm", "base")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def pick(self):
        sources, tests = pipeline.list_files(self.root, RULES)
        test_set = set(tests)
        for p in sources:
            if not (p.endswith(".kt") and p.startswith("app/src/main/java/")):
                continue
            t = pipeline.default_new_test(p)
            if t not in test_set:
                continue
            text = (self.root / p).read_text(encoding="utf-8")
            ttext = (self.root / t).read_text(encoding="utf-8")
            if len(text) < 4000 and "import org.junit.Test" in ttext and ttext.rstrip().endswith("}") and re.search(r"^package ", text, re.M):
                return p, t
        self.skipTest("no small file with a conventional test was found")

    def test_a_small_real_change_flows_through_every_check(self):
        src, test = self.pick()
        src_lines = (self.root / src).read_text(encoding="utf-8").split("\n")
        pkg_line = next(i for i, l in enumerate(src_lines, 1) if l.startswith("package "))
        test_lines = (self.root / test).read_text(encoding="utf-8").rstrip("\n").split("\n")
        locate = json.dumps({"edit": [src], "tests": [test], "new_tests": [], "reason": "smoke"})
        edit_src = f"EDIT {src}\nINSERT_AFTER {pkg_line}\n// Checked by the self-improvement smoke test.\nEND\n"
        edit_test = f"EDIT {test}\nINSERT_AFTER {len(test_lines) - 1}\n    @Test fun selfImproveSmoke() {{ }}\nEND\n"
        llm = Scripted([locate, edit_src, edit_test])
        started = time.time()
        result = pipeline.generate(self.root, pipeline.Proposal("p", "Smoke", "a smoke test of the pipeline on real code", "touch one file", "low", []), RULES, llm, ["m"])
        elapsed = time.time() - started

        self.assertEqual(sorted(result.paths), sorted([src, test]))
        self.assertEqual(guard.check(guard.parse_diff(result.patch), RULES, self.root), [])
        self.assertLess(elapsed, 90, "the checks must stay fast at real size")
        locate_prompt = llm.seen[0][1]["content"]
        self.assertLess(len(locate_prompt), 150_000, "the file list must stay a sensible size")
        self.assertIn(src, locate_prompt)
        self.assertNotIn("/auth/AuthManager.kt", locate_prompt, "protected files are never offered to the model")
        pipeline.reset_tree(self.root)

    def test_protected_files_never_appear_in_what_the_model_is_shown(self):
        sources, tests = pipeline.list_files(self.root, RULES)
        for p in sources + tests:
            self.assertIsNone(RULES.path_verdict(p), p)
        self.assertGreater(len(sources), 100)


if __name__ == "__main__":
    unittest.main()
