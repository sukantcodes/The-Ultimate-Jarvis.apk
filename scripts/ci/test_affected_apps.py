import os
import tempfile
import unittest

from affected_apps import classify_paths, main


class AffectedAppsClassifierTest(unittest.TestCase):
    def test_scenario_a_workspace_only_skips_jarvis(self):
        result = classify_paths([
            "workspace/app/src/main/java/ai/antigem/MainActivity.kt",
            "workspace/version.json",
            "workspace/agy_ide_bridge/pkg/handlers/git.go",
            ".github/workflows/workspace-ci.yml",
        ])
        self.assertFalse(result.jarvis)
        self.assertTrue(result.workspace)

    def test_scenario_b_jarvis_only_skips_workspace(self):
        result = classify_paths([
            "app/src/main/java/com/jarvis/assistant/updates/OtaManager.kt",
            "app/build.gradle.kts",
            "scripts/ota/compute_version.py",
            ".github/workflows/build.yml",
        ])
        self.assertTrue(result.jarvis)
        self.assertFalse(result.workspace)

    def test_scenario_c_both_changed_triggers_both(self):
        result = classify_paths([
            "app/src/main/java/com/jarvis/assistant/ui/settings/SoftwareUpdatesActivity.kt",
            "workspace/app/src/main/java/ai/antigem/data/updater/AppUpdateManager.kt",
        ])
        self.assertTrue(result.jarvis)
        self.assertTrue(result.workspace)

    def test_scenario_d_shared_ci_infrastructure_triggers_both(self):
        result = classify_paths([
            "scripts/ci/affected_apps.py",
        ])
        self.assertTrue(result.jarvis)
        self.assertTrue(result.workspace)
        self.assertEqual(["scripts/ci/affected_apps.py"], result.shared_paths)

    def test_root_docs_only_triggers_neither(self):
        result = classify_paths([
            "README.md",
            "docs/DUAL_OTA_AND_CICD.md",
            ".gitignore",
        ])
        self.assertFalse(result.jarvis)
        self.assertFalse(result.workspace)
        self.assertEqual(3, len(result.ignored_paths))

    def test_workspace_packaged_docs_still_trigger_workspace(self):
        result = classify_paths([
            "workspace/extension_docs/api.md",
            "workspace/CHANGELOG.md",
        ])
        self.assertFalse(result.jarvis)
        self.assertTrue(result.workspace)

    def test_mixed_workspace_and_root_docs_still_skips_jarvis(self):
        result = classify_paths([
            "workspace/app/src/main/res/values/strings.xml",
            "docs/FINAL_HANDOFF.md",
        ])
        self.assertFalse(result.jarvis)
        self.assertTrue(result.workspace)

    def test_cli_writes_github_output_booleans(self):
        with tempfile.TemporaryDirectory() as tmp:
            files_list = os.path.join(tmp, "changed.txt")
            gh_out = os.path.join(tmp, "gh_out.txt")
            with open(files_list, "w", encoding="utf-8") as f:
                f.write("workspace/netcap/release.json\n")
            rc = main(["--files-from", files_list, "--github-output", gh_out])
            self.assertEqual(0, rc)
            with open(gh_out, encoding="utf-8") as f:
                content = f.read()
            self.assertIn("jarvis=false\n", content)
            self.assertIn("workspace=true\n", content)
            self.assertIn("workspace_supabase=false\n", content)

    def test_workspace_supabase_only_skips_jarvis_and_apk_rebuild(self):
        result = classify_paths([
            "workspace-supabase/migrations/20261215100000_workspace_ota_schema.sql",
            "workspace-supabase/functions/workspace-ota-updates/index.ts",
        ])
        self.assertFalse(result.jarvis)
        self.assertFalse(result.workspace)
        self.assertTrue(result.workspace_supabase)


if __name__ == "__main__":
    unittest.main()
