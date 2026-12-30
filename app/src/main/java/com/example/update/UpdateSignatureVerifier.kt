package com.example.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ParsedApkArchiveInfo(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signerCertSha256List: List<String>
)

interface ApkArchiveInspector {
    fun inspectArchive(apkFile: File): ParsedApkArchiveInfo?
    fun getInstalledSigningCertSha256(packageName: String): String?
}

class AndroidApkArchiveInspector(private val context: Context) : ApkArchiveInspector {
    override fun inspectArchive(apkFile: File): ParsedApkArchiveInfo? {
        if (!apkFile.isFile || apkFile.length() <= 0L) return null
        val pm = context.packageManager
        val pkgInfo: PackageInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Throwable) {
            return null
        } ?: return null

        val pkgName = pkgInfo.packageName.orEmpty()
        val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)
        val versionName = pkgInfo.versionName.orEmpty()
        val hashes = extractSignatureSha256s(pkgInfo)
        return ParsedApkArchiveInfo(
            packageName = pkgName,
            versionCode = versionCode,
            versionName = versionName,
            signerCertSha256List = hashes
        )
    }

    override fun getInstalledSigningCertSha256(packageName: String): String? {
        val pm = context.packageManager
        val pkgInfo: PackageInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return null

        val hashes = extractSignatureSha256s(pkgInfo).distinct()
        return hashes.singleOrNull()
    }

    companion object {
        fun extractSignatureSha256s(pkgInfo: PackageInfo): List<String> {
            val signatures: Array<out Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = pkgInfo.signingInfo
                if (signingInfo == null) {
                    null
                } else if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures
            }
            if (signatures.isNullOrEmpty()) return emptyList()
            val md = MessageDigest.getInstance("SHA-256")
            return signatures.map { sig ->
                md.reset()
                md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }
        }
    }
}

class UpdateSignatureVerifier(
    private val expectedPackageName: String,
    private val installedVersionCode: Long,
    private val archiveInspector: ApkArchiveInspector,
    private val configuredTrustedCertSha256: String = BuildConfig.TRUSTED_PRODUCTION_CERT_SHA256
) {
    constructor(context: Context) : this(
        expectedPackageName = context.packageName,
        installedVersionCode = UpdateChecker.forContext(context).let {
            UpdateChecker.getInstalledPackageInfo(context)?.let { info ->
                PackageInfoCompat.getLongVersionCode(info)
            } ?: BuildConfig.VERSION_CODE.toLong()
        },
        archiveInspector = AndroidApkArchiveInspector(context),
        configuredTrustedCertSha256 = BuildConfig.TRUSTED_PRODUCTION_CERT_SHA256
    )

    suspend fun verifyDownloadedApk(apkFile: File): SignatureVerificationResult =
        withContext(Dispatchers.IO) {
            if (!apkFile.isFile || apkFile.length() <= 0L) {
                return@withContext SignatureVerificationResult(
                    verdict = SignatureVerdict.REJECTED_UNSIGNED_OR_INVALID,
                    message = "Downloaded APK file is missing or empty."
                )
            }
            val parsed = archiveInspector.inspectArchive(apkFile)
                ?: return@withContext SignatureVerificationResult(
                    verdict = SignatureVerdict.REJECTED_UNSIGNED_OR_INVALID,
                    message = "Downloaded APK is corrupt or unreadable by Android PackageManager."
                )
            verifyParsedArchive(parsed)
        }

    fun verifyParsedArchive(parsed: ParsedApkArchiveInfo): SignatureVerificationResult {
        if (parsed.packageName != expectedPackageName) {
            return SignatureVerificationResult(
                verdict = SignatureVerdict.REJECTED_PACKAGE_MISMATCH,
                message = "APK package '${parsed.packageName}' does not match DOOM ($expectedPackageName).",
                archivePackageName = parsed.packageName,
                archiveVersionCode = parsed.versionCode,
                archiveVersionName = parsed.versionName
            )
        }

        if (parsed.versionCode <= installedVersionCode) {
            return SignatureVerificationResult(
                verdict = SignatureVerdict.REJECTED_VERSION_DOWNGRADE,
                message = "APK versionCode (${parsed.versionCode}) is not newer than installed ($installedVersionCode).",
                archivePackageName = parsed.packageName,
                archiveVersionCode = parsed.versionCode,
                archiveVersionName = parsed.versionName
            )
        }

        val distinctCerts = parsed.signerCertSha256List
            .mapNotNull { UpdateConfig.normalizeSha256(it).takeIf(String::isNotEmpty) }
            .distinct()

        if (distinctCerts.isEmpty()) {
            return SignatureVerificationResult(
                verdict = SignatureVerdict.REJECTED_UNSIGNED_OR_INVALID,
                message = "APK carries no valid signing certificate.",
                archivePackageName = parsed.packageName,
                archiveVersionCode = parsed.versionCode,
                archiveVersionName = parsed.versionName
            )
        }

        if (distinctCerts.size > 1) {
            return SignatureVerificationResult(
                verdict = SignatureVerdict.REJECTED_CERT_MISMATCH,
                message = "APK contains multiple conflicting signing certificates.",
                archivePackageName = parsed.packageName,
                archiveVersionCode = parsed.versionCode,
                archiveVersionName = parsed.versionName
            )
        }

        val actualCert = distinctCerts.single()
        if (actualCert == UpdateConfig.KNOWN_DEBUG_CERT_SHA256) {
            return SignatureVerificationResult(
                verdict = SignatureVerdict.REJECTED_DEBUG_CERT,
                message = "Blocked debug-signed APK ($actualCert). Only production-signed updates are permitted.",
                actualCertSha256 = actualCert,
                archivePackageName = parsed.packageName,
                archiveVersionCode = parsed.versionCode,
                archiveVersionName = parsed.versionName
            )
        }

        val trustedCert = resolveTrustedProductionCertSha256()
        if (trustedCert.isEmpty()) {
            return SignatureVerificationResult(
                verdict = SignatureVerdict.CONFIGURATION_BLOCKED,
                message = "Trusted production certificate fingerprint is not configured in this build (ANDROID_SIGNING_CERT_SHA256 unset); cannot authorize install.",
                actualCertSha256 = actualCert,
                archivePackageName = parsed.packageName,
                archiveVersionCode = parsed.versionCode,
                archiveVersionName = parsed.versionName
            )
        }

        if (actualCert != trustedCert) {
            return SignatureVerificationResult(
                verdict = SignatureVerdict.REJECTED_CERT_MISMATCH,
                message = "Signing certificate mismatch: downloaded APK cert ($actualCert) does not match trusted DOOM production cert ($trustedCert).",
                actualCertSha256 = actualCert,
                expectedCertSha256 = trustedCert,
                archivePackageName = parsed.packageName,
                archiveVersionCode = parsed.versionCode,
                archiveVersionName = parsed.versionName
            )
        }

        return SignatureVerificationResult(
            verdict = SignatureVerdict.VERIFIED,
            message = "Production signature and package identity verified.",
            actualCertSha256 = actualCert,
            expectedCertSha256 = trustedCert,
            archivePackageName = parsed.packageName,
            archiveVersionCode = parsed.versionCode,
            archiveVersionName = parsed.versionName
        )
    }

    private fun resolveTrustedProductionCertSha256(): String {
        if (configuredTrustedCertSha256.isNotBlank()) {
            val configured = UpdateConfig.normalizeSha256(configuredTrustedCertSha256)
            return if (configured.isNotEmpty() && configured != UpdateConfig.KNOWN_DEBUG_CERT_SHA256) {
                configured
            } else {
                ""
            }
        }
        val installed = UpdateConfig.normalizeSha256(
            archiveInspector.getInstalledSigningCertSha256(expectedPackageName)
        )
        if (installed.isNotEmpty() && installed != UpdateConfig.KNOWN_DEBUG_CERT_SHA256) {
            return installed
        }
        return ""
    }
}
