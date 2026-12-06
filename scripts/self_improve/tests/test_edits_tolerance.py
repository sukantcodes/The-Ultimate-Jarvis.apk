import tempfile
import unittest
from pathlib import Path

from scripts.self_improve import edits as e


def apply(files, reply):
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        for name, text in files.items():
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            (root / name).write_text(text)
        return e.apply_in_memory(root, e.parse(reply))[1]


SRC = "class A {\n    fun f(): Int {\n        return 1\n    }\n}\n"


class ForgivenSlipsTests(unittest.TestCase):
    def test_markdown_decorated_headers_and_marker_lengths(self):
        reply = "### **FILE: `a/A.kt`**\n```\n<<<<<< SEARCH\n        return 1\n=====\n        return 2\n>>>>>>>>> REPLACE\n```\n"
        self.assertIn("return 2", apply({"a/A.kt": SRC}, reply)["a/A.kt"])

    def test_wrong_indentation_in_search_is_forgiven_and_reindented(self):
        reply = "FILE: a/A.kt\n<<<<<<< SEARCH\nreturn 1\n=======\nval x = 1\nreturn x\n>>>>>>> REPLACE\n"
        out = apply({"a/A.kt": SRC}, reply)["a/A.kt"]
        self.assertIn("        val x = 1\n        return x\n", out)
        self.assertEqual(out.count("return"), 1)

    def test_over_indented_search_is_forgiven(self):
        reply = "FILE: a/A.kt\n<<<<<<< SEARCH\n            return 1\n=======\n            return 3\n>>>>>>> REPLACE\n"
        self.assertIn("        return 3\n", apply({"a/A.kt": SRC}, reply)["a/A.kt"])

    def test_trailing_spaces_and_blank_edges_are_forgiven(self):
        reply = "FILE: a/A.kt\n<<<<<<< SEARCH\n\n    fun f(): Int {   \n\n=======\n    fun f(): Long {\n>>>>>>> REPLACE\n"
        self.assertIn("fun f(): Long {", apply({"a/A.kt": SRC}, reply)["a/A.kt"])

    def test_still_refuses_ambiguity_after_forgiveness(self):
        src = "a {\n    x()\n}\nb {\n  x()\n}\n"
        reply = "FILE: a/A.kt\n<<<<<<< SEARCH\nx()\n=======\ny()\n>>>>>>> REPLACE\n"
        with self.assertRaisesRegex(e.EditError, "matches 2"):
            apply({"a/A.kt": src}, reply)

    def test_still_refuses_text_that_is_not_there(self):
        reply = "FILE: a/A.kt\n<<<<<<< SEARCH\nreturn 99\n=======\nreturn 2\n>>>>>>> REPLACE\n"
        with self.assertRaisesRegex(e.EditError, "not found"):
            apply({"a/A.kt": SRC}, reply)

    def test_deleting_lines_with_empty_replacement(self):
        reply = "FILE: a/A.kt\n<<<<<<< SEARCH\n        return 1\n=======\n>>>>>>> REPLACE\n"
        self.assertNotIn("return 1", apply({"a/A.kt": SRC}, reply)["a/A.kt"])


class WholeFileTests(unittest.TestCase):
    def test_newfile_with_fenced_code(self):
        reply = "Here is the test:\nNEWFILE: t/ATest.kt\n```kotlin\nclass ATest {\n}\n```\nDone"
        self.assertEqual(apply({}, reply)["t/ATest.kt"], "class ATest {\n}\n")

    def test_file_header_with_fence_replaces_an_existing_file(self):
        reply = "FILE: a/A.kt\n```kotlin\nclass A\n```\n"
        self.assertEqual(apply({"a/A.kt": SRC}, reply)["a/A.kt"], "class A\n")

    def test_file_header_with_fence_creates_a_missing_file(self):
        self.assertEqual(apply({}, "FILE: a/New.kt\n```\nclass New\n```\n")["a/New.kt"], "class New\n")

    def test_newfile_on_existing_path_is_refused(self):
        with self.assertRaisesRegex(e.EditError, "already exists"):
            apply({"a/A.kt": SRC}, "NEWFILE: a/A.kt\n```\nx\n```\n")

    def test_empty_code_block_refused(self):
        with self.assertRaises(e.EditError):
            e.parse("NEWFILE: a/A.kt\n```\n```\n")

    def test_thinking_text_is_ignored(self):
        reply = "<think>FILE: evil/Path.kt</think>\nNEWFILE: a/B.kt\n```\nclass B\n```\n"
        self.assertEqual(list(apply({}, reply)), ["a/B.kt"])


class LineEditTests(unittest.TestCase):
    TEXT = "one\ntwo\nthree\nfour\nfive\n"

    def run_edit(self, body):
        return apply({"f.txt": self.TEXT}, "EDIT f.txt\n" + body)["f.txt"]

    def test_replace_range(self):
        self.assertEqual(self.run_edit("REPLACE 2-3\nTWO\nTHREE\nEXTRA\nEND\n"), "one\nTWO\nTHREE\nEXTRA\nfour\nfive\n")

    def test_replace_single_line(self):
        self.assertEqual(self.run_edit("REPLACE 4\nFOUR\nEND"), "one\ntwo\nthree\nFOUR\nfive\n")

    def test_delete(self):
        self.assertEqual(self.run_edit("DELETE 2-4"), "one\nfive\n")

    def test_insert_after_and_at_top(self):
        self.assertEqual(self.run_edit("INSERT_AFTER 1\nnew\nEND"), "one\nnew\ntwo\nthree\nfour\nfive\n")
        self.assertEqual(self.run_edit("INSERT_AFTER 0\ntop\nEND"), "top\none\ntwo\nthree\nfour\nfive\n")

    def test_several_edits_use_original_line_numbers(self):
        out = self.run_edit("REPLACE 1\nONE\nEND\nDELETE 3\nINSERT_AFTER 5\nsix\nEND\n")
        self.assertEqual(out, "ONE\ntwo\nfour\nfive\nsix\n")

    def test_fences_inside_the_body_are_dropped(self):
        self.assertEqual(self.run_edit("REPLACE 2\n```\nTWO\n```\nEND"), "one\nTWO\nthree\nfour\nfive\n")

    def test_out_of_range_and_overlap_are_refused(self):
        for body in ["REPLACE 9\nx\nEND", "DELETE 0", "INSERT_AFTER 9\nx\nEND", "REPLACE 2-3\nx\nEND\nREPLACE 3-4\ny\nEND"]:
            with self.assertRaises(e.EditError, msg=body):
                self.run_edit(body)

    def test_missing_file_refused(self):
        with self.assertRaisesRegex(e.EditError, "does not exist"):
            apply({}, "EDIT nope.txt\nDELETE 1\n")

    def test_edit_without_command_refused(self):
        with self.assertRaises(e.EditError):
            e.parse("EDIT f.txt\njust some words\n")

    def test_bad_paths_refused(self):
        for p in ["../x.kt", "/etc/passwd", "a b.kt"]:
            with self.assertRaises(e.EditError, msg=p):
                e.parse(f"NEWFILE: {p}\n```\nx\n```\n")


if __name__ == "__main__":
    unittest.main()
