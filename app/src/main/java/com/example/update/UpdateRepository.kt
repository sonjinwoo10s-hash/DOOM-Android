package com.example.update

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class UpdateRepository(
    private val context: Context,
    private val api: GitHubReleaseApi = GitHubReleaseApi(),
    private val cacheStore: UpdateCacheStore = UpdateCacheStore(context),
    private val downloadManager: UpdateDownloadManager = UpdateDownloadManager(context),
    private val signatureVerifier: UpdateSignatureVerifier = UpdateSignatureVerifier(context),
    private val installManager: UpdateInstallManager = UpdateInstallManager(context, signatureVerifier),
    private val checkerProvider: () -> UpdateChecker = { UpdateChecker.forContext(context) },
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(
        UpdateUiState(
            installPermissionGranted = installManager.canRequestPackageInstalls()
        )
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var activeDownloadJob: Job? = null

    suspend fun hydrateFromCache() {
        val checker = checkerProvider()
        val sampleEval = checker.evaluate(
            ReleaseMetadata(
                tagName = "v0.0.0",
                releaseName = "",
                versionName = "0.0.0",
                versionCode = 1L,
                publishedAt = "",
                releaseNotes = "",
                htmlUrl = "",
                apkAsset = ReleaseAssetInfo("", "", 0L),
                expectedApkSha256 = ""
            )
        )
        val cached = cacheStore.snapshot()
        val canInstall = installManager.canRequestPackageInstalls()

        // Detect whether a previously started update install completed on relaunch/resume.
        var justUpdatedFrom = 0L
        if (cached.pendingInstallVersionCode > 0L &&
            sampleEval.installedVersionCode >= cached.pendingInstallVersionCode
        ) {
            justUpdatedFrom = cached.pendingInstallVersionCode
            cacheStore.setPendingInstallVersionCode(0L)
            cacheStore.clearVerifiedDownload()
            downloadManager.cleanupAllExcept(keepFile = null)
        }

        val cachedRelease = cached.cachedRelease
        if (cachedRelease != null && justUpdatedFrom == 0L) {
            val eval = checker.evaluate(cachedRelease)
            val hasDownloaded = cached.downloadedVersionCode == cachedRelease.versionCode &&
                cached.downloadedApkPath.isNotEmpty() &&
                downloadManager.hasVerifiedExistingApk(cached.downloadedApkPath, cachedRelease.expectedApkSha256)

            if (hasDownloaded) {
                val sigResult = signatureVerifier.verifyDownloadedApk(File(cached.downloadedApkPath))
                if (sigResult.isVerified) {
                    _state.value = _state.value.copy(
                        installedVersionName = eval.installedVersionName,
                        installedVersionCode = eval.installedVersionCode,
                        availableRelease = cachedRelease,
                        lastCheckedAtMs = cached.lastCheckTimestampMs,
                        checkIntervalHours = cached.checkIntervalHours,
                        status = if (canInstall) UpdateCheckStatus.READY_TO_INSTALL else UpdateCheckStatus.INSTALLATION_REQUIRED,
                        statusMessage = if (canInstall) {
                            "Verified APK for ${cachedRelease.tagName} is ready to install."
                        } else {
                            "Verified APK ready. Grant unknown-app install permission to continue."
                        },
                        verifiedApkPath = cached.downloadedApkPath,
                        verifiedApkSha256 = cached.downloadedSha256,
                        verifiedCertSha256 = sigResult.actualCertSha256,
                        installPermissionGranted = canInstall,
                        isVersionSuppressed = cached.dismissedVersionCode == cachedRelease.versionCode,
                        pendingInstallVersionCode = cached.pendingInstallVersionCode
                    )
                    return
                }
            }

            _state.value = _state.value.copy(
                installedVersionName = eval.installedVersionName,
                installedVersionCode = eval.installedVersionCode,
                availableRelease = if (eval.comparison == VersionComparison.UPDATE_AVAILABLE) cachedRelease else null,
                lastCheckedAtMs = cached.lastCheckTimestampMs,
                checkIntervalHours = cached.checkIntervalHours,
                status = if (eval.comparison == VersionComparison.UPDATE_AVAILABLE) {
                    UpdateCheckStatus.NEW_UPDATE_AVAILABLE
                } else {
                    UpdateCheckStatus.YOU_ARE_UP_TO_DATE
                },
                statusMessage = eval.message,
                installPermissionGranted = canInstall,
                isVersionSuppressed = cached.dismissedVersionCode == cachedRelease.versionCode,
                pendingInstallVersionCode = cached.pendingInstallVersionCode
            )
        } else {
            _state.value = _state.value.copy(
                installedVersionName = sampleEval.installedVersionName,
                installedVersionCode = sampleEval.installedVersionCode,
                lastCheckedAtMs = cached.lastCheckTimestampMs,
                checkIntervalHours = cached.checkIntervalHours,
                installPermissionGranted = canInstall,
                status = if (justUpdatedFrom > 0L) UpdateCheckStatus.YOU_ARE_UP_TO_DATE else _state.value.status,
                statusMessage = if (justUpdatedFrom > 0L) {
                    "DOOM updated cleanly to v${sampleEval.installedVersionName} (code ${sampleEval.installedVersionCode})."
                } else {
                    _state.value.statusMessage
                },
                justUpdatedFromVersionCode = justUpdatedFrom
            )
        }
    }

    suspend fun refreshPermissionAndInstallState() {
        hydrateFromCache()
    }

    suspend fun checkForUpdates(trigger: UpdateCheckTrigger): UpdateUiState {
        val current = _state.value
        if (current.isBusy) return current

        val cached = cacheStore.snapshot()
        val now = clockMs()
        if (trigger != UpdateCheckTrigger.MANUAL) {
            if (cached.checkIntervalHours <= 0L) return _state.value
            val minGapMs = cached.checkIntervalHours * 3_600_000L
            if (cached.lastCheckTimestampMs > 0L && (now - cached.lastCheckTimestampMs) < minGapMs) {
                return _state.value
            }
        } else {
            // Manual user check clears suppression so they always see authoritative status.
            if (cached.dismissedVersionCode > 0L) {
                cacheStore.setDismissedVersionCode(0L)
            }
        }

        _state.value = _state.value.copy(
            status = UpdateCheckStatus.CHECKING_FOR_UPDATES,
            statusMessage = "Checking GitHub Releases for sonjinwoo10s-hash/DOOM-Android...",
            lastTrigger = trigger
        )

        val checker = checkerProvider()
        val outcome = api.fetchLatestStableRelease()
        val checkTime = clockMs()

        return when (outcome) {
            is ReleaseFetchOutcome.Error -> {
                if (outcome.status == UpdateCheckStatus.RELEASE_NOT_FOUND) {
                    cacheStore.saveLastCheck(checkTime, null)
                }
                val next = _state.value.copy(
                    status = outcome.status,
                    statusMessage = outcome.message,
                    lastCheckedAtMs = if (outcome.status != UpdateCheckStatus.NO_INTERNET) checkTime else _state.value.lastCheckedAtMs,
                    installPermissionGranted = installManager.canRequestPackageInstalls()
                )
                _state.value = next
                next
            }

            is ReleaseFetchOutcome.Success -> {
                val release = outcome.release
                cacheStore.saveLastCheck(checkTime, release)
                val eval = checker.evaluate(release)
                val suppressed = trigger != UpdateCheckTrigger.MANUAL &&
                    cached.dismissedVersionCode == release.versionCode

                val alreadyVerified = eval.comparison == VersionComparison.UPDATE_AVAILABLE &&
                    cached.downloadedVersionCode == release.versionCode &&
                    cached.downloadedApkPath.isNotEmpty() &&
                    downloadManager.hasVerifiedExistingApk(cached.downloadedApkPath, release.expectedApkSha256)

                if (alreadyVerified) {
                    val sigResult = signatureVerifier.verifyDownloadedApk(File(cached.downloadedApkPath))
                    if (sigResult.isVerified) {
                        val canInstall = installManager.canRequestPackageInstalls()
                        val next = _state.value.copy(
                            installedVersionName = eval.installedVersionName,
                            installedVersionCode = eval.installedVersionCode,
                            status = if (canInstall) UpdateCheckStatus.READY_TO_INSTALL else UpdateCheckStatus.INSTALLATION_REQUIRED,
                            statusMessage = if (canInstall) {
                                "Update ${release.tagName} is already downloaded and signature-verified."
                            } else {
                                "Update ${release.tagName} is verified; enable 'Install unknown apps' to continue."
                            },
                            availableRelease = release,
                            lastCheckedAtMs = checkTime,
                            verifiedApkPath = cached.downloadedApkPath,
                            verifiedApkSha256 = cached.downloadedSha256,
                            verifiedCertSha256 = sigResult.actualCertSha256,
                            installPermissionGranted = canInstall,
                            isVersionSuppressed = suppressed
                        )
                        _state.value = next
                        return next
                    } else {
                        cacheStore.clearVerifiedDownload()
                    }
                }

                val next = _state.value.copy(
                    installedVersionName = eval.installedVersionName,
                    installedVersionCode = eval.installedVersionCode,
                    status = eval.status,
                    statusMessage = eval.message,
                    availableRelease = if (eval.comparison == VersionComparison.UPDATE_AVAILABLE) release else null,
                    lastCheckedAtMs = checkTime,
                    installPermissionGranted = installManager.canRequestPackageInstalls(),
                    isVersionSuppressed = suppressed
                )
                _state.value = next
                next
            }
        }
    }

    fun startDownloadAndVerify() {
        val release = _state.value.availableRelease ?: return
        if (activeDownloadJob?.isActive == true || downloadManager.isDownloadActive()) return

        activeDownloadJob = scope.launch {
            runDownloadAndVerifySuspend(release)
        }
    }

    suspend fun runDownloadAndVerifySuspend(release: ReleaseMetadata): UpdateUiState {
        val checker = checkerProvider()
        val eval = checker.evaluate(release)
        if (eval.comparison != VersionComparison.UPDATE_AVAILABLE) {
            val blocked = _state.value.copy(
                status = UpdateCheckStatus.INCOMPATIBLE_UPDATE,
                statusMessage = eval.message
            )
            _state.value = blocked
            return blocked
        }

        _state.value = _state.value.copy(
            status = UpdateCheckStatus.DOWNLOADING_UPDATE,
            statusMessage = "Downloading ${release.apkAsset.name}...",
            downloadProgressBytes = 0L,
            downloadTotalBytes = release.apkAsset.sizeBytes,
            downloadProgressFraction = 0f
        )

        val dlOutcome = try {
            downloadManager.downloadAndVerify(release) { bytes, total ->
                val frac = if (total > 0L) (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                _state.value = _state.value.copy(
                    status = UpdateCheckStatus.DOWNLOADING_UPDATE,
                    downloadProgressBytes = bytes,
                    downloadTotalBytes = total,
                    downloadProgressFraction = frac,
                    statusMessage = "Downloading ${release.tagName}: ${(frac * 100).toInt()}%"
                )
            }
        } catch (_: CancellationException) {
            val cancelled = _state.value.copy(
                status = UpdateCheckStatus.NEW_UPDATE_AVAILABLE,
                statusMessage = "Download canceled. Partial files removed.",
                downloadProgressBytes = 0L,
                downloadProgressFraction = 0f
            )
            _state.value = cancelled
            return cancelled
        }

        when (dlOutcome) {
            is DownloadOutcome.Failed -> {
                cacheStore.clearVerifiedDownload()
                val failed = _state.value.copy(
                    status = dlOutcome.status,
                    statusMessage = dlOutcome.message,
                    downloadProgressBytes = 0L,
                    downloadProgressFraction = 0f,
                    verifiedApkPath = null,
                    verifiedApkSha256 = null,
                    verifiedCertSha256 = null
                )
                _state.value = failed
                return failed
            }

            is DownloadOutcome.Verified -> {
                _state.value = _state.value.copy(
                    status = UpdateCheckStatus.VERIFYING_APK,
                    statusMessage = "Inspecting APK package identity and production signing certificate...",
                    downloadProgressBytes = dlOutcome.byteCount,
                    downloadTotalBytes = dlOutcome.byteCount,
                    downloadProgressFraction = 1f
                )

                val sigResult = signatureVerifier.verifyDownloadedApk(dlOutcome.apkFile)
                if (!sigResult.isVerified) {
                    dlOutcome.apkFile.delete()
                    cacheStore.clearVerifiedDownload()
                    val status = when (sigResult.verdict) {
                        SignatureVerdict.REJECTED_DEBUG_CERT,
                        SignatureVerdict.REJECTED_CERT_MISMATCH,
                        SignatureVerdict.REJECTED_PACKAGE_MISMATCH,
                        SignatureVerdict.REJECTED_VERSION_DOWNGRADE,
                        SignatureVerdict.CONFIGURATION_BLOCKED -> UpdateCheckStatus.INCOMPATIBLE_UPDATE
                        SignatureVerdict.REJECTED_UNSIGNED_OR_INVALID -> UpdateCheckStatus.UPDATE_FAILED
                        SignatureVerdict.VERIFIED -> UpdateCheckStatus.READY_TO_INSTALL
                    }
                    val rejected = _state.value.copy(
                        status = status,
                        statusMessage = sigResult.message,
                        verifiedApkPath = null,
                        verifiedApkSha256 = null,
                        verifiedCertSha256 = null
                    )
                    _state.value = rejected
                    return rejected
                }

                cacheStore.saveVerifiedDownload(
                    apkPath = dlOutcome.apkFile.absolutePath,
                    versionCode = release.versionCode,
                    sha256 = dlOutcome.sha256
                )

                _state.value = _state.value.copy(
                    status = UpdateCheckStatus.SIGNATURE_VERIFIED,
                    statusMessage = "Signature verified (${sigResult.actualCertSha256.take(12)}...). Preparing installation.",
                    verifiedApkPath = dlOutcome.apkFile.absolutePath,
                    verifiedApkSha256 = dlOutcome.sha256,
                    verifiedCertSha256 = sigResult.actualCertSha256
                )

                val canInstall = installManager.canRequestPackageInstalls()
                val ready = _state.value.copy(
                    status = if (canInstall) UpdateCheckStatus.READY_TO_INSTALL else UpdateCheckStatus.INSTALLATION_REQUIRED,
                    statusMessage = if (canInstall) {
                        "Verified ${release.tagName} ready to install via Android Package Installer."
                    } else {
                        "Signature verified. Grant permission to install unknown apps, then continue."
                    },
                    installPermissionGranted = canInstall
                )
                _state.value = ready
                return ready
            }
        }
    }

    fun cancelDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
    }

    suspend fun requestInstallOrPermission(): UpdateUiState {
        val current = _state.value
        val apkPath = current.verifiedApkPath
        val sha = current.verifiedApkSha256
        val release = current.availableRelease
        if (apkPath.isNullOrBlank() || sha.isNullOrBlank() || release == null) {
            return current
        }

        if (!installManager.canRequestPackageInstalls()) {
            installManager.openInstallPermissionSettings()
            val waiting = current.copy(
                status = UpdateCheckStatus.INSTALLATION_REQUIRED,
                statusMessage = "Enable 'Allow from this source' in Android Settings, then tap INSTALL VERIFIED UPDATE.",
                installPermissionGranted = false
            )
            _state.value = waiting
            return waiting
        }

        cacheStore.setPendingInstallVersionCode(release.versionCode)
        return when (val launch = installManager.launchInstallIfVerified(File(apkPath), sha)) {
            InstallLaunchResult.LaunchedInstaller -> {
                val awaiting = current.copy(
                    status = UpdateCheckStatus.READY_TO_INSTALL,
                    statusMessage = "Android Package Installer opened. Confirm installation to upgrade DOOM to ${release.tagName}.",
                    pendingInstallVersionCode = release.versionCode,
                    installPermissionGranted = true
                )
                _state.value = awaiting
                awaiting
            }
            InstallLaunchResult.RequiresInstallPermission -> {
                installManager.openInstallPermissionSettings()
                val reqPerm = current.copy(
                    status = UpdateCheckStatus.INSTALLATION_REQUIRED,
                    statusMessage = "Install permission required before launching package installer.",
                    installPermissionGranted = false
                )
                _state.value = reqPerm
                reqPerm
            }
            is InstallLaunchResult.Failed -> {
                cacheStore.setPendingInstallVersionCode(0L)
                val failed = current.copy(
                    status = UpdateCheckStatus.UPDATE_FAILED,
                    statusMessage = launch.message
                )
                _state.value = failed
                failed
            }
        }
    }

    suspend fun setCheckIntervalHours(hours: Long) {
        cacheStore.setCheckIntervalHours(hours)
        UpdateWorker.schedule(context, hours, replaceExisting = true)
        _state.value = _state.value.copy(checkIntervalHours = hours)
    }

    suspend fun dismissAvailableUpdate() {
        val code = _state.value.availableRelease?.versionCode ?: return
        cacheStore.setDismissedVersionCode(code)
        _state.value = _state.value.copy(isVersionSuppressed = true)
    }
}
