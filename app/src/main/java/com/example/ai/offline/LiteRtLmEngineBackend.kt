package com.example.ai.offline

import android.content.Context
import android.os.Debug
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BenchmarkInfo
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * Real Google LiteRT-LM Kotlin SDK backend (`com.google.ai.edge.litertlm:litertlm-android:0.21.0`).
 * Supports CPU (XNNPACK) and GPU (OpenCL/Vulkan) execution over downloaded `.litertlm` containers,
 * streaming tokens, thread-safe cancellation/unloading, multi-turn conversation state, and structured JSON output.
 * Never simulates or fabricates model output on failure.
 */
class LiteRtLmEngineBackend(
    private val context: Context,
    override val backendType: InferenceBackendType = InferenceBackendType.CPU
) : LlmEngineBackend {

    override val engineName: String = "Google LiteRT-LM 0.21.0 (${backendType.label})"
    override val supportedFormats: Set<String> = setOf("litertlm")
    override val isEngineLinked: Boolean = true

    private val stateLock = Any()
    private val generationLock = Any()
    private val generationCancelled = AtomicBoolean(false)

    @Volatile
    private var engine: Engine? = null

    @Volatile
    private var activeConversation: Conversation? = null

    @Volatile
    private var activeSystemPrompt: String? = null

    @Volatile
    private var activeStructuredSchemaEnabled: Boolean = false

    @Volatile
    private var lastLoadLatencyMs: Long = -1L

    override fun loadModel(modelFile: File, config: LlmRuntimeConfig): Result<Unit> {
        if (backendType == InferenceBackendType.UNAVAILABLE || backendType == InferenceBackendType.NPU_NNAPI) {
            return Result.failure(
                UnsupportedOperationException("${backendType.label} is not active in LiteRT-LM 0.21.0 configuration.")
            )
        }
        if (!modelFile.exists() || !modelFile.isFile || modelFile.length() <= 0L) {
            return Result.failure(
                IllegalStateException("MODEL_ARTIFACT_MISSING: Model file does not exist at ${modelFile.absolutePath}")
            )
        }
        val detectedContainer = ModelFormatInspector.inspectHeader(modelFile)
        if (detectedContainer != ModelFormatInspector.DetectedContainer.LITERTLM) {
            return Result.failure(
                IllegalArgumentException(
                    "CONTAINER_INVALID: '${detectedContainer.label}' is not a structurally valid .litertlm container."
                )
            )
        }

        // Cancel any active decoding before locking generationLock -> stateLock so native handles are never closed mid-inference.
        cancelGeneration()
        synchronized(generationLock) {
            synchronized(stateLock) {
                unloadLocked()
                val tStart = System.nanoTime()
                var createdEngine: Engine? = null
                return try {
                    runCatching { Engine.setNativeMinLogSeverity(LogSeverity.ERROR) }
                    enableExperimentalFlagsSafely()

                    val litertBackend: Backend = when (backendType) {
                        InferenceBackendType.GPU_OPENCL_VULKAN -> Backend.GPU()
                        InferenceBackendType.CPU -> Backend.CPU(threadCount = config.threads.coerceIn(1, 8))
                        InferenceBackendType.NPU_NNAPI,
                        InferenceBackendType.UNAVAILABLE -> throw UnsupportedOperationException("Unsupported backend $backendType")
                    }

                    val cachePath = runCatching {
                        File(context.cacheDir, "litertlm_cache").apply { mkdirs() }.absolutePath
                    }.getOrElse { modelFile.parentFile?.absolutePath }

                    val engineConfig = EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = litertBackend,
                        maxNumTokens = config.maxContextTokens.coerceIn(512, 8192),
                        cacheDir = cachePath
                    )

                    createdEngine = Engine(engineConfig)
                    createdEngine.initialize()
                    engine = createdEngine
                    lastLoadLatencyMs = ((System.nanoTime() - tStart) / 1_000_000L).coerceAtLeast(1L)
                    Result.success(Unit)
                } catch (t: Throwable) {
                    // Explicitly release partially initialized native Engine before any CPU fallback runs.
                    runCatching { createdEngine?.close() }
                    engine = null
                    lastLoadLatencyMs = -1L
                    val reason = when {
                        isOutOfMemoryThrowable(t) ->
                            "OOM_ERROR (${backendType.label}): ${t.message ?: "OutOfMemoryError during native Engine.initialize()"}"
                        t is UnsatisfiedLinkError ->
                            "NATIVE_LIB_UNAVAILABLE (${backendType.label}): ${t.message ?: "liblitertlm_jni.so could not link on this ABI/host."}"
                        else ->
                            "NATIVE_INIT_FAILED (${backendType.label}): ${t.message ?: t::class.java.simpleName}"
                    }
                    Result.failure(IllegalStateException(reason, t))
                }
            }
        }
    }

    override fun cancelGeneration() {
        generationCancelled.set(true)
        runCatching { activeConversation?.cancelProcess() }
    }

    override fun generate(
        request: OfflineInferenceRequest,
        onToken: (String) -> Unit
    ): OfflineInferenceResponse {
        if (request.prompt.isBlank()) {
            return OfflineInferenceResponse(
                success = false,
                text = "",
                backendUsed = backendType,
                errorCode = "EMPTY_PROMPT",
                errorMessage = "Prompt must not be blank."
            )
        }

        synchronized(generationLock) {
            val loadedEngine = synchronized(stateLock) { engine }
                ?: return OfflineInferenceResponse(
                    success = false,
                    text = "",
                    backendUsed = backendType,
                    errorCode = "ENGINE_NOT_LOADED",
                    errorMessage = "LiteRT-LM Engine is not initialized."
                )

            generationCancelled.set(false)
            val needJsonSchema = !request.jsonSchema.isNullOrBlank()
            val responseFormat = request.jsonSchema
                ?.takeIf { it.isNotBlank() }
                ?.let { ResponseFormat.json(it) }

            val tStartNs = System.nanoTime()
            var firstTokenNs = -1L
            val output = StringBuilder()
            var chunkCount = 0

            return try {
                val conv = synchronized(stateLock) {
                    ensureConversationLocked(
                        loadedEngine = loadedEngine,
                        systemPrompt = request.systemPrompt,
                        maxTokens = request.maxTokens,
                        temperature = request.temperature,
                        resetConversation = request.resetConversation,
                        enableResponseFormat = needJsonSchema
                    )
                }

                if (request.streaming) {
                    runBlocking {
                        conv.sendMessageStream(
                            text = request.prompt,
                            maxOutputToken = request.maxTokens.coerceIn(1, 2048),
                            thinkingConfig = ThinkingConfig(enableThinking = false),
                            responseFormat = responseFormat
                        ).collect { message ->
                            if (generationCancelled.get()) {
                                runCatching { conv.cancelProcess() }
                                throw CancellationException("Generation cancelled by caller.")
                            }
                            val piece = message.toString()
                            if (piece.isNotEmpty()) {
                                if (firstTokenNs < 0L) {
                                    firstTokenNs = System.nanoTime()
                                }
                                chunkCount++
                                output.append(piece)
                                onToken(piece)
                            }
                        }
                    }
                } else {
                    val message = conv.sendMessage(
                        text = request.prompt,
                        maxOutputToken = request.maxTokens.coerceIn(1, 2048),
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                        responseFormat = responseFormat
                    )
                    firstTokenNs = System.nanoTime()
                    val text = message.toString()
                    if (text.isNotEmpty()) {
                        chunkCount = 1
                        output.append(text)
                        onToken(text)
                    }
                }

                val tEndNs = System.nanoTime()
                val totalLatencyMs = ((tEndNs - tStartNs) / 1_000_000L).coerceAtLeast(1L)
                val measuredTtftMs = if (firstTokenNs > 0L) {
                    ((firstTokenNs - tStartNs) / 1_000_000L).coerceAtLeast(1L)
                } else {
                    totalLatencyMs
                }

                val bench: BenchmarkInfo? = readBenchmarkInfoSafely(conv)
                val decodeTokens = bench?.lastDecodeTokenCount?.takeIf { it > 0 } ?: chunkCount
                val prefillTokens = bench?.lastPrefillTokenCount?.takeIf { it >= 0 } ?: 0
                val ttftMs = bench?.timeToFirstTokenInSecond
                    ?.takeIf { it > 0.0 }
                    ?.let { (it * 1000.0).toLong().coerceAtLeast(1L) }
                    ?: measuredTtftMs
                val decodeTps = bench?.lastDecodeTokensPerSecond?.takeIf { it > 0.0 }
                    ?: if (decodeTokens > 0) decodeTokens / (totalLatencyMs / 1000.0).coerceAtLeast(0.001) else 0.0

                OfflineInferenceResponse(
                    success = output.isNotBlank(),
                    text = output.toString().trim(),
                    backendUsed = backendType,
                    tokensGenerated = decodeTokens,
                    prefillTokens = prefillTokens,
                    ttftMs = ttftMs,
                    totalLatencyMs = totalLatencyMs,
                    decodeTokensPerSec = decodeTps,
                    peakAppPssMb = ProcessMemoryProbe.readCurrentAppPssMb(),
                    measuredVmHwmMb = ProcessMemoryProbe.readProcessVmHwmMb(),
                    errorCode = if (output.isBlank()) "EMPTY_RESPONSE" else null,
                    errorMessage = if (output.isBlank()) "LiteRT-LM completed without generating text." else null
                )
            } catch (ce: CancellationException) {
                OfflineInferenceResponse(
                    success = false,
                    text = output.toString().trim(),
                    backendUsed = backendType,
                    totalLatencyMs = ((System.nanoTime() - tStartNs) / 1_000_000L).coerceAtLeast(0L),
                    peakAppPssMb = ProcessMemoryProbe.readCurrentAppPssMb(),
                    measuredVmHwmMb = ProcessMemoryProbe.readProcessVmHwmMb(),
                    errorCode = "GENERATION_CANCELLED",
                    errorMessage = ce.message ?: "Generation cancelled."
                )
            } catch (t: Throwable) {
                val isOom = isOutOfMemoryThrowable(t)
                OfflineInferenceResponse(
                    success = false,
                    text = output.toString().trim(),
                    backendUsed = backendType,
                    totalLatencyMs = ((System.nanoTime() - tStartNs) / 1_000_000L).coerceAtLeast(0L),
                    peakAppPssMb = ProcessMemoryProbe.readCurrentAppPssMb(),
                    measuredVmHwmMb = ProcessMemoryProbe.readProcessVmHwmMb(),
                    errorCode = if (isOom) "OUT_OF_MEMORY" else "INFERENCE_FAILED",
                    errorMessage = t.message ?: t::class.java.simpleName
                )
            }
        }
    }

    override fun unload() {
        // First signal JNI cancellation without holding generationLock so active streaming unblocks promptly.
        cancelGeneration()
        synchronized(generationLock) {
            synchronized(stateLock) {
                unloadLocked()
            }
        }
    }

    override fun getLastLoadLatencyMs(): Long = lastLoadLatencyMs

    private fun isOutOfMemoryThrowable(t: Throwable): Boolean {
        return generateSequence(t) { it.cause }.any { err ->
            if (err is OutOfMemoryError) return@any true
            val msg = err.message.orEmpty()
            msg.contains("out of memory", ignoreCase = true) ||
                msg.contains("bad_alloc", ignoreCase = true) ||
                msg.contains("enomem", ignoreCase = true) ||
                msg.contains("cannot allocate memory", ignoreCase = true)
        }
    }

    private fun ensureConversationLocked(
        loadedEngine: Engine,
        systemPrompt: String,
        maxTokens: Int,
        temperature: Float,
        resetConversation: Boolean,
        enableResponseFormat: Boolean
    ): Conversation {
        val existing = activeConversation
        val reusable = existing != null &&
            existing.isAlive &&
            !resetConversation &&
            activeSystemPrompt == systemPrompt &&
            activeStructuredSchemaEnabled == enableResponseFormat

        if (reusable) {
            return existing
        }

        runCatching { existing?.close() }
        activeConversation = null

        val convConfig = ConversationConfig(
            systemInstruction = systemPrompt.takeIf { it.isNotBlank() }?.let { Contents.of(it) },
            samplerConfig = SamplerConfig(
                topK = 40,
                topP = 0.95,
                temperature = temperature.toDouble().coerceIn(0.0, 2.0)
            ),
            maxOutputToken = maxTokens.coerceIn(1, 2048),
            thinkingConfig = ThinkingConfig(enableThinking = false),
            enableResponseFormat = enableResponseFormat
        )
        val created = loadedEngine.createConversation(convConfig)
        activeConversation = created
        activeSystemPrompt = systemPrompt
        activeStructuredSchemaEnabled = enableResponseFormat
        return created
    }

    private fun unloadLocked() {
        generationCancelled.set(true)
        // LiteRT-LM lifecycle invariant: close all Conversation instances BEFORE Engine.close().
        runCatching { activeConversation?.cancelProcess() }
        runCatching { activeConversation?.close() }
        activeConversation = null
        activeSystemPrompt = null
        activeStructuredSchemaEnabled = false
        runCatching { engine?.close() }
        engine = null
        lastLoadLatencyMs = -1L
    }

    @OptIn(ExperimentalApi::class)
    private fun enableExperimentalFlagsSafely() {
        runCatching { ExperimentalFlags.enableBenchmark = true }
        runCatching { ExperimentalFlags.enableConversationConstrainedDecoding = true }
    }

    @OptIn(ExperimentalApi::class)
    private fun readBenchmarkInfoSafely(conversation: Conversation): BenchmarkInfo? {
        return runCatching { conversation.getBenchmarkInfo() }.getOrNull()
    }
}

object ProcessMemoryProbe {
    fun readCurrentAppPssMb(): Long {
        return runCatching {
            val dbg = Debug.MemoryInfo()
            Debug.getMemoryInfo(dbg)
            (dbg.totalPss / 1024L).coerceAtLeast(1L)
        }.getOrDefault(-1L)
    }

    /**
     * Reads genuine Linux kernel peak resident set size (`VmHWM:` from `/proc/self/status`),
     * returning MiB or -1L if unavailable. Never returns synthetic or upstream estimates.
     */
    fun readProcessVmHwmMb(): Long {
        return runCatching {
            val statusFile = File("/proc/self/status")
            if (!statusFile.exists() || !statusFile.canRead()) return@runCatching -1L
            val hwmLine = statusFile.useLines { lines ->
                lines.firstOrNull { it.startsWith("VmHWM:") }
            } ?: return@runCatching -1L
            val kb = Regex("(\\d+)").find(hwmLine)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?: return@runCatching -1L
            (kb / 1024L).coerceAtLeast(1L)
        }.getOrDefault(-1L)
    }
}
