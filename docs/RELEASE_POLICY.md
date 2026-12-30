# DOOM Android — Permanent Release, Signing, Versioning & OTA Policy

This document is the authoritative release contract for `sonjinwoo10s-hash/DOOM-Android` (`com.aistudio.doctordoom.xvrktm`).

> **Mandatory Rule:**
> "Every production application update MUST increment versionCode, update versionName, update the release ledger, create a unique matching Git tag, pass production signing verification, publish a GitHub Release containing DOOM-Android.apk, and remain compatible with the in-app OTA updater."

## 1. Authoritative Pipeline Architecture

Two GitHub Actions workflows govern CI and production releases with minimal permissions:

1. **`.github/workflows/android-ci.yml` (`Android CI / CD`)** — `permissions: contents: read`
   - Runs on `push` / `pull_request` to `main` and manual dispatch.
   - Runs Python release-gate unit tests, `release_manager.py validate-ledger`, dry-run version allocation, Android unit tests (`:app:testDebugUnitTest`), Android lint (`:app:lintDebug`), debug APK build, and release APK build (production-signed only if all 4 keystore secrets exist; otherwise unsigned build-verification only).
   - Never prints or leaks secret values, never uses `secrets` directly inside `if:` expressions, and never publishes releases.
2. **`.github/workflows/android-release.yml` (`Android Production Release`)** — workflow `permissions: contents: read`, `publish-release` job `permissions: contents: write`
   - Automatically triggers via `workflow_run` when `Android CI / CD` succeeds on a `push` to `main` (plus optional `workflow_dispatch` with `patch` / `minor` / `major`).
   - Serialized by concurrency group `doom-android-production-release` (`cancel-in-progress: false`).
   - Guard job (`release-guard`) prevents loops on `chore(release):` commits, `[skip ci]` commits, and commits already tagged with `v*`.
   - `publish-release` job validates all secrets and trusted fingerprint, verifies the decoded production keystore via `keytool` before Gradle runs, validates the ledger, allocates the next version, runs all unit tests and lint, builds the signed release APK, enforces `apksigner`/`aapt2`/ABI gates, verifies previous-release update compatibility, stages **one single file (`DOOM-Android.apk`)**, runs `recheck-before-publish`, commits the ledger/README update onto `origin/main` while pushing an annotated Git tag `vMAJOR.MINOR.PATCH` on the exact verified build commit, publishes the GitHub Release, and verifies the live asset & direct download URL.

## 2. Required GitHub Repository Secrets & Variables

Configure under **GitHub Repository → Settings → Secrets and variables → Actions**:

| Name | Type | Purpose |
| --- | --- | --- |
| `ANDROID_KEYSTORE_BASE64` | **Secret** | Base64-encoded production signing keystore (`.jks` / `.keystore`). Never commit to Git. |
| `ANDROID_KEYSTORE_PASSWORD` | **Secret** | Password protecting the production keystore. |
| `ANDROID_KEY_ALIAS` | **Secret** | Alias of the production signing key inside the keystore. |
| `ANDROID_KEY_PASSWORD` | **Secret** | Password protecting the production signing key alias. |
| `ANDROID_SIGNING_CERT_SHA256` | **Secret** *(preferred)* or **Variable** | Independently established 64-hex SHA-256 certificate fingerprint of the official production signing key. Must **never** equal the debug certificate (`4b4ce20ab20cd1f954073fa4700c4ea1bc7989f5c7c2cd6ffdfb01dc1489e592`). |

- Always verify `ANDROID_SIGNING_CERT_SHA256` matches the output of `keytool -list -v` on the **official backed-up production keystore**—never derive or overwrite it from an arbitrary APK build.
- **Fingerprint-Bootstrap Diagnostic (Fails Closed):** If all four keystore secrets are present but `ANDROID_SIGNING_CERT_SHA256` is unset, the production workflow decodes the keystore into a private temporary file, inspects the certificate associated with the configured alias via `keytool`, and writes a clearly labelled `CANDIDATE TRUSTED PRODUCTION CERTIFICATE SHA-256` to `$GITHUB_STEP_SUMMARY`. The workflow unconditionally halts (`exit 1`) without creating a tag, ledger entry, or release until the owner manually reviews and configures the value in GitHub Settings.
- Missing secrets or malformed/debug fingerprints fail fast at step **`Validate Production Signing & Fingerprint Secrets`** naming only the missing key(s), never secret values.

## 3. Permanent Versioning, Tagging & Ledger Policy

- **`versionCode`**: Strictly monotonically increasing positive integer. Never reused or reset, even if a GitHub Release is later deleted.
- **`versionName`**: Strict Semantic Versioning `MAJOR.MINOR.PATCH` (default bump: `patch`).
- **Git Tag**: Unique annotated tag `vMAJOR.MINOR.PATCH` pointing to the exact verified commit SHA that produced the APK. Existing tags and releases are **never** overwritten or force-pushed.
- **Ledger (`release/version-ledger.json`)**:
  - Every published release appends one immutable entry containing:
    `versionName`, `versionCode`, `releaseType`, `commitSha`, `gitTag`, `applicationId`, `minSdk`, `targetSdk`, `signingCertSha256`, `apkSha256`, `apkSizeBytes`, `abis`, `publishedAtUtc`.
  - `maxHistoricalVersionCode` and `highestVersionName` advance monotonically.
  - Validated in CI and Release via `python3 scripts/release/release_manager.py validate-ledger --ledger release/version-ledger.json`.
  - Failed builds never mutate or push `release/version-ledger.json`.
- **Signing Identity Continuity**: Every ledger entry must share the same production `signingCertSha256`. Any rotation/mismatch halts publishing immediately so existing Android installs can always upgrade in place without data loss.

## 4. APK-Only Distribution Contract

- Every official GitHub Release **must** be published (not `draft`, not `prerelease`) and marked `latest`.
- Uploaded release assets must contain **exactly ONE file**: **`DOOM-Android.apk`**.
- Forbidden release assets: `.zip`, `.tar`, `.gz`, `.aab`, `.map`, `.jks`, `.keystore`, `.p12`, debug/unsigned APKs, checksum sidecars, duplicate APKs, or renamed APKs.
- Stable direct download URL:
  `https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/latest/download/DOOM-Android.apk`
- Machine-readable release notes must include:
  `Application ID`, `Git Tag`, `Version Name`, `Version Code`, `Release Date (UTC)`, `Build Commit`, `minSdk / targetSdk`, `Packaged ABIs`, `Signing Cert SHA-256`, `APK File Size`, `APK SHA-256`, and `Update Compatibility Install Test`.

## 5. In-App OTA Updater Compatibility Contract

`app/src/main/java/com/example/update/` consumes `https://api.github.com/repos/sonjinwoo10s-hash/DOOM-Android/releases/latest` and enforces:

1. Accept only published stable releases (`draft == false`, `prerelease == false`).
2. Require strict `vMAJOR.MINOR.PATCH` `tag_name` matching release body metadata (`Git Tag`, `Version Name`).
3. Require **exactly one** APK asset named **`DOOM-Android.apk`**; reject missing, duplicated, debug, unsigned, or unexpected APK/archive/keystore assets.
4. Require positive authoritative `versionCode` and `APK SHA-256` checksum.
5. Reject downgrades and equal `versionCode` builds.
6. Allow only HTTPS URLs under `https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/` (and approved GitHub CDN redirect hosts); block GitHub Actions artifact URLs.
7. Verify exact downloaded byte size and SHA-256 checksum; discard partial/tampered files immediately.
8. Verify APK package name matches `com.aistudio.doctordoom.xvrktm`, archive `versionCode > installedVersionCode`, single consistent non-debug signing certificate, and exact match against independently configured `BuildConfig.TRUSTED_PRODUCTION_CERT_SHA256` (fail closed if misconfigured).
9. Install exclusively via Android Package Installer (`FileProvider` URI + user confirmation) preserving app data and signing continuity, then confirm installed `versionCode` post-install.

## 6. Recommended GitHub Branch & Tag Protection

- Protect `main`: require status check **`Build, Lint & Test Android App`**, disallow force-pushes and branch deletion.
- Protect tags matching `v*`: block tag deletion and force-updates (GitHub Repository Rulesets → Tag rules).
- Do not enable automatic `workflow_dispatch` bypasses around signing verification.

## 7. Failure Recovery (Without Reusing `versionCode`)

- If a release fails **before** `Record Permanent Version Ledger, Update README & Push Annotated Tag`: fix the root cause (e.g., missing secret, lint/test error) and re-run on `main`. No tag or ledger entry was consumed.
- If a release fails **after** pushing the tag & ledger entry but **before** publishing the GitHub Release asset:
  1. Do **not** delete the tag or lower `maxHistoricalVersionCode`.
  2. Never upload a different APK under the old tag.
  3. Trigger a fresh `patch` release so a new strictly higher `versionCode`, `versionName`, and annotated tag are allocated cleanly.
- If `Validate Production Signing & Fingerprint Secrets` fails: check which secret name(s) are listed in the job log, verify them under repository **Settings → Secrets and variables → Actions**, and re-run the workflow.

## 8. Pre-Release & Post-Release Verification Checklist

- `python3 -m unittest discover -s scripts/release -p "test_*.py" -v` passes.
- `python3 scripts/release/release_manager.py validate-ledger --ledger release/version-ledger.json` passes.
- `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --no-daemon` passes (`0` lint errors).
- Production release workflow succeeds end-to-end with verified `keytool` + `apksigner` + `aapt2` + ABI checks.
- `GET https://api.github.com/repos/sonjinwoo10s-hash/DOOM-Android/releases/latest` returns HTTP `200`, `draft: false`, `prerelease: false`, and exactly 1 asset (`DOOM-Android.apk`).
- `HEAD`/range `GET https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/latest/download/DOOM-Android.apk` returns HTTP `200` or `206`.
