---
name: android-release-signing-audit
description: Audit Android APK signing consistency, split APK ABI coverage, App Links assetlinks.json matching, and release manifest hygiene.
---
# Android Release and Signing Audit

Use this playbook for read-only verification before shipping an APK/AAB, updating split installs, or debugging App Link verification failures.

## 1. Signing Consistency Audit
- Extract signer SHA-256 fingerprints across base APK and every split APK using `apksigner verify --print-certs <apk>`.
- Confirm identical `packageName`, `versionCode`, and exact signer certificate set across every split in the install session.
- Flag any debug keystore (`CN=Android Debug`), mixed certificates, or missing v2/v3 signatures immediately.

## 2. Split Install Coverage Audit
- Verify the target device ABI (`ro.product.cpu.abi`), screen density, and locale splits match the selected APK set.
- Confirm the base APK is present, every required dynamic feature module is included, and no duplicate or mismatched ABI splits appear.
- Check native library packaging and uncompressed vs compressed `.so` alignment rules if upgrading `minSdk` or `targetSdk`.

## 3. App Links Association Audit
- Compare every `<intent-filter android:autoVerify="true">` host/scheme/pathPrefix in `AndroidManifest.xml` against `/.well-known/assetlinks.json`.
- Verify `package_name` equals the release `applicationId` (not debug suffix).
- Confirm `sha256_cert_fingerprints` in `assetlinks.json` contains the exact uppercase colon-separated SHA-256 from Play App Signing or the release keystore.
- Verify HTTPS serves `assetlinks.json` with `application/json`, HTTP 200, and zero redirects.

## 4. Manifest & Security Quick Check
- Confirm `android:debuggable` is false in release.
- Check every `exported="true"` Activity/Service/Receiver/Provider has an explicit reason and proper permission check.
- Verify cleartext HTTP is disabled globally or scoped strictly to local loopback dev configs.
