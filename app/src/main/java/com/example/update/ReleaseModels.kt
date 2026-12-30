package com.example.update

import com.example.BuildConfig

object UpdateConfig {
    const val REPO_OWNER = "sonjinwoo10s-hash"
    const val REPO_NAME = "DOOM-Android"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val EXPECTED_DOWNLOAD_PREFIX =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/"
    val ALLOWED_REDIRECT_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )
    const val PREFERRED_APK_ASSET = "DOOM-Android.apk"
    const val FALLBACK_APK_ASSET = "DOOM-Android-release.apk"
    const val LEGACY_APK_ASSET = "app-release.apk"
    const val DIRECT_DOWNLOAD_URL =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest/download/$PREFERRED_APK_ASSET"
    const val CHECKSUM_ASSET = "SHA256SUMS.txt"
    const val METADATA_ASSET = "release-metadata.json"

    // Repository debug.keystore SHA-256 fingerprint — strictly rejected for OTA updates.
    const val KNOWN_DEBUG_CERT_SHA256 =
        "4b4ce20ab20cd1f954073fa4700c4ea1bc7989f5c7c2cd6ffdfb01dc1489e592"

    fun normalizeSha256(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw.replace(Regex("[:\\s-]"), "").lowercase()
        return if (Regex("^[0-9a-f]{64}$").matches(cleaned)) cleaned else ""
    }
}

data class ReleaseAssetInfo(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

data class ReleaseMetadata(
    val tagName: String,
    val releaseName: String,
    val versionName: String,
    val versionCode: Long,
    val publishedAt: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkAsset: ReleaseAssetInfo,
    val expectedApkSha256: String,
    val checksumAssetUrl: String? = null,
    val expectedApplicationId: String = BuildConfig.APPLICATION_ID,
    val draft: Boolean = false,
    val prerelease: Boolean = false
)

enum class UpdateCheckTrigger {
    MANUAL,
    LAUNCH,
    FOREGROUND,
    WORKER
}

enum class UpdateCheckStatus(val badgeLabel: String, val categoryCode: String) {
    IDLE("IDLE", "UP TO DATE"),
    CHECKING_FOR_UPDATES("CHECKING FOR UPDATES", "CHECKING"),
    YOU_ARE_UP_TO_DATE("YOU ARE UP TO DATE", "UP TO DATE"),
    NEW_UPDATE_AVAILABLE("NEW UPDATE AVAILABLE", "UPDATE AVAILABLE"),
    DOWNLOADING_UPDATE("DOWNLOADING UPDATE", "DOWNLOADING UPDATE"),
    VERIFYING_APK("VERIFYING APK", "VERIFYING APK"),
    SIGNATURE_VERIFIED("SIGNATURE VERIFIED", "SIGNATURE VERIFIED"),
    READY_TO_INSTALL("READY TO INSTALL", "READY TO INSTALL"),
    INSTALLATION_REQUIRED("INSTALLATION REQUIRED", "INSTALLATION REQUIRED"),
    DOWNLOAD_FAILED("DOWNLOAD FAILED", "DOWNLOAD FAILED"),
    NO_INTERNET("NO INTERNET", "NO INTERNET"),
    RELEASE_NOT_FOUND("RELEASE NOT FOUND", "RELEASE NOT FOUND"),
    INVALID_RELEASE("INVALID RELEASE", "INVALID RELEASE"),
    INCOMPATIBLE_UPDATE("INCOMPATIBLE UPDATE", "INCOMPATIBLE UPDATE"),
    UPDATE_FAILED("UPDATE FAILED", "UPDATE FAILED")
}

sealed class ReleaseFetchOutcome {
    data class Success(val release: ReleaseMetadata) : ReleaseFetchOutcome()
    data class Error(val status: UpdateCheckStatus, val message: String) : ReleaseFetchOutcome()
}

enum class SignatureVerdict {
    VERIFIED,
    CONFIGURATION_BLOCKED,
    REJECTED_DEBUG_CERT,
    REJECTED_CERT_MISMATCH,
    REJECTED_PACKAGE_MISMATCH,
    REJECTED_VERSION_DOWNGRADE,
    REJECTED_UNSIGNED_OR_INVALID
}

data class SignatureVerificationResult(
    val verdict: SignatureVerdict,
    val message: String,
    val actualCertSha256: String = "",
    val expectedCertSha256: String = "",
    val archivePackageName: String = "",
    val archiveVersionCode: Long = -1L,
    val archiveVersionName: String = ""
) {
    val isVerified: Boolean get() = verdict == SignatureVerdict.VERIFIED
}

data class UpdateUiState(
    val installedVersionName: String = BuildConfig.VERSION_NAME,
    val installedVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
    val status: UpdateCheckStatus = UpdateCheckStatus.IDLE,
    val statusMessage: String = "Tap CHECK FOR UPDATES to inspect published DOOM GitHub Releases.",
    val availableRelease: ReleaseMetadata? = null,
    val lastCheckedAtMs: Long = 0L,
    val checkIntervalHours: Long = 12L,
    val downloadProgressBytes: Long = 0L,
    val downloadTotalBytes: Long = 0L,
    val downloadProgressFraction: Float = 0f,
    val verifiedApkPath: String? = null,
    val verifiedApkSha256: String? = null,
    val verifiedCertSha256: String? = null,
    val installPermissionGranted: Boolean = true,
    val isVersionSuppressed: Boolean = false,
    val pendingInstallVersionCode: Long = 0L,
    val justUpdatedFromVersionCode: Long = 0L,
    val lastTrigger: UpdateCheckTrigger? = null
) {
    val isBusy: Boolean
        get() = status == UpdateCheckStatus.CHECKING_FOR_UPDATES ||
            status == UpdateCheckStatus.DOWNLOADING_UPDATE ||
            status == UpdateCheckStatus.VERIFYING_APK
}
