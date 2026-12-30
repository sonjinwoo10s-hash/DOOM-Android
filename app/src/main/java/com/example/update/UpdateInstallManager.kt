package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

sealed class InstallLaunchResult {
    data object LaunchedInstaller : InstallLaunchResult()
    data object RequiresInstallPermission : InstallLaunchResult()
    data class Failed(val message: String) : InstallLaunchResult()
}

class UpdateInstallManager(
    private val context: Context,
    private val signatureVerifier: UpdateSignatureVerifier = UpdateSignatureVerifier(context)
) {
    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun buildManageUnknownSourcesIntent(): Intent {
        val uri = Uri.parse("package:${context.packageName}")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun openInstallPermissionSettings(): Boolean {
        return runCatching {
            context.startActivity(buildManageUnknownSourcesIntent())
            true
        }.getOrDefault(false)
    }

    fun buildVerifiedInstallIntent(verifiedApk: File): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, verifiedApk)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    suspend fun launchInstallIfVerified(
        apkFile: File,
        expectedSha256: String
    ): InstallLaunchResult {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            return InstallLaunchResult.Failed("Verified APK is missing from update storage.")
        }
        val normalizedExpected = UpdateConfig.normalizeSha256(expectedSha256)
        val actualSha = UpdateDownloadManager.computeFileSha256(apkFile)
        if (normalizedExpected.isEmpty() || !actualSha.equals(normalizedExpected, ignoreCase = true)) {
            return InstallLaunchResult.Failed("APK SHA-256 verification failed before launch; refusing installation.")
        }

        val sigResult = signatureVerifier.verifyDownloadedApk(apkFile)
        if (!sigResult.isVerified) {
            return InstallLaunchResult.Failed(sigResult.message)
        }

        if (!canRequestPackageInstalls()) {
            return InstallLaunchResult.RequiresInstallPermission
        }

        val installIntent = runCatching { buildVerifiedInstallIntent(apkFile) }.getOrElse { err ->
            return InstallLaunchResult.Failed("FileProvider URI creation failed: ${err.message}")
        }
        return runCatching {
            context.startActivity(installIntent)
            InstallLaunchResult.LaunchedInstaller
        }.getOrElse { err ->
            InstallLaunchResult.Failed("Unable to launch Android Package Installer: ${err.message}")
        }
    }
}
