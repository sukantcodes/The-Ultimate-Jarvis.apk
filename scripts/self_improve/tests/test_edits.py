import tempfile
import unittest
from pathlib import Path

from scripts.self_improve import edits


def block(path, search, repl):
    return f"FILE: {path}\n<<<<<<< SEARCH\n{search}\n=======\n{repl}\n>>>>>>> REPLACE\n"


class ParseTests(unittest.TestCase):
    def test_parses_replace_and_newfile_ignoring_chatter_and_fences(self):
        reply = ("Sure, here you go:\n```\n" + block("a/A.kt", "old", "new") +
                 "```\nNEWFILE: a/BTest.kt\n<<<<<<< CONTENT\nclass BTest\n>>>>>>> END\nDone.")
        r, n = edits.parse(reply)
        self.assertEqual(r, edits.Replace("a/A.kt", "old", "new"))
        self.assertEqual(n, edits.NewFile("a/BTest.kt", "class BTest\n"))

    def test_multiline_blocks_keep_indentation(self):
        (r,) = edits.parse(block("A.kt", "    if (x) {\n        y()\n    }", "    if (x) {\n        z()\n    }"))
        self.assertEqual(r.search, "    if (x) {\n        y()\n    }")

    def test_crlf_reply(self):
        (r,) = edits.parse(block("A.kt", "a", "b").replace("\n", "\r\n"))
        self.assertEqual((r.search, r.replace), ("a", "b"))

    def test_errors(self):
        for bad in ["nothing here",
                    "FILE: A.kt\nno marker\n",
                    "FILE: A.kt\n<<<<<<< SEARCH\nx\n",
                    "FILE: A.kt\n<<<<<<< SEARCH\nx\n=======\ny\n",
                    "FILE: A.kt\n<<<<<<< SEARCH\n\n=======\ny\n>>>>>>> REPLACE\n",
                    "NEWFILE: A.kt\n<<<<<<< CONTENT\n>>>>>>> END\n",
                    "NEWFILE: A.kt\n<<<<<<< CONTENT\nx\n"]:
            with self.assertRaises(edits.EditError, msg=bad):
                edits.parse(bad)

    def test_empty_replacement_is_allowed_for_deleting_lines(self):
        (r,) = edits.parse("FILE: A.kt\n<<<<<<< SEARCH\nx\n=======\n>>>>>>> REPLACE\n")
        self.assertEqual(r.replace, "")


class ApplyTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        (self.root / "A.kt").write_text("one\ntwo\nthree\ntwo2\n")

    def tearDown(self):
        self.tmp.cleanup()

    def test_replace_once(self):
        before, after = edits.apply_in_memory(self.root, [edits.Replace("A.kt", "three", "THREE")])
        self.assertEqual(after["A.kt"], "one\ntwo\nTHREE\ntwo2\n")
        self.assertEqual(before["A.kt"], "one\ntwo\nthree\ntwo2\n")

    def test_not_found(self):
        with self.assertRaisesRegex(edits.EditError, "not found"):
            edits.apply_in_memory(self.root, [edits.Replace("A.kt", "zzz", "y")])

    def test_ambiguous(self):
        with self.assertRaisesRegex(edits.EditError, "matches 2"):
            edits.apply_in_memory(self.root, [edits.Replace("A.kt", "two", "y")])

    def test_missing_file_and_existing_newfile(self):
        with self.assertRaisesRegex(edits.EditError, "does not exist"):
            edits.apply_in_memory(self.root, [edits.Replace("B.kt", "a", "b")])
        with self.assertRaisesRegex(edits.EditError, "already exists"):
            edits.apply_in_memory(self.root, [edits.NewFile("A.kt", "x\n")])

    def test_sequential_edits_in_one_file_see_each_other(self):
        _, after = edits.apply_in_memory(self.root, [edits.Replace("A.kt", "one", "1"), edits.Replace("A.kt", "1\ntwo\n", "1\n2\n")])
        self.assertTrue(after["A.kt"].startswith("1\n2\n"))

    def test_nothing_written_by_apply_in_memory(self):
        edits.apply_in_memory(self.root, [edits.Replace("A.kt", "one", "1"), edits.NewFile("N.kt", "x\n")])
        self.assertEqual((self.root / "A.kt").read_text(), "one\ntwo\nthree\ntwo2\n")
        self.assertFalse((self.root / "N.kt").exists())

    def test_write_preserves_crlf(self):
        (self.root / "W.kt").write_bytes(b"a\r\nb\r\n")
        before, after = edits.apply_in_memory(self.root, [edits.Replace("W.kt", "b", "c")])
        edits.write_files(self.root, before, after)
        self.assertEqual((self.root / "W.kt").read_bytes(), b"a\r\nc\r\n")

    def test_write_creates_folders_and_skips_unchanged(self):
        before, after = edits.apply_in_memory(self.root, [edits.NewFile("d/e/N.kt", "x\n")])
        self.assertEqual(edits.write_files(self.root, before, after), ["d/e/N.kt"])
        self.assertEqual(edits.write_files(self.root, after, after), [])


if __name__ == "__main__":
    unittest.main()
