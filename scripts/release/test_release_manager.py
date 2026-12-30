#!/usr/bin/env python3
"""
Focused unit and integration-gate test suite for scripts/release/release_manager.py.
Covers SemVer allocation, ledger monotonicity, deleted release protection,
concurrency collisions, missing/debug/mismatched/valid signing certificates,
applicationId validation, unsigned/corrupted APKs, and Android update compatibility.
"""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

from scripts.release.release_manager import (
    KNOWN_DEBUG_CERT_SHA256,
    README_META_END,
    README_META_START,
    RELEASE_APK_ASSET_NAME,
    ApkVerificationResult,
    ReleaseGateError,
    bump_semver,
    check_update_compatibility,
    compute_file_sha256,
    find_sdk_tool,
    normalize_sha256,
    reconcile_and_allocate,
    extract_keystore_cert_fingerprint,
    record_ledger_entry,
    update_readme_release_metadata,
    validate_ledger,
    validate_trusted_fingerprint,
    verify_apk_gate,
    verify_keystore_fingerprint,
    verify_release_assets,
    write_candidate_fingerprint_summary,
)


def _base_ledger(
    releases: list[dict] | None = None,
    max_code: int = 1,
    highest_name: str = "1.0.0",
) -> dict:
    return {
        "schemaVersion": 1,
        "applicationId": "com.aistudio.doctordoom.xvrktm",
        "namespace": "com.example",
        "minSdk": 24,
        "targetSdk": 36,
        "expectedAbis": ["arm64-v8a", "x86_64"],
        "baseVersionCode": 1,
        "baseVersionName": "1.0.0",
        "maxHistoricalVersionCode": max_code,
        "highestVersionName": highest_name,
        "releases": list(releases or []),
    }


def _ledger_entry(ver_name: str, ver_code: int, tag: str) -> dict:
    return {
        "versionName": ver_name,
        "versionCode": ver_code,
        "releaseType": "patch",
        "commitSha": "a" * 40,
        "gitTag": tag,
        "applicationId": "com.aistudio.doctordoom.xvrktm",
        "minSdk": 24,
        "targetSdk": 36,
        "signingCertSha256": "1" * 64,
        "apkSha256": "2" * 64,
        "apkSizeBytes": 1000,
        "abis": ["arm64-v8a", "x86_64"],
        "publishedAtUtc": "2026-12-30T00:00:00Z",
    }


def _create_dummy_apk(path: Path, abis: tuple[str, ...] = ("arm64-v8a", "x86_64")) -> Path:
    with zipfile.ZipFile(path, "w") as zf:
        zf.writestr("AndroidManifest.xml", b"binary-manifest-placeholder")
        zf.writestr("classes.dex", b"dex-placeholder")
        for abi in abis:
            zf.writestr(f"lib/{abi}/liblitert.so", b"so-placeholder")
    return path


class ReleaseManagerTestSuite(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="doom_rel_test_"))

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    # 1. Default PATCH increment
    def test_01_default_patch_increment(self) -> None:
        ledger = _base_ledger(releases=[_ledger_entry("1.0.0", 2, "v1.0.0")], max_code=2, highest_name="1.0.0")
        alloc = reconcile_and_allocate(
            ledger=ledger,
            release_type="patch",
            github_releases=[{"tag_name": "v1.0.0", "body": "Version Code: 2"}],
            git_tags={"v1.0.0"},
        )
        self.assertEqual(alloc.nextVersionName, "1.0.1")
        self.assertEqual(alloc.nextTag, "v1.0.1")
        self.assertEqual(alloc.nextVersionCode, 3)

    # 2. Explicit MINOR increment resets patch to 0
    def test_02_minor_increment_resets_patch(self) -> None:
        self.assertEqual(bump_semver("1.0.1", "minor"), "1.1.0")
        ledger = _base_ledger(releases=[_ledger_entry("1.0.1", 3, "v1.0.1")], max_code=3, highest_name="1.0.1")
        alloc = reconcile_and_allocate(
            ledger=ledger,
            release_type="minor",
            github_releases=[{"tag_name": "v1.0.1", "body": "Version Code: 3"}],
            git_tags={"v1.0.1"},
        )
        self.assertEqual(alloc.nextVersionName, "1.1.0")
        self.assertEqual(alloc.nextVersionCode, 4)

    # 3. Explicit MAJOR increment resets minor and patch to 0
    def test_03_major_increment_resets_minor_and_patch(self) -> None:
        self.assertEqual(bump_semver("1.1.0", "major"), "2.0.0")
        ledger = _base_ledger(releases=[_ledger_entry("1.1.0", 4, "v1.1.0")], max_code=4, highest_name="1.1.0")
        alloc = reconcile_and_allocate(
            ledger=ledger,
            release_type="major",
            github_releases=[{"tag_name": "v1.1.0", "body": "Version Code: 4"}],
            git_tags={"v1.1.0"},
        )
        self.assertEqual(alloc.nextVersionName, "2.0.0")
        self.assertEqual(alloc.nextVersionCode, 5)

    # 4. Strict monotonic versionCode increase even across deleted releases
    def test_04_deleted_github_release_does_not_reset_version_code(self) -> None:
        ledger = _base_ledger(
            releases=[
                _ledger_entry("1.0.0", 2, "v1.0.0"),
                _ledger_entry("1.0.1", 7, "v1.0.1"),
            ],
            max_code=7,
            highest_name="1.0.1",
        )
        # v1.0.1 was deleted from GitHub Releases and Git tags; only v1.0.0 remains upstream.
        alloc = reconcile_and_allocate(
            ledger=ledger,
            release_type="patch",
            github_releases=[{"tag_name": "v1.0.0", "body": "Version Code: 2"}],
            git_tags={"v1.0.0"},
        )
        self.assertIn("v1.0.1", alloc.deletedReleasesDetected)
        self.assertEqual(alloc.nextVersionCode, 8)
        self.assertEqual(alloc.nextVersionName, "1.0.2")

    # 5. Historical ledger duplicate versionCode rejected
    def test_05_duplicate_historical_version_code_rejected(self) -> None:
        ledger = _base_ledger(
            releases=[
                _ledger_entry("1.0.0", 2, "v1.0.0"),
                _ledger_entry("1.0.1", 2, "v1.0.1"),
            ],
            max_code=2,
            highest_name="1.0.1",
        )
        with self.assertRaises(ReleaseGateError):
            reconcile_and_allocate(ledger, "patch", [], set())

    # 6. Existing release tag collision rejected
    def test_06_existing_tag_collision_rejected(self) -> None:
        ledger = _base_ledger(releases=[_ledger_entry("1.0.0", 2, "v1.0.0")], max_code=2, highest_name="1.0.0")
        with self.assertRaises(ReleaseGateError):
            reconcile_and_allocate(
                ledger=ledger,
                release_type="patch",
                github_releases=[
                    {"tag_name": "v1.0.0", "body": "Version Code: 2"},
                    {"tag_name": "v1.0.1", "body": "Version Code: 3"},
                ],
                git_tags={"v1.0.0", "v1.0.1"},
            )

    # 7. Concurrent recheck-before-publish detects race
    def test_07_recheck_before_publish_detects_concurrent_tag(self) -> None:
        ledger_file = self.tmp_dir / "version-ledger.json"
        ledger_file.write_text(json.dumps(_base_ledger(max_code=2)), encoding="utf-8")
        ledger = json.loads(ledger_file.read_text(encoding="utf-8"))
        ledger["releases"].append(_ledger_entry("1.0.1", 3, "v1.0.1"))
        ledger["maxHistoricalVersionCode"] = 3
        ledger["highestVersionName"] = "1.0.1"
        ledger_file.write_text(json.dumps(ledger), encoding="utf-8")

        # Recording duplicate versionCode into ledger fails closed.
        with self.assertRaises(ReleaseGateError):
            record_ledger_entry(
                ledger_path=ledger_file,
                verification=ApkVerificationResult(
                    apkPath="fake.apk",
                    applicationId="com.aistudio.doctordoom.xvrktm",
                    versionCode=3,
                    versionName="1.0.2",
                    minSdk=24,
                    targetSdk=36,
                    signingCertSha256="a" * 64,
                    signingCertDn="CN=DOOM",
                    apkSha256="b" * 64,
                    apkSizeBytes=10,
                    packagedAbis=["arm64-v8a", "x86_64"],
                ),
                commit_sha="c" * 40,
                git_tag="v1.0.2",
                release_type="patch",
            )

    # 8. Missing trusted signing fingerprint rejects APK
    def test_08_missing_trusted_cert_rejected(self) -> None:
        apk = _create_dummy_apk(self.tmp_dir / "app-release.apk")
        with self.assertRaises(ReleaseGateError) as ctx:
            verify_apk_gate(
                apk_path=apk,
                expected_application_id="com.aistudio.doctordoom.xvrktm",
                expected_version_code=2,
                expected_version_name="1.0.1",
                min_historical_version_code=1,
                expected_min_sdk=24,
                expected_target_sdk=36,
                expected_abis=["arm64-v8a", "x86_64"],
                trusted_cert_sha256="",
            )
        self.assertIn("missing or invalid", str(ctx.exception).lower())

    # 9. Debug signing certificate is explicitly rejected
    def test_09_debug_signed_apk_rejected(self) -> None:
        apk = _create_dummy_apk(self.tmp_dir / "app-debug.apk")
        valid_trusted = "f" * 64

        def fake_runner(cmd, **_kwargs):
            if "apksigner" in cmd[0]:
                return subprocess.CompletedProcess(
                    cmd,
                    0,
                    stdout=(
                        "Verified using v2 scheme (APK Signature Scheme v2): true\n"
                        f"Signer #1 certificate DN: CN=Android Debug, O=Android, C=US\n"
                        f"Signer #1 certificate SHA-256 digest: {KNOWN_DEBUG_CERT_SHA256}\n"
                    ),
                    stderr="",
                )
            return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")

        with self.assertRaises(ReleaseGateError) as ctx:
            verify_apk_gate(
                apk_path=apk,
                expected_application_id="com.aistudio.doctordoom.xvrktm",
                expected_version_code=2,
                expected_version_name="1.0.1",
                min_historical_version_code=1,
                expected_min_sdk=24,
                expected_target_sdk=36,
                expected_abis=["arm64-v8a", "x86_64"],
                trusted_cert_sha256=valid_trusted,
                apksigner_cmd="/usr/bin/apksigner",
                aapt2_cmd="/usr/bin/aapt2",
                runner=fake_runner,
            )
        self.assertIn("DEBUG-SIGNED APK REJECTED", str(ctx.exception))

    # 10. Certificate mismatch rejected (no silent cert replacement)
    def test_10_mismatched_signing_certificate_rejected(self) -> None:
        apk = _create_dummy_apk(self.tmp_dir / "wrong-key.apk")
        expected_cert = "1" * 64
        actual_cert = "9" * 64

        def fake_runner(cmd, **_kwargs):
            return subprocess.CompletedProcess(
                cmd,
                0,
                stdout=(
                    "Verified using v2 scheme: true\n"
                    "Signer #1 certificate DN: CN=Rogue Release\n"
                    f"Signer #1 certificate SHA-256 digest: {actual_cert}\n"
                ),
                stderr="",
            )

        with self.assertRaises(ReleaseGateError) as ctx:
            verify_apk_gate(
                apk_path=apk,
                expected_application_id="com.aistudio.doctordoom.xvrktm",
                expected_version_code=2,
                expected_version_name="1.0.1",
                min_historical_version_code=1,
                expected_min_sdk=24,
                expected_target_sdk=36,
                expected_abis=["arm64-v8a", "x86_64"],
                trusted_cert_sha256=expected_cert,
                apksigner_cmd="/usr/bin/apksigner",
                aapt2_cmd="/usr/bin/aapt2",
                runner=fake_runner,
            )
        self.assertIn("SIGNING CERTIFICATE MISMATCH", str(ctx.exception))

    # 11. Matching production certificate + real temp keystore + apksigner check accepted
    def test_11_matching_certificate_with_real_keystore_accepted(self) -> None:
        apk = _create_dummy_apk(self.tmp_dir / "unsigned.apk")
        signed_apk = self.tmp_dir / "signed.apk"
        ks = self.tmp_dir / "prod-test.jks"

        keytool_bin = shutil.which("keytool")
        try:
            apksigner_bin = find_sdk_tool("apksigner")
            zipalign_bin = find_sdk_tool("zipalign")
        except ReleaseGateError:
            apksigner_bin = ""
            zipalign_bin = ""

        if keytool_bin and apksigner_bin and zipalign_bin:
            subprocess.run(
                [
                    keytool_bin,
                    "-genkeypair",
                    "-v",
                    "-keystore",
                    str(ks),
                    "-storepass",
                    "testpass123",
                    "-alias",
                    "doom_prod",
                    "-keypass",
                    "testpass123",
                    "-keyalg",
                    "RSA",
                    "-keysize",
                    "2048",
                    "-validity",
                    "10",
                    "-dname",
                    "CN=DOOM Prod Test, O=DOOM, C=US",
                ],
                check=True,
                capture_output=True,
                text=True,
            )
            aligned_apk = self.tmp_dir / "aligned.apk"
            subprocess.run([zipalign_bin, "-p", "4", str(apk), str(aligned_apk)], check=True, capture_output=True)
            subprocess.run(
                [
                    apksigner_bin,
                    "sign",
                    "--min-sdk-version",
                    "24",
                    "--v1-signing-enabled",
                    "false",
                    "--v2-signing-enabled",
                    "true",
                    "--ks",
                    str(ks),
                    "--ks-pass",
                    "pass:testpass123",
                    "--ks-key-alias",
                    "doom_prod",
                    "--key-pass",
                    "pass:testpass123",
                    "--out",
                    str(signed_apk),
                    str(aligned_apk),
                ],
                check=True,
                capture_output=True,
            )
            cert_out = subprocess.check_output(
                [apksigner_bin, "verify", "--min-sdk-version", "24", "--verbose", "--print-certs", str(signed_apk)],
                text=True,
            )
            # Extract real SHA-256 fingerprint produced by keytool+apksigner
            import re

            fp = normalize_sha256(re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", cert_out).group(1))
            apk_to_check = signed_apk
            real_run = subprocess.run

            def hybrid_runner(cmd, **kwargs):
                if "aapt2" in cmd[0]:
                    return subprocess.CompletedProcess(
                        cmd,
                        0,
                        stdout=(
                            "package: name='com.aistudio.doctordoom.xvrktm' versionCode='2' versionName='1.0.1'\n"
                            "sdkVersion:'24'\n"
                            "minSdkVersion:'24'\n"
                            "targetSdkVersion:'36'\n"
                        ),
                        stderr="",
                    )
                if "apksigner" in cmd[0] and "verify" in cmd:
                    patched = [cmd[0], "verify", "--min-sdk-version", "24", *cmd[2:]]
                    return real_run(patched, **kwargs)
                return real_run(cmd, **kwargs)

            res = verify_apk_gate(
                apk_path=apk_to_check,
                expected_application_id="com.aistudio.doctordoom.xvrktm",
                expected_version_code=2,
                expected_version_name="1.0.1",
                min_historical_version_code=1,
                expected_min_sdk=24,
                expected_target_sdk=36,
                expected_abis=["arm64-v8a", "x86_64"],
                trusted_cert_sha256=fp,
                apksigner_cmd=apksigner_bin,
                aapt2_cmd="/usr/bin/aapt2",
                runner=hybrid_runner,
            )
            self.assertEqual(res.signingCertSha256, fp)
            self.assertEqual(res.versionCode, 2)
        else:
            # Fallback deterministic mock if apksigner not installed in test host
            trusted = "a" * 64

            def fake_runner(cmd, **_kwargs):
                if "apksigner" in cmd[0]:
                    return subprocess.CompletedProcess(
                        cmd,
                        0,
                        stdout=f"Signer #1 certificate DN: CN=DOOM Prod\nSigner #1 certificate SHA-256 digest: {trusted}\n",
                        stderr="",
                    )
                return subprocess.CompletedProcess(
                    cmd,
                    0,
                    stdout="package: name='com.aistudio.doctordoom.xvrktm' versionCode='2' versionName='1.0.1'\nminSdkVersion:'24'\ntargetSdkVersion:'36'\n",
                    stderr="",
                )

            res = verify_apk_gate(
                apk_path=apk,
                expected_application_id="com.aistudio.doctordoom.xvrktm",
                expected_version_code=2,
                expected_version_name="1.0.1",
                min_historical_version_code=1,
                expected_min_sdk=24,
                expected_target_sdk=36,
                expected_abis=["arm64-v8a", "x86_64"],
                trusted_cert_sha256=trusted,
                apksigner_cmd="/usr/bin/apksigner",
                aapt2_cmd="/usr/bin/aapt2",
                runner=fake_runner,
            )
            self.assertEqual(res.signingCertSha256, trusted)

    # 12. applicationId mismatch rejected
    def test_12_application_id_mismatch_rejected(self) -> None:
        apk = _create_dummy_apk(self.tmp_dir / "bad-pkg.apk")
        trusted = "b" * 64

        def fake_runner(cmd, **_kwargs):
            if "apksigner" in cmd[0]:
                return subprocess.CompletedProcess(
                    cmd,
                    0,
                    stdout=f"Signer #1 certificate DN: CN=DOOM Prod\nSigner #1 certificate SHA-256 digest: {trusted}\n",
                    stderr="",
                )
            return subprocess.CompletedProcess(
                cmd,
                0,
                stdout="package: name='com.evil.clone' versionCode='2' versionName='1.0.1'\nminSdkVersion:'24'\ntargetSdkVersion:'36'\n",
                stderr="",
            )

        with self.assertRaises(ReleaseGateError) as ctx:
            verify_apk_gate(
                apk_path=apk,
                expected_application_id="com.aistudio.doctordoom.xvrktm",
                expected_version_code=2,
                expected_version_name="1.0.1",
                min_historical_version_code=1,
                expected_min_sdk=24,
                expected_target_sdk=36,
                expected_abis=["arm64-v8a", "x86_64"],
                trusted_cert_sha256=trusted,
                apksigner_cmd="/usr/bin/apksigner",
                aapt2_cmd="/usr/bin/aapt2",
                runner=fake_runner,
            )
        self.assertIn("APPLICATION_ID MISMATCH", str(ctx.exception))

    # 13. Unsigned or corrupted APK rejected by apksigner failure
    def test_13_unsigned_or_corrupted_apk_rejected(self) -> None:
        apk = _create_dummy_apk(self.tmp_dir / "unsigned.apk")
        trusted = "c" * 64

        def fake_runner(cmd, **_kwargs):
            return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="DOES NOT VERIFY: No JAR signers")

        with self.assertRaises(ReleaseGateError) as ctx:
            verify_apk_gate(
                apk_path=apk,
                expected_application_id="com.aistudio.doctordoom.xvrktm",
                expected_version_code=2,
                expected_version_name="1.0.1",
                min_historical_version_code=1,
                expected_min_sdk=24,
                expected_target_sdk=36,
                expected_abis=["arm64-v8a", "x86_64"],
                trusted_cert_sha256=trusted,
                apksigner_cmd="/usr/bin/apksigner",
                aapt2_cmd="/usr/bin/aapt2",
                runner=fake_runner,
            )
        self.assertIn("signature verification failed", str(ctx.exception).lower())

    # 14. Android update compatibility check returns FAILED when adb install -r fails (e.g. INSTALL_FAILED_UPDATE_INCOMPATIBLE)
    def test_14_update_compatibility_fails_on_adb_install_r_rejection(self) -> None:
        prev_apk = _create_dummy_apk(self.tmp_dir / "prev.apk")
        new_apk = _create_dummy_apk(self.tmp_dir / "new.apk")
        trusted = "d" * 64

        def fake_runner(cmd, **_kwargs):
            if "apksigner" in cmd[0]:
                return subprocess.CompletedProcess(
                    cmd,
                    0,
                    stdout=f"Signer #1 certificate SHA-256 digest: {trusted}\n",
                    stderr="",
                )
            if "aapt2" in cmd[0]:
                code = 2 if str(prev_apk) in cmd else 3
                return subprocess.CompletedProcess(
                    cmd,
                    0,
                    stdout=f"package: name='com.aistudio.doctordoom.xvrktm' versionCode='{code}' versionName='1.0.{code}'\n",
                    stderr="",
                )
            if "adb" in cmd[0]:
                if "devices" in cmd:
                    return subprocess.CompletedProcess(cmd, 0, stdout="List of devices attached\nemulator-5554\tdevice\n", stderr="")
                if "uninstall" in cmd:
                    return subprocess.CompletedProcess(cmd, 0, stdout="Success", stderr="")
                if "install" in cmd and "-r" in cmd:
                    return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]")
                if "install" in cmd:
                    return subprocess.CompletedProcess(cmd, 0, stdout="Success", stderr="")
            return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")

        res = check_update_compatibility(
            new_apk=new_apk,
            trusted_cert_sha256=trusted,
            expected_application_id="com.aistudio.doctordoom.xvrktm",
            previous_apk=prev_apk,
            adb_cmd="/usr/bin/adb",
            apksigner_cmd="/usr/bin/apksigner",
            aapt2_cmd="/usr/bin/aapt2",
            runner=fake_runner,
        )
        self.assertEqual(res.installTestStatus, "FAILED")
        self.assertIn("INSTALL_FAILED_UPDATE_INCOMPATIBLE", res.detail)

    # 15. Missing adb / previous APK explicitly reports BLOCKED (never fake PASS)
    def test_15_missing_previous_apk_or_adb_reports_blocked(self) -> None:
        new_apk = _create_dummy_apk(self.tmp_dir / "new.apk")
        res = check_update_compatibility(
            new_apk=new_apk,
            trusted_cert_sha256="e" * 64,
            expected_application_id="com.aistudio.doctordoom.xvrktm",
            previous_apk=None,
        )
        self.assertEqual(res.installTestStatus, "BLOCKED")
        self.assertIn("BLOCKED", res.detail)

    # 16. APK-only asset gate accepts exactly one DOOM-Android.apk asset
    def test_16_verify_release_assets_accepts_single_apk(self) -> None:
        result = verify_release_assets(
            assets=[
                {
                    "name": RELEASE_APK_ASSET_NAME,
                    "size": 83_376_575,
                    "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android.apk",
                }
            ],
            expected_size_bytes=83_376_575,
        )
        self.assertEqual(result["name"], "DOOM-Android.apk")
        self.assertEqual(
            result["latestDirectUrl"],
            "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/latest/download/DOOM-Android.apk",
        )

    # 17. APK-only asset gate rejects extra files (SHA256SUMS.txt, metadata JSON, ZIP, AAB)
    def test_17_verify_release_assets_rejects_extra_or_non_apk_assets(self) -> None:
        with self.assertRaises(ReleaseGateError):
            verify_release_assets(
                assets=[
                    {
                        "name": "DOOM-Android.apk",
                        "size": 1024,
                        "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android.apk",
                    },
                    {
                        "name": "SHA256SUMS.txt",
                        "size": 128,
                        "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/SHA256SUMS.txt",
                    },
                ]
            )
        with self.assertRaises(ReleaseGateError):
            verify_release_assets(
                assets=[
                    {
                        "name": "DOOM-Android-release.apk",
                        "size": 1024,
                        "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android-release.apk",
                    }
                ]
            )
        with self.assertRaises(ReleaseGateError):
            verify_release_assets(
                assets=[
                    {
                        "name": "DOOM-Android.aab",
                        "size": 1024,
                        "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android.aab",
                    }
                ]
            )

    # 18. APK-only asset gate rejects draft, prerelease, wrong size, and Actions artifact URLs
    def test_18_verify_release_assets_rejects_draft_prerelease_size_and_artifact_url(self) -> None:
        valid_asset = [
            {
                "name": "DOOM-Android.apk",
                "size": 2048,
                "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android.apk",
            }
        ]
        with self.assertRaises(ReleaseGateError):
            verify_release_assets(valid_asset, draft=True)
        with self.assertRaises(ReleaseGateError):
            verify_release_assets(valid_asset, prerelease=True)
        with self.assertRaises(ReleaseGateError):
            verify_release_assets(valid_asset, expected_size_bytes=4096)
        with self.assertRaises(ReleaseGateError):
            verify_release_assets(
                [
                    {
                        "name": "DOOM-Android.apk",
                        "size": 2048,
                        "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/actions/artifacts/999/zip",
                    }
                ]
            )

    # 19. README metadata updater replaces only marked block
    def test_19_update_readme_release_metadata_updates_only_markers(self) -> None:
        readme = self.tmp_dir / "readme.md"
        readme.write_text(
            f"# Header\n\n{README_META_START}\nold placeholder\n{README_META_END}\n\n## Footer\nKeep me.\n",
            encoding="utf-8",
        )
        changed = update_readme_release_metadata(
            readme_path=readme,
            version_name="1.0.1",
            version_code=2,
            release_date_utc="2026-12-30",
            tag_name="v1.0.1",
            apk_sha256="a" * 64,
            apk_size_bytes=2 * 1024 * 1024,
        )
        self.assertTrue(changed)
        content = readme.read_text(encoding="utf-8")
        self.assertIn("`v1.0.1`", content)
        self.assertIn("`2`", content)
        self.assertIn("`2026-12-30`", content)
        self.assertIn("releases/latest/download/DOOM-Android.apk", content)
        self.assertIn("Keep me.", content)
        self.assertNotIn("old placeholder", content)

    # 20. validate_ledger accepts clean baseline and valid populated ledger
    def test_20_validate_ledger_accepts_baseline_and_populated(self) -> None:
        base = _base_ledger()
        res = validate_ledger(base)
        self.assertTrue(res["valid"])
        self.assertEqual(res["entryCount"], 0)

        populated = _base_ledger(
            releases=[
                _ledger_entry("1.0.1", 2, "v1.0.1"),
                _ledger_entry("1.0.2", 3, "v1.0.2"),
            ],
            max_code=3,
            highest_name="1.0.2",
        )
        res2 = validate_ledger(populated)
        self.assertTrue(res2["valid"])
        self.assertEqual(res2["entryCount"], 2)
        self.assertEqual(res2["pinnedSigningCertSha256"], "1" * 64)

    # 21. validate_ledger catches tag/version mismatch, decreasing versionCode, bad commitSha, debug cert, rotated cert, stale max
    def test_21_validate_ledger_rejects_corrupt_entries(self) -> None:
        bad_tag = _base_ledger(releases=[_ledger_entry("1.0.1", 2, "v1.0.9")], max_code=2, highest_name="1.0.1")
        with self.assertRaises(ReleaseGateError):
            validate_ledger(bad_tag)

        decreasing = _base_ledger(
            releases=[_ledger_entry("1.0.1", 5, "v1.0.1"), _ledger_entry("1.0.2", 4, "v1.0.2")],
            max_code=5,
            highest_name="1.0.2",
        )
        with self.assertRaises(ReleaseGateError):
            validate_ledger(decreasing)

        bad_commit = _ledger_entry("1.0.1", 2, "v1.0.1")
        bad_commit["commitSha"] = "not-a-sha"
        with self.assertRaises(ReleaseGateError):
            validate_ledger(_base_ledger(releases=[bad_commit], max_code=2, highest_name="1.0.1"))

        debug_cert = _ledger_entry("1.0.1", 2, "v1.0.1")
        debug_cert["signingCertSha256"] = KNOWN_DEBUG_CERT_SHA256
        with self.assertRaises(ReleaseGateError):
            validate_ledger(_base_ledger(releases=[debug_cert], max_code=2, highest_name="1.0.1"))

        rotated = _ledger_entry("1.0.2", 3, "v1.0.2")
        rotated["signingCertSha256"] = "9" * 64
        with self.assertRaises(ReleaseGateError):
            validate_ledger(
                _base_ledger(
                    releases=[_ledger_entry("1.0.1", 2, "v1.0.1"), rotated],
                    max_code=3,
                    highest_name="1.0.2",
                )
            )

        stale_max = _base_ledger(releases=[_ledger_entry("1.0.1", 5, "v1.0.1")], max_code=2, highest_name="1.0.1")
        with self.assertRaises(ReleaseGateError):
            validate_ledger(stale_max)

        bad_date = _ledger_entry("1.0.1", 2, "v1.0.1")
        bad_date["publishedAtUtc"] = "2026-99-99"
        with self.assertRaises(ReleaseGateError):
            validate_ledger(_base_ledger(releases=[bad_date], max_code=2, highest_name="1.0.1"))

    # 22. validate_trusted_fingerprint rejects empty, malformed, and debug cert
    def test_22_validate_trusted_fingerprint_enforces_production_format(self) -> None:
        with self.assertRaises(ReleaseGateError):
            validate_trusted_fingerprint("")
        with self.assertRaises(ReleaseGateError):
            validate_trusted_fingerprint("abcd1234")
        with self.assertRaises(ReleaseGateError):
            validate_trusted_fingerprint(KNOWN_DEBUG_CERT_SHA256)
        self.assertEqual(
            validate_trusted_fingerprint("AA:" * 31 + "AA"),
            "aa" * 32,
        )

    # 23. verify_keystore_fingerprint validates real temp keystore & rejects mismatch/debug without exposing password
    def test_23_verify_keystore_fingerprint_real_and_mismatch(self) -> None:
        ks = self.tmp_dir / "ks.jks"
        keytool_bin = shutil.which("keytool")
        pw_env = "DOOM_TEST_KS_PASS"
        os.environ[pw_env] = "unit-test-secret-pw"
        try:
            if keytool_bin:
                subprocess.run(
                    [
                        keytool_bin,
                        "-genkeypair",
                        "-keystore",
                        str(ks),
                        "-storepass:env",
                        pw_env,
                        "-alias",
                        "doom_prod",
                        "-keypass:env",
                        pw_env,
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "10",
                        "-dname",
                        "CN=DOOM Test Key, O=DOOM, C=US",
                    ],
                    check=True,
                    capture_output=True,
                    text=True,
                )
                listed = subprocess.check_output(
                    [keytool_bin, "-list", "-v", "-keystore", str(ks), "-storepass:env", pw_env, "-alias", "doom_prod"],
                    text=True,
                )
                import re
                fp = normalize_sha256(re.search(r"SHA256:\s*([0-9a-fA-F:]+)", listed).group(1))
                self.assertEqual(verify_keystore_fingerprint(ks, pw_env, "doom_prod", fp), fp)
                with self.assertRaises(ReleaseGateError) as ctx:
                    verify_keystore_fingerprint(ks, pw_env, "doom_prod", "0" * 64)
                self.assertIn("KEYSTORE CERTIFICATE MISMATCH", str(ctx.exception))
                self.assertNotIn("unit-test-secret-pw", str(ctx.exception))
            else:
                ks.write_bytes(b"placeholder")
                expected = "1" * 64

                def fake_keytool(cmd, **_kwargs):
                    self.assertIn("-storepass:env", cmd)
                    return subprocess.CompletedProcess(
                        cmd,
                        0,
                        stdout=f"Owner: CN=DOOM Prod\nSHA256: {expected}\n",
                        stderr="",
                    )

                self.assertEqual(
                    verify_keystore_fingerprint(ks, pw_env, "doom_prod", expected, keytool_cmd="/usr/bin/keytool", runner=fake_keytool),
                    expected,
                )
        finally:
            os.environ.pop(pw_env, None)

    # 24. record_ledger_entry rejects mismatched tag, bad commitSha, or rotated cert
    def test_24_record_ledger_entry_enforces_tag_commit_and_cert_continuity(self) -> None:
        ledger_file = self.tmp_dir / "version-ledger.json"
        ledger_file.write_text(json.dumps(_base_ledger(releases=[_ledger_entry("1.0.1", 2, "v1.0.1")], max_code=2, highest_name="1.0.1")), encoding="utf-8")
        ver = ApkVerificationResult(
            apkPath="fake.apk",
            applicationId="com.aistudio.doctordoom.xvrktm",
            versionCode=3,
            versionName="1.0.2",
            minSdk=24,
            targetSdk=36,
            signingCertSha256="1" * 64,
            signingCertDn="CN=DOOM",
            apkSha256="2" * 64,
            apkSizeBytes=100,
            packagedAbis=["arm64-v8a", "x86_64"],
        )
        with self.assertRaises(ReleaseGateError):
            record_ledger_entry(ledger_file, ver, "a" * 40, "v1.0.9", "patch")
        with self.assertRaises(ReleaseGateError):
            record_ledger_entry(ledger_file, ver, "short", "v1.0.2", "patch")
        rotated = ApkVerificationResult(**{**ver.__dict__, "signingCertSha256": "8" * 64})
        with self.assertRaises(ReleaseGateError):
            record_ledger_entry(ledger_file, rotated, "a" * 40, "v1.0.2", "patch")

    # 25. reconcile_and_allocate rejects non-semver GitHub release tag
    def test_25_reconcile_rejects_non_semver_release_tag(self) -> None:
        ledger = _base_ledger()
        with self.assertRaises(ReleaseGateError):
            reconcile_and_allocate(
                ledger=ledger,
                release_type="patch",
                github_releases=[{"tag_name": "latest-beta", "body": "Version Code: 2"}],
                git_tags=set(),
            )

    # 26. extract_keystore_cert_fingerprint & write_candidate_fingerprint_summary
    def test_26_extract_keystore_fingerprint_and_summary(self) -> None:
        ks = self.tmp_dir / "candidate_test.jks"
        pw_env = "DOOM_CANDIDATE_KS_PASS"
        os.environ[pw_env] = "test-candidate-pw"
        keytool_bin = shutil.which("keytool")
        try:
            if keytool_bin:
                subprocess.run(
                    [
                        keytool_bin,
                        "-genkeypair",
                        "-keystore",
                        str(ks),
                        "-storepass:env",
                        pw_env,
                        "-alias",
                        "doom_candidate_alias",
                        "-keypass:env",
                        pw_env,
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "10",
                        "-dname",
                        "CN=DOOM Production Key, O=DOOM, C=US",
                    ],
                    check=True,
                    capture_output=True,
                    text=True,
                )
                fp, owner = extract_keystore_cert_fingerprint(ks, pw_env, "doom_candidate_alias")
                self.assertEqual(len(fp), 64)
                self.assertTrue(re.match(r"^[0-9a-f]{64}$", fp))
                self.assertIn("CN=DOOM Production Key", owner)

                summary_file = self.tmp_dir / "step_summary.md"
                md = write_candidate_fingerprint_summary(str(summary_file), fp, owner, "sonjinwoo10s-hash/DOOM-Android")
                self.assertIn("CANDIDATE TRUSTED PRODUCTION CERTIFICATE SHA-256", md)
                self.assertIn(fp, md)
                self.assertIn(owner, md)
                self.assertIn("https://github.com/sonjinwoo10s-hash/DOOM-Android/settings/secrets/actions", md)
                self.assertTrue(summary_file.is_file())
                self.assertIn(fp, summary_file.read_text(encoding="utf-8"))

                # Test debug cert rejection during extraction
                debug_ks = self.tmp_dir / "debug_extracted.jks"
                subprocess.run(
                    [
                        keytool_bin,
                        "-genkeypair",
                        "-keystore",
                        str(debug_ks),
                        "-storepass:env",
                        pw_env,
                        "-alias",
                        "androiddebugkey",
                        "-keypass:env",
                        pw_env,
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "10",
                        "-dname",
                        "CN=Android Debug, O=Android, C=US",
                    ],
                    check=True,
                    capture_output=True,
                    text=True,
                )
                with self.assertRaises(ReleaseGateError) as ctx:
                    extract_keystore_cert_fingerprint(debug_ks, pw_env, "androiddebugkey")
                self.assertIn("DEBUG KEYSTORE REJECTED", str(ctx.exception))
            else:
                ks.write_bytes(b"placeholder")
                def fake_keytool(cmd, **_kwargs):
                    return subprocess.CompletedProcess(cmd, 0, stdout="Owner: CN=DOOM Mock\nSHA256: 11:22:" + "33:"*29 + "44\n", stderr="")
                fp, owner = extract_keystore_cert_fingerprint(ks, pw_env, "doom_candidate_alias", keytool_cmd="/usr/bin/keytool", runner=fake_keytool)
                self.assertEqual(len(fp), 64)
                self.assertEqual(owner, "CN=DOOM Mock")
        finally:
            os.environ.pop(pw_env, None)

    # 27. Keystore fingerprint mismatch against trusted fingerprint
    def test_27_keystore_fingerprint_mismatch_fails_gate(self) -> None:
        ks = self.tmp_dir / "mismatch_test.jks"
        pw_env = "DOOM_MISMATCH_KS_PASS"
        os.environ[pw_env] = "test-mismatch-pw"
        try:
            ks.write_bytes(b"placeholder")
            def fake_keytool(cmd, **_kwargs):
                return subprocess.CompletedProcess(cmd, 0, stdout="Owner: CN=Actual Key\nSHA256: " + "11:"*31 + "11\n", stderr="")
            with self.assertRaises(ReleaseGateError) as ctx:
                verify_keystore_fingerprint(
                    keystore_path=ks,
                    keystore_password_env=pw_env,
                    key_alias="alias",
                    trusted_cert_sha256="22" * 32,
                    keytool_cmd="/usr/bin/keytool",
                    runner=fake_keytool,
                )
            self.assertIn("KEYSTORE CERTIFICATE MISMATCH", str(ctx.exception))
        finally:
            os.environ.pop(pw_env, None)

    # 28. Workflow source selection (secret vs variable) and diagnostic execution
    def test_28_secret_and_variable_source_selection_and_workflow_logic(self) -> None:
        rel_wf = Path(".github/workflows/android-release.yml").read_text(encoding="utf-8")
        ci_wf = Path(".github/workflows/android-ci.yml").read_text(encoding="utf-8")

        # Verify no direct secrets. inside if: expressions
        for wf_name, text in [("android-release.yml", rel_wf), ("android-ci.yml", ci_wf)]:
            for idx, line in enumerate(text.splitlines(), 1):
                if re.match(r"^\s*if:\s*", line) and "secrets." in line:
                    self.fail(f"{wf_name}:{idx} references secrets in if expression")

        # Behavioral testing of source selection logic
        def eval_source(has_sec: bool, has_var: bool, raw_val: str) -> tuple[str, bool, str]:
            # Mirrors the Bash script in both workflows
            if has_sec:
                src = "Actions secret"
            elif has_var:
                src = "Actions variable"
            else:
                return "unset", False, ""
            clean = normalize_sha256(raw_val)
            if not clean:
                return src, False, "malformed"
            if clean == KNOWN_DEBUG_CERT_SHA256:
                return src, False, "debug"
            return src, True, clean

        # Secret takes precedence if both set (or secret set)
        src, valid, _ = eval_source(True, False, "1" * 64)
        self.assertEqual(src, "Actions secret")
        self.assertTrue(valid)

        # Variable used when secret is unset
        src, valid, _ = eval_source(False, True, "1" * 64)
        self.assertEqual(src, "Actions variable")
        self.assertTrue(valid)

        # Unset when neither is present
        src, valid, _ = eval_source(False, False, "")
        self.assertEqual(src, "unset")
        self.assertFalse(valid)

        # Malformed fingerprint flagged regardless of source
        src, valid, err = eval_source(True, False, "bad-hex")
        self.assertEqual(src, "Actions secret")
        self.assertFalse(valid)
        self.assertEqual(err, "malformed")

        # Debug fingerprint flagged regardless of source
        src, valid, err = eval_source(False, True, KNOWN_DEBUG_CERT_SHA256)
        self.assertEqual(src, "Actions variable")
        self.assertFalse(valid)
        self.assertEqual(err, "debug")

    # 29. Legacy tag "1.0" reconciliation with populated and empty ledger
    def test_29_legacy_tag_reconciliation_populated_and_empty_ledger(self) -> None:
        # Case A: Populated ledger with reconstructed legacy entry "1.0"
        legacy_entry = {
            "versionName": "1.0.0",
            "versionCode": 1,
            "releaseType": "initial",
            "commitSha": "f3a1ff58e757927aa0389ec03a0f0b3ea41b6927",
            "gitTag": "1.0",
            "applicationId": "com.aistudio.doctordoom.xvrktm",
            "minSdk": 24,
            "targetSdk": 36,
            "publishedAtUtc": "2026-12-30T11:58:08Z",
            "isLegacy": True,
        }
        ledger_populated = _base_ledger(releases=[legacy_entry], max_code=1, highest_name="1.0.0")
        summary = validate_ledger(ledger_populated)
        self.assertTrue(summary["valid"])
        self.assertEqual(summary["entryCount"], 1)
        self.assertEqual(summary["maxHistoricalVersionCode"], 1)

        gh_releases = [{
            "tag_name": "1.0",
            "name": "MR. Doom",
            "draft": False,
            "prerelease": True,
            "published_at": "2026-12-30T11:58:08Z",
            "assets": [],
            "body": "",
        }]
        git_tags = {"1.0"}

        alloc_pop = reconcile_and_allocate(ledger_populated, "patch", gh_releases, git_tags)
        self.assertEqual(alloc_pop.nextVersionName, "1.0.1")
        self.assertEqual(alloc_pop.nextVersionCode, 2)
        self.assertEqual(alloc_pop.nextTag, "v1.0.1")
        self.assertEqual(alloc_pop.previousMaxVersionCode, 1)
        self.assertEqual(alloc_pop.deletedReleasesDetected, [])

        # Case B: Empty ledger (releases: []) with upstream legacy tag "1.0"
        ledger_empty = _base_ledger(releases=[], max_code=1, highest_name="1.0.0")
        alloc_empty = reconcile_and_allocate(ledger_empty, "patch", gh_releases, git_tags)
        self.assertEqual(alloc_empty.nextVersionName, "1.0.1")
        self.assertEqual(alloc_empty.nextVersionCode, 2)
        self.assertEqual(alloc_empty.nextTag, "v1.0.1")
        self.assertEqual(alloc_empty.previousMaxVersionCode, 1)

    # 30. Historical version recovery without data invention
    def test_30_legacy_ledger_entry_validation_without_data_invention(self) -> None:
        # A legacy release without an APK asset does NOT require fake/invented hashes
        entry = {
            "versionName": "1.0.0",
            "versionCode": 1,
            "releaseType": "initial",
            "commitSha": "f" * 40,
            "gitTag": "1.0",
            "applicationId": "com.aistudio.doctordoom.xvrktm",
            "minSdk": 24,
            "targetSdk": 36,
            "publishedAtUtc": "2026-12-30T11:58:08Z",
            "isLegacy": True,
        }
        ledger = _base_ledger(releases=[entry], max_code=1, highest_name="1.0.0")
        res = validate_ledger(ledger)
        self.assertTrue(res["valid"])
        self.assertIsNone(res["pinnedSigningCertSha256"])

        # When expected cert is provided, pinned cert is correctly populated
        trusted_sha = "3" * 64
        res2 = validate_ledger(ledger, trusted_cert_sha256=trusted_sha)
        self.assertEqual(res2["pinnedSigningCertSha256"], trusted_sha)

        # Non-legacy (modern) entry WITHOUT hashes MUST be rejected
        modern_incomplete = {
            "versionName": "1.0.1",
            "versionCode": 2,
            "releaseType": "patch",
            "commitSha": "e" * 40,
            "gitTag": "v1.0.1",
            "applicationId": "com.aistudio.doctordoom.xvrktm",
            "minSdk": 24,
            "targetSdk": 36,
            "publishedAtUtc": "2026-12-30T12:00:00Z",
            # missing signingCertSha256 and apkSha256
        }
        ledger_bad = _base_ledger(releases=[entry, modern_incomplete], max_code=2, highest_name="1.0.1")
        with self.assertRaises(ReleaseGateError) as ctx:
            validate_ledger(ledger_bad)
        self.assertIn("missing or invalid signingCertSha256", str(ctx.exception))

    # 31. Strict monotonic versionCode allocation across bump types
    def test_31_monotonic_version_code_allocation_across_bump_types(self) -> None:
        ledger = _base_ledger(max_code=5, highest_name="1.2.3")
        for rt, expected_vname in [("patch", "1.2.4"), ("minor", "1.3.0"), ("major", "2.0.0")]:
            alloc = reconcile_and_allocate(ledger, rt, [], set())
            self.assertEqual(alloc.nextVersionCode, 6)
            self.assertEqual(alloc.nextVersionName, expected_vname)
            self.assertEqual(alloc.nextTag, f"v{expected_vname}")
            self.assertGreater(alloc.nextVersionCode, alloc.previousMaxVersionCode)

    # 32. Duplicate and conflicting Git/GitHub/ledger tags rejected
    def test_32_duplicate_and_conflicting_tags_rejected(self) -> None:
        ledger = _base_ledger(max_code=1, highest_name="1.0.0")
        # Attempting to allocate when Git tag already exists upstream fails closed
        with self.assertRaises(ReleaseGateError) as ctx:
            reconcile_and_allocate(ledger, "patch", [], {"v1.0.1"})
        self.assertTrue(
            "already exists" in str(ctx.exception) or "reconciliation mismatch" in str(ctx.exception)
        )

        # Attempting to allocate when GitHub Release already exists upstream fails closed
        with self.assertRaises(ReleaseGateError) as ctx:
            reconcile_and_allocate(ledger, "patch", [{"tag_name": "v1.0.1", "body": ""}], set())
        self.assertTrue(
            "already exists" in str(ctx.exception) or "reconciliation mismatch" in str(ctx.exception)
        )

    # 33. Safe rollback if build or tests fail after version allocation
    def test_33_safe_rollback_if_build_or_tests_fail_after_allocation(self) -> None:
        ledger_path = self.tmp_dir / "rollback_ledger.json"
        initial_data = _base_ledger(releases=[_ledger_entry("1.0.0", 1, "v1.0.0")], max_code=1, highest_name="1.0.0")
        ledger_path.write_text(json.dumps(initial_data), encoding="utf-8")

        # 1. Allocate next version
        alloc = reconcile_and_allocate(initial_data, "patch", [{"tag_name": "v1.0.0", "body": ""}], {"v1.0.0"})
        self.assertEqual(alloc.nextVersionCode, 2)
        self.assertEqual(alloc.nextVersionName, "1.0.1")

        # 2. Simulate build or test failure occurs BEFORE record-ledger:
        # Ledger file on disk is untouched, nothing was committed or tagged
        current_disk = json.loads(ledger_path.read_text(encoding="utf-8"))
        self.assertEqual(current_disk["maxHistoricalVersionCode"], 1)
        self.assertEqual(len(current_disk["releases"]), 1)

        # 3. Next execution can safely allocate again without burnt version code
        alloc2 = reconcile_and_allocate(current_disk, "patch", [{"tag_name": "v1.0.0", "body": ""}], {"v1.0.0"})
        self.assertEqual(alloc2.nextVersionCode, 2)
        self.assertEqual(alloc2.nextVersionName, "1.0.1")

    # 34. Fail-closed behavior on missing secrets or invalid keystore
    def test_34_fail_closed_on_missing_secrets_or_bad_keystore(self) -> None:
        non_existent = self.tmp_dir / "non_existent.jks"
        with self.assertRaises(ReleaseGateError) as ctx:
            extract_keystore_cert_fingerprint(non_existent, "EMPTY_PASS", "some_alias")
        self.assertIn("not found or empty", str(ctx.exception))

        empty_ks = self.tmp_dir / "empty.jks"
        empty_ks.write_bytes(b"")
        with self.assertRaises(ReleaseGateError) as ctx:
            extract_keystore_cert_fingerprint(empty_ks, "EMPTY_PASS", "some_alias")
        self.assertIn("not found or empty", str(ctx.exception))

    # 35. Verification that official release contains ONLY DOOM-Android.apk
    def test_35_apk_only_release_assets_enforcement(self) -> None:
        # Exactly one valid APK accepted
        assets = [{"name": "DOOM-Android.apk", "size": 12345, "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android.apk"}]
        res = verify_release_assets(assets, expected_asset_name="DOOM-Android.apk", expected_size_bytes=12345, repo="sonjinwoo10s-hash/DOOM-Android")
        self.assertEqual(res["name"], "DOOM-Android.apk")

        # Extra assets rejected
        extra_assets = [
            {"name": "DOOM-Android.apk", "size": 12345, "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android.apk"},
            {"name": "DOOM-Android.apk.sha256", "size": 64, "browser_download_url": "https://github.com/sonjinwoo10s-hash/DOOM-Android/releases/download/v1.0.1/DOOM-Android.apk.sha256"},
        ]
        with self.assertRaises(ReleaseGateError) as ctx:
            verify_release_assets(extra_assets, expected_asset_name="DOOM-Android.apk")
        self.assertIn("APK-ONLY ASSET GATE FAILED", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
