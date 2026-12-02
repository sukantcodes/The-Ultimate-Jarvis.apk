import json
import subprocess
import tempfile
import unittest
from pathlib import Path

from scripts.self_improve import guard, pipeline
from scripts.self_improve.rules import load

REPO = Path(__file__).resolve().parents[3]
RULES = load(REPO / ".jarvis" / "rules.yml")
SRC = "app/src/main/java/com/jarvis/assistant/util/Clamp.kt"
TEST = "app/src/test/java/com/jarvis/assistant/util/ClampTest.kt"
PROTECTED = "app/src/main/java/com/jarvis/assistant/auth/AuthManager.kt"

SRC_TEXT = "package com.jarvis.assistant.util\n\nfun clamp(v: Int): Int {\n    return v\n}\n"
TEST_TEXT = "package com.jarvis.assistant.util\n\nimport org.junit.Test\n\nclass ClampTest {\n    @Test fun same() {}\n}\n"


class FakeLlm:
    def __init__(self, replies):
        self.replies = list(replies)
        self.seen = []
    def complete(self, messages, *, model, temperature, max_tokens):
        self.seen.append(messages)
        return self.replies.pop(0)


LOCATE_OK = json.dumps({"edit": [SRC], "tests": [TEST], "new_tests": [], "reason": "clamp is wrong"})
GOOD_EDIT = (
    f"FILE: {SRC}\n<<<<<<< SEARCH\n    return v\n=======\n    return if (v < 0) 0 else v\n>>>>>>> REPLACE\n"
    f"FILE: {TEST}\n<<<<<<< SEARCH\n    @Test fun same() {{}}\n=======\n    @Test fun same() {{}}\n    @Test fun clampsNegative() {{ org.junit.Assert.assertEquals(0, clamp(-1)) }}\n>>>>>>> REPLACE\n"
)
PROPOSAL = pipeline.Proposal("p1", "Clamp negatives", "clamp returns negatives", "return 0 for negatives", "low", [])


def git(root, *a):
    return subprocess.run(["git", "-C", str(root), *a], check=True, capture_output=True, text=True).stdout


class PipelineTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        for rel, text in [(SRC, SRC_TEXT), (TEST, TEST_TEXT), (PROTECTED, "package x\nclass A\n")]:
            f = self.root / rel
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_text(text)
        git(self.root, "init", "-q"); git(self.root, "config", "user.email", "t@t"); git(self.root, "config", "user.name", "t")
        git(self.root, "add", "."); git(self.root, "commit", "-qm", "base")

    def tearDown(self):
        self.tmp.cleanup()

    def gen(self, replies, previous=None):
        llm = FakeLlm(replies)
        return pipeline.generate(self.root, PROPOSAL, RULES, llm, "m", previous), llm

    def test_list_files_hides_protected_and_oversized(self):
        big = self.root / "app/src/main/java/com/jarvis/assistant/util/Big.kt"
        big.write_text("x" * (RULES.max_editable_file_bytes + 1))
        sources, tests = pipeline.list_files(self.root, RULES)
        self.assertEqual(sources, [SRC])
        self.assertEqual(tests, [TEST])

    def test_happy_path_produces_a_guard_clean_patch(self):
        result, _ = self.gen([LOCATE_OK, GOOD_EDIT])
        self.assertEqual(sorted(result.paths), sorted([SRC, TEST]))
        self.assertIn("+    return if (v < 0) 0 else v", result.patch)
        changes = guard.parse_diff(result.patch)
        self.assertEqual(guard.check(changes, RULES, self.root), [])
        self.assertIn("if (v < 0)", (self.root / SRC).read_text())

    def test_locate_rejects_invented_and_protected_paths_then_recovers(self):
        bad = json.dumps({"edit": ["app/src/main/java/Nope.kt", PROTECTED], "tests": [], "new_tests": []})
        result, llm = self.gen([bad, LOCATE_OK, GOOD_EDIT])
        self.assertTrue(result.patch)
        self.assertIn("not allowed or do not exist", llm.seen[1][-1]["content"])

    def test_locate_gives_up_after_three_bad_answers(self):
        bad = json.dumps({"edit": ["nope.kt"]})
        with self.assertRaises(pipeline.GenerationFailed):
            self.gen([bad, bad, bad])

    def test_new_test_path_must_be_valid(self):
        loc = json.dumps({"edit": [SRC], "tests": [], "new_tests": ["app/src/main/java/Evil.kt"]})
        with self.assertRaises(pipeline.GenerationFailed):
            self.gen([loc, loc, loc])

    def test_bad_search_text_is_fed_back_and_repaired(self):
        wrong = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return vv\n=======\n    return 0\n>>>>>>> REPLACE\n"
        result, llm = self.gen([LOCATE_OK, wrong, GOOD_EDIT])
        self.assertTrue(result.patch)
        self.assertIn("not found", llm.seen[-1][-1]["content"])
        self.assertEqual(len([m for m in llm.seen[-1] if m["role"] == "assistant"]), 1)

    def test_broken_braces_are_caught_before_any_build(self):
        broken = GOOD_EDIT.replace("return if (v < 0) 0 else v", "return if (v < 0) { 0 else v")
        result, llm = self.gen([LOCATE_OK, broken, GOOD_EDIT])
        self.assertIn("never closed", llm.seen[-1][-1]["content"])
        self.assertTrue(result.patch)

    def test_forbidden_pattern_is_caught(self):
        sneaky = GOOD_EDIT.replace("return if (v < 0) 0 else v", "return maybe!!")
        _, llm = self.gen([LOCATE_OK, sneaky, GOOD_EDIT])
        self.assertIn("no-force-unwrap", llm.seen[-1][-1]["content"])

    def test_edit_to_protected_file_is_rejected_even_if_model_ignores_locate(self):
        evil = f"FILE: {PROTECTED}\n<<<<<<< SEARCH\nclass A\n=======\nclass A {{ val x = 1 }}\n>>>>>>> REPLACE\n" + GOOD_EDIT
        _, llm = self.gen([LOCATE_OK, evil, GOOD_EDIT])
        self.assertIn("protected path", llm.seen[-1][-1]["content"])
        self.assertEqual((self.root / PROTECTED).read_text(), "package x\nclass A\n")

    def test_missing_test_is_rejected(self):
        no_test = GOOD_EDIT.split(f"FILE: {TEST}")[0]
        _, llm = self.gen([LOCATE_OK, no_test, GOOD_EDIT])
        self.assertIn("no-tests", llm.seen[-1][-1]["content"])

    def test_nothing_is_written_when_every_round_fails(self):
        wrong = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return vv\n=======\n    return 0\n>>>>>>> REPLACE\n"
        with self.assertRaises(pipeline.GenerationFailed):
            self.gen([LOCATE_OK] + [wrong] * pipeline.MAX_FORMAT_ROUNDS)
        self.assertEqual((self.root / SRC).read_text(), SRC_TEXT)
        self.assertEqual(git(self.root, "status", "--porcelain").strip(), "")

    def test_previous_failure_is_shown_to_the_model(self):
        _, llm = self.gen([LOCATE_OK, GOOD_EDIT], previous=("OLD PATCH", "compile error: unresolved reference foo"))
        text = llm.seen[1][1]["content"]
        self.assertIn("PREVIOUS ATTEMPT FAILED", text)
        self.assertIn("unresolved reference foo", text)


class ReviewTests(unittest.TestCase):
    def run_review(self, reply):
        with tempfile.TemporaryDirectory() as tmp:
            return pipeline.review(Path(tmp), PROPOSAL, RULES, "diff", FakeLlm([reply]), "m", [])

    def test_pass(self):
        r = self.run_review('{"score": 9, "blocking": [], "notes": ["nice"]}')
        self.assertTrue(r.passed)
        self.assertEqual(r.score, 9)

    def test_low_score_fails(self):
        self.assertFalse(self.run_review('{"score": 7, "blocking": []}').passed)

    def test_any_blocking_issue_fails_even_with_high_score(self):
        r = self.run_review('{"score": 10, "blocking": ["may not compile"]}')
        self.assertFalse(r.passed)

    def test_unreadable_or_invalid_fails_closed(self):
        for reply in ["I think it is fine", '{"score": "great"}', '{"score": 11}', '{"score": true}', '{"blocking": []}']:
            self.assertFalse(self.run_review(reply).passed, reply)


class ProposalTests(unittest.TestCase):
    def test_from_json_trims_and_limits(self):
        p = pipeline.Proposal.from_json({"id": "x", "title": " T " * 100, "problem": 5, "files_hint": ["a", 3, "b"], "risk": None})
        self.assertEqual(p.problem, "")
        self.assertEqual(p.files_hint, ["a", "b"])
        self.assertEqual(p.risk, "low")
        self.assertLessEqual(len(p.title), 160)


if __name__ == "__main__":
    unittest.main()
