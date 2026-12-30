#!/usr/bin/env python3
"""
DOOM Android Permanent Versioning, Release Ledger, Signing Continuity,
and Android Update Compatibility Gate.

Standard-library-only implementation engineered for GitHub Actions and local verification.
Never silently trusts unverified signing certificates or resets historical versionCode.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.request
import zipfile
from dataclasses import asdict, dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable, Optional

SEMVER_TAG_RE = re.compile(r"^v?(\d+)\.(\d+)(?:\.(\d+))?$")
STRICT_SEMVER_TAG_RE = re.compile(r"^v(\d+)\.(\d+)\.(\d+)$")
STRICT_SEMVER_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")
HEX64_RE = re.compile(r"^[0-9a-f]{64}$")
HEX40_RE = re.compile(r"^[0-9a-f]{40}$")
ISO_UTC_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")

# Verified SHA-256 certificate digest of the repository's debug.keystore (`CN=Android Debug, O=Android, C=US`).
KNOWN_DEBUG_CERT_SHA256 = "4b4ce20ab20cd1f954073fa4700c4ea1bc7989f5c7c2cd6ffdfb01dc1489e592"

RELEASE_APK_ASSET_NAME = "DOOM-Android.apk"
DEFAULT_GITHUB_REPO = "sonjinwoo10s-hash/DOOM-Android"
README_META_START = "<!-- DOOM_RELEASE_META_START -->"
README_META_END = "<!-- DOOM_RELEASE_META_END -->"


class ReleaseGateError(RuntimeError):
    """Raised when a mandatory versioning, reconciliation, or signing gate fails."""


def normalize_sha256(raw: str | None) -> str:
    if not raw:
        return ""
    cleaned = re.sub(r"[:\s-]", "", raw.strip()).lower()
    if not HEX64_RE.match(cleaned):
        return ""
    return cleaned


def validate_trusted_fingerprint(raw: str | None) -> str:
    """Validate an independently configured production cert SHA-256 fingerprint."""
    norm = normalize_sha256(raw)
    if not norm:
        raise ReleaseGateError(
            "Trusted production certificate fingerprint ANDROID_SIGNING_CERT_SHA256 is missing or invalid (expected 64 hex chars). Rejecting release."
        )
    if norm == KNOWN_DEBUG_CERT_SHA256:
        raise ReleaseGateError(
            "ANDROID_SIGNING_CERT_SHA256 matches the development debug.keystore fingerprint. Debug certificates are forbidden for production releases."
        )
    return norm


def extract_keystore_cert_fingerprint(
    keystore_path: Path,
    keystore_password_env: str,
    key_alias: str,
    keytool_cmd: str | None = None,
    runner: Callable[..., subprocess.CompletedProcess[str]] = subprocess.run,
) -> tuple[str, str]:
    """
    Inspect the certificate associated with key_alias inside keystore_path using keytool
    without printing passwords, keystore bytes, or passing passwords via CLI arguments.
    Returns (normalized_64_lowercase_sha256, owner_dn). Rejects debug certificates.
    """
    if not keystore_path.is_file() or keystore_path.stat().st_size == 0:
        raise ReleaseGateError(f"Production keystore not found or empty at '{keystore_path}'.")
    if not key_alias.strip():
        raise ReleaseGateError("Production key alias ANDROID_KEY_ALIAS is empty.")
    if not os.environ.get(keystore_password_env):
        raise ReleaseGateError(f"Keystore password environment variable '{keystore_password_env}' is empty.")

    keytool_bin = keytool_cmd or shutil.which("keytool")
    if not keytool_bin:
        raise ReleaseGateError("Required JDK tool 'keytool' not found on PATH.")

    proc = runner(
        [
            keytool_bin,
            "-list",
            "-v",
            "-keystore",
            str(keystore_path),
            "-storepass:env",
            keystore_password_env,
            "-alias",
            key_alias,
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise ReleaseGateError(
            "Production keystore cannot be opened with provided credentials or alias is invalid."
        )

    out = f"{proc.stdout}\n{proc.stderr}"
    m_sha = re.search(r"SHA256:\s*([0-9a-fA-F:]+)", out)
    if not m_sha:
        raise ReleaseGateError("keytool did not output a SHA256 certificate fingerprint for the production alias.")
    actual = normalize_sha256(m_sha.group(1))
    if not actual:
        raise ReleaseGateError("Extracted invalid SHA-256 certificate fingerprint from keystore.")
    m_owner = re.search(r"Owner:\s*(.+)", out)
    owner_dn = m_owner.group(1).strip() if m_owner else "Unknown"
    if actual == KNOWN_DEBUG_CERT_SHA256 or ("CN=Android Debug" in owner_dn and "O=Android" in owner_dn):
        raise ReleaseGateError(
            "DEBUG KEYSTORE REJECTED: Keystore alias matches the development debug certificate and cannot be used for production releases."
        )
    return actual, owner_dn


def verify_keystore_fingerprint(
    keystore_path: Path,
    keystore_password_env: str,
    key_alias: str,
    trusted_cert_sha256: str,
    keytool_cmd: str | None = None,
    runner: Callable[..., subprocess.CompletedProcess[str]] = subprocess.run,
) -> str:
    """
    Independently verify a production keystore's certificate SHA-256 fingerprint
    against ANDROID_SIGNING_CERT_SHA256 without printing secrets or passing passwords via CLI args.
    """
    trusted_norm = validate_trusted_fingerprint(trusted_cert_sha256)
    actual, _owner_dn = extract_keystore_cert_fingerprint(
        keystore_path=keystore_path,
        keystore_password_env=keystore_password_env,
        key_alias=key_alias,
        keytool_cmd=keytool_cmd,
        runner=runner,
    )
    if actual != trusted_norm:
        raise ReleaseGateError(
            f"KEYSTORE CERTIFICATE MISMATCH: Keystore SHA-256 '{actual}' does not match trusted ANDROID_SIGNING_CERT_SHA256 '{trusted_norm}'."
        )
    return actual


def write_candidate_fingerprint_summary(
    summary_path: str | None,
    candidate_sha256: str,
    owner_dn: str,
    repo: str = DEFAULT_GITHUB_REPO,
) -> str:
    """Render and optionally append the public candidate cert SHA-256 to GITHUB_STEP_SUMMARY."""
    norm = validate_trusted_fingerprint(candidate_sha256)
    markdown = (
        "## CANDIDATE TRUSTED PRODUCTION CERTIFICATE SHA-256\n\n"
        "> **Action Required — Manual Owner Approval Needed.**  \n"
        "> This release was **intentionally blocked** because neither `secrets.ANDROID_SIGNING_CERT_SHA256` "
        "nor `vars.ANDROID_SIGNING_CERT_SHA256` is configured. No version was allocated, no ledger entry "
        "was recorded, no Git tag was created, and no GitHub Release was published.\n\n"
        "- **Candidate SHA-256 (public certificate metadata):**\n"
        f"  `{norm}`\n"
        f"- **Certificate Owner:** `{owner_dn}`\n"
        "- **Source:** Directly extracted from the existing configured production keystore alias via `keytool` (NOT derived from an APK).\n\n"
        "### How to Approve & Unblock Production Releases\n"
        "1. Confirm the candidate SHA-256 above matches your official backed-up production keystore.\n"
        "2. Configure **`ANDROID_SIGNING_CERT_SHA256`** with that exact 64-character lowercase hex value at:\n"
        f"   - **Secret (preferred):** `https://github.com/{repo}/settings/secrets/actions`\n"
        f"   - **Or Variable:** `https://github.com/{repo}/settings/variables/actions`\n"
        "3. Re-run **Android Production Release** (this does not rotate or modify any of the four existing keystore secrets).\n"
    )
    if summary_path:
        p = Path(summary_path)
        p.parent.mkdir(parents=True, exist_ok=True)
        with p.open("a", encoding="utf-8") as f:
            f.write(markdown + "\n")
    return markdown


def parse_semver(version: str) -> tuple[int, int, int]:
    m = SEMVER_TAG_RE.match(version.strip())
    if not m:
        raise ReleaseGateError(f"Invalid Semantic Version '{version}'. Expected MAJOR.MINOR.PATCH.")
    major = int(m.group(1))
    minor = int(m.group(2))
    patch = int(m.group(3)) if m.group(3) is not None else 0
    return major, minor, patch


def format_semver(ver: tuple[int, int, int]) -> str:
    return f"{ver[0]}.{ver[1]}.{ver[2]}"


def bump_semver(current: str, release_type: str) -> str:
    major, minor, patch = parse_semver(current)
    rt = release_type.strip().lower()
    if rt == "patch":
        return format_semver((major, minor, patch + 1))
    if rt == "minor":
        return format_semver((major, minor + 1, 0))
    if rt == "major":
        return format_semver((major + 1, 0, 0))
    raise ReleaseGateError(f"Unsupported release_type '{release_type}'. Allowed: patch, minor, major.")


def compute_file_sha256(file_path: Path) -> str:
    h = hashlib.sha256()
    with file_path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def find_sdk_tool(tool_name: str) -> str:
    roots = [
        os.environ.get("ANDROID_HOME", ""),
        os.environ.get("ANDROID_SDK_ROOT", ""),
    ]
    candidates: list[Path] = []
    for root in roots:
        if not root:
            continue
        bt = Path(root) / "build-tools"
        if bt.is_dir():
            for child in sorted(bt.iterdir()):
                exe = child / tool_name
                if exe.is_file():
                    candidates.append(exe)
        pt = Path(root) / "platform-tools" / tool_name
        if pt.is_file():
            candidates.append(pt)
    if candidates:
        return str(candidates[-1])
    on_path = shutil.which(tool_name)
    if on_path:
        return on_path
    raise ReleaseGateError(f"Required Android SDK tool '{tool_name}' not found in ANDROID_HOME/ANDROID_SDK_ROOT/PATH.")


def fetch_github_releases_and_tags(
    repo: str,
    token: str | None = None,
) -> tuple[list[dict[str, Any]], set[str]]:
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "DOOM-Android-Release-Gate/1.0",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"

    def _get_json(url: str) -> Any:
        req = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            raise ReleaseGateError(f"GitHub API HTTP {e.code} for {url}: {body[:300]}") from e
        except Exception as e:
            raise ReleaseGateError(f"GitHub API request failed for {url}: {e}") from e

    releases_raw = _get_json(f"https://api.github.com/repos/{repo}/releases?per_page=100")
    tags_raw = _get_json(f"https://api.github.com/repos/{repo}/tags?per_page=100")

    releases = [r for r in releases_raw if not r.get("draft", False)]
    tags = {t["name"] for t in tags_raw if isinstance(t, dict) and t.get("name")}
    return releases, tags


def read_local_git_tags(repo_root: Path) -> set[str]:
    if not (repo_root / ".git").exists():
        return set()
    proc = subprocess.run(
        ["git", "tag", "-l"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise ReleaseGateError(f"Failed to read git tags: {proc.stderr.strip()}")
    return {line.strip() for line in proc.stdout.splitlines() if line.strip()}


def parse_version_code_from_release_body(body: str | None) -> int | None:
    if not body:
        return None
    for pat in (
        r"versionCode\D+(\d+)",
        r"Version Code\D+(\d+)",
        r"\(Code:\s*`?(\d+)`?\)",
    ):
        m = re.search(pat, body, re.IGNORECASE)
        if m:
            return int(m.group(1))
    return None


@dataclass
class VersionAllocation:
    nextVersionName: str
    nextVersionCode: int
    nextTag: str
    previousMaxVersionCode: int
    previousHighestVersionName: str
    releaseType: str
    deletedReleasesDetected: list[str]


def load_ledger(ledger_path: Path) -> dict[str, Any]:
    if not ledger_path.is_file():
        raise ReleaseGateError(f"Permanent version ledger missing at '{ledger_path}'.")
    try:
        data = json.loads(ledger_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e:
        raise ReleaseGateError(f"Malformed version ledger JSON at '{ledger_path}': {e}") from e
    if not isinstance(data.get("releases"), list):
        raise ReleaseGateError("Version ledger 'releases' must be a JSON array.")
    return data


def normalize_legacy_tag(tag: str) -> str:
    """Normalize any semver-like tag (e.g. '1.0', 'v1.0', '1.0.0') to canonical strict 'vMAJOR.MINOR.PATCH'."""
    m = SEMVER_TAG_RE.match(tag.strip())
    if not m:
        return tag.strip()
    major = int(m.group(1))
    minor = int(m.group(2))
    patch = int(m.group(3)) if m.group(3) is not None else 0
    return f"v{major}.{minor}.{patch}"


def is_legacy_tag(tag: str) -> bool:
    """Check if tag is a legacy tag (e.g. '1.0' or 'v1.0' without patch, or without leading 'v')."""
    t = tag.strip()
    if STRICT_SEMVER_TAG_RE.match(t):
        return False
    return bool(SEMVER_TAG_RE.match(t))


def validate_ledger(
    ledger: dict[str, Any],
    trusted_cert_sha256: str | None = None,
) -> dict[str, Any]:
    """Validate structural, monotonic, tag, commit, and signing continuity invariants of version-ledger.json."""
    if ledger.get("schemaVersion") != 1:
        raise ReleaseGateError(f"Unsupported ledger schemaVersion '{ledger.get('schemaVersion')}'. Expected 1.")
    app_id = str(ledger.get("applicationId", "")).strip()
    if not app_id or "." not in app_id:
        raise ReleaseGateError(f"Invalid ledger applicationId '{app_id}'.")
    min_sdk = int(ledger.get("minSdk", 0))
    target_sdk = int(ledger.get("targetSdk", 0))
    if min_sdk <= 0 or target_sdk < min_sdk:
        raise ReleaseGateError(f"Invalid ledger SDK range minSdk={min_sdk}, targetSdk={target_sdk}.")

    base_name = str(ledger.get("baseVersionName", "")).strip()
    if not STRICT_SEMVER_RE.match(base_name):
        raise ReleaseGateError(f"Invalid ledger baseVersionName '{base_name}'. Expected MAJOR.MINOR.PATCH.")
    highest_name = str(ledger.get("highestVersionName", base_name)).strip()
    if not STRICT_SEMVER_RE.match(highest_name):
        raise ReleaseGateError(f"Invalid ledger highestVersionName '{highest_name}'. Expected MAJOR.MINOR.PATCH.")
    highest_declared_sv = parse_semver(highest_name)

    base_code = int(ledger.get("baseVersionCode", 0))
    max_hist_code = int(ledger.get("maxHistoricalVersionCode", 0))
    if base_code < 1 or max_hist_code < base_code:
        raise ReleaseGateError(
            f"Invalid ledger versionCode bounds: baseVersionCode={base_code}, maxHistoricalVersionCode={max_hist_code}."
        )

    entries = ledger.get("releases")
    if not isinstance(entries, list):
        raise ReleaseGateError("Version ledger 'releases' must be a JSON array.")

    seen_codes: set[int] = set()
    seen_tags: set[str] = set()
    seen_names: set[str] = set()
    prev_code = 0
    max_entry_code = base_code
    max_entry_sv = parse_semver(base_name)
    pinned_cert = ""

    for idx, entry in enumerate(entries):
        if not isinstance(entry, dict):
            raise ReleaseGateError(f"Ledger entry #{idx} is not a JSON object.")
        is_legacy = bool(entry.get("isLegacy", False))
        vname = str(entry.get("versionName", "")).strip()
        if not STRICT_SEMVER_RE.match(vname):
            raise ReleaseGateError(f"Ledger entry #{idx} has invalid versionName '{vname}'. Expected MAJOR.MINOR.PATCH.")
        tag = str(entry.get("gitTag", "")).strip()
        expected_tag = f"v{vname}"
        if not is_legacy and tag != expected_tag:
            raise ReleaseGateError(f"Ledger entry #{idx} tag mismatch: gitTag='{tag}', expected '{expected_tag}'.")
        if is_legacy and not SEMVER_TAG_RE.match(tag):
            raise ReleaseGateError(f"Ledger entry #{idx} has invalid legacy gitTag '{tag}'.")
        try:
            vcode = int(entry.get("versionCode", 0))
        except (TypeError, ValueError) as exc:
            raise ReleaseGateError(f"Ledger entry #{idx} has non-integer versionCode.") from exc
        if vcode <= 0:
            raise ReleaseGateError(f"Ledger entry #{idx} has invalid versionCode {vcode}.")
        if vcode in seen_codes:
            raise ReleaseGateError(f"Ledger contains duplicate historical versionCode {vcode}.")
        if vcode <= prev_code:
            raise ReleaseGateError(
                f"Ledger versionCode monotonicity violation at '{tag}': {vcode} <= previous entry {prev_code}."
            )
        if tag in seen_tags or vname in seen_names:
            raise ReleaseGateError(f"Ledger contains duplicate tag or versionName '{tag}'.")

        commit_sha = str(entry.get("commitSha", "")).strip().lower()
        if not HEX40_RE.match(commit_sha):
            raise ReleaseGateError(f"Ledger entry '{tag}' has invalid 40-hex commitSha '{commit_sha}'.")

        published_at = str(entry.get("publishedAtUtc", "")).strip()
        if not ISO_UTC_RE.match(published_at):
            raise ReleaseGateError(
                f"Ledger entry '{tag}' has invalid publishedAtUtc '{published_at}'. Expected YYYY-MM-DDTHH:MM:SSZ."
            )
        try:
            datetime.strptime(published_at, "%Y-%m-%dT%H:%M:%SZ")
        except ValueError as exc:
            raise ReleaseGateError(f"Ledger entry '{tag}' has invalid UTC timestamp '{published_at}'.") from exc

        if is_legacy:
            cert = normalize_sha256(str(entry.get("signingCertSha256", "")))
            if cert:
                if cert == KNOWN_DEBUG_CERT_SHA256:
                    raise ReleaseGateError(f"Ledger entry '{tag}' references forbidden debug signing certificate.")
                if pinned_cert and cert != pinned_cert:
                    raise ReleaseGateError(
                        f"Ledger signing continuity violation at '{tag}': cert '{cert}' != previous cert '{pinned_cert}'."
                    )
                pinned_cert = cert
        else:
            cert = normalize_sha256(str(entry.get("signingCertSha256", "")))
            if not cert:
                raise ReleaseGateError(f"Ledger entry '{tag}' has missing or invalid signingCertSha256.")
            if cert == KNOWN_DEBUG_CERT_SHA256:
                raise ReleaseGateError(f"Ledger entry '{tag}' references forbidden debug signing certificate.")
            if pinned_cert and cert != pinned_cert:
                raise ReleaseGateError(
                    f"Ledger signing continuity violation at '{tag}': cert '{cert}' != previous cert '{pinned_cert}'."
                )
            pinned_cert = cert

            apk_sha = normalize_sha256(str(entry.get("apkSha256", "")))
            if not apk_sha:
                raise ReleaseGateError(f"Ledger entry '{tag}' has missing or invalid apkSha256.")

            apk_size = int(entry.get("apkSizeBytes", 0) or 0)
            if apk_size <= 0:
                raise ReleaseGateError(f"Ledger entry '{tag}' has invalid apkSizeBytes {apk_size}.")

        entry_app_id = str(entry.get("applicationId", "")).strip()
        if entry_app_id != app_id:
            raise ReleaseGateError(
                f"Ledger entry '{tag}' applicationId '{entry_app_id}' != ledger applicationId '{app_id}'."
            )

        seen_codes.add(vcode)
        seen_tags.add(tag)
        seen_names.add(vname)
        prev_code = vcode
        max_entry_code = max(max_entry_code, vcode)
        sv = parse_semver(vname)
        if sv > max_entry_sv:
            max_entry_sv = sv

    if max_hist_code < max_entry_code:
        raise ReleaseGateError(
            f"Ledger maxHistoricalVersionCode ({max_hist_code}) < highest entry versionCode ({max_entry_code})."
        )
    if highest_declared_sv < max_entry_sv:
        raise ReleaseGateError(
            f"Ledger highestVersionName ('{highest_name}') < highest entry versionName ('{format_semver(max_entry_sv)}')."
        )

    configured_cert = normalize_sha256(
        trusted_cert_sha256
        or str(ledger.get("trustedSigningCertSha256") or ledger.get("pinnedSigningCertSha256") or "")
        or os.environ.get("ANDROID_SIGNING_CERT_SHA256", "")
    )
    if configured_cert:
        if configured_cert == KNOWN_DEBUG_CERT_SHA256:
            raise ReleaseGateError("Forbidden debug signing certificate specified as trusted certificate.")
        if pinned_cert and pinned_cert != configured_cert:
            raise ReleaseGateError(
                f"Ledger signing continuity violation: pinned cert '{pinned_cert}' != trusted cert '{configured_cert}'."
            )
        pinned_cert = pinned_cert or configured_cert

    return {
        "valid": True,
        "entryCount": len(entries),
        "maxHistoricalVersionCode": max_hist_code,
        "highestVersionName": format_semver(highest_declared_sv),
        "pinnedSigningCertSha256": pinned_cert or None,
    }


def reconcile_and_allocate(
    ledger: dict[str, Any],
    release_type: str,
    github_releases: list[dict[str, Any]],
    git_tags: set[str],
    skip_tag_check_for_commit_tag: bool = False,
    trusted_cert_sha256: str | None = None,
) -> VersionAllocation:
    rt = release_type.strip().lower()
    if rt not in {"patch", "minor", "major"}:
        raise ReleaseGateError(f"Invalid release_type '{release_type}'. Must be patch, minor, or major.")

    validate_ledger(ledger, trusted_cert_sha256=trusted_cert_sha256)

    ledger_releases: list[dict[str, Any]] = ledger.get("releases", [])
    ledger_by_tag: dict[str, dict[str, Any]] = {}
    max_ledger_code = int(ledger.get("baseVersionCode", 1))
    max_ledger_code = max(max_ledger_code, int(ledger.get("maxHistoricalVersionCode", 1)))
    highest_semver = parse_semver(str(ledger.get("highestVersionName", ledger.get("baseVersionName", "1.0.0"))))

    seen_codes: set[int] = set()
    for entry in ledger_releases:
        tag = str(entry.get("gitTag", "")).strip()
        vname = str(entry.get("versionName", "")).strip()
        vcode = int(entry.get("versionCode", 0))
        if not tag or not vname or vcode <= 0:
            raise ReleaseGateError(f"Corrupt ledger entry encountered: {entry}")
        if vcode in seen_codes:
            raise ReleaseGateError(f"Ledger contains duplicate historical versionCode {vcode}.")
        seen_codes.add(vcode)
        ledger_by_tag[tag] = entry
        canonical_tag = normalize_legacy_tag(tag)
        ledger_by_tag[canonical_tag] = entry
        max_ledger_code = max(max_ledger_code, vcode)
        sv = parse_semver(vname)
        if sv > highest_semver:
            highest_semver = sv

    # Reconcile GitHub Releases against ledger: every published GitHub release MUST be known in ledger
    # or recognized as historical baseline.
    gh_tags: set[str] = set()
    for rel in github_releases:
        tag = str(rel.get("tag_name", "")).strip()
        if not tag:
            continue
        if not (STRICT_SEMVER_TAG_RE.match(tag) or SEMVER_TAG_RE.match(tag)):
            raise ReleaseGateError(
                f"Published GitHub Release tag '{tag}' does not match required format vMAJOR.MINOR.PATCH or legacy SemVer."
            )
        gh_tags.add(tag)
        canonical_tag = normalize_legacy_tag(tag)
        entry = ledger_by_tag.get(tag) or ledger_by_tag.get(canonical_tag)
        if not entry:
            # Reconcile historical baseline release (e.g. 1.0 or v1.0.0) matching ledger baseVersionName
            sv = parse_semver(tag)
            base_sv = parse_semver(str(ledger.get("baseVersionName", "1.0.0")))
            if sv <= base_sv and (len(ledger_releases) == 0 or all(r.get("isLegacy") for r in ledger_releases)):
                body_code = parse_version_code_from_release_body(rel.get("body"))
                hist_code = body_code or int(ledger.get("baseVersionCode", 1))
                max_ledger_code = max(max_ledger_code, hist_code)
                if sv > highest_semver:
                    highest_semver = sv
                continue
            raise ReleaseGateError(
                f"Ledger reconciliation mismatch: GitHub Release '{tag}' exists upstream but is missing from release/version-ledger.json. Manual reconciliation is required."
            )

        body_code = parse_version_code_from_release_body(rel.get("body"))
        if body_code is not None and body_code != int(entry["versionCode"]):
            raise ReleaseGateError(
                f"Ledger reconciliation mismatch for '{tag}': GitHub Release body reports versionCode {body_code}, ledger has {entry['versionCode']}."
            )
        sv = parse_semver(tag)
        if sv > highest_semver:
            highest_semver = sv

    # Reconcile release-shaped Git tags against ledger.
    for tag in git_tags:
        if SEMVER_TAG_RE.match(tag):
            canonical_tag = normalize_legacy_tag(tag)
            if tag not in ledger_by_tag and canonical_tag not in ledger_by_tag:
                sv = parse_semver(tag)
                base_sv = parse_semver(str(ledger.get("baseVersionName", "1.0.0")))
                if sv <= base_sv and (len(ledger_releases) == 0 or all(r.get("isLegacy") for r in ledger_releases)):
                    continue
                raise ReleaseGateError(
                    f"Ledger reconciliation mismatch: Git tag '{tag}' exists without a corresponding entry in release/version-ledger.json. Manual reconciliation is required."
                )

    # Detect deleted GitHub releases; retain ledger history & never decrease versionCode.
    gh_canonical_tags = {normalize_legacy_tag(t) for t in gh_tags} | gh_tags
    deleted_releases = [
        str(t.get("gitTag")) for t in ledger_releases
        if str(t.get("gitTag")) not in gh_canonical_tags
        and normalize_legacy_tag(str(t.get("gitTag"))) not in gh_canonical_tags
    ]

    next_version_name = bump_semver(format_semver(highest_semver), rt)
    next_version_code = max_ledger_code + 1
    next_tag = f"v{next_version_name}"

    if not skip_tag_check_for_commit_tag:
        git_canonical_tags = {normalize_legacy_tag(t) for t in git_tags} | git_tags
        if next_tag in git_canonical_tags:
            raise ReleaseGateError(f"Release tag '{next_tag}' already exists in Git tags. Refusing to overwrite.")
        if next_tag in gh_canonical_tags:
            raise ReleaseGateError(f"GitHub Release '{next_tag}' already exists. Refusing to overwrite.")
        if next_tag in ledger_by_tag:
            raise ReleaseGateError(f"Version ledger already contains '{next_tag}'. Refusing to reuse tag.")

    if next_version_code <= max_ledger_code or next_version_code in seen_codes:
        raise ReleaseGateError(
            f"Version monotonicity violation: allocated versionCode {next_version_code} is not strictly greater than max historical {max_ledger_code}."
        )

    return VersionAllocation(
        nextVersionName=next_version_name,
        nextVersionCode=next_version_code,
        nextTag=next_tag,
        previousMaxVersionCode=max_ledger_code,
        previousHighestVersionName=format_semver(highest_semver),
        releaseType=rt,
        deletedReleasesDetected=deleted_releases,
    )


@dataclass
class ApkVerificationResult:
    apkPath: str
    applicationId: str
    versionCode: int
    versionName: str
    minSdk: int
    targetSdk: int
    signingCertSha256: str
    signingCertDn: str
    apkSha256: str
    apkSizeBytes: int
    packagedAbis: list[str]


def verify_apk_gate(
    apk_path: Path,
    expected_application_id: str,
    expected_version_code: int,
    expected_version_name: str,
    min_historical_version_code: int,
    expected_min_sdk: int,
    expected_target_sdk: int,
    expected_abis: list[str],
    trusted_cert_sha256: str,
    apksigner_cmd: str | None = None,
    aapt2_cmd: str | None = None,
    runner: Callable[..., subprocess.CompletedProcess[str]] = subprocess.run,
) -> ApkVerificationResult:
    if not apk_path.is_file() or apk_path.stat().st_size == 0:
        raise ReleaseGateError(f"APK file not found or empty at '{apk_path}'.")

    trusted_norm = validate_trusted_fingerprint(trusted_cert_sha256)

    apksigner_bin = apksigner_cmd or find_sdk_tool("apksigner")
    aapt2_bin = aapt2_cmd or find_sdk_tool("aapt2")

    # 1. Verify cryptographic APK signature & extract signing certificate fingerprint.
    sig_proc = runner(
        [apksigner_bin, "verify", "--verbose", "--print-certs", str(apk_path)],
        capture_output=True,
        text=True,
        check=False,
    )
    if sig_proc.returncode != 0:
        detail = (sig_proc.stderr or sig_proc.stdout).strip()
        raise ReleaseGateError(f"APK signature verification failed (unsigned or invalid signature): {detail}")

    sig_output = f"{sig_proc.stdout}\n{sig_proc.stderr}"
    sha_matches = re.findall(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", sig_output)
    dn_matches = re.findall(r"certificate DN:\s*(.+)", sig_output)

    if not sha_matches:
        raise ReleaseGateError("apksigner did not output a certificate SHA-256 digest. Refusing unsigned or malformed APK.")

    actual_cert_sha256 = normalize_sha256(sha_matches[0])
    if not actual_cert_sha256:
        raise ReleaseGateError(f"Extracted invalid certificate SHA-256 digest '{sha_matches[0]}'.")

    actual_dn = dn_matches[0].strip() if dn_matches else "Unknown"
    if actual_cert_sha256 == KNOWN_DEBUG_CERT_SHA256 or (
        "CN=Android Debug" in actual_dn and "O=Android" in actual_dn
    ):
        raise ReleaseGateError(
            f"DEBUG-SIGNED APK REJECTED: APK was signed with debug certificate ({actual_cert_sha256}, {actual_dn}). Production releases must use the production signing key."
        )

    # Multiple unique certs across v1/v2/v3 blocks? Ensure consistency.
    distinct_certs = {normalize_sha256(x) for x in sha_matches if normalize_sha256(x)}
    if len(distinct_certs) != 1:
        raise ReleaseGateError(f"APK contains inconsistent signing certificates across signature schemes: {sorted(distinct_certs)}")

    if actual_cert_sha256 != trusted_norm:
        raise ReleaseGateError(
            f"SIGNING CERTIFICATE MISMATCH! APK cert SHA-256 '{actual_cert_sha256}' != trusted ANDROID_SIGNING_CERT_SHA256 '{trusted_norm}'. Releasing halted; do NOT overwrite trusted fingerprint automatically."
        )

    # 2. Extract and verify APK binary manifest identity & version metadata.
    badging_proc = runner(
        [aapt2_bin, "dump", "badging", str(apk_path)],
        capture_output=True,
        text=True,
        check=False,
    )
    if badging_proc.returncode != 0:
        raise ReleaseGateError(f"aapt2 dump badging failed: {badging_proc.stderr.strip()}")
    badging = badging_proc.stdout

    pkg_m = re.search(r"package:\s+name='([^']+)'\s+versionCode='(\d+)'\s+versionName='([^']*)'", badging)
    if not pkg_m:
        raise ReleaseGateError("Unable to parse package name, versionCode, and versionName from aapt2 dump badging.")

    apk_app_id = pkg_m.group(1)
    apk_ver_code = int(pkg_m.group(2))
    apk_ver_name = pkg_m.group(3)

    if apk_app_id != expected_application_id:
        raise ReleaseGateError(
            f"APPLICATION_ID MISMATCH: APK package '{apk_app_id}' != expected '{expected_application_id}'."
        )

    if apk_ver_code <= min_historical_version_code:
        raise ReleaseGateError(
            f"VERSION_CODE GATE FAILED: APK versionCode ({apk_ver_code}) <= max historical versionCode ({min_historical_version_code})."
        )
    if apk_ver_code != expected_version_code:
        raise ReleaseGateError(
            f"APK versionCode ({apk_ver_code}) != allocated versionCode ({expected_version_code})."
        )
    if apk_ver_name != expected_version_name:
        raise ReleaseGateError(
            f"APK versionName ('{apk_ver_name}') != allocated versionName ('{expected_version_name}')."
        )

    min_sdk_m = re.search(r"minSdkVersion:'(\d+)'", badging)
    target_sdk_m = re.search(r"targetSdkVersion:'(\d+)'", badging)
    apk_min_sdk = int(min_sdk_m.group(1)) if min_sdk_m else -1
    apk_target_sdk = int(target_sdk_m.group(1)) if target_sdk_m else -1
    if apk_min_sdk != expected_min_sdk:
        raise ReleaseGateError(f"minSdk mismatch: APK has {apk_min_sdk}, expected {expected_min_sdk}.")
    if apk_target_sdk != expected_target_sdk:
        raise ReleaseGateError(f"targetSdk mismatch: APK has {apk_target_sdk}, expected {expected_target_sdk}.")

    # 3. Inspect packaged native ABI directories.
    with zipfile.ZipFile(apk_path, "r") as zf:
        packaged_abis = sorted(
            {
                parts.split("/")[1]
                for parts in zf.namelist()
                if parts.startswith("lib/") and len(parts.split("/")) >= 3 and parts.split("/")[2]
            }
        )
    missing_abis = [abi for abi in expected_abis if abi not in packaged_abis]
    if missing_abis:
        raise ReleaseGateError(
            f"ABI PACKAGING GATE FAILED: Missing required ABIs {missing_abis}; found packaged ABIs {packaged_abis}."
        )

    apk_sha256 = compute_file_sha256(apk_path)
    apk_size = apk_path.stat().st_size

    return ApkVerificationResult(
        apkPath=str(apk_path),
        applicationId=apk_app_id,
        versionCode=apk_ver_code,
        versionName=apk_ver_name,
        minSdk=apk_min_sdk,
        targetSdk=apk_target_sdk,
        signingCertSha256=actual_cert_sha256,
        signingCertDn=actual_dn,
        apkSha256=apk_sha256,
        apkSizeBytes=apk_size,
        packagedAbis=packaged_abis,
    )


@dataclass
class UpdateCompatResult:
    staticCheckPassed: bool
    installTestStatus: str  # "PASSED" | "BLOCKED" | "FAILED"
    detail: str
    previousVersionCode: int | None = None
    newVersionCode: int | None = None


def check_update_compatibility(
    new_apk: Path,
    trusted_cert_sha256: str,
    expected_application_id: str,
    previous_apk: Path | None = None,
    adb_cmd: str | None = None,
    apksigner_cmd: str | None = None,
    aapt2_cmd: str | None = None,
    runner: Callable[..., subprocess.CompletedProcess[str]] = subprocess.run,
) -> UpdateCompatResult:
    """
    Verifies Android update compatibility:
      - If previous_apk is present, verifies identical signing cert & applicationId + strictly greater versionCode.
      - If an online Android device/emulator is reachable via adb AND previous_apk is present, installs prev_apk then updates via `adb install -r` without uninstalling and verifies dumpsys versionCode.
      - If previous_apk or live Android target is unavailable, explicitly returns installTestStatus='BLOCKED' (never fake PASS).
    """
    if previous_apk is None or not previous_apk.is_file():
        return UpdateCompatResult(
            staticCheckPassed=True,
            installTestStatus="BLOCKED",
            detail="BLOCKED: No previous production APK available to perform Android update-installation test.",
        )

    apksigner_bin = apksigner_cmd or find_sdk_tool("apksigner")
    aapt2_bin = aapt2_cmd or find_sdk_tool("aapt2")
    trusted_norm = normalize_sha256(trusted_cert_sha256)

    def _inspect_basic(path: Path) -> tuple[str, int, str]:
        sig = runner([apksigner_bin, "verify", "--verbose", "--print-certs", str(path)], capture_output=True, text=True, check=False)
        if sig.returncode != 0:
            raise ReleaseGateError(f"APK '{path}' failed apksigner verification during update compatibility check.")
        m_sha = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", f"{sig.stdout}\n{sig.stderr}")
        if not m_sha:
            raise ReleaseGateError(f"No cert SHA-256 extracted from '{path}'.")
        cert = normalize_sha256(m_sha.group(1))
        bad = runner([aapt2_bin, "dump", "badging", str(path)], capture_output=True, text=True, check=False)
        if bad.returncode != 0:
            raise ReleaseGateError(f"Failed aapt2 dump badging on '{path}'.")
        m_pkg = re.search(r"package:\s+name='([^']+)'\s+versionCode='(\d+)'", bad.stdout)
        if not m_pkg:
            raise ReleaseGateError(f"Failed to read package metadata on '{path}'.")
        return m_pkg.group(1), int(m_pkg.group(2)), cert

    prev_pkg, prev_code, prev_cert = _inspect_basic(previous_apk)
    new_pkg, new_code, new_cert = _inspect_basic(new_apk)

    if prev_pkg != expected_application_id or new_pkg != expected_application_id:
        raise ReleaseGateError(f"Update compatibility package mismatch: prev={prev_pkg}, new={new_pkg}, expected={expected_application_id}")
    if prev_cert != trusted_norm or new_cert != trusted_norm or prev_cert != new_cert:
        raise ReleaseGateError(f"Update compatibility certificate mismatch: prev={prev_cert}, new={new_cert}, trusted={trusted_norm}")
    if new_code <= prev_code:
        raise ReleaseGateError(f"Update compatibility versionCode failure: new={new_code} <= prev={prev_code}")

    # Attempt real PackageManager update test if adb and an online Android target exist.
    adb_bin = adb_cmd or shutil.which("adb")
    if not adb_bin:
        return UpdateCompatResult(
            staticCheckPassed=True,
            installTestStatus="BLOCKED",
            detail="BLOCKED: adb unavailable in CI/build environment; static cert/package/versionCode compatibility passed.",
            previousVersionCode=prev_code,
            newVersionCode=new_code,
        )

    dev_proc = runner([adb_bin, "devices"], capture_output=True, text=True, check=False)
    online_devices = [
        line.split()[0]
        for line in dev_proc.stdout.splitlines()[1:]
        if line.strip() and len(line.split()) >= 2 and line.split()[1] == "device"
    ]
    if not online_devices:
        return UpdateCompatResult(
            staticCheckPassed=True,
            installTestStatus="BLOCKED",
            detail="BLOCKED: No online Android device/emulator attached to run adb install -r update test.",
            previousVersionCode=prev_code,
            newVersionCode=new_code,
        )

    serial = online_devices[0]
    runner([adb_bin, "-s", serial, "uninstall", expected_application_id], capture_output=True, text=True, check=False)

    inst_prev = runner([adb_bin, "-s", serial, "install", str(previous_apk)], capture_output=True, text=True, check=False)
    if inst_prev.returncode != 0 or "Success" not in f"{inst_prev.stdout}{inst_prev.stderr}":
        return UpdateCompatResult(
            staticCheckPassed=True,
            installTestStatus="FAILED",
            detail=f"Failed installing baseline previous APK ({prev_code}): {inst_prev.stderr or inst_prev.stdout}".strip(),
            previousVersionCode=prev_code,
            newVersionCode=new_code,
        )

    # Install new APK in-place as an Android update (-r, WITHOUT uninstalling previous APK).
    inst_new = runner([adb_bin, "-s", serial, "install", "-r", str(new_apk)], capture_output=True, text=True, check=False)
    if inst_new.returncode != 0 or "Success" not in f"{inst_new.stdout}{inst_new.stderr}":
        return UpdateCompatResult(
            staticCheckPassed=True,
            installTestStatus="FAILED",
            detail=f"Android PackageManager rejected in-place update ({prev_code} -> {new_code}): {inst_new.stderr or inst_new.stdout}".strip(),
            previousVersionCode=prev_code,
            newVersionCode=new_code,
        )

    dumpsys = runner([adb_bin, "-s", serial, "shell", "dumpsys", "package", expected_application_id], capture_output=True, text=True, check=False)
    m_installed = re.search(r"versionCode=(\d+)", dumpsys.stdout)
    installed_code = int(m_installed.group(1)) if m_installed else -1
    if installed_code != new_code:
        return UpdateCompatResult(
            staticCheckPassed=True,
            installTestStatus="FAILED",
            detail=f"Post-update dumpsys versionCode mismatch: expected {new_code}, installed {installed_code}.",
            previousVersionCode=prev_code,
            newVersionCode=new_code,
        )

    return UpdateCompatResult(
        staticCheckPassed=True,
        installTestStatus="PASSED",
        detail=f"Android PackageManager accepted in-place update from versionCode {prev_code} to {new_code} on {serial}.",
        previousVersionCode=prev_code,
        newVersionCode=new_code,
    )


def record_ledger_entry(
    ledger_path: Path,
    verification: ApkVerificationResult,
    commit_sha: str,
    git_tag: str,
    release_type: str,
    published_at_utc: str | None = None,
) -> dict[str, Any]:
    ledger = load_ledger(ledger_path)
    validate_ledger(ledger)
    ts = published_at_utc or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    expected_tag = f"v{verification.versionName}"
    if not STRICT_SEMVER_RE.match(verification.versionName):
        raise ReleaseGateError(f"Cannot record ledger entry: invalid versionName '{verification.versionName}'.")
    if git_tag != expected_tag:
        raise ReleaseGateError(
            f"Cannot record ledger entry: gitTag '{git_tag}' does not match expected '{expected_tag}'."
        )
    norm_commit = commit_sha.strip().lower()
    if not HEX40_RE.match(norm_commit):
        raise ReleaseGateError(f"Cannot record ledger entry: invalid 40-hex commitSha '{commit_sha}'.")
    norm_cert = validate_trusted_fingerprint(verification.signingCertSha256)

    for existing in ledger["releases"]:
        if existing.get("gitTag") == git_tag:
            raise ReleaseGateError(f"Cannot record ledger entry: gitTag '{git_tag}' already exists.")
        if int(existing.get("versionCode", 0)) == verification.versionCode:
            raise ReleaseGateError(f"Cannot record ledger entry: versionCode {verification.versionCode} already exists.")
        existing_cert = normalize_sha256(str(existing.get("signingCertSha256", "")))
        if existing_cert and existing_cert != norm_cert:
            raise ReleaseGateError(
                f"Cannot record ledger entry: signing cert '{norm_cert}' != historical cert '{existing_cert}'."
            )

    new_entry = {
        "versionName": verification.versionName,
        "versionCode": verification.versionCode,
        "releaseType": release_type,
        "commitSha": norm_commit,
        "gitTag": git_tag,
        "applicationId": verification.applicationId,
        "minSdk": verification.minSdk,
        "targetSdk": verification.targetSdk,
        "signingCertSha256": norm_cert,
        "apkSha256": verification.apkSha256,
        "apkSizeBytes": verification.apkSizeBytes,
        "abis": verification.packagedAbis,
        "publishedAtUtc": ts,
    }
    ledger["releases"].append(new_entry)
    ledger["maxHistoricalVersionCode"] = max(int(ledger.get("maxHistoricalVersionCode", 1)), verification.versionCode)
    current_hi = parse_semver(str(ledger.get("highestVersionName", "1.0.0")))
    new_sv = parse_semver(verification.versionName)
    if new_sv > current_hi:
        ledger["highestVersionName"] = verification.versionName

    validate_ledger(ledger)
    ledger_path.write_text(json.dumps(ledger, indent=2) + "\n", encoding="utf-8")
    return ledger


def verify_release_assets(
    assets: list[dict[str, Any]],
    expected_asset_name: str = RELEASE_APK_ASSET_NAME,
    expected_size_bytes: int | None = None,
    draft: bool = False,
    prerelease: bool = False,
    repo: str = DEFAULT_GITHUB_REPO,
) -> dict[str, Any]:
    """Enforce APK-only official GitHub Release invariant (exactly one production APK asset)."""
    if draft:
        raise ReleaseGateError("RELEASE PUBLISH GATE FAILED: Release is marked as draft.")
    if prerelease:
        raise ReleaseGateError("RELEASE PUBLISH GATE FAILED: Release is marked as prerelease.")
    if len(assets) != 1:
        names = [str(a.get("name", "<unnamed>")) for a in assets]
        raise ReleaseGateError(
            f"APK-ONLY ASSET GATE FAILED: Expected exactly 1 uploaded asset ('{expected_asset_name}'), found {len(assets)}: {names}."
        )
    asset = assets[0]
    name = str(asset.get("name", "")).strip()
    if name != expected_asset_name:
        raise ReleaseGateError(
            f"APK-ONLY ASSET GATE FAILED: Expected uploaded asset '{expected_asset_name}', found '{name}'."
        )
    size = int(asset.get("size", 0) or 0)
    if size <= 0:
        raise ReleaseGateError(f"APK-ONLY ASSET GATE FAILED: Uploaded asset '{name}' has invalid size ({size} bytes).")
    if expected_size_bytes is not None and size != expected_size_bytes:
        raise ReleaseGateError(
            f"APK-ONLY ASSET GATE FAILED: Uploaded asset size ({size}) != verified local APK size ({expected_size_bytes})."
        )
    dl_url = str(asset.get("browser_download_url", "")).strip()
    expected_prefix = f"https://github.com/{repo}/releases/download/"
    if not dl_url.startswith(expected_prefix) or "/actions/artifacts" in dl_url.lower():
        raise ReleaseGateError(
            f"APK-ONLY ASSET GATE FAILED: Asset download URL '{dl_url}' is outside '{expected_prefix}'."
        )
    return {
        "name": name,
        "sizeBytes": size,
        "downloadUrl": dl_url,
        "latestDirectUrl": f"https://github.com/{repo}/releases/latest/download/{expected_asset_name}",
    }


def fetch_github_release_by_tag(repo: str, tag: str, token: str | None = None) -> dict[str, Any]:
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "DOOM-Android-Release-Gate/1.0",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    url = f"https://api.github.com/repos/{repo}/releases/tags/{tag}"
    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")
        raise ReleaseGateError(f"GitHub API HTTP {e.code} for release tag '{tag}': {body[:300]}") from e
    except Exception as e:
        raise ReleaseGateError(f"GitHub API request failed for release tag '{tag}': {e}") from e


def update_readme_release_metadata(
    readme_path: Path,
    version_name: str,
    version_code: int,
    release_date_utc: str,
    tag_name: str,
    apk_sha256: str,
    apk_size_bytes: int,
    repo: str = DEFAULT_GITHUB_REPO,
) -> bool:
    """Update only the marked release-metadata block inside readme.md."""
    if not readme_path.is_file():
        return False
    text = readme_path.read_text(encoding="utf-8")
    start_idx = text.find(README_META_START)
    end_idx = text.find(README_META_END)
    if start_idx == -1 or end_idx == -1 or end_idx <= start_idx:
        return False
    size_mb = apk_size_bytes / (1024 * 1024)
    direct_url = f"https://github.com/{repo}/releases/latest/download/{RELEASE_APK_ASSET_NAME}"
    block = (
        f"{README_META_START}\n"
        f"- **Latest Version:** `v{version_name}` ([{tag_name}](https://github.com/{repo}/releases/tag/{tag_name}))\n"
        f"- **Version Code:** `{version_code}`\n"
        f"- **Release Date (UTC):** `{release_date_utc}`\n"
        f"- **Direct APK Download:** [`{RELEASE_APK_ASSET_NAME}`]({direct_url})\n"
        f"- **APK Size:** `{apk_size_bytes}` bytes (`{size_mb:.1f} MB`)\n"
        f"- **APK SHA-256:** `{apk_sha256}`\n"
        f"{README_META_END}"
    )
    updated = text[:start_idx] + block + text[end_idx + len(README_META_END):]
    readme_path.write_text(updated, encoding="utf-8")
    return True


def _write_github_output(output_file: str | None, pairs: dict[str, Any]) -> None:
    if not output_file:
        return
    with open(output_file, "a", encoding="utf-8") as f:
        for k, v in pairs.items():
            f.write(f"{k}={v}\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="DOOM Android Release Manager")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_alloc = sub.add_parser("allocate", help="Reconcile ledger & GitHub history and allocate next version")
    p_alloc.add_argument("--ledger", default="release/version-ledger.json")
    p_alloc.add_argument("--release-type", default="patch")
    p_alloc.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    p_alloc.add_argument("--expected-cert-sha256", default=os.environ.get("ANDROID_SIGNING_CERT_SHA256", ""))
    p_alloc.add_argument("--skip-github-api", action="store_true")
    p_alloc.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT"))

    p_ver = sub.add_parser("verify-apk", help="Enforce version, package identity, ABIs, and signing continuity")
    p_ver.add_argument("--apk", required=True)
    p_ver.add_argument("--ledger", default="release/version-ledger.json")
    p_ver.add_argument("--expected-version-code", type=int, required=True)
    p_ver.add_argument("--expected-version-name", required=True)
    p_ver.add_argument("--expected-cert-sha256", default=os.environ.get("ANDROID_SIGNING_CERT_SHA256", ""))
    p_ver.add_argument("--json-out", default="")
    p_ver.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT"))

    p_upd = sub.add_parser("check-update-compat", help="Check previous APK + optional live adb install -r update")
    p_upd.add_argument("--new-apk", required=True)
    p_upd.add_argument("--prev-apk", default="")
    p_upd.add_argument("--ledger", default="release/version-ledger.json")
    p_upd.add_argument("--expected-cert-sha256", default=os.environ.get("ANDROID_SIGNING_CERT_SHA256", ""))
    p_upd.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT"))

    p_rec = sub.add_parser("record-ledger", help="Append verified release entry to permanent version ledger")
    p_rec.add_argument("--ledger", default="release/version-ledger.json")
    p_rec.add_argument("--verify-json", required=True)
    p_rec.add_argument("--commit-sha", required=True)
    p_rec.add_argument("--git-tag", required=True)
    p_rec.add_argument("--release-type", required=True)

    p_rechk = sub.add_parser("recheck-before-publish", help="Second concurrency gate right before git tag & release")
    p_rechk.add_argument("--ledger", default="release/version-ledger.json")
    p_rechk.add_argument("--expected-tag", required=True)
    p_rechk.add_argument("--expected-version-code", type=int, required=True)
    p_rechk.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))

    p_vrel = sub.add_parser("verify-release-assets", help="Verify published GitHub Release contains exactly one DOOM-Android.apk asset")
    p_vrel.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", DEFAULT_GITHUB_REPO))
    p_vrel.add_argument("--tag", required=True)
    p_vrel.add_argument("--expected-asset", default=RELEASE_APK_ASSET_NAME)
    p_vrel.add_argument("--expected-size", type=int, default=0)
    p_vrel.add_argument("--assets-json", default="")

    p_readme = sub.add_parser("update-readme", help="Update the marked Download DOOM APK metadata block in readme.md")
    p_readme.add_argument("--readme", default="readme.md")
    p_readme.add_argument("--verify-json", required=True)
    p_readme.add_argument("--git-tag", required=True)
    p_readme.add_argument("--published-date", default="")
    p_readme.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", DEFAULT_GITHUB_REPO))

    p_vled = sub.add_parser("validate-ledger", help="Validate version-ledger.json integrity, monotonicity, and signing continuity")
    p_vled.add_argument("--ledger", default="release/version-ledger.json")
    p_vled.add_argument("--expected-cert-sha256", default=os.environ.get("ANDROID_SIGNING_CERT_SHA256", ""))

    p_vks = sub.add_parser("verify-keystore", help="Independently validate production keystore certificate against trusted SHA-256")
    p_vks.add_argument("--keystore", required=True)
    p_vks.add_argument("--alias", default=os.environ.get("ANDROID_KEY_ALIAS", ""))
    p_vks.add_argument("--password-env", default="ANDROID_KEYSTORE_PASSWORD")
    p_vks.add_argument("--expected-cert-sha256", default=os.environ.get("ANDROID_SIGNING_CERT_SHA256", ""))

    p_iks = sub.add_parser(
        "inspect-keystore-fingerprint",
        help="Extract public candidate SHA-256 from existing keystore and write GITHUB_STEP_SUMMARY (bootstrap diagnostic only)",
    )
    p_iks.add_argument("--keystore", required=True)
    p_iks.add_argument("--alias", default=os.environ.get("ANDROID_KEY_ALIAS", ""))
    p_iks.add_argument("--password-env", default="ANDROID_KEYSTORE_PASSWORD")
    p_iks.add_argument("--github-step-summary", default=os.environ.get("GITHUB_STEP_SUMMARY", ""))
    p_iks.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", DEFAULT_GITHUB_REPO))

    args = parser.parse_args(argv)
    try:
        if args.cmd == "allocate":
            ledger = load_ledger(Path(args.ledger))
            gh_releases: list[dict[str, Any]] = []
            tags = read_local_git_tags(Path("."))
            if not args.skip_github_api:
                if not args.repo:
                    raise ReleaseGateError("--repo or GITHUB_REPOSITORY is required unless --skip-github-api is set.")
                gh_releases, remote_tags = fetch_github_releases_and_tags(
                    args.repo,
                    os.environ.get("GITHUB_TOKEN"),
                )
                tags |= remote_tags
            alloc = reconcile_and_allocate(
                ledger,
                args.release_type,
                gh_releases,
                tags,
                trusted_cert_sha256=args.expected_cert_sha256,
            )
            print(json.dumps(asdict(alloc), indent=2))
            _write_github_output(
                args.github_output,
                {
                    "next_version_name": alloc.nextVersionName,
                    "next_version_code": alloc.nextVersionCode,
                    "next_tag": alloc.nextTag,
                    "previous_max_version_code": alloc.previousMaxVersionCode,
                    "previous_highest_version_name": alloc.previousHighestVersionName,
                },
            )
            return 0

        if args.cmd == "verify-apk":
            ledger = load_ledger(Path(args.ledger))
            res = verify_apk_gate(
                apk_path=Path(args.apk),
                expected_application_id=str(ledger["applicationId"]),
                expected_version_code=args.expected_version_code,
                expected_version_name=args.expected_version_name,
                min_historical_version_code=int(ledger.get("maxHistoricalVersionCode", 1)),
                expected_min_sdk=int(ledger.get("minSdk", 24)),
                expected_target_sdk=int(ledger.get("targetSdk", 36)),
                expected_abis=list(ledger.get("expectedAbis", ["arm64-v8a", "x86_64"])),
                trusted_cert_sha256=args.expected_cert_sha256,
            )
            payload = json.dumps(asdict(res), indent=2)
            if args.json_out:
                Path(args.json_out).write_text(payload + "\n", encoding="utf-8")
            print(payload)
            _write_github_output(
                args.github_output,
                {
                    "apk_sha256": res.apkSha256,
                    "apk_size": res.apkSizeBytes,
                    "signing_cert_sha256": res.signingCertSha256,
                    "abis": ",".join(res.packagedAbis),
                    "release_date_utc": datetime.now(timezone.utc).strftime("%Y-%m-%d"),
                },
            )
            return 0

        if args.cmd == "check-update-compat":
            ledger = load_ledger(Path(args.ledger))
            prev = Path(args.prev_apk) if args.prev_apk else None
            compat = check_update_compatibility(
                new_apk=Path(args.new_apk),
                trusted_cert_sha256=args.expected_cert_sha256,
                expected_application_id=str(ledger["applicationId"]),
                previous_apk=prev,
            )
            print(json.dumps(asdict(compat), indent=2))
            _write_github_output(
                args.github_output,
                {
                    "update_compat_status": compat.installTestStatus,
                    "update_compat_detail": compat.detail,
                },
            )
            return 0 if compat.installTestStatus != "FAILED" else 2

        if args.cmd == "recheck-before-publish":
            ledger = load_ledger(Path(args.ledger))
            if not args.repo:
                raise ReleaseGateError("--repo or GITHUB_REPOSITORY is required for pre-publish recheck.")
            gh_releases, remote_tags = fetch_github_releases_and_tags(
                args.repo,
                os.environ.get("GITHUB_TOKEN"),
            )
            local_tags = read_local_git_tags(Path("."))
            all_tags = local_tags | remote_tags
            if args.expected_tag in all_tags or any(r.get("tag_name") == args.expected_tag for r in gh_releases):
                raise ReleaseGateError(
                    f"CONCURRENCY COLLISION DETECTED: Tag '{args.expected_tag}' was published while this build was running."
                )
            max_code = max(
                [int(ledger.get("maxHistoricalVersionCode", 1))]
                + [int(e["versionCode"]) for e in ledger.get("releases", [])]
            )
            if args.expected_version_code <= max_code:
                raise ReleaseGateError(
                    f"CONCURRENCY COLLISION DETECTED: versionCode {args.expected_version_code} <= ledger max {max_code}."
                )
            print(f"Pre-publish concurrency recheck passed for {args.expected_tag} (code {args.expected_version_code}).")
            return 0

        if args.cmd == "record-ledger":
            ver_data = json.loads(Path(args.verify_json).read_text(encoding="utf-8"))
            ver = ApkVerificationResult(**ver_data)
            updated = record_ledger_entry(
                ledger_path=Path(args.ledger),
                verification=ver,
                commit_sha=args.commit_sha,
                git_tag=args.git_tag,
                release_type=args.release_type,
            )
            print(f"Recorded {ver.versionName} (code {ver.versionCode}) in {args.ledger}. Total entries: {len(updated['releases'])}.")
            return 0

        if args.cmd == "verify-release-assets":
            expected_sz = args.expected_size if args.expected_size > 0 else None
            if args.assets_json:
                rel_obj = json.loads(Path(args.assets_json).read_text(encoding="utf-8"))
            else:
                rel_obj = fetch_github_release_by_tag(args.repo, args.tag, os.environ.get("GITHUB_TOKEN"))
            result = verify_release_assets(
                assets=list(rel_obj.get("assets", [])),
                expected_asset_name=args.expected_asset,
                expected_size_bytes=expected_sz,
                draft=bool(rel_obj.get("draft", False)),
                prerelease=bool(rel_obj.get("prerelease", False)),
                repo=args.repo,
            )
            print(json.dumps(result, indent=2))
            return 0

        if args.cmd == "update-readme":
            ver_data = json.loads(Path(args.verify_json).read_text(encoding="utf-8"))
            ver = ApkVerificationResult(**ver_data)
            rel_date = args.published_date.strip() or datetime.now(timezone.utc).strftime("%Y-%m-%d")
            changed = update_readme_release_metadata(
                readme_path=Path(args.readme),
                version_name=ver.versionName,
                version_code=ver.versionCode,
                release_date_utc=rel_date,
                tag_name=args.git_tag,
                apk_sha256=ver.apkSha256,
                apk_size_bytes=ver.apkSizeBytes,
                repo=args.repo,
            )
            print(f"README metadata updated={changed} for {args.git_tag} (code {ver.versionCode}).")
            return 0

        if args.cmd == "validate-ledger":
            ledger = load_ledger(Path(args.ledger))
            summary = validate_ledger(ledger, trusted_cert_sha256=args.expected_cert_sha256)
            print(json.dumps(summary, indent=2))
            return 0

        if args.cmd == "verify-keystore":
            actual_fp = verify_keystore_fingerprint(
                keystore_path=Path(args.keystore),
                keystore_password_env=args.password_env,
                key_alias=args.alias,
                trusted_cert_sha256=args.expected_cert_sha256,
            )
            print(f"Keystore certificate verified against trusted fingerprint ({actual_fp[:12]}...).")
            return 0

        if args.cmd == "inspect-keystore-fingerprint":
            candidate_fp, owner_dn = extract_keystore_cert_fingerprint(
                keystore_path=Path(args.keystore),
                keystore_password_env=args.password_env,
                key_alias=args.alias,
            )
            write_candidate_fingerprint_summary(
                summary_path=args.github_step_summary or None,
                candidate_sha256=candidate_fp,
                owner_dn=owner_dn,
                repo=args.repo,
            )
            print("CANDIDATE TRUSTED PRODUCTION CERTIFICATE SHA-256 (requires manual owner approval):")
            print(candidate_fp)
            return 0

    except ReleaseGateError as err:
        print(f"RELEASE GATE FAILED: {err}", file=sys.stderr)
        return 1
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
