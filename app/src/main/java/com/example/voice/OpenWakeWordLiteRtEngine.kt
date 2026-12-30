package com.example.voice

import android.os.Process
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Production-structured local acoustic wake-word engine built on LiteRT + AudioRecord.
 *
 * Guarantees:
 * - Never invokes Android SpeechRecognizer or cloud APIs in standby.
 * - Reports WakeEngineStatus.MODEL_MISSING honestly with explicit [WakeDiagnosticCode] if
 *   required `.tflite` models, sidecar manifests, hashes, or graph checks fail.
 * - Owns a single background capture thread guarded by AtomicBoolean (zero duplicate loops).
 * - Separates optional RMS speech gating from feature extraction (feature buffers ALWAYS advance
 *   across speech and silence; RMS is NOT equivalent to Silero neural VAD).
 * - Enforces multi-frame confirmation, cooldown window, and real TTS suppression + tail guard.
 * - Releases AudioRecord and LiteRT interpreters cleanly on stop, error, and preemption.
 */
class OpenWakeWordLiteRtEngine(
    private val modelStore: WakeWordModelStore,
    private val frameSource: AudioFrameSource,
    private val inferenceRunner: WakeInferenceRunner = LiteRtWakeInferenceRunner(modelStore),
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val cpuClockMs: () -> Long = { runCatching { Process.getElapsedCpuTime() }.getOrDefault(-1L) }
) : WakeWordEngine {

    private val _status = MutableStateFlow(WakeEngineStatus.STOPPED)
    override val status: StateFlow<WakeEngineStatus> = _status.asStateFlow()

    private val _events = MutableSharedFlow<WakeDetectionEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<WakeDetectionEvent> = _events.asSharedFlow()

    private val _telemetry = MutableStateFlow(WakeTelemetrySnapshot())
    override val telemetry: StateFlow<WakeTelemetrySnapshot> = _telemetry.asStateFlow()

    @Volatile
    private var config: WakeWordConfig = WakeWordConfig()

    private val gate = WakeTriggerGate(config)
    private val running = AtomicBoolean(false)
    private val pausedForTts = AtomicBoolean(false)
    private val resumeGeneration = AtomicLong(0L)
    private var worker: ScheduledExecutorService? = null
    private var captureStartCpuMs: Long = -1L
    private var cumulativeInferenceMs: Long = 0L
    private var inferredFrames: Long = 0L

    private val lifecycleLock = Any()

    override fun inspectModels(config: WakeWordConfig): WakeModelInventory {
        val clean = config.sanitized
        val inventory = modelStore.inspect(clean)
        val firstProblem = firstInvalidAvailability(inventory)
        _telemetry.value = _telemetry.value.copy(
            modelInventory = inventory,
            manifestStatus = buildManifestStatusSummary(inventory),
            vadEnabled = clean.vadRmsThreshold > 0f,
            vadModeLabel = vadModeLabel(clean),
            lastDiagnosticCode = firstProblem?.diagnosticCode ?: WakeDiagnosticCode.OK,
            lastDiagnosticMessage = firstProblem?.detail ?: ""
        )
        return inventory
    }

    override fun updateConfig(config: WakeWordConfig) {
        val clean = config.sanitized
        this.config = clean
        gate.updateConfig(clean)
        _telemetry.value = _telemetry.value.copy(
            vadEnabled = clean.vadRmsThreshold > 0f,
            vadModeLabel = vadModeLabel(clean)
        )
    }

    override fun start(config: WakeWordConfig): WakeEngineStatus {
        val clean = config.sanitized
        synchronized(lifecycleLock) {
            if (running.get() && _status.value == WakeEngineStatus.LISTENING) {
                updateConfig(clean)
                _telemetry.value = _telemetry.value.copy(
                    micConflictDetected = true,
                    lastDiagnosticCode = WakeDiagnosticCode.MIC_OWNERSHIP_CONFLICT,
                    lastDiagnosticMessage = "Ignored duplicate start: standby capture already owns microphone"
                )
                return WakeEngineStatus.LISTENING
            }
            stopLocked(reason = "restarting")
            this.config = clean
            gate.updateConfig(clean)
            gate.resetAll()
            pausedForTts.set(false)
            _status.value = WakeEngineStatus.INITIALIZING

            val inventory = modelStore.inspect(clean)
            val usable = inventory.usableHeads(clean)
            val manifestSummary = buildManifestStatusSummary(inventory)
            if (!inventory.backbonesReady || usable.isEmpty()) {
                val firstProblem = firstInvalidAvailability(inventory)
                val code = firstProblem?.diagnosticCode ?: WakeDiagnosticCode.FILE_MISSING
                val msg = inventory.missingFilesSummary
                _status.value = WakeEngineStatus.MODEL_MISSING
                _telemetry.value = _telemetry.value.copy(
                    engineStatus = WakeEngineStatus.MODEL_MISSING,
                    activeModels = emptyList(),
                    modelInventory = inventory,
                    manifestStatus = manifestSummary,
                    vadEnabled = clean.vadRmsThreshold > 0f,
                    vadModeLabel = vadModeLabel(clean),
                    lastDiagnosticCode = code,
                    lastDiagnosticMessage = firstProblem?.detail ?: msg,
                    lastStopReason = msg
                )
                return WakeEngineStatus.MODEL_MISSING
            }

            val initResult = inferenceRunner.initialize(clean)
            if (initResult.isFailure) {
                val ex = initResult.exceptionOrNull()
                val validationEx = ex as? WakeValidationException
                val liteRunner = inferenceRunner as? LiteRtWakeInferenceRunner
                val code = validationEx?.code ?: liteRunner?.lastDiagnosticCode ?: WakeDiagnosticCode.UNEXPECTED_ERROR
                val msg = ex?.localizedMessage ?: liteRunner?.lastDiagnostic ?: "Failed to initialize LiteRT models"
                val ops = validationEx?.unsupportedOperators ?: liteRunner?.unsupportedOperators.orEmpty()
                val mismatch = if (code in TENSOR_CODES) msg else ""
                _status.value = WakeEngineStatus.MODEL_MISSING
                _telemetry.value = _telemetry.value.copy(
                    engineStatus = WakeEngineStatus.MODEL_MISSING,
                    activeModels = emptyList(),
                    modelInventory = inventory,
                    manifestStatus = manifestSummary,
                    lastDiagnosticCode = code,
                    lastDiagnosticMessage = msg,
                    tensorMismatchDetail = mismatch,
                    unsupportedOperators = ops,
                    lastStopReason = msg
                )
                return WakeEngineStatus.MODEL_MISSING
            }

            var permissionDenied = false
            val capResult = frameSource.start(onPermissionDenied = { permissionDenied = true })
            if (capResult.isFailure) {
                inferenceRunner.close()
                val errStatus = if (permissionDenied) {
                    WakeEngineStatus.PERMISSION_DENIED
                } else {
                    WakeEngineStatus.ERROR
                }
                val code = if (permissionDenied) {
                    WakeDiagnosticCode.MIC_PERMISSION_DENIED
                } else {
                    WakeDiagnosticCode.AUDIO_INIT_FAILED
                }
                val msg = capResult.exceptionOrNull()?.localizedMessage ?: "AudioRecord start failed"
                _status.value = errStatus
                _telemetry.value = _telemetry.value.copy(
                    engineStatus = errStatus,
                    activeModels = emptyList(),
                    modelInventory = inventory,
                    manifestStatus = manifestSummary,
                    audioInitError = if (permissionDenied) "" else msg,
                    lastDiagnosticCode = code,
                    lastDiagnosticMessage = msg,
                    lastStopReason = msg
                )
                return errStatus
            }

            val activeIds = initResult.getOrDefault(emptyList())
            val liteRunner = inferenceRunner as? LiteRtWakeInferenceRunner
            val contracts = liteRunner?.headContracts?.entries?.associate { it.key.fileName to it.value.name }.orEmpty()
            captureStartCpuMs = cpuClockMs()
            cumulativeInferenceMs = 0L
            inferredFrames = 0L
            running.set(true)
            _status.value = WakeEngineStatus.LISTENING
            _telemetry.value = _telemetry.value.copy(
                engineStatus = WakeEngineStatus.LISTENING,
                activeModels = activeIds,
                modelInventory = inventory,
                manifestStatus = manifestSummary,
                vadEnabled = clean.vadRmsThreshold > 0f,
                vadModeLabel = vadModeLabel(clean),
                vadSuppressionEvents = 0L,
                classifierScoringCalls = 0L,
                classifierWarmupActive = liteRunner?.isWarmupActive ?: false,
                classifierWarmupFrames = liteRunner?.warmupFramesCollected ?: 0,
                classifierWarmupTargetFrames = liteRunner?.warmupTargetFrames ?: 0,
                micConflictDetected = false,
                audioInitError = "",
                tensorMismatchDetail = "",
                unsupportedOperators = emptyList(),
                activeHeadContracts = contracts,
                lastDiagnosticCode = WakeDiagnosticCode.OK,
                lastDiagnosticMessage = liteRunner?.lastDiagnostic ?: "Active",
                lastStopReason = ""
            )

            val exec = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "DoomWakeKws").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY
                }
            }
            worker = exec
            exec.execute { runCaptureLoop() }
            return WakeEngineStatus.LISTENING
        }
    }

    override fun pauseForTts() {
        resumeGeneration.incrementAndGet()
        pausedForTts.set(true)
        gate.onTtsStarted()
        inferenceRunner.resetBuffers()
        if (running.get()) {
            _status.value = WakeEngineStatus.PAUSED_FOR_TTS
            _telemetry.value = _telemetry.value.copy(engineStatus = WakeEngineStatus.PAUSED_FOR_TTS)
        }
    }

    override fun resumeAfterTts(tailGuardMs: Long) {
        val guard = tailGuardMs.coerceIn(0L, 5000L)
        val gen = resumeGeneration.incrementAndGet()
        gate.onTtsFinished(clockMs(), guard)
        if (!running.get()) return
        val exec = worker
        if (exec == null || exec.isShutdown) {
            pausedForTts.set(false)
            _status.value = WakeEngineStatus.LISTENING
            _telemetry.value = _telemetry.value.copy(engineStatus = WakeEngineStatus.LISTENING)
            return
        }
        exec.schedule(
            {
                if (resumeGeneration.get() == gen && running.get()) {
                    inferenceRunner.resetBuffers()
                    pausedForTts.set(false)
                    _status.value = WakeEngineStatus.LISTENING
                    _telemetry.value = _telemetry.value.copy(engineStatus = WakeEngineStatus.LISTENING)
                }
            },
            guard,
            java.util.concurrent.TimeUnit.MILLISECONDS
        )
    }

    override fun stop(reason: String) {
        synchronized(lifecycleLock) {
            stopLocked(reason, overrideStatus = null, diagnosticCode = WakeDiagnosticCode.OK)
        }
    }

    private fun stopLocked(
        reason: String,
        overrideStatus: WakeEngineStatus? = null,
        diagnosticCode: WakeDiagnosticCode = WakeDiagnosticCode.OK
    ) {
        val wasRunning = running.getAndSet(false)
        resumeGeneration.incrementAndGet()
        pausedForTts.set(false)
        // Release AudioRecord FIRST so blocking reads unblock immediately.
        frameSource.stopAndRelease()
        worker?.shutdownNow()
        worker = null
        inferenceRunner.close()
        gate.resetAll()

        val cpuDelta = if (captureStartCpuMs >= 0L) {
            val endCpu = cpuClockMs()
            if (endCpu >= captureStartCpuMs) endCpu - captureStartCpuMs else -1L
        } else {
            -1L
        }
        captureStartCpuMs = -1L

        val finalStatus = overrideStatus ?: if (
            reason.startsWith("Missing") || (_status.value == WakeEngineStatus.MODEL_MISSING && !wasRunning)
        ) {
            WakeEngineStatus.MODEL_MISSING
        } else {
            WakeEngineStatus.STOPPED
        }
        _status.value = finalStatus
        _telemetry.value = _telemetry.value.copy(
            engineStatus = finalStatus,
            activeModels = emptyList(),
            classifierWarmupActive = false,
            lastDiagnosticCode = diagnosticCode,
            lastDiagnosticMessage = if (diagnosticCode != WakeDiagnosticCode.OK) reason else _telemetry.value.lastDiagnosticMessage,
            lastStopReason = reason,
            standbyElapsedCpuMs = if (cpuDelta >= 0L) cpuDelta else _telemetry.value.standbyElapsedCpuMs
        )
    }

    private fun runCaptureLoop() {
        val readBuffer = ShortArray(WakeWordAudioConstants.CHUNK_SAMPLES)
        val chunkAccumulator = AudioChunkAccumulator(WakeWordAudioConstants.CHUNK_SAMPLES)
        var consecutiveReadErrors = 0
        var vadHangoverRemaining = 0
        var wasSuppressedByVad = false
        var wasPausedForTts = false

        while (running.get() && !Thread.currentThread().isInterrupted) {
            val read = frameSource.readFrame(readBuffer)
            if (!running.get()) break

            if (read < 0) {
                consecutiveReadErrors++
                if (consecutiveReadErrors >= 5) {
                    synchronized(lifecycleLock) {
                        stopLocked(
                            reason = "AudioRecord read error ($read)",
                            overrideStatus = WakeEngineStatus.ERROR,
                            diagnosticCode = WakeDiagnosticCode.AUDIO_INIT_FAILED
                        )
                    }
                    break
                }
                continue
            }
            if (read == 0) continue
            consecutiveReadErrors = 0

            // Drain AudioRecord while TTS plays to avoid stale mic ring data, without processing.
            if (pausedForTts.get()) {
                if (!wasPausedForTts) {
                    chunkAccumulator.reset()
                    vadHangoverRemaining = 0
                    wasSuppressedByVad = false
                    wasPausedForTts = true
                }
                continue
            }
            if (wasPausedForTts) {
                chunkAccumulator.reset()
                vadHangoverRemaining = 0
                wasSuppressedByVad = false
                wasPausedForTts = false
            }

            chunkAccumulator.append(readBuffer, read) { chunk ->
                if (!running.get() || pausedForTts.get()) return@append

                val rms = WakeWordAudioConstants.pcmRmsNormalized(chunk, chunk.size)
                val currentCfg = config
                val vadEnabled = currentCfg.vadRmsThreshold > 0f
                val isVoiceFrame = !vadEnabled || rms >= currentCfg.vadRmsThreshold
                val shouldScoreHeads = when {
                    !vadEnabled -> true
                    isVoiceFrame -> {
                        vadHangoverRemaining = currentCfg.vadHangoverFrames
                        true
                    }
                    vadHangoverRemaining > 0 -> {
                        vadHangoverRemaining--
                        true
                    }
                    else -> false
                }
                val enteredSuppression = vadEnabled && !shouldScoreHeads && !wasSuppressedByVad
                wasSuppressedByVad = vadEnabled && !shouldScoreHeads

                val infStart = clockMs()
                val scores = try {
                    // Always advance overlap (chunk0=1280, k>=1=1760), mel (76×32), embedding (96),
                    // and head history across both speech and silence. VAD only gates classifier scoring.
                    inferenceRunner.processFrame(chunk, scoreHeads = shouldScoreHeads)
                } catch (e: WakeValidationException) {
                    synchronized(lifecycleLock) {
                        stopLocked(
                            reason = "${e.code.name}: ${e.message}",
                            overrideStatus = WakeEngineStatus.ERROR,
                            diagnosticCode = e.code
                        )
                    }
                    return@append
                } catch (e: Exception) {
                    val diag = "Inference contract error: ${e.localizedMessage ?: e::class.simpleName}"
                    synchronized(lifecycleLock) {
                        stopLocked(
                            reason = diag,
                            overrideStatus = WakeEngineStatus.ERROR,
                            diagnosticCode = WakeDiagnosticCode.UNEXPECTED_ERROR
                        )
                    }
                    return@append
                }
                val infElapsed = (clockMs() - infStart).coerceAtLeast(0L)
                inferredFrames++
                cumulativeInferenceMs += infElapsed
                val avgInf = if (inferredFrames > 0) {
                    cumulativeInferenceMs.toFloat() / inferredFrames.toFloat()
                } else {
                    -1f
                }

                val liteRunner = inferenceRunner as? LiteRtWakeInferenceRunner
                val nowMs = clockMs()
                val cpuNow = cpuClockMs()
                val cpuElapsed = if (captureStartCpuMs >= 0L && cpuNow >= captureStartCpuMs) {
                    cpuNow - captureStartCpuMs
                } else {
                    -1L
                }

                if (!shouldScoreHeads) {
                    gate.evaluate(emptyMap(), nowMs)
                    val cur = _telemetry.value
                    _telemetry.value = cur.copy(
                        framesProcessed = cur.framesProcessed + 1L,
                        vadSkippedFrames = cur.vadSkippedFrames + 1L,
                        vadSuppressionEvents = cur.vadSuppressionEvents + if (enteredSuppression) 1L else 0L,
                        classifierWarmupActive = liteRunner?.isWarmupActive ?: false,
                        classifierWarmupFrames = liteRunner?.warmupFramesCollected ?: 0,
                        classifierWarmupTargetFrames = liteRunner?.warmupTargetFrames ?: 0,
                        lastInferenceTimeMs = infElapsed,
                        avgFrameCpuMs = avgInf,
                        standbyElapsedCpuMs = cpuElapsed
                    )
                    return@append
                }

                when (val decision = gate.evaluate(scores, nowMs)) {
                    is GateDecision.Confirmed -> {
                        val event = WakeDetectionEvent(
                            modelId = decision.modelId,
                            phrase = decision.phrase,
                            score = decision.score,
                            latencyMs = decision.latencyMs + infElapsed,
                            timestampMs = nowMs
                        )
                        val cur = _telemetry.value
                        _telemetry.value = cur.copy(
                            framesProcessed = cur.framesProcessed + 1L,
                            classifierScoringCalls = cur.classifierScoringCalls + 1L,
                            classifierWarmupActive = liteRunner?.isWarmupActive ?: false,
                            classifierWarmupFrames = liteRunner?.warmupFramesCollected ?: 0,
                            classifierWarmupTargetFrames = liteRunner?.warmupTargetFrames ?: 0,
                            confirmedWakeCount = cur.confirmedWakeCount + 1L,
                            lastDetectionLatencyMs = event.latencyMs,
                            lastWakePhrase = event.phrase,
                            lastWakeScore = event.score,
                            lastInferenceTimeMs = infElapsed,
                            avgFrameCpuMs = avgInf,
                            standbyElapsedCpuMs = cpuElapsed
                        )
                        _events.tryEmit(event)
                    }
                    is GateDecision.SuppressedCooldown -> {
                        val cur = _telemetry.value
                        _telemetry.value = cur.copy(
                            framesProcessed = cur.framesProcessed + 1L,
                            classifierScoringCalls = cur.classifierScoringCalls + 1L,
                            classifierWarmupActive = liteRunner?.isWarmupActive ?: false,
                            classifierWarmupFrames = liteRunner?.warmupFramesCollected ?: 0,
                            classifierWarmupTargetFrames = liteRunner?.warmupTargetFrames ?: 0,
                            cooldownSuppressedCount = cur.cooldownSuppressedCount + 1L,
                            lastInferenceTimeMs = infElapsed,
                            avgFrameCpuMs = avgInf,
                            standbyElapsedCpuMs = cpuElapsed
                        )
                    }
                    is GateDecision.SuppressedTts, GateDecision.Idle -> {
                        val cur = _telemetry.value
                        _telemetry.value = cur.copy(
                            framesProcessed = cur.framesProcessed + 1L,
                            classifierScoringCalls = cur.classifierScoringCalls + 1L,
                            classifierWarmupActive = liteRunner?.isWarmupActive ?: false,
                            classifierWarmupFrames = liteRunner?.warmupFramesCollected ?: 0,
                            classifierWarmupTargetFrames = liteRunner?.warmupTargetFrames ?: 0,
                            lastInferenceTimeMs = infElapsed,
                            avgFrameCpuMs = avgInf,
                            standbyElapsedCpuMs = cpuElapsed
                        )
                    }
                }
            }
        }
        chunkAccumulator.reset()
    }

    /** Records user-reported false wake activation (honest monitoring). */
    fun recordFalseActivation() {
        val cur = _telemetry.value
        _telemetry.value = cur.copy(falseActivationCount = cur.falseActivationCount + 1L)
    }

    /** Records user-reported missed wake activation (honest monitoring). */
    fun recordMissedActivation() {
        val cur = _telemetry.value
        _telemetry.value = cur.copy(missedActivationCount = cur.missedActivationCount + 1L)
    }

    /** Surfaces Android 10+ AudioRecordingCallback preemption status honestly. */
    fun setMicPreempted(preempted: Boolean) {
        val cur = _telemetry.value
        val nextStatus = when {
            preempted && running.get() -> WakeEngineStatus.MIC_PREEMPTED
            !preempted && running.get() && !pausedForTts.get() -> WakeEngineStatus.LISTENING
            else -> cur.engineStatus
        }
        _status.value = nextStatus
        _telemetry.value = cur.copy(
            engineStatus = nextStatus,
            micPreempted = preempted,
            micConflictDetected = cur.micConflictDetected || preempted,
            lastDiagnosticCode = if (preempted) WakeDiagnosticCode.MIC_PREEMPTED else cur.lastDiagnosticCode,
            lastStopReason = if (preempted) "Microphone silenced by system/higher-priority app" else cur.lastStopReason
        )
    }

    private fun firstInvalidAvailability(inv: WakeModelInventory): WakeModelAvailability? {
        return listOf(inv.melSpectrogram, inv.embeddingModel, inv.englishDoom, inv.arabicYaDoom)
            .firstOrNull { !it.usable }
    }

    private fun buildManifestStatusSummary(inv: WakeModelInventory): String {
        val en = "${inv.englishDoom.fileName}:${inv.englishDoom.diagnosticCode.name}"
        val ar = "${inv.arabicYaDoom.fileName}:${inv.arabicYaDoom.diagnosticCode.name}"
        return "$en | $ar"
    }

    private fun vadModeLabel(cfg: WakeWordConfig): String {
        return if (cfg.vadRmsThreshold <= 0f) {
            "DISABLED (continuous scoring; quiet speech safe)"
        } else {
            "RMS_GATE >= ${String.format("%.3f", cfg.vadRmsThreshold)} (NOT Silero VAD; hangover=${cfg.vadHangoverFrames}f)"
        }
    }

    companion object {
        private val TENSOR_CODES = setOf(
            WakeDiagnosticCode.TENSOR_COUNT_INVALID,
            WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
            WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
            WakeDiagnosticCode.TENSOR_RESIZE_FAILED
        )
    }
}
