import copy
import unittest
from pathlib import Path

import yaml

from scripts.self_improve import rules as rules_mod
from scripts.self_improve.rules import MANDATORY_DENY, RulesError, glob_to_regex, load, parse

REPO = Path(__file__).resolve().parents[3]
RULES_FILE = REPO / ".jarvis" / "rules.yml"


def real_data() -> dict:
    return yaml.safe_load(RULES_FILE.read_text(encoding="utf-8"))


def dump(data: dict) -> str:
    return yaml.safe_dump(data)


class GlobTests(unittest.TestCase):
    def test_single_star_stays_in_folder(self):
        g = glob_to_regex("app/*.kt")
        self.assertTrue(g.match("app/A.kt"))
        self.assertFalse(g.match("app/x/A.kt"))

    def test_double_star_crosses_folders(self):
        g = glob_to_regex("app/**/*.kt")
        self.assertTrue(g.match("app/A.kt"))
        self.assertTrue(g.match("app/x/y/A.kt"))
        self.assertFalse(g.match("other/A.kt"))

    def test_trailing_double_star(self):
        g = glob_to_regex(".github/**")
        self.assertTrue(g.match(".github/workflows/build.yml"))
        self.assertFalse(g.match("x/.github/workflows/build.yml"))

    def test_leading_double_star_matches_any_depth(self):
        g = glob_to_regex("**/AndroidManifest.xml")
        self.assertTrue(g.match("AndroidManifest.xml"))
        self.assertTrue(g.match("app/src/main/AndroidManifest.xml"))

    def test_special_characters_are_literal(self):
        g = glob_to_regex("a+b(1).kt")
        self.assertTrue(g.match("a+b(1).kt"))
        self.assertFalse(g.match("aab(1).kt"))


class LoadRealRulebookTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.r = load(RULES_FILE)

    def test_owner_email_is_the_one_account(self):
        self.assertEqual(self.r.owner_email, "sukantxplodeprime@gmail.com")

    def test_never_targets_main(self):
        self.assertNotIn(self.r.base_branch.lower(), {"main", "master"})

    def test_floor_is_always_denied(self):
        for protected in [
            ".github/workflows/build.yml", ".jarvis/rules.yml", "scripts/self_improve/guard.py",
            "app/build.gradle.kts", "build.gradle.kts", "gradle.properties", "app/src/main/AndroidManifest.xml",
            "app/release.jks", "keys/a.keystore", "app/google-services.json", ".env",
            "app/src/main/java/com/jarvis/assistant/selfimprove/Anything.kt",
        ]:
            self.assertIsNotNone(self.r.path_verdict(protected), protected)

    def test_normal_code_is_allowed(self):
        self.assertIsNone(self.r.path_verdict("app/src/main/java/com/jarvis/assistant/ui/chat/ChatFragment.kt"))
        self.assertIsNone(self.r.path_verdict("app/src/test/java/com/jarvis/assistant/ui/ChatTest.kt"))
        self.assertIsNone(self.r.path_verdict("app/src/main/res/values/strings.xml"))

    def test_security_critical_code_is_protected(self):
        base = "app/src/main/java/com/jarvis/assistant/"
        for rel in ["auth/AuthManager.kt", "security/SecurityManager.kt", "owner/OwnerSession.kt", "updates/OtaManager.kt",
                    "tools/ToolExecutor.kt", "tools/Permissions.kt", "util/ConfirmationPolicy.kt",
                    "automation/amazon/PurchaseGate.kt", "automation/rapido/RideGate.kt", "ui/owner/OwnerDashboardActivity.kt"]:
            self.assertIsNotNone(self.r.path_verdict(base + rel), rel)

    def test_unsafe_paths(self):
        for bad in ["", "/etc/passwd", "../x.kt", "app/../../x.kt", "app\\x.kt"]:
            self.assertEqual(self.r.path_verdict(bad), "unsafe path", bad)

    def test_unlisted_area_is_outside(self):
        self.assertEqual(self.r.path_verdict("README.md"), "outside the allowed areas")
        self.assertEqual(self.r.path_verdict("app/src/main/assets/model.bin"), "outside the allowed areas")

    def test_every_code_rule_pattern_compiles_and_has_text(self):
        self.assertGreaterEqual(len(self.r.code_rules), 8)
        for rule in self.r.code_rules:
            self.assertTrue(rule.message)


class ValidationTests(unittest.TestCase):
    def test_rejects_non_mapping(self):
        with self.assertRaises(RulesError):
            parse("- a\n- b\n")

    def test_rejects_wrong_version(self):
        d = real_data(); d["version"] = 2
        with self.assertRaises(RulesError):
            parse(dump(d))

    def test_rejects_missing_section(self):
        for key in ("owner", "git", "merge", "limits", "quality", "paths", "code_rules"):
            d = real_data(); del d[key]
            with self.assertRaises(RulesError, msg=key):
                parse(dump(d))

    def test_rejects_main_as_base_branch(self):
        for name in ("main", "Master"):
            d = real_data(); d["git"]["base_branch"] = name
            with self.assertRaises(RulesError):
                parse(dump(d))

    def test_rejects_bad_merge_mode(self):
        d = real_data(); d["merge"]["mode"] = "yolo"
        with self.assertRaises(RulesError):
            parse(dump(d))

    def test_rejects_bad_email(self):
        d = real_data(); d["owner"]["email"] = "not-an-email"
        with self.assertRaises(RulesError):
            parse(dump(d))

    def test_rejects_out_of_range_numbers_and_booleans_as_numbers(self):
        d = real_data(); d["limits"]["max_attempts"] = 99
        with self.assertRaises(RulesError):
            parse(dump(d))
        d = real_data(); d["limits"]["max_attempts"] = True
        with self.assertRaises(RulesError):
            parse(dump(d))
        d = real_data(); d["limits"]["max_changed_lines"] = "250"
        with self.assertRaises(RulesError):
            parse(dump(d))

    def test_rejects_invalid_regex(self):
        d = real_data(); d["code_rules"][0]["pattern"] = "([unclosed"
        with self.assertRaises(RulesError):
            parse(dump(d))

    def test_rejects_duplicate_rule_ids(self):
        d = real_data(); d["code_rules"].append(copy.deepcopy(d["code_rules"][0]))
        with self.assertRaises(RulesError):
            parse(dump(d))

    def test_rejects_unsafe_path_patterns(self):
        d = real_data(); d["paths"]["allow"].append("../outside/**")
        with self.assertRaises(RulesError):
            parse(dump(d))

    def test_removing_entries_from_deny_cannot_unlock_the_floor(self):
        d = real_data(); d["paths"]["deny"] = []
        d["paths"]["allow"].append(".github/**")
        r = parse(dump(d))
        self.assertIsNotNone(r.path_verdict(".github/workflows/build.yml"))
        self.assertTrue(set(MANDATORY_DENY) <= set(r.deny_globs))

    def test_missing_file_fails_closed(self):
        with self.assertRaises(RulesError):
            load(REPO / ".jarvis" / "does-not-exist.yml")

    def test_garbage_yaml_fails_closed(self):
        with self.assertRaises(RulesError):
            parse("a: [unclosed")


if __name__ == "__main__":
    unittest.main()
