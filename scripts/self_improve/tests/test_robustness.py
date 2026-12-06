import unittest

from scripts.self_improve import cli, llm


class Inner:
    def __init__(self, script):
        self.script, self.calls = list(script), []

    def complete(self, messages, *, model, temperature, max_tokens):
        self.calls.append(model)
        item = self.script.pop(0)
        if isinstance(item, Exception):
            raise item
        return item


class FallbackClientTests(unittest.TestCase):
    def call(self, client, model="a"):
        return client.complete([{"role": "user", "content": "x"}], model=model, temperature=0, max_tokens=1)

    def test_preferred_model_is_used_first(self):
        inner = Inner(["ok"])
        self.assertEqual(self.call(llm.FallbackClient(inner, ["a", "b"])), "ok")
        self.assertEqual(inner.calls, ["a"])

    def test_next_model_is_tried_when_one_fails(self):
        inner = Inner([llm.LlmError("down"), llm.LlmError("down"), "ok"])
        self.assertEqual(self.call(llm.FallbackClient(inner, ["a", "b", "c"])), "ok")
        self.assertEqual(inner.calls, ["a", "b", "c"])

    def test_all_failing_raises_the_last_error(self):
        inner = Inner([llm.LlmError("one"), llm.LlmError("two")])
        with self.assertRaisesRegex(llm.LlmError, "two"):
            self.call(llm.FallbackClient(inner, ["a", "b"]))

    def test_a_spent_budget_stops_everything_and_is_never_retried_elsewhere(self):
        inner = Inner([llm.BudgetExceeded("spent"), "never reached"])
        with self.assertRaises(llm.BudgetExceeded):
            self.call(llm.FallbackClient(inner, ["a", "b"]))
        self.assertEqual(inner.calls, ["a"])

    def test_a_model_outside_the_list_is_tried_first_then_the_list(self):
        inner = Inner([llm.LlmError("x"), "ok"])
        self.assertEqual(self.call(llm.FallbackClient(inner, ["a"]), model="z"), "ok")
        self.assertEqual(inner.calls, ["z", "a"])

    def test_duplicates_and_blanks_are_dropped(self):
        self.assertEqual(llm.FallbackClient(Inner([]), ["a", "", "a", "b"]).models, ["a", "b"])


class LenientJsonTests(unittest.TestCase):
    def test_accepts_the_usual_near_misses(self):
        cases = {
            "{'a': 1, 'b': [1, 2,],}": {"a": 1, "b": [1, 2]},
            "Sure!\n```json\n{\"a\": True, \"b\": None}\n```": {"a": True, "b": None},
            '{"a": 1, // comment\n "b": 2}': {"a": 1, "b": 2},
        }
        for text, expected in cases.items():
            self.assertEqual(llm.lenient_json_object(text), expected, text)

    def test_still_refuses_what_is_not_json(self):
        with self.assertRaises(llm.LlmError):
            llm.lenient_json_object("no braces here")
        with self.assertRaises(llm.LlmError):
            llm.lenient_json_object("{ this is : not json at all")


class TaskIntakeTests(unittest.TestCase):
    def test_a_plain_sentence_becomes_a_valid_proposal(self):
        p = cli.build_task_proposal("The weather card shows Celsius when the phone is set to Fahrenheit. See WeatherCard.kt for it.")
        self.assertTrue(p["title"].startswith("The weather card shows Celsius"))
        self.assertTrue(5 <= len(p["title"]) <= 120)
        self.assertGreaterEqual(len(p["problem"]), 20)
        self.assertGreaterEqual(len(p["plan"]), 20)
        self.assertEqual(p["files_hint"], ["WeatherCard.kt"])
        self.assertEqual(p["risk"], "low")
        self.assertTrue(p["id"].startswith("task-"))

    def test_whitespace_is_tidied_and_the_id_is_stable(self):
        a = cli.build_task_proposal("  Fix   the\n\nclock   label   spacing please  ")
        b = cli.build_task_proposal("Fix the clock label spacing please")
        self.assertEqual(a["problem"], b["problem"])
        self.assertEqual(a["id"], b["id"])

    def test_too_short_is_refused_with_advice(self):
        with self.assertRaisesRegex(ValueError, "too short"):
            cli.build_task_proposal("fix it")

    def test_long_tasks_are_capped(self):
        p = cli.build_task_proposal("word " * 2000)
        self.assertLessEqual(len(p["problem"]), 2000)
        self.assertLessEqual(len(p["title"]), 120)

    def test_the_proposal_fits_the_pipeline(self):
        from scripts.self_improve import pipeline
        parsed = pipeline.Proposal.from_json(cli.build_task_proposal("Make the greeting say good evening after six pm please"))
        self.assertTrue(parsed.title and parsed.problem and parsed.plan)

    def test_models_come_from_the_environment(self):
        import os
        old = {k: os.environ.get(k) for k in ("LLM_MODELS", "LLM_MODEL", "LLM_REVIEW_MODEL")}
        try:
            os.environ["LLM_MODELS"] = " a , b ,, c "
            os.environ.pop("LLM_REVIEW_MODEL", None)
            self.assertEqual(cli._models(), (["a", "b", "c"], "a"))
            os.environ["LLM_REVIEW_MODEL"] = "judge"
            self.assertEqual(cli._models()[1], "judge")
            os.environ.pop("LLM_MODELS"); os.environ["LLM_MODEL"] = "solo"
            self.assertEqual(cli._models()[0], ["solo"])
        finally:
            for k, v in old.items():
                if v is None:
                    os.environ.pop(k, None)
                else:
                    os.environ[k] = v


if __name__ == "__main__":
    unittest.main()
