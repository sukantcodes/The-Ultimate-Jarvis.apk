# JARVIS WorkSpace — Final Engineering Handoff (`Jarvis-WorkSpace`)

## 1. Branch & Safety Status
- **Active branch:** `Jarvis-WorkSpace` (pushed to `origin/Jarvis-WorkSpace`)
- **`main` protection:** Untouched; zero direct pushes, zero force pushes, zero deleted branches.
- **Original JARVIS (`com.jarvis.assistant`)**: Package ID, database, preferences, and production signing configuration (`JARVIS_RELEASE_*`, `76:3F:...:D4`) remain intact.
- **Dual-App Isolation**: JARVIS WorkSpace uses package ID `ai.jarrvis`, application data `/data/data/ai.jarrvis`, local chroot path `/data/local/jarvis-workspace`, isolated bridge/hub/MCP ports (`1250/1251/8770` release, `1252/1253/8771` debug), separate backup/export paths (`Download/JARVIS-WorkSpace/backups`), and separate `WORKSPACE_RELEASE_*` signing secrets.

---

## 2. Key Architectural Deliverables Implemented

1. **Source Audit & Licensing**:
   - [`docs/ANTIGEM_SOURCE_AUDIT.md`](ANTIGEM_SOURCE_AUDIT.md)
   - [`workspace/NOTICE`](../workspace/NOTICE) and preserved upstream GPL-3.0 [`workspace/LICENSE`](../workspace/LICENSE)
   - Pinned upstream Termux submodules vendored in `workspace/termux-am` and `workspace/termux-terminal-emulator`
2. **JARVIS WorkSpace (`workspace/`, `ai.jarrvis`)**:
   - Preserved AntiGem Compose UI, themes, editor, browser, terminal, Go IDE bridge, `netcap`, MCP, skills, plugins, and agents.
   - Branded as `JARVIS WorkSpace` (`strings.xml`, `splash_wordmark.xml`, launcher icons, maintainer credit `Sukant Codes`, GPL-3.0 upstream notice, crash issue tracker pointing to `sukantcodes/The-Ultimate-Jarvis.apk`).
   - Package relocation engine (`TermuxRelocation.kt` + `termux-am-build/build.gradle.kts` + scripts) updated for 10-character package `ai.jarrvis`.
   - Added [`DependencyManager.kt`](../workspace/app/src/main/java/ai/antigem/data/local/DependencyManager.kt) + [`DependenciesScreen.kt`](../workspace/app/src/main/java/ai/antigem/ui/settings/DependenciesScreen.kt), [`WorkSpaceBackupManager.kt`](../workspace/app/src/main/java/ai/antigem/data/local/WorkSpaceBackupManager.kt) + [`WorkSpaceBackupDialog.kt`](../workspace/app/src/main/java/ai/antigem/ui/settings/WorkSpaceBackupDialog.kt) (secrets excluded by default, opt-in warning), and First-Launch Setup replay support (`FirstSetup.replay`).
   - Updated independent updater (`AppUpdateManager.kt`, `UpdateSettingsScreen.kt`, `AppUpdateDialog.kt`) for `workspace-v*` GitHub Releases + `workspace-manifest.json`.
3. **JARVIS Dual OTA & Launcher Integration (`app/`, `com.jarvis.assistant`)**:
   - [`WorkSpaceOtaModels.kt`](../app/src/main/java/com/jarvis/assistant/updates/WorkSpaceOtaModels.kt), [`WorkSpaceOtaVerifier.kt`](../app/src/main/java/com/jarvis/assistant/updates/WorkSpaceOtaVerifier.kt), [`WorkSpaceOtaInstaller.kt`](../app/src/main/java/com/jarvis/assistant/updates/WorkSpaceOtaInstaller.kt), [`WorkSpaceInstallReceiver.kt`](../app/src/main/java/com/jarvis/assistant/updates/WorkSpaceInstallReceiver.kt), [`WorkSpaceOtaManager.kt`](../app/src/main/java/com/jarvis/assistant/updates/WorkSpaceOtaManager.kt), [`WorkSpaceLauncher.kt`](../app/src/main/java/com/jarvis/assistant/updates/WorkSpaceLauncher.kt).
   - Drawer entry `JARVIS WorkSpace` (`DrawerMenu.kt`, `DrawerDeck.kt`, `MainActivity.kt`, `drawer_item_jarvis_workspace.xml`, `ic_work_jarvis_workspace.xml`).
   - Dual OTA UI & branch switcher added cleanly inside [`SoftwareUpdatesActivity.kt`](../app/src/main/java/com/jarvis/assistant/ui/settings/SoftwareUpdatesActivity.kt) and [`UpdatesFragment.kt`](../app/src/main/java/com/jarvis/assistant/ui/home/UpdatesFragment.kt) using `ThemeManager` & `?attr/theme*` attributes (zero static hex colors).
   - [`AndroidManifest.xml`](../app/src/main/AndroidManifest.xml) declares `<package android:name="ai.jarrvis" />` under `<queries>` and registers `.updates.WorkSpaceInstallReceiver`.
4. **Path-Based CI/CD & Documentation**:
   - [`.github/workflows/build.yml`](../.github/workflows/build.yml), [`.github/workflows/workspace-ci.yml`](../.github/workflows/workspace-ci.yml)
   - [`scripts/ci/affected_apps.py`](../scripts/ci/affected_apps.py) + [`scripts/ci/test_affected_apps.py`](../scripts/ci/test_affected_apps.py)
   - [`docs/DUAL_OTA_AND_CICD.md`](DUAL_OTA_AND_CICD.md) and [`docs/WORKSPACE_BUILD_AND_TEST_REPORT.md`](WORKSPACE_BUILD_AND_TEST_REPORT.md)

---

## 3. Exact Owner Actions Required Before First Production Releases

1. **Provision Dedicated WorkSpace Keystore Secrets in GitHub Settings → Secrets and variables → Actions:**
   - Generate a brand-new upload keystore for `ai.jarrvis` (do **not** reuse `JARVIS_RELEASE_*`):
     ```bash
     keytool -genkeypair -keystore workspace-release.jks -alias workspace \
       -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=JARVIS WorkSpace"
     ```
   - Set these GitHub repository secrets:
     - `WORKSPACE_RELEASE_KEYSTORE_BASE64` (`base64 -w 0 workspace-release.jks`)
     - `WORKSPACE_RELEASE_STORE_PASSWORD`
     - `WORKSPACE_RELEASE_KEY_ALIAS`
     - `WORKSPACE_RELEASE_KEY_PASSWORD`
     - `WORKSPACE_RELEASE_CERT_SHA256` (`keytool -exportcert ... | sha256sum`)

2. **Register `Jarvis-WorkSpace` in Supabase OTA Database (`public.ota_branches`):**
   - `gh workflow run ota-branch-admin.yml --ref Antigravity` returned HTTP 404 because `.github/workflows/ota-branch-admin.yml` is not yet on the default branch (`origin/main`).
   - Either apply [`supabase/migrations/20261215000000_register_jarvis_workspace_branch.sql`](../supabase/migrations/20261215000000_register_jarvis_workspace_branch.sql) to Supabase (`supabase db push`), OR once `.github/workflows/ota-branch-admin.yml` is merged to the repository default branch, run:
     ```bash
     gh workflow run ota-branch-admin.yml --ref Antigravity \
       -f branch=Jarvis-WorkSpace -f action=register \
       -f description="JARVIS WorkSpace dual-app release branch"
     ```

3. **Enable `workflow_dispatch` on `workspace-ci.yml`:**
   - GitHub Actions requires `.github/workflows/workspace-ci.yml` to exist on the default branch (`main`) before manual `workflow_dispatch` runs (`publish_release=true`) can be triggered via UI or `gh workflow run`. Push/CI verification already runs automatically on `Jarvis-WorkSpace` pushes.

4. **Test Debug Artifacts Side-by-Side on Android Device:**
   - Download `JARVIS-WorkSpace-Debug-v2.0.9-beta.7-code-168` (CI Run `49390507821`) and `Jarvis-App-Debug-Termux` (CI Run `49386828166`), install both on a test device, verify independent app drawers/data, Setup Wizard, Terminal/Linux bootstrap, Dependency Manager, Backup & Restore, and JARVIS `Software Updates` + `JARVIS WorkSpace` drawer launcher.
