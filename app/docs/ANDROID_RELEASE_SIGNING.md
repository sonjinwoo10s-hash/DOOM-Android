# DOOM Android — Release Versioning, Signing Continuity & Update Verification Guide

This document defines the permanent release engineering system for **DOOM Android**:

- **Application ID:** `com.aistudio.doctordoom.xvrktm`
- **Namespace:** `com.example`
- **SDK Range:** `minSdk = 24` / `targetSdk = 36`
- **Permanent Ledger:** `release/version-ledger.json`
- **Release Gate Script:** `scripts/release/release_manager.py`

---

## 1. Three Distinct Build Artifacts (Never Conflated)

| Artifact | Command | Output File | Signing Identity | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **Local Debug APK** | `./gradlew :app:assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk` | `debug.keystore` (`CN=Android Debug`) | Local development & emulator/device debugging |
| **Local Unsigned Release APK** | `./gradlew :app:assembleRelease` *(no prod secrets)* | `app/build/outputs/apk/release/app-release-unsigned.apk` | **Unsigned** (`signingConfig = null`) | Local release compilation check; cannot install on Android without explicit signing |
| **Official Production Release APK** | `.github/workflows/android-release.yml` *(or with all 4 prod secrets + `DOOM_REQUIRE_PRODUCTION_SIGNING=true`)* | `app/build/outputs/apk/release/app-release.apk` | Established production keystore (`ANDROID_SIGNING_CERT_SHA256`) | End-user production updates (`versionCode` strictly monotonic) |

> [!CAUTION]
> Production release builds (`DOOM_REQUIRE_PRODUCTION_SIGNING=true`) **never** fall back to `debug.keystore`, **never** auto-generate a replacement keystore, and **never** accept a debug-signed or mismatched certificate. A local debug APK cannot masquerade as an official production update.

---

## 2. Establishing `ANDROID_SIGNING_CERT_SHA256` Securely

Before publishing a production release, configure the expected certificate fingerprint in **GitHub Actions > Settings > Secrets and variables > Actions** (never guessed or learned from an unverified APK):

1. Extract the exact SHA-256 certificate fingerprint from your **existing official production keystore** (or an already-verified official production APK):
   ```bash
   # Option A — From your production keystore file (kept strictly outside the repository):
   keytool -list -v -keystore /path/to/doom-release.keystore -alias doom_release_key | grep -E "SHA256:"

   # Option B — From an already-trusted production APK:
   apksigner verify --verbose --print-certs /path/to/trusted-production.apk | grep "certificate SHA-256 digest"
   ```
2. Strip colons (`:`) or provide the standard hex digest in GitHub Actions as secret/variable **`ANDROID_SIGNING_CERT_SHA256`**.
3. If `ANDROID_SIGNING_CERT_SHA256` does not yet exist (for example, before the maintainer has created and registered the initial production keystore), the release workflow intentionally **blocks publication** until the maintainer provisions all five required items.

### Required GitHub Secrets / Variables
- `ANDROID_KEYSTORE_BASE64`: Base64-encoded production `.keystore` / `.jks`
- `ANDROID_KEYSTORE_PASSWORD`: Keystore password
- `ANDROID_KEY_ALIAS`: Production signing key alias
- `ANDROID_KEY_PASSWORD`: Key password
- `ANDROID_SIGNING_CERT_SHA256`: Trusted 64-hex SHA-256 fingerprint of the established production signing certificate

Never commit keystores, passwords, or private keys into the repository, and never echo secret values in workflow logs.

---

## 3. Automatic Semantic Versioning & Permanent Ledger

The workflow `.github/workflows/android-release.yml` accepts manual `workflow_dispatch` with `release_type` (`patch` default, `minor`, or `major`):
- `PATCH`: `1.0.0` -> `1.0.1`
- `MINOR`: `1.0.1` -> `1.1.0`
- `MAJOR`: `1.1.0` -> `2.0.0`

Before allocating a release version:
1. `scripts/release/release_manager.py allocate` reads `release/version-ledger.json`, local/remote Git tags, and published GitHub Releases.
2. Any mismatch between GitHub Releases/tags and `release/version-ledger.json` halts the release for manual reconciliation.
3. Deleted GitHub Releases or tags never reset `maxHistoricalVersionCode` in `release/version-ledger.json`; the next `versionCode` is always `maxHistoricalVersionCode + 1`.
4. An exclusive workflow `concurrency` group (`cancel-in-progress: false`) plus `recheck-before-publish` prevents concurrent release collisions.

---

## 4. Mandatory Release Gates Before Publication

A release cannot be tagged or published unless ALL gates succeed against the built APK:
1. Unit tests (`./gradlew :app:testDebugUnitTest`) and release gate unit tests (`python3 -m unittest`).
2. Android lint (`./gradlew :app:lintDebug`).
3. Production release build (`DOOM_REQUIRE_PRODUCTION_SIGNING=true`).
4. `apksigner verify --verbose --print-certs` succeeds, certificate is not the debug certificate, and `NEW_APK_CERT_SHA256 == ANDROID_SIGNING_CERT_SHA256`.
5. `aapt2 dump badging` confirms `applicationId == com.aistudio.doctordoom.xvrktm`, `minSdk == 24`, `targetSdk == 36`, exact allocated `versionName`, and `NEW_VERSION_CODE > MAX_PREVIOUSLY_PUBLISHED_VERSION_CODE`.
6. ZIP inspection confirms required native ABIs (`arm64-v8a`, `x86_64`).
7. Update compatibility gate verifies identical package & certificate against the previous published APK and performs `adb install -r` without uninstalling when an Android target is attached (reporting `BLOCKED` rather than a false `PASS` when no previous APK or live device is present).
8. Annotated tag `vMAJOR.MINOR.PATCH` is created at the exact build commit without `--force`, `release/version-ledger.json` is appended and pushed, and `SHA256SUMS.txt` + `release-metadata.json` + `DOOM-Android-release.apk` are uploaded to GitHub Releases.

---

## 5. CI vs Production Release Trigger Policy

- **`android-ci.yml` (Continuous Integration):** Runs automatically on every `push` and `pull_request` targeting `main`, executing unit tests, Android lint, Debug APK build, and Release APK build verification. It never publishes end-user GitHub Releases or mutates `release/version-ledger.json`.
- **`android-release.yml` (Official Production Publisher):** Triggered explicitly via `workflow_dispatch` (`patch` default, `minor`, `major`) on `main` (optionally gated by GitHub Environment reviewer approval) so only maintainer-approved builds increment `versionCode`, push an annotated SemVer tag, and publish `DOOM-Android-release.apk` for in-app OTA updates.
