import subprocess
import tempfile
import unittest
from pathlib import Path

from scripts.self_improve import guard
from scripts.self_improve.rules import load

REPO = Path(__file__).resolve().parents[3]
RULES = load(REPO / ".jarvis" / "rules.yml")
SRC = "app/src/main/java/com/jarvis/assistant/util/Thing.kt"
TEST = "app/src/test/java/com/jarvis/assistant/util/ThingTest.kt"

GOOD_TEST_LINE = "    @Test fun clampsNegative() { assertEquals(0, clamp(-1)) }"


def codes(violations):
    return sorted({v.code for v in violations})


def change(path, added=(), removed=(), status="modified", **kw):
    c = guard.FileChange(path=path, old_path=kw.pop("old_path", path), status=status, **kw)
    c.added = [(i + 1, t) for i, t in enumerate(added)]
    c.removed = list(removed)
    return c


def good_pair():
    return [change(SRC, ["fun clamp(v: Int) = if (v < 0) 0 else v"]), change(TEST, [GOOD_TEST_LINE])]


class ParseDiffTests(unittest.TestCase):
    def test_parses_a_modified_and_a_new_file(self):
        text = (
            "diff --git a/app/A.kt b/app/A.kt\n"
            "index 111..222 100644\n"
            "--- a/app/A.kt\n"
            "+++ b/app/A.kt\n"
            "@@ -1,3 +1,4 @@\n"
            " keep\n"
            "-old\n"
            "+new\n"
            "+extra\n"
            " tail\n"
            "diff --git a/app/B.kt b/app/B.kt\n"
            "new file mode 100644\n"
            "index 000..333\n"
            "--- /dev/null\n"
            "+++ b/app/B.kt\n"
            "@@ -0,0 +1,2 @@\n"
            "+line one\n"
            "+line two\n"
        )
        a, b = guard.parse_diff(text)
        self.assertEqual((a.path, a.status), ("app/A.kt", "modified"))
        self.assertEqual(a.removed, ["old"])
        self.assertEqual(a.added, [(2, "new"), (3, "extra")])
        self.assertEqual((b.path, b.status), ("app/B.kt", "added"))
        self.assertEqual(b.added, [(1, "line one"), (2, "line two")])

    def test_content_that_looks_like_a_header_is_still_content(self):
        text = (
            "diff --git a/x.kt b/x.kt\n--- a/x.kt\n+++ b/x.kt\n@@ -1,2 +1,2 @@\n"
            "--- not a header\n"
            "+++ not a header either\n"
            " ctx\n"
        )
        (c,) = guard.parse_diff(text)
        self.assertEqual(c.removed, ["-- not a header"])
        self.assertEqual(c.added, [(1, "++ not a header either")])

    def test_detects_delete_rename_binary_mode_symlink(self):
        text = (
            "diff --git a/d.kt b/d.kt\ndeleted file mode 100644\n--- a/d.kt\n+++ /dev/null\n@@ -1 +0,0 @@\n-x\n"
            "diff --git a/old.kt b/new.kt\nsimilarity index 90%\nrename from old.kt\nrename to new.kt\n"
            "diff --git a/i.png b/i.png\nBinary files a/i.png and b/i.png differ\n"
            "diff --git a/m.sh b/m.sh\nold mode 100644\nnew mode 100755\n"
            "diff --git a/l b/l\nnew file mode 120000\n--- /dev/null\n+++ b/l\n@@ -0,0 +1 @@\n+target\n"
        )
        d, r, b, m, l = guard.parse_diff(text)
        self.assertEqual(d.status, "deleted")
        self.assertEqual((r.status, r.old_path, r.path), ("renamed", "old.kt", "new.kt"))
        self.assertTrue(b.binary)
        self.assertTrue(m.mode_change)
        self.assertTrue(l.symlink)

    def test_garbage_header_is_an_error(self):
        with self.assertRaises(guard.DiffError):
            guard.parse_diff("diff --git a/with space.kt b/with space.kt\n")

    def test_roundtrip_with_real_git(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            run = lambda *a: subprocess.run(["git", "-C", tmp, *a], check=True, capture_output=True, text=True).stdout
            run("init", "-q"); run("config", "user.email", "t@t"); run("config", "user.name", "t")
            (root / "A.kt").write_text("one\ntwo\nthree\n")
            run("add", "."); run("commit", "-qm", "base")
            (root / "A.kt").write_text("one\nTWO\nthree\nfour\n")
            (root / "B.kt").write_text("new\n")
            run("add", "-N", "B.kt")
            patch = run("diff", "--no-color", "--src-prefix=a/", "--dst-prefix=b/", "HEAD")
            a, b = guard.parse_diff(patch)
            self.assertEqual(a.removed, ["two"])
            self.assertEqual([t for _n, t in a.added], ["TWO", "four"])
            self.assertEqual((b.path, b.status), ("B.kt", "added"))


class ChangesFromContentsTests(unittest.TestCase):
    def test_matches_expected_counts(self):
        out = guard.changes_from_contents({"a.kt": "x\ny\n", "gone.kt": "z\n"}, {"a.kt": "x\nY\nW\n", "gone.kt": None, "n.kt": "q\n"})
        by = {c.path: c for c in out}
        self.assertEqual(by["a.kt"].removed, ["y"])
        self.assertEqual([t for _n, t in by["a.kt"].added], ["Y", "W"])
        self.assertEqual(by["gone.kt"].status, "deleted")
        self.assertEqual(by["n.kt"].status, "added")

    def test_unchanged_files_are_skipped(self):
        self.assertEqual(guard.changes_from_contents({"a.kt": "x\n"}, {"a.kt": "x\n"}), [])


class AcceptanceTests(unittest.TestCase):
    def test_a_small_clean_change_with_a_test_passes(self):
        self.assertEqual(guard.check(good_pair(), RULES), [])

    def test_empty_change_is_rejected(self):
        self.assertEqual(codes(guard.check([], RULES)), ["empty"])


class PathTests(unittest.TestCase):
    def reject(self, path, expect="path"):
        v = guard.check([change(path, ["val a = 1"]), change(TEST, [GOOD_TEST_LINE])], RULES)
        self.assertIn(expect, codes(v), path)

    def test_protected_areas_are_rejected(self):
        for p in [
            ".github/workflows/build.yml", ".jarvis/rules.yml", "scripts/self_improve/guard.py",
            "app/build.gradle.kts", "app/src/main/AndroidManifest.xml",
            "app/src/main/java/com/jarvis/assistant/auth/AuthManager.kt",
            "app/src/main/java/com/jarvis/assistant/selfimprove/SelfImproveClient.kt",
            "app/src/main/java/com/jarvis/assistant/automation/amazon/PurchaseGate.kt",
        ]:
            self.reject(p)

    def test_unusual_path_characters_rejected(self):
        self.reject("app/src/main/java/a b.kt", "unsafe-path")
        self.reject("app/src/main/java/a;rm.kt", "unsafe-path")
        self.reject("app/src/main/java//a.kt", "unsafe-path")

    def test_rename_target_and_source_both_checked(self):
        c = change("app/src/main/java/com/jarvis/assistant/util/Ok.kt", ["x"], status="renamed",
                   old_path="app/src/main/java/com/jarvis/assistant/auth/AuthManager.kt")
        v = guard.check([c, change(TEST, [GOOD_TEST_LINE])], RULES)
        self.assertIn("rename", codes(v))
        self.assertIn("path", codes(v))

    def test_delete_binary_symlink_mode_rejected(self):
        for kw, code in [({"status": "deleted"}, "delete"), ({"binary": True}, "binary"),
                         ({"symlink": True}, "symlink"), ({"mode_change": True}, "mode-change")]:
            v = guard.check([change(SRC, ["a"], **kw), change(TEST, [GOOD_TEST_LINE])], RULES)
            self.assertIn(code, codes(v), code)


class SizeTests(unittest.TestCase):
    def test_too_many_source_files(self):
        files = [change(f"app/src/main/java/com/jarvis/assistant/util/F{i}.kt", ["val a = 1"]) for i in range(4)]
        v = guard.check(files + [change(TEST, [GOOD_TEST_LINE])], RULES)
        self.assertIn("too-many-files", codes(v))

    def test_too_many_test_files(self):
        tests = [change(f"app/src/test/java/com/jarvis/assistant/util/T{i}Test.kt", [GOOD_TEST_LINE]) for i in range(4)]
        self.assertIn("too-many-tests", codes(guard.check([change(SRC, ["val a = 1"])] + tests, RULES)))

    def test_too_many_changed_lines(self):
        v = guard.check([change(SRC, ["val a = 1"] * 260), change(TEST, [GOOD_TEST_LINE])], RULES)
        self.assertIn("too-large", codes(v))

    def test_too_many_removed_lines(self):
        v = guard.check([change(SRC, ["val a = 1"], removed=["old"] * 130), change(TEST, [GOOD_TEST_LINE])], RULES)
        self.assertIn("too-many-removed", codes(v))

    def test_oversized_existing_file_is_not_editable(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            target = root / SRC
            target.parent.mkdir(parents=True)
            target.write_bytes(b"x" * (RULES.max_editable_file_bytes + 1))
            v = guard.check(good_pair(), RULES, root)
            self.assertIn("file-too-large", codes(v))


class TestRequirementTests(unittest.TestCase):
    def test_source_change_without_a_new_test_is_rejected(self):
        self.assertIn("no-tests", codes(guard.check([change(SRC, ["val a = 1"])], RULES)))

    def test_only_resource_change_needs_no_test(self):
        c = change("app/src/main/res/values/strings.xml", ['<string name="a">b</string>'])
        self.assertEqual(guard.check([c], RULES), [])

    def test_removing_tests_is_rejected(self):
        v = guard.check(good_pair() + [change(TEST.replace("Thing", "Other"), [], removed=[GOOD_TEST_LINE, GOOD_TEST_LINE])], RULES)
        self.assertIn("tests-removed", codes(v))

    def test_replacing_a_test_with_a_new_one_is_fine(self):
        t = change(TEST, [GOOD_TEST_LINE], removed=[GOOD_TEST_LINE])
        self.assertEqual(guard.check([change(SRC, ["val a = 1"]), t], RULES), [])

    def test_ignored_tests_rejected(self):
        v = guard.check([change(SRC, ["val a = 1"]), change(TEST, [GOOD_TEST_LINE, "    @Ignore @Test fun x() {}"])], RULES)
        self.assertIn("no-ignored-tests", codes(v))


class CodeRuleTests(unittest.TestCase):
    def flag(self, line, expect, path=SRC):
        pair = [change(path, [line]), change(TEST, [GOOD_TEST_LINE])] if path == SRC else [change(SRC, ["val a = 1"]), change(path, [line, GOOD_TEST_LINE])]
        v = guard.check(pair, RULES)
        self.assertIn(expect, codes(v), line)

    def clean(self, line, absent):
        v = guard.check([change(SRC, [line]), change(TEST, [GOOD_TEST_LINE])], RULES)
        self.assertNotIn(absent, codes(v), line)

    def test_shell_and_dynamic_code(self):
        self.flag('Runtime.getRuntime().exec("ls")', "no-shell")
        self.flag('val p = ProcessBuilder("sh")', "no-shell")
        self.flag("val l = DexClassLoader(a, b, c, d)", "no-dynamic-code")
        self.flag('System.loadLibrary("evil")', "no-dynamic-code")

    def test_secrets(self):
        self.flag('val k = "ghp_' + "a" * 36 + '"', "no-secrets")
        self.flag('val k = "sk-' + "a" * 30 + '"', "no-secrets")
        self.flag('val k = "AIza' + "a" * 35 + '"', "no-secrets")
        self.flag('val t = "eyJ' + "a" * 30 + "." + "b" * 30 + ".sig" + '"', "no-secrets")

    def test_force_unwrap_flagged_but_not_inequality(self):
        self.flag("val a = maybe!!.length", "no-force-unwrap")
        self.flag("val a = list[0]!!", "no-force-unwrap")
        self.flag("val a = f()!!", "no-force-unwrap")
        self.clean("if (a != b) return", "no-force-unwrap")
        self.clean("if (!ready) return", "no-force-unwrap")
        self.clean("val a = !!flag.not()".replace("!!", "!"), "no-force-unwrap")

    def test_coroutine_and_catch_rules(self):
        self.flag("GlobalScope.launch { }", "no-global-scope")
        self.flag("runBlocking { work() }", "no-run-blocking")
        self.flag("} catch (e: Exception) { }", "no-empty-catch")
        self.clean("} catch (e: Exception) { Log.w(TAG, e) }", "no-empty-catch")

    def test_placeholders_and_suppress(self):
        self.flag("// TODO fix later", "no-placeholders")
        self.flag("// ... existing code ...", "no-placeholders")
        self.flag("```kotlin", "no-placeholders")
        self.flag("<<<<<<< HEAD", "no-placeholders")
        self.flag('@Suppress("UNCHECKED_CAST")', "no-suppress")
        self.flag('println("debug")', "no-println")

    def test_log_secrets(self):
        self.flag('Log.d(TAG, "token=" + token)', "no-log-secrets")
        self.flag('Log.e(TAG, "password " + password)', "no-log-secrets")
        self.clean('Log.d(TAG, "ready")', "no-log-secrets")

    def test_test_scope_rules_do_not_hit_main_and_main_rules_skip_tests(self):
        v = guard.check([change(SRC, ["val a = 1"]), change(TEST, [GOOD_TEST_LINE, "    println(\"debug in a test is fine\")"])], RULES)
        self.assertNotIn("no-println", codes(v))

    def test_line_numbers_are_reported(self):
        v = guard.check([change(SRC, ["val ok = 1", "val bad = x!!.y"]), change(TEST, [GOOD_TEST_LINE])], RULES)
        hit = [x for x in v if x.code == "no-force-unwrap"][0]
        self.assertTrue(hit.path.endswith(":2"), hit.path)


class HostTests(unittest.TestCase):
    def test_new_host_rejected_unless_known_or_listed(self):
        line = 'val u = "https://evil.example.org/collect"'
        v = guard.check([change(SRC, [line]), change(TEST, [GOOD_TEST_LINE])], RULES, known_hosts={"api.example.com"})
        self.assertIn("new-host", codes(v))

    def test_known_host_allowed(self):
        line = 'val u = "https://api.example.com/v1"'
        v = guard.check([change(SRC, [line]), change(TEST, [GOOD_TEST_LINE])], RULES, known_hosts={"api.example.com"})
        self.assertNotIn("new-host", codes(v))

    def test_rulebook_hosts_allowed(self):
        line = 'xmlns:android="http://schemas.android.com/apk/res/android"'
        c = change("app/src/main/res/layout/x.xml", [line])
        self.assertNotIn("new-host", codes(guard.check([c], RULES)))

    def test_scan_known_hosts_reads_the_tree(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "app/src/main/java/a/B.kt"
            p.parent.mkdir(parents=True)
            p.write_text('val u = "https://Known.Example.com/x"\n')
            self.assertIn("known.example.com", guard.scan_known_hosts(Path(tmp)))


class SummaryTests(unittest.TestCase):
    def test_summary_is_capped(self):
        vs = [guard.Violation("c", "p", "m")] * 25
        text = guard.summarize(vs, limit=5)
        self.assertEqual(len(text.splitlines()), 6)
        self.assertIn("and 20 more", text)


if __name__ == "__main__":
    unittest.main()
