# AGENTS.md — DOOM Android Permanent Instructions

> **Mandatory Release Rule:**
> "Every production application update MUST increment versionCode, update versionName, update the release ledger, create a unique matching Git tag, pass production signing verification, publish a GitHub Release containing DOOM-Android.apk, and remain compatible with the in-app OTA updater."

See [`docs/RELEASE_POLICY.md`](docs/RELEASE_POLICY.md) for the full contract. Every future AI coding agent, engineer, and automation task MUST obey these rules:

1. **Never publish unsigned or debug-signed APKs.** Debug signing (`debug.keystore`, fingerprint `4b4ce20ab20cd1f954073fa4700c4ea1bc7989f5c7c2cd6ffdfb01dc1489e592`) is strictly for local development and CI verification only.
2. **Never generate, rotate, replace, print, or expose signing keystores, passwords, or secrets.** Always use the existing GitHub Actions secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`) and independently configured `ANDROID_SIGNING_CERT_SHA256`.
3. **Never trust a fingerprint derived from the APK being verified**, and never weaken `apksigner`, `keytool`, `aapt2`, ABI, or in-app `UpdateSignatureVerifier` checks.
4. **Never reuse, decrement, or overwrite `versionCode`, `versionName`, `gitTag`, or published GitHub Releases.** Maintain `release/version-ledger.json` strictly monotonic via `scripts/release/release_manager.py`.
5. **Never upload extra release assets.** Official GitHub Releases MUST contain **exactly ONE file: `DOOM-Android.apk`** (no ZIP/TAR/AAB/mapping/checksum sidecars or renamed/duplicate APKs). Keep release notes machine-readable with `Application ID`, `Git Tag`, `Version Name`, `Version Code`, `Release Date (UTC)`, `Build Commit`, `Signing Cert SHA-256`, and `APK SHA-256`.
6. **Never use direct `secrets.*` references inside GitHub Actions `if:` expressions.** Always map checks through `env:` into shell steps and expose non-secret boolean outputs.
7. **Never break the in-app OTA updater (`app/src/main/java/com/example/update/`).** Maintain strict `vMAJOR.MINOR.PATCH` tag checks, single canonical `DOOM-Android.apk` validation, HTTPS-only official-domain downloads, exact size + SHA-256 checks, package/version/signature verification, and Android Package Installer upgrade continuity.
8. **Never claim a release or live download succeeded without verifying it.** Do not modify `debug.keystore`, `debug.keystore.base64`, or signing configs in `app/build.gradle.kts`.
9. **Always keep verification honest and complete:** run `python3 -m unittest discover -s scripts/release -p "test_*.py" -v`, `python3 scripts/release/release_manager.py validate-ledger --ledger release/version-ledger.json`, and `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --no-daemon` when changing release, workflow, or OTA code.
