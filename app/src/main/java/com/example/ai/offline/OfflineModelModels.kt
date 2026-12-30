package com.example.ai.offline

enum class DeviceCapabilityProfile(val label: String, val minRamMb: Long, val minCores: Int) {
    HIGH_PERFORMANCE("High-Performance Device", 6144L, 8),
    UPPER_MIDRANGE("Upper-Midrange Device", 4096L, 6),
    MIDRANGE("Midrange Device", 2048L, 4),
    UNSUPPORTED("Unsupported / Insufficient Device", 0L, 1)
}

enum class InferenceBackendType(val label: String) {
    CPU("LiteRT-LM CPU (XNNPACK)"),
    GPU_OPENCL_VULKAN("LiteRT-LM GPU (OpenCL / Vulkan)"),
    NPU_NNAPI("LiteRT-LM NPU (Delegate)"),
    UNAVAILABLE("Unavailable")
}

enum class ArtifactAvailabilityStatus {
    AVAILABLE,
    MODEL_ARTIFACT_MISSING
}

enum class RuntimeExecutionState {
    UNLOADED,
    LOADING,
    READY,
    MODEL_ARTIFACT_MISSING,
    UNSUPPORTED,
    FAILED
}

enum class OfflineErrorCategory {
    NONE,
    MODEL_ARTIFACT_MISSING,
    DOWNLOAD_FAILED,
    INSUFFICIENT_RAM,
    INSUFFICIENT_STORAGE,
    OUT_OF_MEMORY,
    CHECKSUM_MISMATCH,
    CONTAINER_INVALID,
    UNSUPPORTED_HARDWARE,
    NATIVE_INIT_FAILED,
    RUNTIME_INIT_FAILED,
    CANCELLED
}

enum class NativeInitStatus {
    NOT_ATTEMPTED,
    INITIALIZED,
    FAILED_NATIVE_INIT,
    FAILED_OUT_OF_MEMORY,
    FAILED_RUNTIME_PRECHECK
}

data class DeviceHardwareProfile(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val apiLevel: Int,
    val abis: List<String>,
    val cpuCores: Int,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val availableStorageMb: Long,
    val profile: DeviceCapabilityProfile,
    val compatible: Boolean,
    val brand: String = "",
    val product: String = "",
    val cpuFeatures: List<String> = emptyList(),
    val gpuSummary: String = "Unknown",
    val hasVulkanHardware: Boolean = false,
    val glEsVersion: String = "Unknown",
    val npuStatus: String = "Unverified / Not Linked",
    val npuAvailable: Boolean = false,
    val recommendedBackend: InferenceBackendType = if (compatible) InferenceBackendType.CPU else InferenceBackendType.UNAVAILABLE,
    val incompatibilityReason: String? = null
)

enum class ModelVariantTier(val id: String, val displayName: String, val minRamMb: Long) {
    HIGH("qwen3_1_7b_wi8", "Qwen3-1.7B (LiteRT-LM Dynamic INT8)", 6144L),
    BALANCED("qwen3_1_7b_wi4b32", "Qwen3-1.7B (LiteRT-LM INT4 Block-32)", 4096L),
    LOW_MEM("qwen3_1_7b_compact_missing", "Compact <1B Variant (Unavailable)", 2048L)
}

data class ModelManifestEntry(
    val familyId: String,
    val variantId: String,
    val versionName: String,
    val quantization: String,
    val minRuntimeVersion: Int,
    val supportedAbis: List<String>,
    val minRamMb: Long,
    val recommendedRamMb: Long,
    val requiredStorageMb: Long,
    val fileSize: Long,
    val sha256: String,
    val downloadUrl: String,
    val license: String,
    val supportedAccelerationBackends: List<InferenceBackendType> = listOf(InferenceBackendType.CPU),
    val artifactStatus: ArtifactAvailabilityStatus = ArtifactAvailabilityStatus.MODEL_ARTIFACT_MISSING,
    val artifactStatusReason: String = "",
    val formatExtension: String = "litertlm",
    val verificationNotes: String = "",
    val minRuntimeLabel: String = "LiteRT-LM 0.19.0+",
    val contextLengthTokens: Int = 4096,
    val upstreamCpuPeakRamMb: Long? = null,
    val upstreamGpuPeakRamMb: Long? = null
) {
    // Backward-compatible aliases explicitly marked as upstream model-card references (not live device measurements).
    val measuredCpuPeakRamMb: Long? get() = upstreamCpuPeakRamMb
    val measuredGpuPeakRamMb: Long? get() = upstreamGpuPeakRamMb
}

data class ModelCatalog(
    val catalogVersion: Int,
    val modelFamily: String,
    val variants: List<ModelManifestEntry>,
    val sourceRepository: String = "",
    val repoRevision: String = "",
    val schemaVersion: Int = 2
)

data class ModelVariantSelectionResult(
    val tier: ModelVariantTier?,
    val entry: ModelManifestEntry?,
    val isSupported: Boolean,
    val selectionReason: String,
    val selectedBackend: InferenceBackendType,
    val errorCategory: OfflineErrorCategory = OfflineErrorCategory.NONE
)

enum class DownloadState {
    IDLE,
    DOWNLOADING,
    VERIFYING,
    INSTALLED,
    FAILED,
    CANCELLED,
    ROLLED_BACK
}

data class ModelDownloadProgress(
    val state: DownloadState,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val percent: Float,
    val errorMessage: String? = null,
    val resumedFromBytes: Long = 0L,
    val verifiedSha256: String? = null,
    val errorCategory: OfflineErrorCategory = OfflineErrorCategory.NONE
)

data class OfflineInferenceRequest(
    val prompt: String,
    val systemPrompt: String = "",
    val maxTokens: Int = 256,
    val temperature: Float = 0.1f,
    val streaming: Boolean = true,
    val jsonSchema: String? = null,
    val resetConversation: Boolean = false
)

data class OfflineInferenceResponse(
    val success: Boolean,
    val text: String,
    val backendUsed: InferenceBackendType,
    val tokensGenerated: Int = 0,
    val prefillTokens: Int = 0,
    val ttftMs: Long = -1L,
    val totalLatencyMs: Long = -1L,
    val decodeTokensPerSec: Double = 0.0,
    val peakAppPssMb: Long = -1L,
    val measuredVmHwmMb: Long = -1L,
    val errorCode: String? = null,
    val errorMessage: String? = null
)

data class RuntimeDiagnosticResult(
    val timestampMs: Long,
    val operational: Boolean,
    val backend: InferenceBackendType,
    val state: RuntimeExecutionState,
    val summary: String,
    val appRamPssMb: Long = -1L,
    val measuredVmHwmMb: Long = -1L,
    val modelLoadTimeMs: Long = -1L,
    val ttftMs: Long = -1L,
    val decodeTokensPerSec: Double = 0.0,
    val errorCategory: OfflineErrorCategory = OfflineErrorCategory.NONE
)

data class BenchmarkStepMeasurement(
    val name: String,
    val status: String,
    val durationMs: Double,
    val detail: String
)

data class OfflineBenchmarkReport(
    val timestampMs: Long,
    val deviceSummary: String,
    val runtimeStatus: RuntimeExecutionState,
    val steps: List<BenchmarkStepMeasurement>,
    val appRamPssBeforeMb: Long,
    val appRamPssAfterMb: Long,
    val measuredVmHwmMb: Long,
    val blockedReason: String?
)

/**
 * Purely empirical real-device readiness & first-inference report.
 * Unmeasured inference/load fields always remain -1 / 0.0 / "UNMEASURED" — never populated
 * from catalog upstreamCpuPeakRamMb / upstreamGpuPeakRamMb estimates.
 */
data class DeviceFirstInferenceReport(
    val generatedAtMs: Long,
    val deviceModel: String,
    val androidVersion: String,
    val apiLevel: Int,
    val supportedAbis: List<String>,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val selectedVariantId: String,
    val exactArtifactSizeBytes: Long,
    val downloadState: DownloadState,
    val downloadPercent: Float,
    val checksumVerified: Boolean,
    val verifiedSha256: String?,
    val checksumStatusLabel: String,
    val engineInitStatus: NativeInitStatus,
    val engineInitDetail: String,
    val actualSelectedBackend: InferenceBackendType,
    val fallbackOccurred: Boolean,
    val fallbackEventDetail: String?,
    val modelLoadTimeMs: Long,
    val ttftMs: Long,
    val decodeTokensPerSec: Double,
    val tokensGenerated: Int,
    val totalInferenceLatencyMs: Long,
    val measuredVmHwmMb: Long,
    val measuredAppPssMb: Long,
    val inferenceError: String?
) {
    fun toShareableText(): String = buildString {
        appendLine("=== DOOM OFFLINE AI · DEVICE-TEST REPORT ===")
        appendLine("TimestampMs: $generatedAtMs")
        appendLine("Device: $deviceModel | Android $androidVersion (API $apiLevel)")
        appendLine("ABIs: ${supportedAbis.joinToString(", ").ifBlank { "unknown" }}")
        appendLine("RAM: $totalRamMb MB total / $availableRamMb MB available")
        appendLine("Selected Variant: $selectedVariantId")
        appendLine("Exact Artifact Size: $exactArtifactSizeBytes bytes")
        appendLine("Download Progress: ${downloadState.name} (${"%.1f".format(downloadPercent)}%)")
        appendLine("SHA-256 Checksum Result: $checksumStatusLabel${verifiedSha256?.let { " ($it)" } ?: ""}")
        appendLine("Native Engine.initialize(): ${engineInitStatus.name} ($engineInitDetail)")
        appendLine("Actual Selected Backend: ${actualSelectedBackend.label}")
        appendLine("Fallback Event: ${if (fallbackOccurred) fallbackEventDetail ?: "Yes" else "None"}")
        appendLine("Model Load Time (ms): ${if (modelLoadTimeMs >= 0L) modelLoadTimeMs.toString() else "UNMEASURED (model not loaded)"}")
        appendLine("Time to First Token TTFT (ms): ${if (ttftMs >= 0L) ttftMs.toString() else "UNMEASURED (inference not run)"}")
        appendLine("Decode Speed (tok/s): ${if (decodeTokensPerSec > 0.0) "%.2f".format(decodeTokensPerSec) else "UNMEASURED (inference not run)"}")
        appendLine("Tokens Generated: $tokensGenerated")
        appendLine("Process Kernel VmHWM (MB): ${if (measuredVmHwmMb > 0L) measuredVmHwmMb.toString() else "UNAVAILABLE"}")
        appendLine("Process Debug.MemoryInfo totalPSS (MB): ${if (measuredAppPssMb > 0L) measuredAppPssMb.toString() else "UNAVAILABLE"}")
        appendLine("Inference / Runtime Error: ${inferenceError ?: "None"}")
    }
}

