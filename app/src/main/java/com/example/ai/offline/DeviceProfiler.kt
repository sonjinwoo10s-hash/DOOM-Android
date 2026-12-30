package com.example.ai.offline

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import java.io.File

interface HardwareProbeEnvironment {
    val manufacturer: String
    val brand: String
    val model: String
    val product: String
    val androidVersion: String
    val apiLevel: Int
    val abis: List<String>
    val cpuCores: Int
    val totalRamMb: Long
    val availableRamMb: Long
    val availableStorageMb: Long
    val cpuFeatures: List<String>
    val hasVulkanHardware: Boolean
    val glEsVersion: String
    val npuStatus: String
    val npuAvailable: Boolean
}

class AndroidHardwareProbeEnvironment(private val context: Context) : HardwareProbeEnvironment {
    override val manufacturer: String get() = Build.MANUFACTURER.orEmpty()
    override val brand: String get() = Build.BRAND.orEmpty()
    override val model: String get() = Build.MODEL.orEmpty()
    override val product: String get() = Build.PRODUCT.orEmpty()
    override val androidVersion: String get() = Build.VERSION.RELEASE.orEmpty()
    override val apiLevel: Int get() = Build.VERSION.SDK_INT
    override val abis: List<String> get() = Build.SUPPORTED_ABIS?.toList().orEmpty()
    override val cpuCores: Int get() = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private fun readMemInfo(): ActivityManager.MemoryInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        return info
    }

    override val totalRamMb: Long
        get() = (readMemInfo().totalMem / (1024L * 1024L)).coerceAtLeast(0L)

    override val availableRamMb: Long
        get() = (readMemInfo().availMem / (1024L * 1024L)).coerceAtLeast(0L)

    override val availableStorageMb: Long
        get() = runCatching {
            val baseDir = context.filesDir ?: File("/data")
            val stat = StatFs(baseDir.absolutePath)
            (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L)
        }.getOrDefault(0L)

    override val cpuFeatures: List<String>
        get() = runCatching {
            val file = File("/proc/cpuinfo")
            if (!file.exists() || !file.canRead()) return@runCatching emptyList()
            val featureLine = file.useLines { lines ->
                lines.firstOrNull { line ->
                    line.startsWith("Features", ignoreCase = true) || line.startsWith("flags", ignoreCase = true)
                }
            }.orEmpty()
            featureLine.substringAfter(":", "").trim()
                .split(Regex("\\s+"))
                .filter { it in KNOWN_ARM_FEATURES }
                .distinct()
        }.getOrDefault(emptyList())

    override val hasVulkanHardware: Boolean
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
            }.getOrDefault(false)
        } else {
            false
        }

    override val glEsVersion: String
        get() = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.deviceConfigurationInfo?.glEsVersion?.takeIf { it.isNotBlank() } ?: "Unknown"
        }.getOrDefault("Unknown")

    override val npuStatus: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            "NNAPI API present; LiteRT-LM NPU vendor delegate AAR not linked (GPU OpenCL/Vulkan & CPU XNNPACK active)"
        } else {
            "Unavailable below API 27"
        }

    // Only report usable NPU acceleration if a verified vendor LiteRT-LM NPU delegate is packaged.
    override val npuAvailable: Boolean get() = false

    companion object {
        private val KNOWN_ARM_FEATURES = setOf(
            "fp", "asimd", "neon", "evtstrm", "aes", "pmull", "sha1", "sha2",
            "crc32", "atomics", "fphp", "asimdhp", "asimdrdm", "asimddp", "i8mm", "bf16"
        )
    }
}

class DeviceProfiler(
    private val probe: HardwareProbeEnvironment
) {
    constructor(context: Context) : this(AndroidHardwareProbeEnvironment(context))

    fun profile(): DeviceHardwareProfile {
        val abis = probe.abis
        val cores = probe.cpuCores
        val totalRamMb = probe.totalRamMb
        val availRamMb = probe.availableRamMb
        val storageMb = probe.availableStorageMb
        val apiLevel = probe.apiLevel
        val has64BitAbi = abis.any {
            it.equals("arm64-v8a", ignoreCase = true) || it.equals("x86_64", ignoreCase = true)
        }

        val rejectionReason = when {
            apiLevel < 24 -> "Unsupported Android API $apiLevel (minimum API 24 required by LiteRT-LM)."
            !has64BitAbi -> "Unsupported CPU ABI (${abis.joinToString().ifBlank { "unknown" }}); 64-bit arm64-v8a or x86_64 required."
            totalRamMb < 2048L -> "Insufficient total RAM (${totalRamMb} MB; minimum 2048 MB required)."
            cores < 4 -> "Insufficient CPU cores ($cores; minimum 4 cores required)."
            availRamMb < 768L -> "Insufficient free RAM (${availRamMb} MB available; >= 768 MB required alongside DOOM)."
            else -> null
        }

        val compatible = rejectionReason == null
        val profileTier = when {
            !compatible -> DeviceCapabilityProfile.UNSUPPORTED
            totalRamMb >= 6144L && cores >= 8 -> DeviceCapabilityProfile.HIGH_PERFORMANCE
            totalRamMb >= 4096L && cores >= 6 -> DeviceCapabilityProfile.UPPER_MIDRANGE
            else -> DeviceCapabilityProfile.MIDRANGE
        }

        val gpuSummary = buildString {
            append("OpenGL ES ${probe.glEsVersion}")
            if (probe.hasVulkanHardware) append(" · Vulkan HW (GPU OpenCL/Vulkan candidate)")
            else append(" · No Vulkan HW flag (CPU XNNPACK)")
        }

        val backend = when {
            !compatible -> InferenceBackendType.UNAVAILABLE
            probe.hasVulkanHardware -> InferenceBackendType.GPU_OPENCL_VULKAN
            else -> InferenceBackendType.CPU
        }

        return DeviceHardwareProfile(
            manufacturer = probe.manufacturer,
            model = probe.model,
            androidVersion = probe.androidVersion,
            apiLevel = apiLevel,
            abis = abis,
            cpuCores = cores,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            availableStorageMb = storageMb,
            profile = profileTier,
            compatible = compatible,
            brand = probe.brand,
            product = probe.product,
            cpuFeatures = probe.cpuFeatures,
            gpuSummary = gpuSummary,
            hasVulkanHardware = probe.hasVulkanHardware,
            glEsVersion = probe.glEsVersion,
            npuStatus = probe.npuStatus,
            npuAvailable = probe.npuAvailable,
            recommendedBackend = backend,
            incompatibilityReason = rejectionReason
        )
    }

    /**
     * Selects the safest Qwen3-1.7B LiteRT-LM variant using real hardware metrics AND
     * upstream runtime RSS characteristics (CPU ~2.5-3.4 GB vs GPU ~0.85-1.04 GB) rather than
     * assuming a smaller download file always uses less runtime RAM.
     * Ensures insufficient RAM (total or live headroom) is always reported as INSUFFICIENT_RAM,
     * never misclassified via LOW_MEM as MODEL_ARTIFACT_MISSING.
     */
    fun selectVariant(
        profile: DeviceHardwareProfile,
        catalog: ModelCatalog = OfflineModelCatalog.defaultCatalog
    ): ModelVariantSelectionResult {
        if (!profile.compatible || profile.profile == DeviceCapabilityProfile.UNSUPPORTED) {
            val reason = profile.incompatibilityReason ?: "Device does not meet minimum offline AI hardware requirements."
            val category = if (reason.contains("RAM", ignoreCase = true)) {
                OfflineErrorCategory.INSUFFICIENT_RAM
            } else {
                OfflineErrorCategory.UNSUPPORTED_HARDWARE
            }
            return ModelVariantSelectionResult(
                tier = null,
                entry = null,
                isSupported = false,
                selectionReason = reason,
                selectedBackend = InferenceBackendType.UNAVAILABLE,
                errorCategory = category
            )
        }

        val orderedRunnableTiers = listOf(
            ModelVariantTier.HIGH,
            ModelVariantTier.BALANCED
        )
        val availablePairs = orderedRunnableTiers.mapNotNull { tier ->
            catalog.variants.firstOrNull {
                it.variantId == tier.id && it.artifactStatus == ArtifactAvailabilityStatus.AVAILABLE
            }?.let { tier to it }
        }

        if (availablePairs.isEmpty()) {
            val missingEntry = catalog.variants.firstOrNull { it.artifactStatus != ArtifactAvailabilityStatus.AVAILABLE }
            return ModelVariantSelectionResult(
                tier = missingEntry?.let { entry -> ModelVariantTier.entries.firstOrNull { it.id == entry.variantId } },
                entry = missingEntry,
                isSupported = false,
                selectionReason = missingEntry?.artifactStatusReason?.ifBlank {
                    "MODEL_ARTIFACT_MISSING: No downloadable offline model artifact is registered in the catalog."
                } ?: "MODEL_ARTIFACT_MISSING: No downloadable offline model artifact is registered in the catalog.",
                selectedBackend = InferenceBackendType.UNAVAILABLE,
                errorCategory = OfflineErrorCategory.MODEL_ARTIFACT_MISSING
            )
        }

        // Smaller download size != lower runtime RAM on GPU:
        // HIGH (INT8, 1.67 GB disk) uses ~854 MB GPU ref RSS vs BALANCED (INT4, 932 MB disk) ~1,036 MB GPU ref RSS,
        // while CPU-only HIGH peaks at ~3,254 MB RSS vs BALANCED ~2,523 MB RSS.
        // Only try HIGH when RAM >= 6 GB, cores >= 8, AND (Vulkan GPU HW is present OR total RAM >= 8 GB).
        val allowHigh = profile.totalRamMb >= 6144L &&
            profile.cpuCores >= 8 &&
            (profile.hasVulkanHardware || profile.totalRamMb >= 8192L)

        val candidatePairs = if (allowHigh) {
            availablePairs
        } else {
            availablePairs.filter { (tier, _) -> tier != ModelVariantTier.HIGH }
        }

        val minRunnableRamMb = availablePairs.minOf { (_, entry) -> entry.minRamMb }

        for ((index, pair) in candidatePairs.withIndex()) {
            val (tier, entry) = pair
            val abiOk = entry.supportedAbis.any { req ->
                profile.abis.any { dev -> dev.equals(req, ignoreCase = true) }
            }
            val apiOk = profile.apiLevel >= entry.minRuntimeVersion
            val totalRamOk = profile.totalRamMb >= entry.minRamMb
            val liveHeadroomRequiredMb = (entry.minRamMb * 0.25).toLong().coerceAtLeast(1024L)
            val liveRamOk = profile.availableRamMb >= liveHeadroomRequiredMb
            val storageOk = profile.availableStorageMb >= entry.requiredStorageMb

            if (abiOk && apiOk && totalRamOk && liveRamOk && storageOk) {
                val selectedBackend = pickBackend(profile, entry)
                val downgraded = index > 0 || (!allowHigh && availablePairs.any { it.first == ModelVariantTier.HIGH } && profile.totalRamMb >= 6144L)
                val ramPeakNote = when (selectedBackend) {
                    InferenceBackendType.GPU_OPENCL_VULKAN -> {
                        val gpuNote = entry.upstreamGpuPeakRamMb?.let { "GPU card ref ~${it} MB" }.orEmpty()
                        val cpuFallbackNote = entry.upstreamCpuPeakRamMb?.let { " (CPU fallback ref ~${it} MB)" }.orEmpty()
                        if (gpuNote.isNotEmpty()) " · $gpuNote$cpuFallbackNote" else ""
                    }
                    InferenceBackendType.CPU -> entry.upstreamCpuPeakRamMb?.let { " · CPU card ref ~${it} MB" }.orEmpty()
                    else -> ""
                }
                val reason = if (downgraded) {
                    "Selected ${tier.name} (${entry.quantization}) for safer runtime RAM/headroom (${profile.totalRamMb} MB total, ${profile.availableRamMb} MB free$ramPeakNote)."
                } else {
                    "Matched ${profile.profile.label} (${profile.totalRamMb} MB total, ${profile.cpuCores} cores, ${profile.availableStorageMb} MB free$ramPeakNote)."
                }
                return ModelVariantSelectionResult(
                    tier = tier,
                    entry = entry,
                    isSupported = true,
                    selectionReason = reason,
                    selectedBackend = selectedBackend,
                    errorCategory = OfflineErrorCategory.NONE
                )
            }
        }

        // Preserve distinct failure categories — NEVER report RAM or storage exhaustion as MODEL_ARTIFACT_MISSING.
        val abiApiCompatible = availablePairs.map { it.second }.filter { entry ->
            entry.supportedAbis.any { req -> profile.abis.any { dev -> dev.equals(req, ignoreCase = true) } } &&
                profile.apiLevel >= entry.minRuntimeVersion
        }
        if (abiApiCompatible.isEmpty()) {
            return ModelVariantSelectionResult(
                tier = null,
                entry = null,
                isSupported = false,
                selectionReason = "UNSUPPORTED_HARDWARE: No verified Qwen3-1.7B artifact supports ABI ${profile.abis.joinToString()} on API ${profile.apiLevel}.",
                selectedBackend = InferenceBackendType.UNAVAILABLE,
                errorCategory = OfflineErrorCategory.UNSUPPORTED_HARDWARE
            )
        }

        val ramCompatible = abiApiCompatible.filter { entry -> profile.totalRamMb >= entry.minRamMb }
        if (ramCompatible.isEmpty()) {
            return ModelVariantSelectionResult(
                tier = null,
                entry = null,
                isSupported = false,
                selectionReason = "INSUFFICIENT_RAM: ${profile.totalRamMb} MB total RAM is below the ${minRunnableRamMb} MB minimum required to run Qwen3-1.7B safely (CPU ref peak ~2,523 MB).",
                selectedBackend = InferenceBackendType.UNAVAILABLE,
                errorCategory = OfflineErrorCategory.INSUFFICIENT_RAM
            )
        }

        val liveRamCompatible = ramCompatible.filter { entry ->
            val liveHeadroomRequiredMb = (entry.minRamMb * 0.25).toLong().coerceAtLeast(1024L)
            profile.availableRamMb >= liveHeadroomRequiredMb
        }
        if (liveRamCompatible.isEmpty()) {
            val minLiveNeeded = ramCompatible.minOf { (it.minRamMb * 0.25).toLong().coerceAtLeast(1024L) }
            return ModelVariantSelectionResult(
                tier = null,
                entry = null,
                isSupported = false,
                selectionReason = "INSUFFICIENT_RAM: ${profile.availableRamMb} MB free RAM is below the ${minLiveNeeded} MB live headroom required beside DOOM. Close background apps and refresh.",
                selectedBackend = InferenceBackendType.UNAVAILABLE,
                errorCategory = OfflineErrorCategory.INSUFFICIENT_RAM
            )
        }

        val minStorageNeeded = liveRamCompatible.minOf { it.requiredStorageMb }
        return ModelVariantSelectionResult(
            tier = null,
            entry = null,
            isSupported = false,
            selectionReason = "INSUFFICIENT_STORAGE: ${profile.availableStorageMb} MB free internal storage; at least $minStorageNeeded MB required.",
            selectedBackend = InferenceBackendType.UNAVAILABLE,
            errorCategory = OfflineErrorCategory.INSUFFICIENT_STORAGE
        )
    }

    /**
     * Backward-compatible nullable helper returning null for UNSUPPORTED / insufficient / blocked devices.
     */
    fun selectOptimalVariant(profile: DeviceHardwareProfile): ModelVariantTier? {
        val result = selectVariant(profile)
        return if (result.isSupported) result.tier else null
    }

    private fun pickBackend(profile: DeviceHardwareProfile, entry: ModelManifestEntry): InferenceBackendType {
        if (profile.npuAvailable && InferenceBackendType.NPU_NNAPI in entry.supportedAccelerationBackends) {
            return InferenceBackendType.NPU_NNAPI
        }
        if (profile.hasVulkanHardware && InferenceBackendType.GPU_OPENCL_VULKAN in entry.supportedAccelerationBackends) {
            return InferenceBackendType.GPU_OPENCL_VULKAN
        }
        return if (InferenceBackendType.CPU in entry.supportedAccelerationBackends) {
            InferenceBackendType.CPU
        } else {
            InferenceBackendType.UNAVAILABLE
        }
    }
}
