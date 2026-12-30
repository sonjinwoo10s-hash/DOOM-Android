package com.example.ai.offline

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class OfflineModelManager(
    private val context: Context,
    private val probeEnvironment: HardwareProbeEnvironment = AndroidHardwareProbeEnvironment(context),
    private val llmBackend: LlmEngineBackend = LiteRtLmEngineBackend(context, InferenceBackendType.GPU_OPENCL_VULKAN),
    private val fallbackCpuBackend: LlmEngineBackend? = LiteRtLmEngineBackend(context, InferenceBackendType.CPU),
    allowHttpForLocalTest: Boolean = false
) {
    val profiler = DeviceProfiler(probeEnvironment)
    val profileManager = DeviceProfileManager(context)
    val downloadManager = ModelDownloadManager(context, allowHttpForLocalTest = allowHttpForLocalTest)
    val runtime = OfflineLlmRuntime(profiler, llmBackend, fallbackCpuBackend)
    val benchmarkRunner = OfflineBenchmarkRunner(profiler, runtime)

    private val loadMutex = Mutex()

    private val _hardwareProfile = MutableStateFlow(profiler.profile())
    val hardwareProfile: StateFlow<DeviceHardwareProfile> = _hardwareProfile.asStateFlow()

    private val _selectionResult = MutableStateFlow(profiler.selectVariant(_hardwareProfile.value))
    val selectionResult: StateFlow<ModelVariantSelectionResult> = _selectionResult.asStateFlow()

    private val _lastBenchmark = MutableStateFlow<OfflineBenchmarkReport?>(null)
    val lastBenchmark: StateFlow<OfflineBenchmarkReport?> = _lastBenchmark.asStateFlow()

    private val _deviceTestReport = MutableStateFlow(buildDeviceTestReportSync())
    val deviceTestReport: StateFlow<DeviceFirstInferenceReport> = _deviceTestReport.asStateFlow()

    val persistedProfile: Flow<PersistedDeviceProfileState> = profileManager.state

    val selectedVariantId: Flow<String?> = profileManager.state.map { state ->
        state.selectedVariantId.takeIf { it.isNotBlank() }
            ?: _selectionResult.value.tier?.id
    }

    val installedVariantId: Flow<String?> = profileManager.state.map { state ->
        val id = state.installedVariantId.takeIf { it.isNotBlank() } ?: return@map null
        if (getLocalModelFile(id) != null) id else null
    }

    suspend fun refreshProfile(): ModelVariantSelectionResult {
        val hw = profiler.profile()
        val sel = profiler.selectVariant(hw)
        _hardwareProfile.value = hw
        _selectionResult.value = sel
        profileManager.saveHardwareAudit(hw, sel)

        // Reconcile disk vs DataStore so deleted files don't leave ghost "installed" state.
        val currentState = profileManager.state.first()
        if (currentState.installedVariantId.isNotBlank() && getLocalModelFile(currentState.installedVariantId) == null) {
            profileManager.clearInstalledModel()
        }
        refreshDeviceTestReport()
        return sel
    }

    suspend fun setSelectedVariant(variantId: String) {
        profileManager.setSelectedVariant(variantId)
        refreshDeviceTestReport()
    }

    suspend fun setInstalledVariant(variantId: String) {
        if (variantId.isBlank()) {
            profileManager.clearInstalledModel()
            refreshDeviceTestReport()
            return
        }
        val entry = OfflineModelCatalog.findVariant(variantId)
        val file = getLocalModelFile(variantId)
        if (entry != null && file != null) {
            val sha = downloadManager.computeSha256(file)
            profileManager.recordInstalledModel(
                variantId = entry.variantId,
                versionName = entry.versionName,
                filePath = file.absolutePath,
                sha256 = sha
            )
        } else {
            profileManager.clearInstalledModel()
        }
        refreshDeviceTestReport()
    }

    suspend fun acceptDownloadConsent() {
        profileManager.setDownloadConsentAccepted(true)
    }

    suspend fun downloadAndInstallEntry(entry: ModelManifestEntry): Result<File> {
        val state = profileManager.state.first()
        val prevFile = state.installedFilePath
            .takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.exists() }

        val res = downloadManager.downloadAndInstall(
            entry = entry,
            previousWorkingFile = prevFile,
            postInstallVerifier = { file ->
                val detected = ModelFormatInspector.inspectHeader(file)
                ModelFormatInspector.isCompatibleWithExtension(detected, entry.formatExtension)
            }
        )
        res.onSuccess { file ->
            val sha = downloadManager.computeSha256(file)
            profileManager.recordInstalledModel(
                variantId = entry.variantId,
                versionName = entry.versionName,
                filePath = file.absolutePath,
                sha256 = sha
            )
        }
        refreshDeviceTestReport()
        return res
    }

    suspend fun loadInstalledModel(): Result<InferenceBackendType> = loadMutex.withLock {
        withContext(Dispatchers.IO) {
            if (runtime.isOperational()) {
                refreshDeviceTestReport()
                return@withContext Result.success(runtime.activeBackend.value)
            }
            val currentState = profileManager.state.first()
            val installedId = currentState.installedVariantId.takeIf { it.isNotBlank() }
                ?: _selectionResult.value.tier?.id.orEmpty()
            val entry = OfflineModelCatalog.findVariant(installedId)
                ?: run {
                    refreshDeviceTestReport()
                    return@withContext Result.failure(IllegalStateException("MODEL_ARTIFACT_MISSING: No offline model variant selected."))
                }
            val localFile = getLocalModelFile(entry.variantId)
                ?: run {
                    refreshDeviceTestReport()
                    return@withContext Result.failure(IllegalStateException("MODEL_ARTIFACT_MISSING: ${entry.variantId} is not downloaded yet."))
                }

            val preferred = _selectionResult.value.selectedBackend
                .takeIf { it != InferenceBackendType.UNAVAILABLE }
                ?: InferenceBackendType.CPU
            val res = runtime.loadModel(
                modelFile = localFile,
                entry = entry,
                config = LlmRuntimeConfig(preferredBackend = preferred)
            )
            refreshDeviceTestReport()
            res
        }
    }

    suspend fun unloadModel(reason: String = "Unloaded by user") = withContext(Dispatchers.IO) {
        runtime.unload(reason)
        refreshDeviceTestReport()
    }

    suspend fun rollbackToPreviousModel(): Boolean = withContext(Dispatchers.IO) {
        runtime.unload("Rolling back model")
        val ok = profileManager.restoreRollbackSlot()
        refreshDeviceTestReport()
        ok
    }

    suspend fun runDiagnosticAndPersist(): RuntimeDiagnosticResult = withContext(Dispatchers.IO) {
        loadInstalledModel()
        val result = runtime.runDiagnostic()
        profileManager.recordInferenceTestResult(result)
        refreshDeviceTestReport()
        result
    }

    suspend fun runHonestBenchmarkAsync(): OfflineBenchmarkReport = withContext(Dispatchers.IO) {
        val report = benchmarkRunner.runHonestBenchmark()
        _lastBenchmark.value = report
        refreshDeviceTestReport()
        report
    }

    fun runHonestBenchmark(): OfflineBenchmarkReport {
        val report = benchmarkRunner.runHonestBenchmark()
        _lastBenchmark.value = report
        _deviceTestReport.value = buildDeviceTestReportSync()
        return report
    }

    suspend fun refreshDeviceTestReport(): DeviceFirstInferenceReport {
        val persisted = runCatching { profileManager.state.first() }.getOrNull()
        val built = buildDeviceTestReportSync(persisted)
        _deviceTestReport.value = built
        return built
    }

    fun buildDeviceTestReportSync(persisted: PersistedDeviceProfileState? = null): DeviceFirstInferenceReport {
        val hw = _hardwareProfile.value
        val sel = _selectionResult.value
        val entry = sel.entry
            ?: persisted?.installedVariantId?.takeIf { it.isNotBlank() }?.let { OfflineModelCatalog.findVariant(it) }
            ?: persisted?.selectedVariantId?.takeIf { it.isNotBlank() }?.let { OfflineModelCatalog.findVariant(it) }
        val progress = downloadManager.progress.value
        val lastInf = runtime.lastInferenceResponse.value
        val localFile = entry?.let { getLocalModelFile(it.variantId) }
        val persistedSha = persisted?.installedSha256?.takeIf { it.isNotBlank() }
        val activeSha = progress.verifiedSha256?.takeIf { it.isNotBlank() } ?: persistedSha
        val checksumVerified = activeSha != null && (
            entry == null ||
                entry.sha256.isBlank() ||
                activeSha.equals(entry.sha256, ignoreCase = true)
            )
        val checksumLabel = when {
            progress.errorCategory == OfflineErrorCategory.CHECKSUM_MISMATCH -> "FAILED (SHA-256 mismatch)"
            checksumVerified && localFile != null -> "VERIFIED (${activeSha.take(16)}…)"
            progress.state == DownloadState.VERIFYING -> "VERIFYING…"
            localFile != null -> "PRESENT_ON_DISK (pending verification record)"
            else -> "NOT_DOWNLOADED"
        }

        val liveVmHwm = lastInf?.measuredVmHwmMb?.takeIf { it > 0L }
            ?: ProcessMemoryProbe.readProcessVmHwmMb()
        val livePss = lastInf?.peakAppPssMb?.takeIf { it > 0L }
            ?: ProcessMemoryProbe.readCurrentAppPssMb()

        val inferenceErr = when {
            lastInf != null && !lastInf.success -> lastInf.errorMessage ?: lastInf.errorCode
            runtime.state.value == RuntimeExecutionState.FAILED -> runtime.lastError.value
            progress.errorCategory != OfflineErrorCategory.NONE && progress.errorMessage != null -> progress.errorMessage
            !sel.isSupported -> sel.selectionReason
            else -> null
        }

        val deviceName = listOf(hw.manufacturer, hw.model)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "Unknown" }

        return DeviceFirstInferenceReport(
            generatedAtMs = System.currentTimeMillis(),
            deviceModel = deviceName,
            androidVersion = hw.androidVersion.ifBlank { "Unknown" },
            apiLevel = hw.apiLevel,
            supportedAbis = hw.abis,
            totalRamMb = hw.totalRamMb,
            availableRamMb = hw.availableRamMb,
            selectedVariantId = entry?.variantId ?: (sel.tier?.id ?: "none (${sel.errorCategory.name})"),
            exactArtifactSizeBytes = localFile?.length() ?: entry?.fileSize ?: 0L,
            downloadState = if (localFile != null && progress.state == DownloadState.IDLE) DownloadState.INSTALLED else progress.state,
            downloadPercent = if (localFile != null && progress.state == DownloadState.IDLE) 100f else progress.percent,
            checksumVerified = checksumVerified,
            verifiedSha256 = activeSha,
            checksumStatusLabel = checksumLabel,
            engineInitStatus = runtime.engineInitStatus.value,
            engineInitDetail = runtime.engineInitDetail.value,
            actualSelectedBackend = runtime.activeBackend.value,
            fallbackOccurred = runtime.fallbackOccurred.value,
            fallbackEventDetail = runtime.fallbackDetail.value,
            modelLoadTimeMs = runtime.lastLoadTimeMs.value,
            ttftMs = lastInf?.ttftMs ?: -1L,
            decodeTokensPerSec = lastInf?.decodeTokensPerSec ?: 0.0,
            tokensGenerated = lastInf?.tokensGenerated ?: 0,
            totalInferenceLatencyMs = lastInf?.totalLatencyMs ?: -1L,
            measuredVmHwmMb = liveVmHwm,
            measuredAppPssMb = livePss,
            inferenceError = inferenceErr
        )
    }

    fun getLocalModelFile(variantId: String): File? {
        if (!CatalogValidator.isSafeToken(variantId)) return null
        val entry = OfflineModelCatalog.findVariant(variantId) ?: return null
        val modelsDir = downloadManager.modelsDirectory()
        val primary = File(modelsDir, "${entry.variantId}_${entry.versionName}.${entry.formatExtension}")
        if (primary.exists() && primary.isFile && primary.length() > 0L) return primary
        return null
    }

    suspend fun deleteModel(variantId: String): Boolean = withContext(Dispatchers.IO) {
        runtime.unload("Model removed by user")
        val modelsDir = downloadManager.modelsDirectory()
        val entry = OfflineModelCatalog.findVariant(variantId)
        var deleted = false
        if (entry != null) {
            listOf(
                File(modelsDir, "${entry.variantId}_${entry.versionName}.${entry.formatExtension}"),
                File(modelsDir, "${entry.variantId}_${entry.versionName}.part")
            ).forEach { f ->
                if (f.exists() && f.delete()) deleted = true
            }
        }
        val state = profileManager.state.first()
        if (state.installedVariantId == variantId || getLocalModelFile(variantId) == null) {
            profileManager.clearInstalledModel()
        }
        downloadManager.resetProgress()
        refreshDeviceTestReport()
        deleted
    }

    fun release() {
        runtime.unload("OfflineModelManager released")
    }
}
