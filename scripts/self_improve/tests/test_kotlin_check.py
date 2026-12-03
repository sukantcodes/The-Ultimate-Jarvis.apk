import unittest

from scripts.self_improve import kotlin_check as k


class KotlinTests(unittest.TestCase):
    def ok(self, text):
        self.assertEqual(k.kotlin_problems(text), [], text)

    def bad(self, text, fragment):
        joined = " | ".join(k.kotlin_problems(text))
        self.assertIn(fragment, joined, text)

    def test_valid_code(self):
        self.ok('fun a(x: Int): Int {\n    return if (x > 0) { x } else { -x }\n}\n')
        self.ok('val s = "brace { in string ) ["\nval c = \'{\'\n')
        self.ok('val t = "a ${b.map { "x}" }} c"\n')
        self.ok('val r = """ raw { " " ( """\n')
        self.ok('// comment { (\n/* block { ( */ fun f() {}\n/* a /* nested { */ b */\n')
        self.ok("val q = '\\''\nval u = '\\u0041'\n")

    def test_unclosed_brace_paren_bracket(self):
        self.bad("fun a() {\n", "'{' opened on line 1")
        self.bad("val x = f(1, 2\n", "'(' opened")
        self.bad("val a = [1\n", "'[' opened")

    def test_unexpected_closer_and_mismatch(self):
        self.bad("fun a() }\n", "unexpected '}'")
        self.bad("val x = (1]\n", "unexpected ']'")

    def test_unclosed_string_comment_raw(self):
        self.bad('val s = "abc\nval t = 1\n', "string opened on line 1")
        self.bad("/* never closed\nfun a() {}\n", "comment opened")
        self.bad('val s = """abc\n', "raw string opened")

    def test_markdown_fence_and_nul(self):
        self.bad("fun a() {}\n```\n", "markdown code fence")
        self.bad("fun a() {}\x00", "NUL")

    def test_line_numbers(self):
        self.bad("a\nb\nfun x() {\n", "line 3")


class XmlTests(unittest.TestCase):
    def test_xml(self):
        self.assertEqual(k.xml_problems("<a><b/></a>"), [])
        self.assertTrue(k.xml_problems("<a><b></a>"))

    def test_dispatch(self):
        self.assertTrue(k.file_problems("x.kt", "fun a() {"))
        self.assertTrue(k.file_problems("x.xml", "<a>"))
        self.assertEqual(k.file_problems("x.txt", "{"), [])


if __name__ == "__main__":
    unittest.main()
