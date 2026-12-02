import io
import json
import unittest
import urllib.error

from scripts.self_improve import llm


class FakeResp:
    def __init__(self, body):
        self._b = body if isinstance(body, bytes) else json.dumps(body).encode()
    def read(self): return self._b
    def __enter__(self): return self
    def __exit__(self, *a): return False


def ok(text): return FakeResp({"choices": [{"message": {"content": text}}]})
def http(code): return urllib.error.HTTPError("https://x", code, "err", {}, io.BytesIO(b"{}"))
MSG = [{"role": "user", "content": "hi"}]


def client(script, budget=None, key="sk-secret"):
    calls = []
    def opener(req, timeout):
        calls.append(req)
        item = script.pop(0)
        if isinstance(item, BaseException): raise item
        return item
    c = llm.OpenAiCompatClient("https://api.example.com/v1", key, 5, budget or llm.Budget(5, 10_000), sleep=lambda s: None, opener=opener)
    return c, calls


class ClientTests(unittest.TestCase):
    def test_success_and_headers(self):
        c, calls = client([ok("hello")])
        self.assertEqual(c.complete(MSG, model="m", temperature=0, max_tokens=10), "hello")
        self.assertEqual(calls[0].full_url, "https://api.example.com/v1/chat/completions")
        self.assertEqual(calls[0].get_header("Authorization"), "Bearer sk-secret")

    def test_strips_think_blocks(self):
        c, _ = client([ok("<think>hidden</think>\nanswer")])
        self.assertEqual(c.complete(MSG, model="m", temperature=0, max_tokens=10), "answer")

    def test_retries_transient_then_succeeds(self):
        c, calls = client([http(429), urllib.error.URLError("x"), ok("fine")])
        self.assertEqual(c.complete(MSG, model="m", temperature=0, max_tokens=10), "fine")
        self.assertEqual(len(calls), 3)

    def test_gives_up_after_three_and_never_leaks_key(self):
        c, _ = client([http(503), http(503), http(503)])
        with self.assertRaises(llm.LlmError) as cm:
            c.complete(MSG, model="m", temperature=0, max_tokens=10)
        self.assertNotIn("sk-secret", str(cm.exception))

    def test_client_error_is_not_retried(self):
        c, calls = client([http(401), ok("x")])
        with self.assertRaises(llm.LlmError):
            c.complete(MSG, model="m", temperature=0, max_tokens=10)
        self.assertEqual(len(calls), 1)

    def test_bad_shapes_are_retried_then_fail(self):
        c, _ = client([FakeResp({"nope": 1}), FakeResp(b"not json"), ok("   ")])
        with self.assertRaises(llm.LlmError):
            c.complete(MSG, model="m", temperature=0, max_tokens=10)

    def test_budget_counts_calls_and_chars(self):
        c, _ = client([ok("a"), ok("b"), ok("c")], llm.Budget(2, 10_000))
        c.complete(MSG, model="m", temperature=0, max_tokens=1)
        c.complete(MSG, model="m", temperature=0, max_tokens=1)
        with self.assertRaises(llm.BudgetExceeded):
            c.complete(MSG, model="m", temperature=0, max_tokens=1)
        c2, _ = client([ok("a")], llm.Budget(5, 5))
        with self.assertRaises(llm.BudgetExceeded):
            c2.complete([{"role": "user", "content": "too long for it"}], model="m", temperature=0, max_tokens=1)

    def test_requires_key_and_https(self):
        with self.assertRaises(llm.LlmError):
            llm.OpenAiCompatClient("https://x", "  ", 5, llm.Budget(1, 1))
        with self.assertRaises(llm.LlmError):
            llm.chat_url("http://insecure.example.com")

    def test_url_forms(self):
        self.assertEqual(llm.chat_url("https://a.com/"), "https://a.com/chat/completions")
        self.assertEqual(llm.chat_url("https://a.com/v1/chat/completions"), "https://a.com/v1/chat/completions")


class JsonTests(unittest.TestCase):
    def test_extracts_from_prose_and_fences(self):
        self.assertEqual(llm.extract_json_object('Sure ```json\n{"a": {"b": "}"}}\n``` bye'), {"a": {"b": "}"}})

    def test_skips_broken_first_object(self):
        self.assertEqual(llm.extract_json_object('{bad} then {"ok": 1}'), {"ok": 1})

    def test_no_object(self):
        with self.assertRaises(llm.LlmError):
            llm.extract_json_object("no json at all")


if __name__ == "__main__":
    unittest.main()
