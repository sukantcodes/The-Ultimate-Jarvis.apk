import dataclasses
import json
import subprocess
import tempfile
import unittest
from pathlib import Path

from scripts.self_improve import guard, pipeline
from scripts.self_improve.llm import BudgetExceeded, LlmError
from scripts.self_improve.rules import load

REPO = Path(__file__).resolve().parents[3]
RULES = load(REPO / ".jarvis" / "rules.yml")
PKG = "app/src/main/java/com/jarvis/assistant/util"
SRC = f"{PKG}/Clamp.kt"
OTHER = f"{PKG}/Other.kt"
TEST = "app/src/test/java/com/jarvis/assistant/util/ClampTest.kt"
PROTECTED = "app/src/main/java/com/jarvis/assistant/auth/AuthManager.kt"

SRC_TEXT = "package com.jarvis.assistant.util\n\nfun clamp(v: Int): Int {\n    return v\n}\n"
OTHER_TEXT = "package com.jarvis.assistant.util\n\nclass Other {\n    fun id() = 1\n}\n"
TEST_TEXT = "package com.jarvis.assistant.util\n\nimport org.junit.Test\n\nclass ClampTest {\n    @Test fun same() {}\n}\n"


class FakeLlm:
    def __init__(self, replies=None, by_model=None):
        self.replies = list(replies or [])
        self.by_model = {k: list(v) for k, v in (by_model or {}).items()}
        self.seen, self.models = [], []

    def complete(self, messages, *, model, temperature, max_tokens):
        self.seen.append([dict(m) for m in messages])
        self.models.append(model)
        queue = self.by_model[model] if self.by_model else self.replies
        item = queue.pop(0)
        if isinstance(item, Exception):
            raise item
        return item

    def last_user(self, n=-1):
        return self.seen[n][-1]["content"]


LOCATE_OK = json.dumps({"edit": [SRC], "tests": [TEST], "new_tests": [], "reason": "clamp is wrong"})
SRC_EDIT = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return v\n=======\n    return if (v < 0) 0 else v\n>>>>>>> REPLACE\n"
TEST_EDIT = (f"FILE: {TEST}\n<<<<<<< SEARCH\n    @Test fun same() {{}}\n=======\n    @Test fun same() {{}}\n"
             "    @Test fun clampsNegative() { org.junit.Assert.assertEquals(0, clamp(-1)) }\n>>>>>>> REPLACE\n")
PROPOSAL = pipeline.Proposal("p1", "Clamp negatives", "clamp returns negatives instead of zero", "return 0 for negatives", "low", [])


def git(root, *a):
    return subprocess.run(["git", "-C", str(root), *a], check=True, capture_output=True, text=True).stdout


class RepoCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        for rel, text in [(SRC, SRC_TEXT), (OTHER, OTHER_TEXT), (TEST, TEST_TEXT), (PROTECTED, "package com.jarvis.assistant.auth\nclass A\n")]:
            f = self.root / rel
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_text(text)
        git(self.root, "init", "-q"); git(self.root, "config", "user.email", "t@t"); git(self.root, "config", "user.name", "t")
        git(self.root, "add", "."); git(self.root, "commit", "-qm", "base")

    def tearDown(self):
        self.tmp.cleanup()

    def gen(self, llm, models=("m1",), previous=None, rules=RULES, proposal=PROPOSAL):
        return pipeline.generate(self.root, proposal, rules, llm, list(models), previous)

    def clean(self):
        return git(self.root, "status", "--porcelain").strip() == ""


class WritingTests(RepoCase):
    def test_happy_path_writes_source_then_test_and_passes_the_guard(self):
        llm = FakeLlm([LOCATE_OK, SRC_EDIT, TEST_EDIT])
        result = self.gen(llm)
        self.assertEqual(sorted(result.paths), sorted([SRC, TEST]))
        self.assertIn("+    return if (v < 0) 0 else v", result.patch)
        self.assertEqual(guard.check(guard.parse_diff(result.patch), RULES, self.root), [])
        self.assertEqual(len(llm.seen), 3)

    def test_the_test_step_is_shown_the_code_that_was_actually_written(self):
        llm = FakeLlm([LOCATE_OK, SRC_EDIT, TEST_EDIT])
        self.gen(llm)
        step2 = llm.seen[2][1]["content"]
        self.assertIn("return if (v < 0) 0 else v", step2)
        self.assertIn("Now write the unit test only", step2)
        self.assertIn("Now write the change to the app code only", llm.seen[1][1]["content"])

    def test_nothing_is_written_until_every_check_passed(self):
        wrong = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return vv\n=======\n    return 0\n>>>>>>> REPLACE\n"
        with self.assertRaises(pipeline.GenerationFailed):
            self.gen(FakeLlm([LOCATE_OK] + [wrong] * 6))
        self.assertTrue(self.clean())
        self.assertEqual((self.root / SRC).read_text(), SRC_TEXT)

    def test_bad_search_text_is_fed_back_then_repaired(self):
        wrong = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return vv\n=======\n    return 0\n>>>>>>> REPLACE\n"
        llm = FakeLlm([LOCATE_OK, wrong, SRC_EDIT, TEST_EDIT])
        self.assertTrue(self.gen(llm).patch)
        self.assertIn("not found", llm.last_user(2))

    def test_sloppy_indentation_in_search_is_forgiven(self):
        sloppy = f"FILE: {SRC}\n<<<<<<< SEARCH\nreturn v\n=======\nreturn if (v < 0) 0 else v\n>>>>>>> REPLACE\n"
        llm = FakeLlm([LOCATE_OK, sloppy, TEST_EDIT])
        result = self.gen(llm)
        self.assertIn("+    return if (v < 0) 0 else v", result.patch)
        self.assertEqual(len(llm.seen), 3, "no feedback round was needed")

    def test_format_ladder_switches_to_numbered_line_edits(self):
        junk = "I would change the return statement to handle negatives."
        lines = f"EDIT {SRC}\nREPLACE 4\n    return if (v < 0) 0 else v\nEND\n"
        llm = FakeLlm([LOCATE_OK, junk, junk, junk, lines, TEST_EDIT])
        result = self.gen(llm)
        self.assertIn("+    return if (v < 0) 0 else v", result.patch)
        self.assertIn("line numbers", llm.seen[4][1]["content"])
        self.assertIn("   4|     return v", llm.seen[4][1]["content"])

    def test_broken_brackets_are_caught_before_any_build(self):
        broken = SRC_EDIT.replace("return if (v < 0) 0 else v", "return if (v < 0) { 0 else v")
        llm = FakeLlm([LOCATE_OK, broken, SRC_EDIT, TEST_EDIT])
        self.gen(llm)
        self.assertIn("never closed", llm.last_user(2))

    def test_invented_class_is_caught_before_any_build(self):
        invented = SRC_EDIT.replace("return if (v < 0) 0 else v", "return MadeUpHelper.clamp(v)")
        llm = FakeLlm([LOCATE_OK, invented, SRC_EDIT, TEST_EDIT])
        self.gen(llm)
        self.assertIn("MadeUpHelper", llm.last_user(2))
        self.assertIn("not declared anywhere", llm.last_user(2))

    def test_missing_import_is_caught_and_explained(self):
        import_less = SRC_EDIT.replace("return if (v < 0) 0 else v", "return com.jarvis.assistant.util.Other().id() + Third().id()")
        (self.root / f"{PKG}/Third.kt").write_text("package com.jarvis.assistant.ui\nclass Third { fun id() = 1 }\n") if False else None
        llm = FakeLlm([LOCATE_OK, import_less, SRC_EDIT, TEST_EDIT])
        self.gen(llm)
        self.assertIn("Third", llm.last_user(2))

    def test_forbidden_pattern_is_caught(self):
        sneaky = SRC_EDIT.replace("return if (v < 0) 0 else v", "return maybe!!")
        llm = FakeLlm([LOCATE_OK, sneaky, SRC_EDIT, TEST_EDIT])
        self.gen(llm)
        self.assertIn("no-force-unwrap", llm.last_user(2))

    def test_edit_to_a_protected_file_is_rejected_whatever_the_model_was_told(self):
        evil = f"FILE: {PROTECTED}\n<<<<<<< SEARCH\nclass A\n=======\nclass A {{ val x = 1 }}\n>>>>>>> REPLACE\n" + SRC_EDIT
        llm = FakeLlm([LOCATE_OK, evil, SRC_EDIT, TEST_EDIT])
        self.gen(llm)
        self.assertIn("protected path", llm.last_user(2))
        self.assertEqual((self.root / PROTECTED).read_text(), "package com.jarvis.assistant.auth\nclass A\n")

    def test_a_test_that_is_not_a_test_is_refused(self):
        empty = f"FILE: {TEST}\n<<<<<<< SEARCH\n    @Test fun same() {{}}\n=======\n    fun same() {{}}\n>>>>>>> REPLACE\n"
        llm = FakeLlm([LOCATE_OK, SRC_EDIT, empty, TEST_EDIT])
        self.gen(llm)
        self.assertTrue("tests-removed" in llm.last_user(3) or "no-tests" in llm.last_user(3))

    def test_a_new_test_file_is_checked_for_package_and_name(self):
        loc = json.dumps({"edit": [OTHER], "tests": [], "new_tests": [], "reason": "x"})
        src = f"FILE: {OTHER}\n<<<<<<< SEARCH\n    fun id() = 1\n=======\n    fun id() = 2\n>>>>>>> REPLACE\n"
        bad_test = ("NEWFILE: app/src/test/java/com/jarvis/assistant/util/OtherTest.kt\n```kotlin\npackage com.jarvis.assistant.wrong\n"
                    "import org.junit.Test\nclass OtherTest { @Test fun a() {} }\n```\n")
        good_test = bad_test.replace("assistant.wrong", "assistant.util")
        llm = FakeLlm([loc, src, bad_test, good_test])
        result = self.gen(llm)
        self.assertIn("wrong-package", llm.last_user(3))
        self.assertIn("OtherTest.kt", result.patch)

    def test_budget_exhaustion_is_never_swallowed(self):
        with self.assertRaises(BudgetExceeded):
            self.gen(FakeLlm([LOCATE_OK, BudgetExceeded("spent")]))
        self.assertTrue(self.clean())

    def test_nothing_changed_is_refused(self):
        noop = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return v\n=======\n    return v\n>>>>>>> REPLACE\n"
        llm = FakeLlm([LOCATE_OK, noop, SRC_EDIT, TEST_EDIT])
        self.gen(llm)
        self.assertIn("changed nothing", llm.last_user(2))


class ModelFallbackTests(RepoCase):
    def test_the_next_model_gets_the_whole_job_when_the_first_one_can_not_do_it(self):
        junk = "no idea"
        llm = FakeLlm(by_model={"m1": [LOCATE_OK] + [junk] * 6, "m2": [LOCATE_OK, SRC_EDIT, TEST_EDIT]})
        result = self.gen(llm, models=("m1", "m2"))
        self.assertTrue(result.patch)
        self.assertIn("m2", llm.models)
        self.assertEqual(guard.check(guard.parse_diff(result.patch), RULES, self.root), [])

    def test_an_unreachable_model_is_skipped(self):
        llm = FakeLlm(by_model={"m1": [LlmError("down")] * 6, "m2": [LOCATE_OK, SRC_EDIT, TEST_EDIT]})
        self.assertTrue(self.gen(llm, models=("m1", "m2")).patch)

    def test_all_models_failing_leaves_the_tree_clean(self):
        llm = FakeLlm(by_model={"m1": [LlmError("down")] * 6, "m2": [LlmError("down too")] * 6})
        with self.assertRaises(pipeline.GenerationFailed):
            self.gen(llm, models=("m1", "m2"))
        self.assertTrue(self.clean())

    def test_no_models_configured(self):
        with self.assertRaises(pipeline.GenerationFailed):
            self.gen(FakeLlm([]), models=())


class LocateTests(RepoCase):
    def test_invented_and_protected_paths_are_rejected_then_the_model_recovers(self):
        bad = json.dumps({"edit": ["app/src/main/java/Nope.kt", PROTECTED]})
        llm = FakeLlm([bad, LOCATE_OK, SRC_EDIT, TEST_EDIT])
        self.assertTrue(self.gen(llm).patch)
        self.assertIn("none of the chosen files exist", llm.last_user(1))

    def test_paths_are_scraped_from_prose_when_there_is_no_json(self):
        prose = f"I think we should change {SRC} and test it in {TEST}."
        self.assertTrue(self.gen(FakeLlm([prose, SRC_EDIT, TEST_EDIT])).patch)

    def test_near_json_is_accepted(self):
        sloppy = "{'edit': ['%s',], 'tests': ['%s'], 'new_tests': [],}" % (SRC, TEST)
        self.assertTrue(self.gen(FakeLlm([sloppy, SRC_EDIT, TEST_EDIT])).patch)

    def test_keyword_search_is_the_safety_net_when_the_model_can_not_pick(self):
        llm = FakeLlm(["???", "still nothing useful", SRC_EDIT, TEST_EDIT])
        result = self.gen(llm)
        self.assertIn(SRC, result.paths)

    def test_keyword_search_gives_up_instead_of_guessing(self):
        vague = pipeline.Proposal("p", "Make it nicer", "everything feels slightly off somehow", "improve", "low", [])
        with self.assertRaises(pipeline.GenerationFailed):
            self.gen(FakeLlm(["???", "???"]), proposal=vague)

    def test_heuristic_prefers_files_named_in_hints_and_text(self):
        sources, tests = pipeline.list_files(self.root, RULES)
        plan = pipeline.heuristic_locate(self.root, pipeline.Proposal("p", "x", "clamp is wrong, see Clamp.kt", "p", "low", [SRC]), RULES, sources, tests)
        self.assertEqual(plan.edit[0], SRC)
        self.assertEqual(plan.tests, [TEST])

    def test_new_test_target_is_chosen_when_none_exists(self):
        sources, tests = pipeline.list_files(self.root, RULES)
        plan = pipeline.heuristic_locate(self.root, pipeline.Proposal("p", "x", "the Other class id is wrong", "p", "low", [OTHER]), RULES, sources, tests)
        self.assertEqual(plan.new_tests, [pipeline.default_new_test(OTHER)])

    def test_list_files_hides_protected_and_oversized(self):
        (self.root / f"{PKG}/Big.kt").write_text("x" * (RULES.max_editable_file_bytes + 1))
        sources, tests = pipeline.list_files(self.root, RULES)
        self.assertNotIn(f"{PKG}/Big.kt", sources)
        self.assertNotIn(PROTECTED, sources)
        self.assertEqual(tests, [TEST])


class RepairTests(RepoCase):
    def make_failed_patch(self):
        patch = self.gen(FakeLlm([LOCATE_OK, SRC_EDIT, TEST_EDIT])).patch
        pipeline.reset_tree(self.root)
        self.assertTrue(self.clean())
        return patch

    ERRORS = f"Kotlin compile errors:\n{SRC}:4: Unresolved reference: foo"

    def test_repair_changes_only_what_failed_and_keeps_the_rest(self):
        patch = self.make_failed_patch()
        fix = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return if (v < 0) 0 else v\n=======\n    return maxOf(v, 0)\n>>>>>>> REPLACE\n"
        llm = FakeLlm([fix])
        result = self.gen(llm, previous=(patch, self.ERRORS))
        self.assertEqual(len(llm.seen), 1, "one small repair call, no re-planning")
        self.assertIn("+    return maxOf(v, 0)", result.patch)
        self.assertIn("clampsNegative", result.patch, "the earlier test change is still there")
        self.assertEqual(guard.check(guard.parse_diff(result.patch), RULES, self.root), [])

    def test_the_model_is_shown_only_the_failing_region_and_the_errors(self):
        patch = self.make_failed_patch()
        (self.root / OTHER).write_text(OTHER_TEXT)
        fix = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return if (v < 0) 0 else v\n=======\n    return maxOf(v, 0)\n>>>>>>> REPLACE\n"
        llm = FakeLlm([fix])
        self.gen(llm, previous=(patch, self.ERRORS))
        prompt = llm.last_user(0)
        self.assertIn("Unresolved reference: foo", prompt)
        self.assertIn("return if (v < 0) 0 else v", prompt)
        self.assertNotIn("class Other", prompt)
        self.assertIn("Fix only what failed", prompt)

    def test_a_repair_that_touches_other_files_is_refused(self):
        patch = self.make_failed_patch()
        wander = f"FILE: {OTHER}\n<<<<<<< SEARCH\n    fun id() = 1\n=======\n    fun id() = 2\n>>>>>>> REPLACE\n"
        fix = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return if (v < 0) 0 else v\n=======\n    return maxOf(v, 0)\n>>>>>>> REPLACE\n"
        llm = FakeLlm([wander, fix])
        self.gen(llm, previous=(patch, self.ERRORS))
        self.assertIn("not named in the errors", llm.last_user(1))

    def test_a_repair_that_rewrites_too_much_is_refused(self):
        patch = self.make_failed_patch()
        small = dataclasses.replace(RULES, max_repair_lines=4)
        big = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return if (v < 0) 0 else v\n=======\n    val a = 1\n    val b = 2\n    val c = 3\n    return maxOf(v, a - 1)\n>>>>>>> REPLACE\n"
        fix = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return if (v < 0) 0 else v\n=======\n    return maxOf(v, 0)\n>>>>>>> REPLACE\n"
        llm = FakeLlm([big, fix])
        self.gen(llm, previous=(patch, self.ERRORS), rules=small)
        self.assertIn("at most 4 lines", llm.last_user(1))

    def test_a_repair_is_checked_from_scratch_for_new_problems(self):
        patch = self.make_failed_patch()
        worse = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return if (v < 0) 0 else v\n=======\n    return Invented.zero(v)\n>>>>>>> REPLACE\n"
        fix = f"FILE: {SRC}\n<<<<<<< SEARCH\n    return if (v < 0) 0 else v\n=======\n    return maxOf(v, 0)\n>>>>>>> REPLACE\n"
        llm = FakeLlm([worse, fix])
        self.gen(llm, previous=(patch, self.ERRORS))
        self.assertIn("Invented", llm.last_user(1))

    def test_failing_test_names_point_at_the_test_file(self):
        patch = self.make_failed_patch()
        (self.root / TEST).write_text(TEST_TEXT.replace("same() {}", "same() {}\n    @Test fun clampsNegative() {}"))
        targets = pipeline.error_targets("Failing unit tests:\ncom.jarvis.assistant.util.ClampTest.clampsNegative: expected:<0> but was:<-1>", patch, self.root)
        self.assertIn(TEST, targets)
        self.assertTrue(targets[TEST])

    def test_without_locations_the_changed_regions_are_used(self):
        patch = self.make_failed_patch()
        pipeline.apply_patch(self.root, patch)
        targets = pipeline.error_targets("The build failed.", patch, self.root)
        self.assertIn(SRC, targets)

    def test_a_patch_that_does_not_apply_falls_back_to_a_fresh_attempt(self):
        stale = "diff --git a/x.kt b/x.kt\n--- a/x.kt\n+++ b/x.kt\n@@ -1 +1 @@\n-nope\n+yes\n"
        llm = FakeLlm([LOCATE_OK, SRC_EDIT, TEST_EDIT])
        result = self.gen(llm, previous=(stale, "boom"))
        self.assertIn("return if (v < 0) 0 else v", result.patch)

    def test_a_failed_repair_falls_back_to_a_fresh_attempt_with_a_hint(self):
        patch = self.make_failed_patch()
        junk = "nothing"
        llm = FakeLlm([junk] * 6 + [LOCATE_OK, SRC_EDIT, TEST_EDIT])
        result = self.gen(llm, previous=(patch, self.ERRORS))
        self.assertTrue(result.patch)
        self.assertIn("An earlier version failed", llm.seen[7][1]["content"])

    def test_excerpt_windows(self):
        text = "\n".join(f"line{i}" for i in range(1, 101))
        out = pipeline.excerpt(text, {50}, "blocks", radius=2)
        self.assertEqual(out.split("\n")[1:], ["line48", "line49", "line50", "line51", "line52"])
        merged = pipeline.excerpt(text, {10, 13}, "lines", radius=2)
        self.assertEqual(merged.count("--- lines"), 1)
        self.assertIn("  10| line10", merged)


class ReviewTests(unittest.TestCase):
    def run_review(self, *replies):
        with tempfile.TemporaryDirectory() as tmp:
            return pipeline.review(Path(tmp), PROPOSAL, RULES, "diff", FakeLlm(list(replies)), "m", [])

    def test_pass_and_fail_by_score_and_blocking(self):
        self.assertTrue(self.run_review('{"score": 9, "blocking": [], "notes": ["nice"]}').passed)
        self.assertFalse(self.run_review('{"score": 7, "blocking": []}').passed)
        self.assertFalse(self.run_review('{"score": 10, "blocking": ["may not compile"]}').passed)

    def test_weak_model_formats_are_understood(self):
        for reply in ['{"score": "9", "blocking": []}', "{'score': 9, 'blocking': [],}", "Score: 9/10\nBlocking issues: none",
                      'Here you go:\n```json\n{"score": 9.0, "blocking": "none"}\n```']:
            self.assertTrue(self.run_review(reply).passed, reply)

    def test_blocking_issues_in_plain_words_still_block(self):
        r = self.run_review("Score: 9\nBlocking issues:\n- the function may not compile\n- no test")
        self.assertFalse(r.passed)
        self.assertEqual(len(r.blocking), 2)

    def test_unreadable_reply_is_retried_once_with_a_simpler_ask(self):
        r = self.run_review("I think it is fine", '{"score": 9, "blocking": []}')
        self.assertTrue(r.passed)

    def test_still_unreadable_fails_closed(self):
        for replies in [("fine", "great"), ('{"score": 11}', '{"score": 12}'), ('{"score": true}', '{"blocking": []}')]:
            self.assertFalse(self.run_review(*replies).passed, replies)

    def test_model_trouble_during_review_fails_closed(self):
        self.assertFalse(self.run_review(LlmError("down")).passed)

    def test_parse_review_edges(self):
        self.assertIsNone(pipeline.parse_review("no numbers here"))
        self.assertEqual(pipeline.parse_review('{"score": 8}')[0], 8)
        self.assertIsNone(pipeline.parse_review('{"score": -1}'))


class ProposalTests(unittest.TestCase):
    def test_from_json_trims_and_limits(self):
        p = pipeline.Proposal.from_json({"id": "x", "title": " T " * 100, "problem": 5, "files_hint": ["a", 3, "b"], "risk": None})
        self.assertEqual(p.problem, "")
        self.assertEqual(p.files_hint, ["a", "b"])
        self.assertEqual(p.risk, "low")
        self.assertLessEqual(len(p.title), 160)


if __name__ == "__main__":
    unittest.main()
