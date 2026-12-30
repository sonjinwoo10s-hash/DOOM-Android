package com.example.ai.offline

import android.content.ComponentCallbacks2
import android.content.Context
import com.example.core.DOOM_RAM_BUDGET_MB
import com.example.engine.ExecutionPlan
import com.example.engine.LocalIntent
import com.example.engine.LocalIntentClassifier
import com.example.engine.PlanValidator
import com.example.voice.DoomSpeechState
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LlmRuntimeConfig(
    val preferredBackend: InferenceBackendType = InferenceBackendType.CPU,
    val maxContextTokens: Int = 2048,
    val maxOutputTokens: Int = 256,
    val threads: Int = 4,
    val minFreeMemoryHeadroomMb: Long = 900L
)

interface LlmEngineBackend {
    val backendType: InferenceBackendType
    val engineName: String
    val supportedFormats: Set<String>
    val isEngineLinked: Boolean

    fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit>
    fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit): OfflineInferenceResponse
    fun cancelGeneration() {}
    fun getLastLoadLatencyMs(): Long = -1L
    fun unload()
}

/**
 * Structural pre-flight binary container inspector.
 * Verifies magic bytes, header version words, and minimum container size ONLY;
 * full model graph / tensor / runtime compatibility is validated by native LiteRT-LM `Engine.initialize()`.
 */
object ModelFormatInspector {
    const val MIN_LITERTLM_CONTAINER_BYTES = 64L

    enum class DetectedContainer(val label: String) {
        LITERTLM("LiteRT-LM Container (.litertlm)"),
        GGUF("GGUF"),
        TFLITE_FLATBUFFER("TFLite FlatBuffer"),
        ZIP_TASK_ARCHIVE("ZIP / MediaPipe .task archive"),
        UNKNOWN("Unknown / Unsupported")
    }

    fun inspectHeader(file: File): DetectedContainer {
        if (!file.exists() || !file.isFile || file.length() < 16L) return DetectedContainer.UNKNOWN
        return runCatching {
            val header = ByteArray(16)
            RandomAccessFile(file, "r").use { raf ->
                raf.readFully(header)
            }
            val asAscii8 = String(header, 0, 8, Charsets.US_ASCII)
            val asAscii4 = asAscii8.substring(0, 4)
            val tailAscii4 = asAscii8.substring(4, 8)
            when {
                asAscii8 == "LITERTLM" -> {
                    if (file.length() < MIN_LITERTLM_CONTAINER_BYTES) return@runCatching DetectedContainer.UNKNOWN
                    val bb = ByteBuffer.wrap(header, 8, 8).order(ByteOrder.LITTLE_ENDIAN)
                    val majorVersion = bb.int
                    val minorVersion = bb.int
                    if (majorVersion in 1..100 && minorVersion >= 0) {
                        DetectedContainer.LITERTLM
                    } else {
                        DetectedContainer.UNKNOWN
                    }
                }
                asAscii4 == "GGUF" -> DetectedContainer.GGUF
                tailAscii4 == "TFL3" -> DetectedContainer.TFLITE_FLATBUFFER
                header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() -> DetectedContainer.ZIP_TASK_ARCHIVE
                else -> DetectedContainer.UNKNOWN
            }
        }.getOrDefault(DetectedContainer.UNKNOWN)
    }

    fun isCompatibleWithExtension(container: DetectedContainer, extension: String): Boolean {
        return when (extension.lowercase()) {
            "litertlm" -> container == DetectedContainer.LITERTLM
            "gguf" -> container == DetectedContainer.GGUF
            "tflite" -> container == DetectedContainer.TFLITE_FLATBUFFER
            "task" -> container == DetectedContainer.ZIP_TASK_ARCHIVE
            else -> container != DetectedContainer.UNKNOWN
        }
    }
}

class OfflineLlmRuntime(
    private val profiler: DeviceProfiler,
    private val backend: LlmEngineBackend,
    private val fallbackCpuBackend: LlmEngineBackend? = null
) {
    constructor(context: Context, profiler: DeviceProfiler) : this(
        profiler = profiler,
        backend = LiteRtLmEngineBackend(context, InferenceBackendType.GPU_OPENCL_VULKAN),
        fallbackCpuBackend = LiteRtLmEngineBackend(context, InferenceBackendType.CPU)
    )

    private val runtimeLock = Any()

    private val _state = MutableStateFlow(RuntimeExecutionState.UNLOADED)
    val state: StateFlow<RuntimeExecutionState> = _state.asStateFlow()

    private val _activeBackend = MutableStateFlow(InferenceBackendType.UNAVAILABLE)
    val activeBackend: StateFlow<InferenceBackendType> = _activeBackend.asStateFlow()

    private val _loadedModelPath = MutableStateFlow<String?>(null)
    val loadedModelPath: StateFlow<String?> = _loadedModelPath.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _errorCategory = MutableStateFlow(OfflineErrorCategory.NONE)
    val errorCategory: StateFlow<OfflineErrorCategory> = _errorCategory.asStateFlow()

    private val _lastLoadTimeMs = MutableStateFlow(-1L)
    val lastLoadTimeMs: StateFlow<Long> = _lastLoadTimeMs.asStateFlow()

    private val _engineInitStatus = MutableStateFlow(NativeInitStatus.NOT_ATTEMPTED)
    val engineInitStatus: StateFlow<NativeInitStatus> = _engineInitStatus.asStateFlow()

    private val _engineInitDetail = MutableStateFlow("Not attempted")
    val engineInitDetail: StateFlow<String> = _engineInitDetail.asStateFlow()

    private val _fallbackOccurred = MutableStateFlow(false)
    val fallbackOccurred: StateFlow<Boolean> = _fallbackOccurred.asStateFlow()

    private val _fallbackDetail = MutableStateFlow<String?>(null)
    val fallbackDetail: StateFlow<String?> = _fallbackDetail.asStateFlow()

    private val _lastInferenceResponse = MutableStateFlow<OfflineInferenceResponse?>(null)
    val lastInferenceResponse: StateFlow<OfflineInferenceResponse?> = _lastInferenceResponse.asStateFlow()

    @Volatile
    private var currentBackendInUse: LlmEngineBackend? = null

    fun isOperational(): Boolean =
        _state.value == RuntimeExecutionState.READY && currentBackendInUse != null && _loadedModelPath.value != null

    fun loadModel(
        modelFile: File?,
        entry: ModelManifestEntry,
        config: LlmRuntimeConfig = LlmRuntimeConfig()
    ): Result<InferenceBackendType> = synchronized(runtimeLock) {
        // Prevent duplicate in-memory model copies if a backend is already loaded.
        if (currentBackendInUse != null) {
            unloadLocked("Unloading previous model before loading ${entry.variantId}")
        }

        val hw = profiler.profile()
        if (!hw.compatible) {
            return@synchronized failLoad(
                state = RuntimeExecutionState.UNSUPPORTED,
                category = OfflineErrorCategory.UNSUPPORTED_HARDWARE,
                message = hw.incompatibilityReason ?: "Hardware incompatible."
            )
        }

        if (hw.totalRamMb < entry.minRamMb) {
            return@synchronized failLoad(
                state = RuntimeExecutionState.UNSUPPORTED,
                category = OfflineErrorCategory.INSUFFICIENT_RAM,
                message = "Insufficient total RAM (${hw.totalRamMb} MB) for ${entry.variantId} (minimum ${entry.minRamMb} MB required)."
            )
        }

        if (entry.artifactStatus != ArtifactAvailabilityStatus.AVAILABLE || modelFile == null || !modelFile.exists() || modelFile.length() <= 0L) {
            val detail = entry.artifactStatusReason.ifBlank {
                "MODEL_ARTIFACT_MISSING: Verified model file is not present on disk."
            }
            return@synchronized failLoad(
                state = RuntimeExecutionState.MODEL_ARTIFACT_MISSING,
                category = OfflineErrorCategory.MODEL_ARTIFACT_MISSING,
                message = detail
            )
        }

        if (entry.fileSize > 0L && modelFile.length() != entry.fileSize) {
            return@synchronized failLoad(
                state = RuntimeExecutionState.FAILED,
                category = OfflineErrorCategory.CONTAINER_INVALID,
                message = "Model file size mismatch: expected ${entry.fileSize} bytes, found ${modelFile.length()} bytes (truncated or tampered artifact)."
            )
        }

        val detected = ModelFormatInspector.inspectHeader(modelFile)
        if (detected == ModelFormatInspector.DetectedContainer.UNKNOWN ||
            !ModelFormatInspector.isCompatibleWithExtension(detected, entry.formatExtension)
        ) {
            return@synchronized failLoad(
                state = RuntimeExecutionState.FAILED,
                category = OfflineErrorCategory.CONTAINER_INVALID,
                message = "Corrupt or mismatched model container '${detected.label}' in ${modelFile.name} (expected .${entry.formatExtension})."
            )
        }

        if (hw.availableRamMb < config.minFreeMemoryHeadroomMb) {
            return@synchronized failLoad(
                state = RuntimeExecutionState.FAILED,
                category = OfflineErrorCategory.INSUFFICIENT_RAM,
                message = "Insufficient live RAM headroom (${hw.availableRamMb} MB free < ${config.minFreeMemoryHeadroomMb} MB required beside ${DOOM_RAM_BUDGET_MB} MB DOOM budget)."
            )
        }

        val wakeBusy = DoomSpeechState.serviceRunning.value
        val maxThreads = if (wakeBusy) (hw.cpuCores - 2).coerceIn(2, config.threads) else config.threads

        _state.value = RuntimeExecutionState.LOADING
        _errorCategory.value = OfflineErrorCategory.NONE
        val effectiveConfig = config.copy(
            maxContextTokens = config.maxContextTokens.coerceAtMost(entry.contextLengthTokens),
            threads = maxThreads
        )

        val candidates = buildBackendCandidates(config.preferredBackend)
        val attemptErrors = mutableListOf<String>()

        for (candidate in candidates) {
            if (!candidate.isEngineLinked) {
                attemptErrors += "${candidate.engineName}: engine not linked."
                continue
            }
            if (entry.formatExtension.lowercase() !in candidate.supportedFormats) {
                attemptErrors += "${candidate.engineName} does not support .${entry.formatExtension}."
                continue
            }

            val cpuRefPeak = entry.upstreamCpuPeakRamMb
            if (candidate.backendType == InferenceBackendType.CPU &&
                cpuRefPeak != null &&
                hw.totalRamMb < cpuRefPeak
            ) {
                attemptErrors += "CPU peak RAM guard: ${entry.variantId} upstream CPU reference peaks at ~${cpuRefPeak} MB, exceeding ${hw.totalRamMb} MB total RAM."
                continue
            }

            val tAttemptStartNs = System.nanoTime()
            val attempt = candidate.loadModel(modelFile, effectiveConfig.copy(preferredBackend = candidate.backendType))
            if (attempt.isSuccess) {
                val wallLoadMs = ((System.nanoTime() - tAttemptStartNs) / 1_000_000L).coerceAtLeast(1L)
                val backendReportedMs = candidate.getLastLoadLatencyMs()
                val measuredLoadMs = if (backendReportedMs > 0L) backendReportedMs else wallLoadMs
                val fallbackMsg = if (attemptErrors.isNotEmpty()) {
                    "Loaded on ${candidate.backendType.label} after fallback (${attemptErrors.joinToString("; ")})"
                } else {
                    null
                }
                currentBackendInUse = candidate
                _loadedModelPath.value = modelFile.absolutePath
                _activeBackend.value = candidate.backendType
                _state.value = RuntimeExecutionState.READY
                _errorCategory.value = OfflineErrorCategory.NONE
                _lastLoadTimeMs.value = measuredLoadMs
                _engineInitStatus.value = NativeInitStatus.INITIALIZED
                _engineInitDetail.value = "SUCCESS via ${candidate.backendType.label} in ${measuredLoadMs}ms"
                _fallbackOccurred.value = attemptErrors.isNotEmpty()
                _fallbackDetail.value = fallbackMsg
                _lastError.value = fallbackMsg
                return@synchronized Result.success(candidate.backendType)
            } else {
                // Ensure candidate cleaned up any partial state before next candidate tries.
                runCatching { candidate.unload() }
                attemptErrors += attempt.exceptionOrNull()?.message ?: "${candidate.engineName} load failed."
            }
        }

        val errMsg = attemptErrors.joinToString(" | ").ifBlank { "Failed to load offline LLM runtime." }
        val category = when {
            errMsg.contains("MODEL_ARTIFACT_MISSING") -> OfflineErrorCategory.MODEL_ARTIFACT_MISSING
            errMsg.contains("OOM_ERROR") ||
                errMsg.contains("OUT_OF_MEMORY") ||
                errMsg.contains("OutOfMemoryError", ignoreCase = true) -> OfflineErrorCategory.OUT_OF_MEMORY
            errMsg.contains("CPU peak RAM guard") || errMsg.contains("Insufficient", ignoreCase = true) || errMsg.contains("RAM") -> OfflineErrorCategory.INSUFFICIENT_RAM
            errMsg.contains("CONTAINER_INVALID") -> OfflineErrorCategory.CONTAINER_INVALID
            errMsg.contains("NATIVE_LIB_UNAVAILABLE") ||
                errMsg.contains("NATIVE_INIT_FAILED") ||
                errMsg.contains("LITERTLM_INIT_FAILED") -> OfflineErrorCategory.NATIVE_INIT_FAILED
            else -> OfflineErrorCategory.RUNTIME_INIT_FAILED
        }
        failLoad(
            state = if (category == OfflineErrorCategory.MODEL_ARTIFACT_MISSING) {
                RuntimeExecutionState.MODEL_ARTIFACT_MISSING
            } else {
                RuntimeExecutionState.FAILED
            },
            category = category,
            message = errMsg,
            fallbackOccurred = attemptErrors.size > 1,
            fallbackDetail = if (attemptErrors.size > 1) attemptErrors.joinToString(" -> ") else null
        )
    }

    private fun failLoad(
        state: RuntimeExecutionState,
        category: OfflineErrorCategory,
        message: String,
        fallbackOccurred: Boolean = false,
        fallbackDetail: String? = null
    ): Result<InferenceBackendType> {
        currentBackendInUse = null
        _loadedModelPath.value = null
        _activeBackend.value = InferenceBackendType.UNAVAILABLE
        _state.value = state
        _errorCategory.value = category
        _lastLoadTimeMs.value = -1L
        _engineInitStatus.value = when (category) {
            OfflineErrorCategory.OUT_OF_MEMORY -> NativeInitStatus.FAILED_OUT_OF_MEMORY
            OfflineErrorCategory.NATIVE_INIT_FAILED -> NativeInitStatus.FAILED_NATIVE_INIT
            else -> NativeInitStatus.FAILED_RUNTIME_PRECHECK
        }
        _engineInitDetail.value = message
        _fallbackOccurred.value = fallbackOccurred
        _fallbackDetail.value = fallbackDetail
        _lastError.value = message
        return Result.failure(IllegalStateException(message))
    }

    private fun buildBackendCandidates(preferredBackend: InferenceBackendType): List<LlmEngineBackend> {
        val all = listOfNotNull(backend, fallbackCpuBackend).distinctBy { it.backendType to it.engineName }
        return if (preferredBackend == InferenceBackendType.CPU) {
            val cpuFirst = all.filter { it.backendType == InferenceBackendType.CPU }
            cpuFirst.ifEmpty { all }
        } else {
            val preferred = all.filter { it.backendType == preferredBackend }
            val rest = all.filter { it.backendType != preferredBackend }
            preferred + rest
        }
    }

    fun cancelGeneration() {
        runCatching { currentBackendInUse?.cancelGeneration() }
    }

    fun generate(request: OfflineInferenceRequest, onToken: (String) -> Unit = {}): OfflineInferenceResponse {
        val active = currentBackendInUse
        if (_state.value != RuntimeExecutionState.READY || active == null) {
            val blocked = OfflineInferenceResponse(
                success = false,
                text = "",
                backendUsed = _activeBackend.value,
                errorCode = if (_state.value == RuntimeExecutionState.MODEL_ARTIFACT_MISSING) "MODEL_ARTIFACT_MISSING" else "RUNTIME_NOT_LOADED",
                errorMessage = _lastError.value ?: "Offline LLM runtime is not loaded."
            )
            _lastInferenceResponse.value = blocked
            return blocked
        }
        val resp = active.generate(request, onToken)
        _lastInferenceResponse.value = resp
        if (!resp.success) {
            val msg = resp.errorMessage.orEmpty()
            if (resp.errorCode == "OUT_OF_MEMORY" || msg.contains("out of memory", ignoreCase = true)) {
                _errorCategory.value = OfflineErrorCategory.OUT_OF_MEMORY
                _lastError.value = msg.ifBlank { "OutOfMemoryError during inference." }
            } else if (resp.errorCode != "GENERATION_CANCELLED" && resp.errorCode != "EMPTY_PROMPT") {
                _lastError.value = msg.ifBlank { "Offline inference failed." }
            }
        }
        return resp
    }

    fun generateStructuredPlan(
        command: String,
        contactHints: List<String> = emptyList(),
        onToken: (String) -> Unit = {}
    ): Result<ExecutionPlan> {
        val sysPrompt = buildString {
            appendLine("You are DOOM Offline Planner. Respond ONLY with valid JSON matching schema:")
            appendLine("""{"summary":"...","reply":"...","steps":[{"action":"open_app|open_url|youtube_search|open_settings|send_message|send_group_message|read_screen|click_text|type_text|scroll|navigate|wait|device_status|weather_briefing|save_memory|speak","description":"...","params":{}}]}""")
            appendLine("Constraints: max 10 steps, no shell/OTP/payment actions.")
            if (contactHints.isNotEmpty()) {
                appendLine("Known contacts: ${contactHints.take(15).joinToString(", ")}")
            }
        }
        val cumulative = StringBuilder()
        val resp = generate(
            OfflineInferenceRequest(
                prompt = command,
                systemPrompt = sysPrompt,
                maxTokens = 256,
                temperature = 0.05f,
                streaming = true,
                jsonSchema = DOOM_EXECUTION_PLAN_JSON_SCHEMA,
                resetConversation = true
            ),
            onToken = { chunk ->
                cumulative.append(chunk)
                onToken(cumulative.toString())
            }
        )
        if (!resp.success) {
            return Result.failure(IllegalStateException(resp.errorMessage ?: "Offline LLM generation failed."))
        }
        return PlanValidator.parseAndValidate(
            rawModelOutput = resp.text,
            originalCommand = command,
            source = "offline_llm",
            providerName = "Offline (${resp.backendUsed.label})"
        )
    }

    fun unload(reason: String = "Explicit unload") {
        // Signal cancellation immediately without blocking on runtimeLock, then serialize teardown.
        runCatching { currentBackendInUse?.cancelGeneration() }
        synchronized(runtimeLock) {
            unloadLocked(reason)
        }
    }

    private fun unloadLocked(reason: String) {
        runCatching { currentBackendInUse?.cancelGeneration() }
        runCatching { currentBackendInUse?.unload() }
        currentBackendInUse = null
        _loadedModelPath.value = null
        _activeBackend.value = InferenceBackendType.UNAVAILABLE
        _state.value = RuntimeExecutionState.UNLOADED
        _errorCategory.value = OfflineErrorCategory.NONE
        _lastLoadTimeMs.value = -1L
        _engineInitStatus.value = NativeInitStatus.NOT_ATTEMPTED
        _engineInitDetail.value = reason
        _fallbackOccurred.value = false
        _fallbackDetail.value = null
        _lastError.value = reason
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            unload("Unloaded under Android memory pressure (level=$level) to preserve DOOM & wake-word stability.")
        }
    }

    fun runDiagnostic(): RuntimeDiagnosticResult {
        val pssMb = ProcessMemoryProbe.readCurrentAppPssMb()
        val vmHwmMb = ProcessMemoryProbe.readProcessVmHwmMb()
        if (!isOperational()) {
            return RuntimeDiagnosticResult(
                timestampMs = System.currentTimeMillis(),
                operational = false,
                backend = _activeBackend.value,
                state = _state.value,
                summary = _lastError.value ?: "MODEL_ARTIFACT_MISSING: Offline LLM runtime is not loaded.",
                appRamPssMb = pssMb,
                measuredVmHwmMb = vmHwmMb,
                modelLoadTimeMs = _lastLoadTimeMs.value,
                errorCategory = _errorCategory.value
            )
        }
        val res = generate(
            OfflineInferenceRequest(
                prompt = "Reply with OK.",
                maxTokens = 8,
                streaming = false,
                resetConversation = true
            )
        )
        return RuntimeDiagnosticResult(
            timestampMs = System.currentTimeMillis(),
            operational = res.success && res.text.isNotBlank(),
            backend = res.backendUsed,
            state = _state.value,
            summary = if (res.success) {
                val hwmNote = if (res.measuredVmHwmMb > 0L) " · VmHWM=${res.measuredVmHwmMb}MB" else ""
                "Verified inference (${res.tokensGenerated} tok, TTFT=${res.ttftMs}ms, ${"%.1f".format(res.decodeTokensPerSec)} tok/s$hwmNote via ${res.backendUsed.label})."
            } else {
                res.errorMessage ?: "Diagnostic inference failed."
            },
            appRamPssMb = res.peakAppPssMb.takeIf { it > 0L } ?: pssMb,
            measuredVmHwmMb = res.measuredVmHwmMb,
            modelLoadTimeMs = _lastLoadTimeMs.value,
            ttftMs = res.ttftMs,
            decodeTokensPerSec = res.decodeTokensPerSec,
            errorCategory = if (!res.success && res.errorCode == "OUT_OF_MEMORY") {
                OfflineErrorCategory.OUT_OF_MEMORY
            } else {
                _errorCategory.value
            }
        )
    }

    companion object {
        const val DOOM_EXECUTION_PLAN_JSON_SCHEMA: String = """{"type":"object","properties":{"summary":{"type":"string"},"reply":{"type":"string"},"steps":{"type":"array","items":{"type":"object","properties":{"action":{"type":"string"},"description":{"type":"string"},"params":{"type":"object"}},"required":["action"]}}},"required":["summary","steps"]}"""
    }
}

class OfflineBenchmarkRunner(
    private val profiler: DeviceProfiler,
    private val runtime: OfflineLlmRuntime
) {
    fun runHonestBenchmark(): OfflineBenchmarkReport {
        val pssBefore = ProcessMemoryProbe.readCurrentAppPssMb()
        val steps = mutableListOf<BenchmarkStepMeasurement>()

        val t0 = System.nanoTime()
        val hw = profiler.profile()
        val t1 = System.nanoTime()
        steps += BenchmarkStepMeasurement(
            name = "Hardware & ABI Capability Probe",
            status = if (hw.compatible) "PASS" else "FAIL",
            durationMs = (t1 - t0) / 1_000_000.0,
            detail = "${hw.manufacturer} ${hw.model} · ${hw.totalRamMb}MB RAM (${hw.availableRamMb}MB free) · ${hw.recommendedBackend.label}"
        )

        val samplePrompts = listOf(
            "افتح واتساب.",
            "افتح الفيس ودوس لايك على أول بوست.",
            "افتح إنستجرام واعمل متابعة لأول حساب.",
            "افتح تيك توك وابحث عن الذكاء الاصطناعي.",
            "ابعت رسالة واتساب للشخص ده.",
            "افتح يوتيوب وابحث عن شرح برمجة."
        )
        val t2 = System.nanoTime()
        var localCount = 0
        var complexCount = 0
        samplePrompts.forEach { cmd ->
            when (LocalIntentClassifier.classify(cmd, isArabicPreferred = true)) {
                is LocalIntent.DeterministicPlan, is LocalIntent.QuickReply -> localCount++
                is LocalIntent.ComplexInstruction -> complexCount++
            }
        }
        val t3 = System.nanoTime()
        steps += BenchmarkStepMeasurement(
            name = "Egyptian Arabic Intent Classification (6 commands)",
            status = "PASS",
            durationMs = (t3 - t2) / 1_000_000.0,
            detail = "Deterministic local=$localCount, Escalated to LLM planner=$complexCount"
        )

        // LLM Load / TTFT / TPS: NEVER fabricate numbers if runtime is not loaded.
        val blockedReason: String?
        if (runtime.isOperational()) {
            val g0 = System.nanoTime()
            val gen = runtime.generate(
                OfflineInferenceRequest(
                    prompt = "Return {\"summary\":\"Open YouTube\",\"reply\":\"حاضر\",\"steps\":[{\"action\":\"open_app\",\"params\":{\"app\":\"youtube\"}}]}",
                    maxTokens = 64,
                    jsonSchema = OfflineLlmRuntime.DOOM_EXECUTION_PLAN_JSON_SCHEMA,
                    resetConversation = true
                )
            )
            val g1 = System.nanoTime()
            if (gen.success) {
                val sec = ((g1 - g0) / 1_000_000_000.0).coerceAtLeast(0.001)
                val tps = if (gen.decodeTokensPerSec > 0.0) gen.decodeTokensPerSec else (gen.tokensGenerated / sec)
                val hwmText = if (gen.measuredVmHwmMb > 0L) " · Kernel VmHWM=${gen.measuredVmHwmMb}MB" else ""
                steps += BenchmarkStepMeasurement(
                    name = "Offline LLM Cold/Prompt Inference",
                    status = "PASS",
                    durationMs = (g1 - g0) / 1_000_000.0,
                    detail = "TTFT=${gen.ttftMs}ms · ${gen.tokensGenerated} tokens · ${"%.2f".format(tps)} tok/s · App PSS=${gen.peakAppPssMb}MB$hwmText"
                )
                blockedReason = null
            } else {
                steps += BenchmarkStepMeasurement(
                    name = "Offline LLM Prompt Inference (TTFT & TPS)",
                    status = "FAIL",
                    durationMs = (g1 - g0) / 1_000_000.0,
                    detail = gen.errorMessage ?: "Generation failed"
                )
                blockedReason = gen.errorMessage ?: "Generation failed"
            }
        } else {
            val reason = runtime.lastError.value
                ?: "MODEL_ARTIFACT_MISSING: Download & initialize Qwen3-1.7B (.litertlm) on ARM64/x86_64 Android to measure real TTFT/TPS."
            steps += BenchmarkStepMeasurement(
                name = "Offline LLM TTFT / Token/sec / Multi-Turn",
                status = "BLOCKED",
                durationMs = 0.0,
                detail = reason
            )
            blockedReason = reason
        }

        val pssAfter = ProcessMemoryProbe.readCurrentAppPssMb()
        val vmHwm = ProcessMemoryProbe.readProcessVmHwmMb()

        return OfflineBenchmarkReport(
            timestampMs = System.currentTimeMillis(),
            deviceSummary = "${hw.manufacturer} ${hw.model} (${hw.profile.name})",
            runtimeStatus = runtime.state.value,
            steps = steps,
            appRamPssBeforeMb = pssBefore,
            appRamPssAfterMb = pssAfter,
            measuredVmHwmMb = vmHwm,
            blockedReason = blockedReason
        )
    }
}
