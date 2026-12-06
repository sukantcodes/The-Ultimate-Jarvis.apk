import tempfile
import unittest
from pathlib import Path

from scripts.self_improve import guard, refcheck as r

FILES = {
    "app/src/main/java/com/jarvis/assistant/util/Clamp.kt": "package com.jarvis.assistant.util\n\nfun clamp(v: Int): Int = if (v < 0) 0 else v\n\nclass Helper\nenum class Weight { Regular, Bold }\n",
    "app/src/main/java/com/jarvis/assistant/tools/Tool.kt": "package com.jarvis.assistant.tools\n\ninterface Tool\nobject Registry { const val KEY = 1 }\n",
    "app/src/main/java/com/jarvis/assistant/util/Other.kt": "package com.jarvis.assistant.util\n\nimport okhttp3.OkHttpClient\nimport org.junit.Test\n\nclass Other\n",
}


def index():
    tmp = tempfile.TemporaryDirectory()
    for rel, text in FILES.items():
        p = Path(tmp.name) / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text)
    idx = r.build_index(Path(tmp.name))
    tmp.cleanup()
    return idx


def codes(vs):
    return sorted({v.code for v in vs})


def check(text, path="app/src/main/java/com/jarvis/assistant/ui/Screen.kt", new=False, lines=None):
    return r.check_file(path, text, index(), lines, new)


class StripTests(unittest.TestCase):
    def test_blanks_comments_strings_chars_and_backticks_but_keeps_layout(self):
        src = 'val a = "Hello World" // Comment Here\n/* Block\n Text */ val b = \'X\'\nfun `Nice Test Name`() {}\n'
        out = r.strip_code(src)
        self.assertEqual(len(out), len(src))
        self.assertEqual(out.count("\n"), src.count("\n"))
        for word in ["Hello", "Comment", "Block", "Nice"]:
            self.assertNotIn(word, out)

    def test_nested_raw_string_inside_a_template_inside_a_raw_string(self):
        src = 'val s = """a ${if (x) """Inner Words""" else ""} Outer Words"""\nval t = 1\n'
        out = r.strip_code(src)
        self.assertNotIn("Words", out)
        self.assertIn("val t = 1", out)


class DeclTests(unittest.TestCase):
    def test_types_callables_and_enum_entries(self):
        d = r.parse_decls(FILES["app/src/main/java/com/jarvis/assistant/util/Clamp.kt"])
        self.assertEqual(d.package, "com.jarvis.assistant.util")
        self.assertTrue({"Helper", "Weight", "Regular", "Bold"} <= d.types)
        self.assertIn("clamp", d.callables)


class ImportTests(unittest.TestCase):
    def test_real_project_import_is_fine(self):
        self.assertEqual(check("package a\nimport com.jarvis.assistant.tools.Tool\nclass X : Tool\n"), [])

    def test_member_and_function_imports_are_fine(self):
        self.assertEqual(check("package a\nimport com.jarvis.assistant.util.clamp\nimport com.jarvis.assistant.tools.Registry.KEY\nval x = clamp(KEY)\n"), [])

    def test_imaginary_project_import(self):
        self.assertEqual(codes(check("package a\nimport com.jarvis.assistant.util.Nope\n")), ["bad-import"])

    def test_library_the_project_does_not_use(self):
        self.assertEqual(codes(check("package a\nimport com.fakelib.Thing\n")), ["bad-import"])

    def test_known_libraries_and_stdlib_pass(self):
        self.assertEqual(check("package a\nimport okhttp3.Request\nimport android.os.Bundle\nimport kotlinx.coroutines.launch\nimport java.io.File\n"), [])

    def test_generated_classes_pass(self):
        self.assertEqual(check("package a\nimport com.jarvis.assistant.R\nimport com.jarvis.assistant.BuildConfig\nimport com.jarvis.assistant.databinding.FooBinding\n"), [])

    def test_wildcard_of_a_missing_project_package(self):
        self.assertEqual(codes(check("package a\nimport com.jarvis.assistant.nothere.*\n")), ["bad-import"])
        self.assertEqual(check("package a\nimport com.jarvis.assistant.util.*\nclass X : Helper()\n"), [])


class TypeTests(unittest.TestCase):
    def test_missing_import_is_explained_with_the_fix(self):
        v = check("package a\nclass X : Tool\n")
        self.assertEqual(codes(v), ["missing-import"])
        self.assertIn("import com.jarvis.assistant.tools.Tool", v[0].message)

    def test_invented_class(self):
        self.assertEqual(codes(check("package a\nfun f() { MadeUp.go() }\n")), ["unknown-type"])

    def test_same_package_needs_no_import(self):
        self.assertEqual(check("package com.jarvis.assistant.util\nfun f() = Helper()\n", path="app/src/main/java/com/jarvis/assistant/util/New.kt"), [])

    def test_builtins_and_constants_and_generics_ignored(self):
        self.assertEqual(check("package a\nclass X<T> { val m: Map<String, List<Int>> = emptyMap(); val k = MAX_ITEMS; fun <R : Any> g(r: R) = r }\n"), [])

    def test_member_access_is_not_checked(self):
        self.assertEqual(check("package a\nimport android.view.View\nval x = View.GONE\nval y = something.Other\n"), [])

    def test_comments_strings_and_backticks_are_ignored(self):
        self.assertEqual(check('package a\n// Foo Bar\nval s = "Baz Qux"\nfun `Hello There`() {}\n'), [])

    def test_inherited_android_names_are_not_flagged(self):
        self.assertEqual(check("package a\nimport android.view.View\nclass V : View { fun f() = MeasureSpec.getSize(1) }\n"), [])

    def test_unknown_wildcard_import_silences_unknown_types(self):
        self.assertEqual(check("package a\nimport androidx.room.*\n@Query(\"x\") fun f()\n"), [])

    def test_only_added_lines_are_judged(self):
        text = "package a\nclass Old : Tool\nclass New : Helper\n"
        self.assertEqual(codes(check(text, lines={3})), ["missing-import"])
        self.assertEqual(check(text, lines=set()), [])

    def test_each_name_is_reported_once(self):
        self.assertEqual(len(check("package a\nfun f() { Zed.a(); Zed.b(); Zed.c() }\n")), 1)

    def test_type_declared_in_the_same_file_and_enum_entries(self):
        self.assertEqual(check("package a\nenum class W { Regular, Bold }\nclass Q { val x = W.Regular; fun f(w: W) = when (w) { W.Bold -> Regular; else -> Bold } }\n"), [])


class NewFileTests(unittest.TestCase):
    PATH = "app/src/main/java/com/jarvis/assistant/util/Fresh.kt"

    def test_wrong_package(self):
        self.assertEqual(codes(check("package com.jarvis.assistant.tools\nclass Fresh\n", self.PATH, new=True)), ["wrong-package"])
        self.assertEqual(codes(check("class Fresh\n", self.PATH, new=True)), ["wrong-package"])

    def test_right_package_passes(self):
        self.assertEqual(check("package com.jarvis.assistant.util\nclass Fresh\n", self.PATH, new=True), [])

    def test_duplicate_type_in_the_package(self):
        self.assertEqual(codes(check("package com.jarvis.assistant.util\nclass Helper\n", self.PATH, new=True)), ["duplicate-type"])

    def test_same_name_in_another_package_is_allowed(self):
        self.assertEqual(check("package com.jarvis.assistant.ui\nclass Helper\n", "app/src/main/java/com/jarvis/assistant/ui/Helper.kt", new=True), [])

    def test_test_file_rules(self):
        path = "app/src/test/java/com/jarvis/assistant/util/FreshTest.kt"
        good = "package com.jarvis.assistant.util\nimport org.junit.Test\nclass FreshTest { @Test fun a() {} }\n"
        self.assertEqual(check(good, path, new=True), [])
        self.assertEqual(codes(check("package com.jarvis.assistant.util\nclass FreshTest\n", path, new=True)), ["empty-test"])
        self.assertEqual(codes(check(good.replace("import org.junit.Test\n", ""), path, new=True)), ["test-import", "unknown-type"])
        self.assertEqual(codes(check(good.replace("FreshTest", "WrongName"), path, new=True)), ["test-name"])


class ChangesTests(unittest.TestCase):
    def test_overlay_lets_a_new_type_in_the_same_change_resolve(self):
        idx = index()
        new_file = "app/src/main/java/com/jarvis/assistant/ui/Brand.kt"
        user = "app/src/main/java/com/jarvis/assistant/ui/User.kt"
        contents = {new_file: "package com.jarvis.assistant.ui\nclass Brand\n",
                    user: "package com.jarvis.assistant.ui\nclass User { val b = Brand() }\n"}
        before = {new_file: None, user: "package com.jarvis.assistant.ui\nclass User\n"}
        changes = guard.changes_from_contents(before, contents)
        self.assertEqual(r.check_changes(changes, contents, idx), [])

    def test_deleted_files_are_skipped(self):
        idx = index()
        self.assertEqual(r.check_changes([], {"a.kt": None}, idx), [])


if __name__ == "__main__":
    unittest.main()
