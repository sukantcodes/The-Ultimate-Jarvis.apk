import unittest
from pathlib import Path

from scripts.self_improve import cli
from scripts.self_improve.rules import load

RULES = load(Path(__file__).resolve().parents[3] / ".jarvis" / "rules.yml")


class MergeDecisionTests(unittest.TestCase):
    def test_trust_ramp_forces_pull_requests_first(self):
        mode, why = cli.decide_merge(RULES, 0)
        self.assertEqual(mode, "pr")
        self.assertIn("3 more", why)
        self.assertEqual(cli.decide_merge(RULES, 2)[0], "pr")

    def test_auto_after_the_ramp(self):
        self.assertEqual(cli.decide_merge(RULES, RULES.manual_merges_first)[0], "auto")
        self.assertEqual(cli.decide_merge(RULES, 50)[0], "auto")

    def test_pr_mode_always_wins(self):
        from dataclasses import replace
        self.assertEqual(cli.decide_merge(replace(RULES, merge_mode="pr"), 999)[0], "pr")


class ParserTests(unittest.TestCase):
    def test_report_arguments_map_to_attributes(self):
        a = cli.build_parser().parse_args(["report", "--proposal-id", "x", "--status", "merged", "--pr-url", "u", "--commit-sha", "c", "--version-name", "v"])
        self.assertEqual((a.pr_url, a.commit_sha, a.version_name), ("u", "c", "v"))

    def test_unknown_status_is_refused(self):
        a = cli.build_parser().parse_args(["report", "--proposal-id", "x", "--status", "hacked"])
        self.assertEqual(cli.cmd_report(a), cli.EXIT_STOP)

    def test_check_rules_command(self):
        self.assertEqual(cli.main(["check-rules", "--rules", str(Path(__file__).resolve().parents[3] / ".jarvis" / "rules.yml")]), 0)
        self.assertEqual(cli.main(["check-rules", "--rules", "/nonexistent.yml"]), cli.EXIT_STOP)


if __name__ == "__main__":
    unittest.main()
