package com.example.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig

enum class VersionComparison {
    UPDATE_AVAILABLE,
    UP_TO_DATE,
    DOWNGRADE_REJECTED,
    INCOMPATIBLE_PACKAGE
}

data class UpdateEvaluationResult(
    val comparison: VersionComparison,
    val status: UpdateCheckStatus,
    val message: String,
    val installedVersionName: String,
    val installedVersionCode: Long
)

class UpdateChecker(
    private val installedPackageName: String = BuildConfig.APPLICATION_ID,
    private val installedVersionName: String = BuildConfig.VERSION_NAME,
    private val installedVersionCode: Long = BuildConfig.VERSION_CODE.toLong()
) {
    fun evaluate(release: ReleaseMetadata): UpdateEvaluationResult {
        if (release.expectedApplicationId.isNotBlank() &&
            release.expectedApplicationId != installedPackageName
        ) {
            return UpdateEvaluationResult(
                comparison = VersionComparison.INCOMPATIBLE_PACKAGE,
                status = UpdateCheckStatus.INCOMPATIBLE_UPDATE,
                message = "Release targets package '${release.expectedApplicationId}', expected '$installedPackageName'.",
                installedVersionName = installedVersionName,
                installedVersionCode = installedVersionCode
            )
        }

        return when {
            release.versionCode > installedVersionCode -> UpdateEvaluationResult(
                comparison = VersionComparison.UPDATE_AVAILABLE,
                status = UpdateCheckStatus.NEW_UPDATE_AVAILABLE,
                message = "Update ${release.tagName} (code ${release.versionCode}) is available for DOOM.",
                installedVersionName = installedVersionName,
                installedVersionCode = installedVersionCode
            )
            release.versionCode == installedVersionCode -> UpdateEvaluationResult(
                comparison = VersionComparison.UP_TO_DATE,
                status = UpdateCheckStatus.YOU_ARE_UP_TO_DATE,
                message = "DOOM v$installedVersionName (code $installedVersionCode) is up to date.",
                installedVersionName = installedVersionName,
                installedVersionCode = installedVersionCode
            )
            else -> UpdateEvaluationResult(
                comparison = VersionComparison.DOWNGRADE_REJECTED,
                status = UpdateCheckStatus.YOU_ARE_UP_TO_DATE,
                message = "Installed DOOM v$installedVersionName (code $installedVersionCode) is newer than release ${release.tagName} (code ${release.versionCode}); downgrade blocked.",
                installedVersionName = installedVersionName,
                installedVersionCode = installedVersionCode
            )
        }
    }

    companion object {
        fun forContext(context: Context): UpdateChecker {
            val pkgInfo = getInstalledPackageInfo(context)
            val vCode = pkgInfo?.let { PackageInfoCompat.getLongVersionCode(it) }
                ?: BuildConfig.VERSION_CODE.toLong()
            val vName = pkgInfo?.versionName ?: BuildConfig.VERSION_NAME
            return UpdateChecker(
                installedPackageName = context.packageName,
                installedVersionName = vName,
                installedVersionCode = vCode
            )
        }

        fun getInstalledPackageInfo(context: Context): PackageInfo? {
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(
                        context.packageName,
                        PackageManager.PackageInfoFlags.of(0L)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(context.packageName, 0)
                }
            }.getOrNull()
        }
    }
}
