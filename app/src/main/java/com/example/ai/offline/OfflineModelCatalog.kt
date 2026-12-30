package com.example.ai.offline

import java.net.URI

object OfflineModelCatalog {
    const val OFFICIAL_FAMILY_ID = "qwen3_1_7b"
    const val OFFICIAL_SOURCE_REPOSITORY = "https://huggingface.co/litert-community/Qwen3-1.7B"
    const val OFFICIAL_REPO_REVISION = "3e71fdc616e563401dead2e0992fbf39c79390f6"
    const val GGUF_FALLBACK_REPOSITORY = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF"
    const val GGUF_FALLBACK_REVISION = "d7f544eead698dbd1f15126ef60b45a1e1933222"
    const val LLAMA_GATED_REPOSITORY = "https://huggingface.co/meta-llama/Llama-3.2-1B-Instruct"
    const val CATALOG_VERSION = 2

    private const val LOW_MEM_MISSING_REASON =
        "MODEL_ARTIFACT_MISSING: Verified Qwen3-1.7B LiteRT-LM models peak at 2,523–3,460 MiB RSS on CPU (per upstream model card) and require >= 4096 MB total RAM. No <1B LiteRT-LM model is currently verified."

    /**
     * Primary production LiteRT-LM catalog backed by publicly accessible, Apache-2.0
     * Google AI Edge LiteRT-LM artifacts from huggingface.co/litert-community/Qwen3-1.7B
     * (verified API revision 3e71fdc616e563401dead2e0992fbf39c79390f6).
     */
    val defaultCatalog = ModelCatalog(
        catalogVersion = CATALOG_VERSION,
        modelFamily = OFFICIAL_FAMILY_ID,
        sourceRepository = OFFICIAL_SOURCE_REPOSITORY,
        repoRevision = OFFICIAL_REPO_REVISION,
        schemaVersion = 2,
        variants = listOf(
            ModelManifestEntry(
                familyId = OFFICIAL_FAMILY_ID,
                variantId = ModelVariantTier.HIGH.id,
                versionName = "0.19.0",
                quantization = "INT8 (dynamic_wi8_afp32)",
                minRuntimeVersion = 24,
                supportedAbis = listOf("arm64-v8a", "x86_64"),
                minRamMb = 6144L,
                recommendedRamMb = 8192L,
                requiredStorageMb = 1750L,
                fileSize = 1754890240L,
                sha256 = "e40599625f3e446d6522674586a40566d6a3a117af608f6e9ea46ac86d326461",
                downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3_1.7B.litertlm",
                license = "Apache-2.0",
                supportedAccelerationBackends = listOf(
                    InferenceBackendType.GPU_OPENCL_VULKAN,
                    InferenceBackendType.CPU
                ),
                artifactStatus = ArtifactAvailabilityStatus.AVAILABLE,
                artifactStatusReason = "Verified HTTP 200 public Apache-2.0 artifact (GPU requires LiteRT-LM >= 0.19.0; CPU >= 0.18.0).",
                formatExtension = "litertlm",
                verificationNotes = "HF rev 3e71fdc616e563401dead2e0992fbf39c79390f6; upstream model-card reference RSS: GPU ~854 MB (rev 73fbc3fe) / CPU ~3,254-3,460 MiB.",
                minRuntimeLabel = "LiteRT-LM 0.19.0+",
                contextLengthTokens = 4096,
                upstreamCpuPeakRamMb = 3254L,
                upstreamGpuPeakRamMb = 854L
            ),
            ModelManifestEntry(
                familyId = OFFICIAL_FAMILY_ID,
                variantId = ModelVariantTier.BALANCED.id,
                versionName = "0.18.0",
                quantization = "INT4 Block-32 (dynamic_wi4b32_afp32)",
                minRuntimeVersion = 24,
                supportedAbis = listOf("arm64-v8a", "x86_64"),
                minRamMb = 4096L,
                recommendedRamMb = 6144L,
                requiredStorageMb = 1000L,
                fileSize = 977184032L,
                sha256 = "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8",
                downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
                license = "Apache-2.0",
                supportedAccelerationBackends = listOf(
                    InferenceBackendType.GPU_OPENCL_VULKAN,
                    InferenceBackendType.CPU
                ),
                artifactStatus = ArtifactAvailabilityStatus.AVAILABLE,
                artifactStatusReason = "Verified HTTP 200 public Apache-2.0 artifact (requires LiteRT-LM >= 0.18.0; linked runtime is 0.21.0).",
                formatExtension = "litertlm",
                verificationNotes = "HF rev 3e71fdc616e563401dead2e0992fbf39c79390f6; upstream model-card reference RSS: GPU ~1,036 MB / CPU ~2,523 MB.",
                minRuntimeLabel = "LiteRT-LM 0.18.0+",
                contextLengthTokens = 4096,
                upstreamCpuPeakRamMb = 2523L,
                upstreamGpuPeakRamMb = 1036L
            ),
            ModelManifestEntry(
                familyId = OFFICIAL_FAMILY_ID,
                variantId = ModelVariantTier.LOW_MEM.id,
                versionName = "0.0.0",
                quantization = "Compact <1B (Not Published)",
                minRuntimeVersion = 24,
                supportedAbis = listOf("arm64-v8a", "x86_64"),
                minRamMb = 2048L,
                recommendedRamMb = 3072L,
                requiredStorageMb = 450L,
                fileSize = 0L,
                sha256 = "",
                downloadUrl = "",
                license = "N/A",
                supportedAccelerationBackends = listOf(InferenceBackendType.CPU),
                artifactStatus = ArtifactAvailabilityStatus.MODEL_ARTIFACT_MISSING,
                artifactStatusReason = LOW_MEM_MISSING_REASON,
                formatExtension = "litertlm",
                verificationNotes = "Safety placeholder preventing 2.5-3.4 GB RSS models from installing on <= 3 GB RAM devices."
            )
        )
    )

    /**
     * Separate inactive GGUF fallback candidate preserved for future llama.cpp JNI integration
     * if LiteRT-LM ever proves incompatible on a target GPU/CPU. Not downloaded or compiled by default.
     */
    val ggufFallbackCatalog = ModelCatalog(
        catalogVersion = 1,
        modelFamily = "qwen3_1_7b_gguf_fallback",
        sourceRepository = GGUF_FALLBACK_REPOSITORY,
        repoRevision = GGUF_FALLBACK_REVISION,
        schemaVersion = 2,
        variants = listOf(
            ModelManifestEntry(
                familyId = "qwen3_1_7b_gguf_fallback",
                variantId = "qwen3_1_7b_q4_k_m_gguf",
                versionName = "1.0.0",
                quantization = "GGUF Q4_K_M",
                minRuntimeVersion = 24,
                supportedAbis = listOf("arm64-v8a"),
                minRamMb = 4096L,
                recommendedRamMb = 6144L,
                requiredStorageMb = 1150L,
                fileSize = 1107409472L,
                sha256 = "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
                downloadUrl = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
                license = "Apache-2.0",
                supportedAccelerationBackends = listOf(InferenceBackendType.CPU),
                artifactStatus = ArtifactAvailabilityStatus.MODEL_ARTIFACT_MISSING,
                artifactStatusReason = "GGUF fallback engine (llama.cpp JNI) is not linked; LiteRT-LM 0.21.0 is the active Android runtime.",
                formatExtension = "gguf",
                verificationNotes = "HF rev d7f544eead698dbd1f15126ef60b45a1e1933222 Apache-2.0 GGUF blob preserved strictly as inactive fallback."
            )
        )
    )

    fun findVariant(variantId: String, catalog: ModelCatalog = defaultCatalog): ModelManifestEntry? {
        return catalog.variants.firstOrNull { it.variantId == variantId }
            ?: ggufFallbackCatalog.variants.firstOrNull { it.variantId == variantId }
    }
}

object CatalogValidator {
    private val SAFE_TOKEN_REGEX = Regex("^[a-zA-Z0-9._-]{1,80}$")
    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    private val EMPTY_FILE_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    fun isSafeToken(value: String): Boolean {
        return SAFE_TOKEN_REGEX.matches(value) && !value.contains("..")
    }

    fun isValidSha256Hex(hash: String, expectedFileSize: Long): Boolean {
        val norm = hash.trim().lowercase()
        if (!SHA256_HEX_REGEX.matches(norm)) return false
        if (expectedFileSize > 0L && norm == EMPTY_FILE_SHA256) return false
        return true
    }

    fun validateCatalog(catalog: ModelCatalog, allowHttpForTest: Boolean = false): Result<Unit> {
        if (catalog.catalogVersion <= 0) {
            return Result.failure(IllegalArgumentException("Invalid catalogVersion ${catalog.catalogVersion}"))
        }
        if (catalog.modelFamily.isBlank()) {
            return Result.failure(IllegalArgumentException("Catalog modelFamily is blank"))
        }
        if (catalog.variants.isEmpty()) {
            return Result.failure(IllegalArgumentException("Catalog has zero variants"))
        }
        catalog.variants.forEach { entry ->
            if (entry.artifactStatus == ArtifactAvailabilityStatus.AVAILABLE) {
                val res = validateManifestForInstall(entry, allowHttpForTest)
                if (res.isFailure) return res
            }
        }
        return Result.success(Unit)
    }

    fun validateManifestForInstall(
        entry: ModelManifestEntry,
        allowHttpForTest: Boolean = false
    ): Result<Unit> {
        if (entry.artifactStatus != ArtifactAvailabilityStatus.AVAILABLE) {
            val detail = entry.artifactStatusReason.ifBlank {
                "MODEL_ARTIFACT_MISSING: Variant ${entry.variantId} has no verified downloadable artifact."
            }
            return Result.failure(IllegalStateException(detail))
        }
        if (!isSafeToken(entry.variantId) || !isSafeToken(entry.versionName) || !isSafeToken(entry.formatExtension)) {
            return Result.failure(SecurityException("Unsafe manifest identifier or extension detected."))
        }
        if (entry.fileSize <= 0L) {
            return Result.failure(IllegalArgumentException("Manifest fileSize must be > 0 bytes."))
        }
        if (entry.requiredStorageMb <= 0L || entry.minRamMb <= 0L) {
            return Result.failure(IllegalArgumentException("Manifest RAM/storage bounds must be > 0."))
        }
        if (!isValidSha256Hex(entry.sha256, entry.fileSize)) {
            return Result.failure(SecurityException("Manifest missing valid non-placeholder 64-char SHA-256 checksum."))
        }
        val uri = runCatching { URI(entry.downloadUrl.trim()) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Malformed download URL."))
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank()) {
            return Result.failure(IllegalArgumentException("Download URL missing host."))
        }
        val validScheme = if (allowHttpForTest) {
            scheme == "https" || (scheme == "http" && (host == "127.0.0.1" || host == "localhost"))
        } else {
            scheme == "https"
        }
        if (!validScheme) {
            return Result.failure(SecurityException("Only HTTPS model URLs are permitted (got '$scheme://$host')."))
        }
        return Result.success(Unit)
    }
}
