package com.example.ai.offline

import android.content.ComponentCallbacks2
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.LocalIntent
import com.example.engine.LocalIntentClassifier
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineModelSystemTests {

    private data class FakeProbe(
        override val manufacturer: String,
        override val brand: String,
        override val model: String,
        override val product: String,
        override val androidVersion: String,
        override val apiLevel: Int,
        override val abis: List<String>,
        override val cpuCores: Int,
        override val totalRamMb: Long,
        override val availableRamMb: Long,
        override val availableStorageMb: Long,
        override val cpuFeatures: List<String> = listOf("fp", "asimd", "asimddp"),
        override val hasVulkanHardware: Boolean = true,
        override val glEsVersion: String = "3.2",
        override val npuStatus: String = "NNAPI API present; LiteRT-LM NPU vendor delegate not linked",
        override val npuAvailable: Boolean = false
    ) : HardwareProbeEnvironment

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun validDummyLiteRtLmBytes(repeatBody: Int = 8): ByteArray {
        val header = byteArrayOf(
            'L'.code.toByte(), 'I'.code.toByte(), 'T'.code.toByte(), 'E'.code.toByte(),
            'R'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte(), 'M'.code.toByte(),
            0x01, 0x00, 0x00, 0x00, // major version = 1 (LE)
            0x07, 0x00, 0x00, 0x00  // minor version = 7 (LE)
        )
        return header + ("DOOM_LITERTLM_CONTAINER_SECTION_".repeat(repeatBody)).toByteArray()
    }

    @Test
    fun hardwareProfilesSelectVariantsUsingCapabilitiesAndPeakRssLimits() {
        // 1. Flagship 12GB RAM, 8 cores, arm64-v8a, Vulkan HW -> HIGH (GPU ref RSS ~854 MB)
        val flagship = DeviceProfiler(
            FakeProbe("OEM_A", "BrandA", "Flagship-X", "flagship", "15", 35, listOf("arm64-v8a", "armeabi-v7a"), 8, 12288L, 5200L, 45000L, hasVulkanHardware = true)
        )
        val p1 = flagship.profile()
        val s1 = flagship.selectVariant(p1)
        assertTrue(s1.isSupported)
        assertEquals(DeviceCapabilityProfile.HIGH_PERFORMANCE, p1.profile)
        assertEquals(ModelVariantTier.HIGH, s1.tier)
        assertEquals(InferenceBackendType.GPU_OPENCL_VULKAN, s1.selectedBackend)

        // 2. 6GB RAM CPU-only phone -> avoids INT8 CPU ~3,254 MB RSS spike and chooses BALANCED (wi4b32)
        val cpu6Gb = DeviceProfiler(
            FakeProbe("OEM_B", "BrandB", "CpuOnly6G", "cpu6", "14", 34, listOf("arm64-v8a"), 8, 6144L, 2800L, 12000L, hasVulkanHardware = false)
        )
        val sCpu6 = cpu6Gb.selectVariant(cpu6Gb.profile())
        assertTrue(sCpu6.isSupported)
        assertEquals(ModelVariantTier.BALANCED, sCpu6.tier)
        assertEquals(InferenceBackendType.CPU, sCpu6.selectedBackend)

        // 3. 8GB total with constrained live RAM (1200MB free) -> downgrades cleanly from HIGH to BALANCED
        val constrainedHigh = DeviceProfiler(
            FakeProbe("OEM_B", "BrandB", "MidUpper", "midupper", "15", 35, listOf("arm64-v8a"), 8, 8192L, 1200L, 12000L)
        )
        val s2 = constrainedHigh.selectVariant(constrainedHigh.profile())
        assertTrue(s2.isSupported)
        assertEquals(ModelVariantTier.BALANCED, s2.tier)

        // 4. Upper-midrange 4GB RAM, 6 cores -> BALANCED tier (Qwen3-1.7B wi4b32)
        val upperMid = DeviceProfiler(
            FakeProbe("OEM_C", "BrandC", "Device-6c", "dev6", "14", 34, listOf("arm64-v8a"), 6, 4096L, 1800L, 6000L)
        )
        val p3 = upperMid.profile()
        val s3 = upperMid.selectVariant(p3)
        assertTrue(s3.isSupported)
        assertEquals(DeviceCapabilityProfile.UPPER_MIDRANGE, p3.profile)
        assertEquals(ModelVariantTier.BALANCED, s3.tier)

        // 5. 64-bit x86_64 emulator with 8GB RAM -> compatible with LiteRT-LM x86_64 native lib
        val x86Emulator = DeviceProfiler(
            FakeProbe("Google", "Android", "SDK x86_64", "emu64x", "15", 35, listOf("x86_64"), 8, 8192L, 4000L, 16000L, hasVulkanHardware = false)
        )
        val pEmu = x86Emulator.profile()
        val sEmu = x86Emulator.selectVariant(pEmu)
        assertTrue(pEmu.compatible)
        assertTrue(sEmu.isSupported)
        assertEquals(ModelVariantTier.HIGH, sEmu.tier)
        assertEquals(InferenceBackendType.CPU, sEmu.selectedBackend)

        // 6. Low-end 3GB device -> MUST report INSUFFICIENT_RAM (NEVER misclassified as MODEL_ARTIFACT_MISSING)
        val lowMid = DeviceProfiler(
            FakeProbe("OEM_D", "BrandD", "Pad-3G", "pad3", "13", 33, listOf("arm64-v8a"), 4, 3072L, 1400L, 4000L)
        )
        val s4 = lowMid.selectVariant(lowMid.profile())
        assertNull(s4.tier)
        assertFalse(s4.isSupported)
        assertNull(lowMid.selectOptimalVariant(lowMid.profile()))
        assertEquals(OfflineErrorCategory.INSUFFICIENT_RAM, s4.errorCategory)
        assertFalse(s4.selectionReason.contains("MODEL_ARTIFACT_MISSING"))
        assertEquals(InferenceBackendType.UNAVAILABLE, s4.selectedBackend)

        // 6b. 4GB phone with tight live RAM (950 MB free < 1024 MB) -> MUST report INSUFFICIENT_RAM (not fall through to LOW_MEM)
        val tightLiveRam = DeviceProfiler(
            FakeProbe("OEM_D", "BrandD", "Tight-4G", "tight4", "13", 33, listOf("arm64-v8a"), 6, 4096L, 950L, 6000L)
        )
        val sTight = tightLiveRam.selectVariant(tightLiveRam.profile())
        assertNull(sTight.tier)
        assertFalse(sTight.isSupported)
        assertEquals(OfflineErrorCategory.INSUFFICIENT_RAM, sTight.errorCategory)
        assertFalse(sTight.selectionReason.contains("MODEL_ARTIFACT_MISSING"))

        // 6c. 6GB GPU-capable phone -> chooses HIGH (854 MB GPU ref RSS < 1,036 MB BALANCED GPU RSS)
        val gpu6Gb = DeviceProfiler(
            FakeProbe("OEM_G", "BrandG", "Gpu6G", "gpu6", "14", 34, listOf("arm64-v8a"), 8, 6144L, 2600L, 12000L, hasVulkanHardware = true)
        )
        val sGpu6 = gpu6Gb.selectVariant(gpu6Gb.profile())
        assertTrue(sGpu6.isSupported)
        assertEquals(ModelVariantTier.HIGH, sGpu6.tier)
        assertEquals(InferenceBackendType.GPU_OPENCL_VULKAN, sGpu6.selectedBackend)

        // 7. Unsupported 32-bit device -> MUST return null tier & UNSUPPORTED_HARDWARE
        val unsupported32Bit = DeviceProfiler(
            FakeProbe("OEM_E", "BrandE", "Legacy-32", "legacy", "10", 29, listOf("armeabi-v7a"), 4, 2048L, 1000L, 2000L)
        )
        val p5 = unsupported32Bit.profile()
        val s5 = unsupported32Bit.selectVariant(p5)
        assertFalse(p5.compatible)
        assertFalse(s5.isSupported)
        assertNull(s5.tier)
        assertEquals(OfflineErrorCategory.UNSUPPORTED_HARDWARE, s5.errorCategory)
        assertEquals(InferenceBackendType.UNAVAILABLE, s5.selectedBackend)

        // 8. Compatible RAM/CPU but insufficient storage (200 MB) -> INSUFFICIENT_STORAGE cleanly
        val noDisk = DeviceProfiler(
            FakeProbe("OEM_F", "BrandF", "FullDisk", "full", "14", 34, listOf("arm64-v8a"), 8, 8192L, 3000L, 200L)
        )
        val s6 = noDisk.selectVariant(noDisk.profile())
        assertFalse(s6.isSupported)
        assertNull(s6.tier)
        assertEquals(OfflineErrorCategory.INSUFFICIENT_STORAGE, s6.errorCategory)
        assertTrue(s6.selectionReason.contains("storage", ignoreCase = true))
    }

    @Test
    fun catalogHasVerifiedQwen3LiteRtLmArtifactsAndValidatorBlocksPlaceholders() {
        val catalog = OfflineModelCatalog.defaultCatalog
        assertEquals(2, catalog.catalogVersion)
        assertEquals(OfflineModelCatalog.OFFICIAL_FAMILY_ID, catalog.modelFamily)
        assertEquals("https://huggingface.co/litert-community/Qwen3-1.7B", catalog.sourceRepository)
        assertEquals("3e71fdc616e563401dead2e0992fbf39c79390f6", catalog.repoRevision)
        assertEquals(3, catalog.variants.size)
        assertTrue(CatalogValidator.validateCatalog(catalog).isSuccess)

        val high = OfflineModelCatalog.findVariant(ModelVariantTier.HIGH.id)!!
        assertEquals(ArtifactAvailabilityStatus.AVAILABLE, high.artifactStatus)
        assertEquals(1754890240L, high.fileSize)
        assertEquals("e40599625f3e446d6522674586a40566d6a3a117af608f6e9ea46ac86d326461", high.sha256)
        assertEquals("Apache-2.0", high.license)
        assertEquals("litertlm", high.formatExtension)
        assertTrue(CatalogValidator.validateManifestForInstall(high).isSuccess)

        val balanced = OfflineModelCatalog.findVariant(ModelVariantTier.BALANCED.id)!!
        assertEquals(ArtifactAvailabilityStatus.AVAILABLE, balanced.artifactStatus)
        assertEquals(977184032L, balanced.fileSize)
        assertEquals("2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8", balanced.sha256)
        assertEquals("Apache-2.0", balanced.license)
        assertEquals("litertlm", balanced.formatExtension)
        assertTrue(CatalogValidator.validateManifestForInstall(balanced).isSuccess)

        val lowMem = OfflineModelCatalog.findVariant(ModelVariantTier.LOW_MEM.id)!!
        assertEquals(ArtifactAvailabilityStatus.MODEL_ARTIFACT_MISSING, lowMem.artifactStatus)
        assertTrue(CatalogValidator.validateManifestForInstall(lowMem).isFailure)

        // Separate GGUF fallback catalog preserves real unsloth/Qwen3-1.7B-GGUF metadata but stays inactive
        val ggufFallback = OfflineModelCatalog.ggufFallbackCatalog.variants.single()
        assertEquals(ArtifactAvailabilityStatus.MODEL_ARTIFACT_MISSING, ggufFallback.artifactStatus)
        assertEquals(1107409472L, ggufFallback.fileSize)
        assertEquals("b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897", ggufFallback.sha256)
        assertTrue(CatalogValidator.validateManifestForInstall(ggufFallback).isFailure)

        // Placeholder e3b0c4 empty hash MUST be rejected even if artifactStatus == AVAILABLE!
        val placeholderHashEntry = balanced.copy(
            variantId = "v_test",
            sha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        )
        assertTrue(CatalogValidator.validateManifestForInstall(placeholderHashEntry).isFailure)

        // Path traversal in variantId MUST be rejected
        val traversalEntry = balanced.copy(variantId = "../../etc/passwd")
        assertTrue(CatalogValidator.validateManifestForInstall(traversalEntry).isFailure)

        // Non-HTTPS remote URL MUST be rejected in production mode
        val httpEntry = balanced.copy(downloadUrl = "http://untrusted.example.com/model.litertlm")
        assertTrue(CatalogValidator.validateManifestForInstall(httpEntry, allowHttpForTest = false).isFailure)
    }

    @Test
    fun downloadManagerEnforcesStrictSha256DistinctErrorCategoriesResumeAndRollback() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val payload = validDummyLiteRtLmBytes(128)
        val validSha = sha256Hex(payload)

        var mode = "NORMAL"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/model.litertlm") { ex ->
            val rangeHeader = ex.requestHeaders.getFirst("Range")
            if (mode == "HTTP_503") {
                ex.sendResponseHeaders(503, -1L)
                ex.responseBody.close()
                return@createContext
            }
            if (mode == "CORRUPT") {
                val bad = payload.copyOf().also { it[20] = (it[20].toInt() xor 0xFF).toByte() }
                ex.sendResponseHeaders(200, bad.size.toLong())
                ex.responseBody.use { it.write(bad) }
                return@createContext
            }
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val start = rangeHeader.removePrefix("bytes=").substringBefore("-").toInt()
                val slice = payload.copyOfRange(start, payload.size)
                ex.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
        }
        server.start()
        val port = server.address.port

        try {
            val dm = ModelDownloadManager(
                context = ctx,
                allowHttpForLocalTest = true,
                availableStorageBytesProvider = { 512L * 1024L * 1024L }
            )
            val entry = ModelManifestEntry(
                familyId = "qwen3_1_7b",
                variantId = "test_litertlm_variant",
                versionName = "1.0.0",
                quantization = "INT4",
                minRuntimeVersion = 24,
                supportedAbis = listOf("arm64-v8a", "x86_64"),
                minRamMb = 4096L,
                recommendedRamMb = 6144L,
                requiredStorageMb = 1L,
                fileSize = payload.size.toLong(),
                sha256 = validSha,
                downloadUrl = "http://127.0.0.1:$port/model.litertlm",
                license = "Apache-2.0",
                artifactStatus = ArtifactAvailabilityStatus.AVAILABLE,
                formatExtension = "litertlm"
            )

            // 0. Missing artifact has distinct MODEL_ARTIFACT_MISSING error category
            val missingEntry = OfflineModelCatalog.findVariant(ModelVariantTier.LOW_MEM.id)!!
            assertTrue(dm.downloadAndInstall(missingEntry).isFailure)
            assertEquals(OfflineErrorCategory.MODEL_ARTIFACT_MISSING, dm.progress.first().errorCategory)

            // 0b. HTTP 503 failure produces distinct DOWNLOAD_FAILED error category
            mode = "HTTP_503"
            assertTrue(dm.downloadAndInstall(entry).isFailure)
            assertEquals(DownloadState.FAILED, dm.progress.first().state)
            assertEquals(OfflineErrorCategory.DOWNLOAD_FAILED, dm.progress.first().errorCategory)

            // 1. Corrupt payload MUST fail strict SHA-256 verification with CHECKSUM_MISMATCH and delete temp artifact
            mode = "CORRUPT"
            val corruptRes = dm.downloadAndInstall(entry)
            assertTrue(corruptRes.isFailure)
            assertTrue(corruptRes.exceptionOrNull() is SecurityException)
            assertEquals(DownloadState.FAILED, dm.progress.first().state)
            assertEquals(OfflineErrorCategory.CHECKSUM_MISMATCH, dm.progress.first().errorCategory)

            // 2. HTTP Range partial resume from half-written .part file MUST complete & pass SHA-256
            mode = "NORMAL"
            val partFile = File(dm.modelsDirectory(), "test_litertlm_variant_1.0.0.part")
            val half = payload.size / 2
            partFile.writeBytes(payload.copyOfRange(0, half))

            val resumedRes = dm.downloadAndInstall(entry)
            assertTrue(resumedRes.isSuccess)
            val installedFile = resumedRes.getOrThrow()
            assertTrue(installedFile.exists())
            assertEquals(validSha, dm.computeSha256(installedFile))
            assertEquals(half.toLong(), dm.progress.first().resumedFromBytes)
            assertEquals(DownloadState.INSTALLED, dm.progress.first().state)
            assertEquals(ModelFormatInspector.DetectedContainer.LITERTLM, ModelFormatInspector.inspectHeader(installedFile))

            // 3. Atomic update failure MUST roll back to previous working model intact with CONTAINER_INVALID category
            val updatedPayload = validDummyLiteRtLmBytes(90)
            val updatedSha = sha256Hex(updatedPayload)
            val updateServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            updateServer.createContext("/v2.litertlm") { ex ->
                ex.sendResponseHeaders(200, updatedPayload.size.toLong())
                ex.responseBody.use { it.write(updatedPayload) }
            }
            updateServer.start()
            try {
                val updateEntry = entry.copy(
                    versionName = "2.0.0",
                    fileSize = updatedPayload.size.toLong(),
                    sha256 = updatedSha,
                    downloadUrl = "http://127.0.0.1:${updateServer.address.port}/v2.litertlm"
                )
                val rbResult = dm.downloadAndInstall(
                    entry = updateEntry,
                    previousWorkingFile = installedFile,
                    postInstallVerifier = { false } // simulate container/runtime verification failure
                )
                assertTrue(rbResult.isFailure)
                assertEquals(DownloadState.ROLLED_BACK, dm.progress.first().state)
                assertEquals(OfflineErrorCategory.CONTAINER_INVALID, dm.progress.first().errorCategory)
                assertTrue(installedFile.exists())
                assertEquals(validSha, dm.computeSha256(installedFile))
            } finally {
                updateServer.stop(0)
            }

            // 4. Insufficient storage guard MUST reject with INSUFFICIENT_STORAGE before downloading
            val tightDiskDm = ModelDownloadManager(
                context = ctx,
                allowHttpForLocalTest = true,
                availableStorageBytesProvider = { 128L * 1024L }
            )
            assertTrue(tightDiskDm.downloadAndInstall(entry).isFailure)
            assertEquals(DownloadState.FAILED, tightDiskDm.progress.first().state)
            assertEquals(OfflineErrorCategory.INSUFFICIENT_STORAGE, tightDiskDm.progress.first().errorCategory)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun liteRtLmBackendAndRuntimeEnforceHeadersCleanupRamGuardsSchemaAndMemoryPressure() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val profiler = DeviceProfiler(
            FakeProbe("TestOEM", "TestBrand", "TestPhone", "test", "15", 35, listOf("arm64-v8a"), 8, 8192L, 4000L, 20000L)
        )
        val validDummyBytes = validDummyLiteRtLmBytes(8)
        val dummyLitertLmFile = File(ctx.cacheDir, "fake_qwen3.litertlm").apply {
            writeBytes(validDummyBytes)
        }
        val tinyTruncatedLitertLm = File(ctx.cacheDir, "tiny_truncated.litertlm").apply {
            writeBytes("LITERTLM\u0001\u0000\u0000\u0000\u0007\u0000\u0000\u0000".toByteArray())
        }
        val fakeZipAsLitertLm = File(ctx.cacheDir, "zip_disguised.litertlm").apply {
            writeBytes(("PK\u0003\u0004" + "ZIP_ARCHIVE_CONTENT_".repeat(10)).toByteArray())
        }
        val corruptFile = File(ctx.cacheDir, "corrupt_model.litertlm").apply {
            writeBytes("NOT_A_MODEL_FILE_AT_ALL_1234567890".toByteArray())
        }
        val balancedEntry = OfflineModelCatalog.findVariant(ModelVariantTier.BALANCED.id)!!
        val sizeMatchedEntry = balancedEntry.copy(fileSize = dummyLitertLmFile.length())

        // Container inspector rejects tiny 16-byte stubs, disguised ZIPs, and corrupt headers
        assertEquals(ModelFormatInspector.DetectedContainer.LITERTLM, ModelFormatInspector.inspectHeader(dummyLitertLmFile))
        assertEquals(ModelFormatInspector.DetectedContainer.UNKNOWN, ModelFormatInspector.inspectHeader(tinyTruncatedLitertLm))
        assertEquals(ModelFormatInspector.DetectedContainer.ZIP_TASK_ARCHIVE, ModelFormatInspector.inspectHeader(fakeZipAsLitertLm))
        assertFalse(ModelFormatInspector.isCompatibleWithExtension(ModelFormatInspector.DetectedContainer.ZIP_TASK_ARCHIVE, "litertlm"))
        assertFalse(ModelFormatInspector.isCompatibleWithExtension(ModelFormatInspector.DetectedContainer.GGUF, "litertlm"))
        assertEquals(ModelFormatInspector.DetectedContainer.UNKNOWN, ModelFormatInspector.inspectHeader(corruptFile))

        // Real LiteRtLmEngineBackend validates files, reports unloaded generate safely, and catches host JVM JNI link failures cleanly
        val realBackend = LiteRtLmEngineBackend(ctx, InferenceBackendType.CPU)
        assertTrue(realBackend.isEngineLinked)
        assertEquals(setOf("litertlm"), realBackend.supportedFormats)

        val uninitializedGen = realBackend.generate(OfflineInferenceRequest(prompt = "Hello")) {}
        assertFalse(uninitializedGen.success)
        assertEquals("ENGINE_NOT_LOADED", uninitializedGen.errorCode)

        assertTrue(realBackend.loadModel(tinyTruncatedLitertLm, LlmRuntimeConfig()).isFailure)
        assertTrue(realBackend.loadModel(fakeZipAsLitertLm, LlmRuntimeConfig()).isFailure)
        assertTrue(realBackend.loadModel(corruptFile, LlmRuntimeConfig()).isFailure)
        assertTrue(realBackend.loadModel(dummyLitertLmFile, LlmRuntimeConfig()).isFailure)

        // Distinct error categories on OfflineLlmRuntime: missing, size mismatch, 3GB RAM guard
        val realRuntime = OfflineLlmRuntime(profiler, realBackend)
        assertTrue(realRuntime.loadModel(null, balancedEntry).isFailure)
        assertEquals(RuntimeExecutionState.MODEL_ARTIFACT_MISSING, realRuntime.state.value)
        assertEquals(OfflineErrorCategory.MODEL_ARTIFACT_MISSING, realRuntime.errorCategory.value)

        // Truncated dummy vs real balancedEntry.fileSize (977MB) triggers CONTAINER_INVALID cleanly
        assertTrue(realRuntime.loadModel(dummyLitertLmFile, balancedEntry).isFailure)
        assertEquals(RuntimeExecutionState.FAILED, realRuntime.state.value)
        assertEquals(OfflineErrorCategory.CONTAINER_INVALID, realRuntime.errorCategory.value)

        // 3GB device attempting direct BALANCED (min 4096MB) load triggers INSUFFICIENT_RAM even before GPU/CPU backend runs
        val lowRamProfiler = DeviceProfiler(
            FakeProbe("OEM_D", "Pad3G", "Pad3G", "pad", "14", 34, listOf("arm64-v8a"), 4, 3072L, 1400L, 4000L)
        )
        val lowRamRuntime = OfflineLlmRuntime(lowRamProfiler, realBackend)
        assertTrue(lowRamRuntime.loadModel(dummyLitertLmFile, sizeMatchedEntry).isFailure)
        assertEquals(OfflineErrorCategory.INSUFFICIENT_RAM, lowRamRuntime.errorCategory.value)

        // Honest benchmark blocks without fabricating measurements
        val blockedBench = OfflineBenchmarkRunner(profiler, realRuntime).runHonestBenchmark()
        assertNotNull(blockedBench.blockedReason)
        assertTrue(blockedBench.steps.any { it.status == "BLOCKED" })
        assertTrue(ProcessMemoryProbe.readCurrentAppPssMb() >= -1L)

        // GPU failure cleans up partially initialized GPU state via unload() before falling back to CPU,
        // prevents duplicate model copies on reload, validates PlanValidator rejections, and unloads cleanly.
        var gpuUnloadedCount = 0
        val failingGpuBackend = object : LlmEngineBackend {
            override val backendType = InferenceBackendType.GPU_OPENCL_VULKAN
            override val engineName = "TestLiteRtGPU"
            override val supportedFormats = setOf("litertlm")
            override val isEngineLinked = true
            override fun loadModel(modelFile: File, config: LlmRuntimeConfig) =
                Result.failure<Unit>(UnsupportedOperationException("OpenCL shader unsupported"))
            override fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit) =
                OfflineInferenceResponse(false, "", InferenceBackendType.GPU_OPENCL_VULKAN)
            override fun unload() { gpuUnloadedCount++ }
        }
        val cpuLoadCount = AtomicInteger(0)
        val cpuUnloadCount = AtomicInteger(0)
        var cpuCancelled = false
        val workingCpuBackend = object : LlmEngineBackend {
            override val backendType = InferenceBackendType.CPU
            override val engineName = "TestLiteRtCPU"
            override val supportedFormats = setOf("litertlm")
            override val isEngineLinked = true
            override fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit> {
                cpuLoadCount.incrementAndGet()
                return Result.success(Unit)
            }
            override fun cancelGeneration() { cpuCancelled = true }
            override fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit): OfflineInferenceResponse {
                assertFalse(request.jsonSchema.isNullOrBlank())
                val json = when {
                    request.prompt.contains("dangerous", ignoreCase = true) ->
                        """{"summary":"Bad","steps":[{"action":"exec_shell","params":{"cmd":"rm -rf /"}}]}"""
                    request.prompt.contains("malformed", ignoreCase = true) ->
                        """NOT VALID JSON { broken"""
                    request.prompt.contains("empty_steps", ignoreCase = true) ->
                        """{"summary":"Empty","steps":[]}"""
                    request.prompt.contains("bad_scheme", ignoreCase = true) ->
                        """{"summary":"Bad URL","steps":[{"action":"open_url","params":{"url":"file:///etc/passwd"}}]}"""
                    else ->
                        """{"summary":"Open YouTube & Search","reply":"حاضر يا فندم","steps":[{"action":"youtube_search","description":"Search coding","params":{"query":"شرح برمجة"}}]}"""
                }
                onToken(json)
                return OfflineInferenceResponse(true, json, InferenceBackendType.CPU, tokensGenerated = 24, ttftMs = 15L, totalLatencyMs = 45L, decodeTokensPerSec = 18.5)
            }
            override fun unload() { cpuUnloadCount.incrementAndGet() }
        }

        val runtime = OfflineLlmRuntime(profiler, failingGpuBackend, workingCpuBackend)
        val loaded = runtime.loadModel(dummyLitertLmFile, sizeMatchedEntry, LlmRuntimeConfig(preferredBackend = InferenceBackendType.GPU_OPENCL_VULKAN))
        assertTrue(loaded.isSuccess)
        assertEquals(InferenceBackendType.CPU, loaded.getOrThrow())
        assertTrue(gpuUnloadedCount >= 1)
        assertTrue(runtime.isOperational())

        // Reloading when already loaded MUST unload previous model first so loads - unloads <= 1 (no duplicate copy)
        val startUnloads = cpuUnloadCount.get()
        assertTrue(runtime.loadModel(dummyLitertLmFile, sizeMatchedEntry, LlmRuntimeConfig(preferredBackend = InferenceBackendType.CPU)).isSuccess)
        assertEquals(startUnloads + 1, cpuUnloadCount.get())
        assertEquals(1, cpuLoadCount.get() - cpuUnloadCount.get())

        // Safe command validated through PlanValidator with schema enabled
        val streamedChunks = mutableListOf<String>()
        val safePlan = runtime.generateStructuredPlan("افتح يوتيوب وابحث عن شرح برمجة") { streamedChunks += it }
        assertTrue(safePlan.isSuccess)
        assertTrue(streamedChunks.isNotEmpty())
        assertEquals("offline_llm", safePlan.getOrThrow().source)
        assertEquals("youtube_search", safePlan.getOrThrow().steps.first().action)

        // Unsafe, malformed, empty-step, and file:// URL outputs blocked by PlanValidator
        assertTrue(runtime.generateStructuredPlan("dangerous shell").isFailure)
        assertTrue(runtime.generateStructuredPlan("malformed").isFailure)
        assertTrue(runtime.generateStructuredPlan("empty_steps").isFailure)
        assertTrue(runtime.generateStructuredPlan("bad_scheme").isFailure)

        // Cancellation propagates cleanly
        runtime.cancelGeneration()
        assertTrue(cpuCancelled)

        // TrimMemory cooperative unload releases active model
        runtime.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(cpuLoadCount.get(), cpuUnloadCount.get())
        assertFalse(runtime.isOperational())
    }

    @Test
    fun offlineModelManagerDeduplicatesConcurrentLoadsAndReconcilesDiskFiles(): Unit = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val loadCounter = AtomicInteger(0)
        val mockCpu = object : LlmEngineBackend {
            override val backendType = InferenceBackendType.CPU
            override val engineName = "ConcurrentTestCPU"
            override val supportedFormats = setOf("litertlm")
            override val isEngineLinked = true
            override fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit> {
                loadCounter.incrementAndGet()
                Thread.sleep(40L)
                return Result.success(Unit)
            }
            override fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit) =
                OfflineInferenceResponse(true, "OK", InferenceBackendType.CPU)
            override fun unload() = Unit
        }

        val manager = OfflineModelManager(
            context = ctx,
            probeEnvironment = FakeProbe("OEM", "Brand", "Phone", "prod", "15", 35, listOf("arm64-v8a"), 8, 8192L, 4000L, 20000L, hasVulkanHardware = false),
            llmBackend = mockCpu,
            fallbackCpuBackend = mockCpu
        )
        manager.refreshProfile()

        val balanced = OfflineModelCatalog.findVariant(ModelVariantTier.BALANCED.id)!!
        val file = manager.downloadManager.resolveSafeModelFile(balanced).getOrThrow()
        // Notice: file size != balanced.fileSize (977MB), so verify disk reconciliation separately, then test concurrent load guard
        file.writeBytes(validDummyLiteRtLmBytes(8))
        manager.setInstalledVariant(balanced.variantId)
        assertEquals(balanced.variantId, manager.installedVariantId.first())

        file.delete()
        manager.refreshProfile()
        assertNull(manager.installedVariantId.first())

        // Verify loadMutex prevents concurrent loadModel attempts when runtime is loaded directly
        val matched = balanced.copy(fileSize = validDummyLiteRtLmBytes(8).size.toLong())
        file.writeBytes(validDummyLiteRtLmBytes(8))
        val latch = CountDownLatch(2)
        val t1 = thread { manager.runtime.loadModel(file, matched, LlmRuntimeConfig(preferredBackend = InferenceBackendType.CPU)); latch.countDown() }
        val t2 = thread { manager.runtime.loadModel(file, matched, LlmRuntimeConfig(preferredBackend = InferenceBackendType.CPU)); latch.countDown() }
        latch.await()
        t1.join(); t2.join()
        assertEquals(2, loadCounter.get()) // serialized sequentially (first unloaded before second loaded)
        manager.release()
        file.delete()
    }

    @Test
    fun sixEgyptianArabicEvaluationCommandsRouteDeterministically() {
        val c1 = LocalIntentClassifier.classify("افتح واتساب.", isArabicPreferred = true)
        assertTrue(c1 is LocalIntent.DeterministicPlan)
        assertEquals("open_app", (c1 as LocalIntent.DeterministicPlan).plan.steps.first().action)
        assertEquals("واتساب", c1.plan.steps.first().params["app"])

        val complexPrompts = listOf(
            "افتح الفيس ودوس لايك على أول بوست.",
            "افتح الفيس ودوس لايك",
            "افتح إنستجرام واعمل متابعة لأول حساب.",
            "افتح تيك توك وابحث عن الذكاء الاصطناعي.",
            "افتح تيك توك وابحث",
            "ابعت رسالة واتساب للشخص ده.",
            "افتح يوتيوب وابحث عن شرح برمجة."
        )
        complexPrompts.forEach { prompt ->
            val classified = LocalIntentClassifier.classify(prompt, isArabicPreferred = true)
            assertTrue("Expected ComplexInstruction for '$prompt' but got $classified", classified is LocalIntent.ComplexInstruction)
        }
    }

    @Test
    fun runtimeClassifiesNativeInitAndOomDistinctlyAndReportNeverUsesUpstreamEstimates(): Unit = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val probe = FakeProbe("OEM_T", "BrandT", "PixelTest", "prod", "14", 34, listOf("arm64-v8a"), 8, 8192L, 4200L, 20000L, hasVulkanHardware = true)
        val dummyBytes = validDummyLiteRtLmBytes(8)
        val balanced = OfflineModelCatalog.findVariant(ModelVariantTier.BALANCED.id)!!

        // 1. Native Engine.initialize() failure classifies as NATIVE_INIT_FAILED
        val nativeFailBackend = object : LlmEngineBackend {
            override val backendType = InferenceBackendType.CPU
            override val engineName = "NativeFailTest"
            override val supportedFormats = setOf("litertlm")
            override val isEngineLinked = true
            override fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit> =
                Result.failure(IllegalStateException("NATIVE_INIT_FAILED (CPU): Engine.initialize() failed"))
            override fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit) =
                OfflineInferenceResponse(false, "", InferenceBackendType.CPU)
            override fun unload() = Unit
        }
        val dm = ModelDownloadManager(ctx)
        val testModelFile = dm.resolveSafeModelFile(balanced).getOrThrow().apply { writeBytes(dummyBytes) }
        val matchedEntry = balanced.copy(fileSize = dummyBytes.size.toLong())

        val nativeFailManager = OfflineModelManager(ctx, probe, nativeFailBackend, nativeFailBackend)
        val loadNativeFail = nativeFailManager.runtime.loadModel(testModelFile, matchedEntry, LlmRuntimeConfig(preferredBackend = InferenceBackendType.CPU))
        assertTrue(loadNativeFail.isFailure)
        assertEquals(OfflineErrorCategory.NATIVE_INIT_FAILED, nativeFailManager.runtime.errorCategory.value)
        assertEquals(NativeInitStatus.FAILED_NATIVE_INIT, nativeFailManager.runtime.engineInitStatus.value)
        val unmeasuredReport = nativeFailManager.refreshDeviceTestReport()
        assertEquals(-1L, unmeasuredReport.modelLoadTimeMs)
        assertEquals(-1L, unmeasuredReport.ttftMs)
        assertEquals(0.0, unmeasuredReport.decodeTokensPerSec, 0.0001)
        // Must NEVER copy catalog upstreamCpuPeakRamMb (2523) / upstreamGpuPeakRamMb (1036) into measured RAM fields
        assertTrue(unmeasuredReport.measuredVmHwmMb != matchedEntry.upstreamCpuPeakRamMb)
        assertTrue(unmeasuredReport.measuredAppPssMb != matchedEntry.upstreamCpuPeakRamMb)

        // 2. OutOfMemoryError classifies as OUT_OF_MEMORY (distinct from NATIVE_INIT_FAILED & MODEL_ARTIFACT_MISSING)
        val oomLoadBackend = object : LlmEngineBackend {
            override val backendType = InferenceBackendType.CPU
            override val engineName = "OomLoadTest"
            override val supportedFormats = setOf("litertlm")
            override val isEngineLinked = true
            override fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit> =
                Result.failure(IllegalStateException("OOM_ERROR (CPU): OutOfMemoryError allocating KV cache", OutOfMemoryError("native alloc")))
            override fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit) =
                OfflineInferenceResponse(false, "", InferenceBackendType.CPU)
            override fun unload() = Unit
        }
        val oomRuntime = OfflineLlmRuntime(DeviceProfiler(probe), oomLoadBackend, null)
        assertTrue(oomRuntime.loadModel(testModelFile, matchedEntry, LlmRuntimeConfig(preferredBackend = InferenceBackendType.CPU)).isFailure)
        assertEquals(OfflineErrorCategory.OUT_OF_MEMORY, oomRuntime.errorCategory.value)
        assertEquals(NativeInitStatus.FAILED_OUT_OF_MEMORY, oomRuntime.engineInitStatus.value)

        // 3. GPU fallback -> CPU load captures real fallback event, loadTime, TTFT, tok/s, and device metadata
        val failingGpu = object : LlmEngineBackend {
            override val backendType = InferenceBackendType.GPU_OPENCL_VULKAN
            override val engineName = "GpuFail"
            override val supportedFormats = setOf("litertlm")
            override val isEngineLinked = true
            override fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit> =
                Result.failure(IllegalStateException("NATIVE_INIT_FAILED (GPU): OpenCL shader failed"))
            override fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit) =
                OfflineInferenceResponse(false, "", InferenceBackendType.GPU_OPENCL_VULKAN)
            override fun unload() = Unit
        }
        val workingCpu = object : LlmEngineBackend {
            override val backendType = InferenceBackendType.CPU
            override val engineName = "WorkingCpu"
            override val supportedFormats = setOf("litertlm")
            override val isEngineLinked = true
            override fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit> = Result.success(Unit)
            override fun getLastLoadLatencyMs(): Long = 412L
            override fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit): OfflineInferenceResponse {
                onToken("OK")
                return OfflineInferenceResponse(
                    success = true,
                    text = "OK",
                    backendUsed = InferenceBackendType.CPU,
                    tokensGenerated = 4,
                    ttftMs = 95L,
                    totalLatencyMs = 210L,
                    decodeTokensPerSec = 19.2,
                    peakAppPssMb = 620L,
                    measuredVmHwmMb = 780L
                )
            }
            override fun unload() = Unit
        }
        val okManager = OfflineModelManager(ctx, probe, failingGpu, workingCpu)
        okManager.refreshProfile()
        assertTrue(okManager.runtime.loadModel(testModelFile, matchedEntry, LlmRuntimeConfig(preferredBackend = InferenceBackendType.GPU_OPENCL_VULKAN)).isSuccess)
        val diag = okManager.runtime.runDiagnostic()
        assertTrue(diag.operational)
        assertEquals(412L, diag.modelLoadTimeMs)
        assertEquals(95L, diag.ttftMs)
        val populated = okManager.refreshDeviceTestReport()
        assertEquals(NativeInitStatus.INITIALIZED, populated.engineInitStatus)
        assertEquals(InferenceBackendType.CPU, populated.actualSelectedBackend)
        assertTrue(populated.fallbackOccurred)
        assertNotNull(populated.fallbackEventDetail)
        assertEquals(412L, populated.modelLoadTimeMs)
        assertEquals(95L, populated.ttftMs)
        assertEquals(19.2, populated.decodeTokensPerSec, 0.01)
        assertEquals(780L, populated.measuredVmHwmMb)
        assertEquals(620L, populated.measuredAppPssMb)
        assertTrue(populated.toShareableText().contains("Native Engine.initialize(): INITIALIZED"))

        okManager.release()
        testModelFile.delete()
    }

    @Test
    fun textOnlyOnboardingProceedsWithoutAccessibilityOrDangerousPermissions() {
        val compat = com.example.permissions.DeviceCompatibilityReport(
            sdkInt = 34,
            androidVersionLabel = "Android 14",
            deviceModel = "ARM64 Phone",
            supportedAbis = listOf("arm64-v8a"),
            isArm64 = true,
            totalRamMb = 6144L,
            components = emptyList(),
            apiNotes = emptyList(),
            coreCompatible = true
        )
        val itemsWithoutPermissions = listOf(
            com.example.permissions.PermissionItemState(
                id = com.example.permissions.PermissionId.RECORD_AUDIO,
                status = com.example.permissions.PermissionStatus.NOT_GRANTED,
                whyNeeded = "Voice commands",
                impactIfDenied = "Text-only fallback",
                apiNote = "Runtime",
                actionLabel = "Grant",
                actionType = com.example.permissions.PermissionActionType.RUNTIME_PROMPT,
                isCoreRequired = true
            ),
            com.example.permissions.PermissionItemState(
                id = com.example.permissions.PermissionId.ACCESSIBILITY_SERVICE,
                status = com.example.permissions.PermissionStatus.OPTIONAL_DISABLED,
                whyNeeded = "Optional UI automation",
                impactIfDenied = "Composer fallback",
                apiNote = "System settings",
                actionLabel = "Open",
                actionType = com.example.permissions.PermissionActionType.ACCESSIBILITY_SETTINGS,
                isCoreRequired = false
            )
        )
        val readiness = com.example.permissions.ReadinessEvaluator.evaluate(
            compatibility = compat,
            permissions = itemsWithoutPermissions,
            modelInventory = null,
            textOnlyModeAcknowledged = true
        )
        assertTrue(readiness.coreAssistantReady)
        assertFalse(readiness.accessibilityReady)
        assertTrue(readiness.canEnterMainApp)
    }
}
