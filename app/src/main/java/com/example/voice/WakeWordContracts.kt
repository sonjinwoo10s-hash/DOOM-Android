package com.example.voice

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Independently validated acoustic wake-word classifier heads supported by the LiteRT pipeline.
 * Neither phrase is claimed active unless its model asset AND both shared feature extractors
 * are present, pass validation, and load successfully into LiteRT.
 */
enum class WakeModelId(
    val fileName: String,
    val displayPhrase: String,
    val localeTag: String
) {
    ENGLISH_DOOM("doom_en.tflite", "DOOM", "en-US"),
    ARABIC_YA_DOOM("ya_doom_ar.tflite", "يا دوم", "ar-EG")
}

enum class WakeModelSource {
    NONE,
    ASSETS,
    PRIVATE_STORAGE
}

data class WakeModelAvailability(
    val fileName: String,
    val displayName: String,
    val present: Boolean,
    val valid: Boolean,
    val source: WakeModelSource = WakeModelSource.NONE,
    val sizeBytes: Long = 0L,
    val detail: String = "",
    val diagnosticCode: WakeDiagnosticCode = if (present && valid) WakeDiagnosticCode.OK else WakeDiagnosticCode.FILE_MISSING,
    val sha256: String = "",
    val manifestPresent: Boolean = false,
    val manifestValid: Boolean = false
) {
    val usable: Boolean get() = present && valid
}

data class WakeModelInventory(
    val melSpectrogram: WakeModelAvailability,
    val embeddingModel: WakeModelAvailability,
    val englishDoom: WakeModelAvailability,
    val arabicYaDoom: WakeModelAvailability
) {
    val backbonesReady: Boolean get() = melSpectrogram.usable && embeddingModel.usable

    fun headFor(id: WakeModelId): WakeModelAvailability = when (id) {
        WakeModelId.ENGLISH_DOOM -> englishDoom
        WakeModelId.ARABIC_YA_DOOM -> arabicYaDoom
    }

    fun usableHeads(config: WakeWordConfig): List<WakeModelId> {
        if (!backbonesReady) return emptyList()
        return buildList {
            if (config.englishEnabled && englishDoom.usable) add(WakeModelId.ENGLISH_DOOM)
            if (config.arabicEnabled && arabicYaDoom.usable) add(WakeModelId.ARABIC_YA_DOOM)
        }
    }

    val missingFilesSummary: String
        get() {
            val missing = buildList {
                if (!melSpectrogram.usable) add("${melSpectrogram.fileName} (${melSpectrogram.diagnosticCode.name})")
                if (!embeddingModel.usable) add("${embeddingModel.fileName} (${embeddingModel.diagnosticCode.name})")
                if (!englishDoom.usable && !arabicYaDoom.usable) {
                    add("${englishDoom.fileName} [${englishDoom.diagnosticCode.name}] / ${arabicYaDoom.fileName} [${arabicYaDoom.diagnosticCode.name}]")
                }
            }
            return if (missing.isEmpty()) "All required models present" else "Unavailable: ${missing.joinToString(", ")}"
        }
}

enum class WakeEngineStatus {
    STOPPED,
    INITIALIZING,
    LISTENING,
    PAUSED_FOR_TTS,
    MODEL_MISSING,
    PERMISSION_DENIED,
    MIC_PREEMPTED,
    ERROR
}

data class WakeWordConfig(
    val englishEnabled: Boolean = true,
    val arabicEnabled: Boolean = true,
    /** User-facing sensitivity in [0.1f..0.95f]. Higher sensitivity lowers the trigger threshold. */
    val sensitivity: Float = 0.55f,
    /** Number of consecutive inference windows above threshold required before firing. */
    val consecutiveHitsRequired: Int = 2,
    /** Minimum delay between accepted wake events. */
    val cooldownMs: Long = 2500L,
    /** Extra silence window after TTS playback completes before resuming acoustic capture. */
    val ttsTailGuardMs: Long = 600L,
    /**
     * Optional PCM16 normalized RMS energy gate for classifier scoring ONLY (never freezes feature extraction).
     *
     * Defaults to 0.0f (DISABLED) to avoid suppressing quiet/far-field speech and to match upstream
     * openWakeWord v0.5.1's default (`vad_threshold = 0`).
     *
     * NOTE: RMS energy gating is NOT equivalent to Silero neural VAD: stationary non-speech noise
     * (fan, AC, TV) can exceed an RMS threshold while quiet or whispered speech can fall below it.
     */
    val vadRmsThreshold: Float = 0.0f,
    /** Forward hangover frames (80 ms each) keeping classifier scoring open after RMS drops below threshold. */
    val vadHangoverFrames: Int = WakeWordAudioConstants.DEFAULT_VAD_HANGOVER_FRAMES
) {
    val sanitized: WakeWordConfig
        get() = copy(
            sensitivity = sensitivity.coerceIn(0.10f, 0.95f),
            consecutiveHitsRequired = consecutiveHitsRequired.coerceIn(1, 5),
            cooldownMs = cooldownMs.coerceIn(1000L, 10_000L),
            ttsTailGuardMs = ttsTailGuardMs.coerceIn(250L, 2500L),
            vadRmsThreshold = vadRmsThreshold.coerceIn(0.0f, 0.1f),
            vadHangoverFrames = vadHangoverFrames.coerceIn(0, 20)
        )

    /** Converts sensitivity [0.10..0.95] to probability threshold [0.885..0.3325]. */
    val triggerThreshold: Float
        get() = (0.95f - sanitized.sensitivity * 0.65f).coerceIn(0.25f, 0.90f)
}

data class WakeDetectionEvent(
    val modelId: WakeModelId,
    val phrase: String,
    val score: Float,
    val latencyMs: Long,
    val timestampMs: Long
)

data class WakeTelemetrySnapshot(
    val engineStatus: WakeEngineStatus = WakeEngineStatus.STOPPED,
    val activeModels: List<WakeModelId> = emptyList(),
    val framesProcessed: Long = 0L,
    val vadSkippedFrames: Long = 0L,
    val vadSuppressionEvents: Long = 0L,
    val vadEnabled: Boolean = false,
    val vadModeLabel: String = "DISABLED (continuous scoring)",
    val classifierScoringCalls: Long = 0L,
    val classifierWarmupActive: Boolean = false,
    val classifierWarmupFrames: Int = 0,
    val classifierWarmupTargetFrames: Int = 0,
    val confirmedWakeCount: Long = 0L,
    val cooldownSuppressedCount: Long = 0L,
    val falseActivationCount: Long = 0L,
    val missedActivationCount: Long = 0L,
    val lastDetectionLatencyMs: Long = -1L,
    val lastWakePhrase: String = "",
    val lastWakeScore: Float = 0f,
    val lastInferenceTimeMs: Long = -1L,
    val avgFrameCpuMs: Float = -1f,
    val standbyElapsedCpuMs: Long = -1L,
    val micPreempted: Boolean = false,
    val micConflictDetected: Boolean = false,
    val audioInitError: String = "",
    val lastDiagnosticCode: WakeDiagnosticCode = WakeDiagnosticCode.OK,
    val lastDiagnosticMessage: String = "",
    val manifestStatus: String = "",
    val tensorMismatchDetail: String = "",
    val unsupportedOperators: List<String> = emptyList(),
    val activeHeadContracts: Map<String, String> = emptyMap(),
    val lastStopReason: String = "",
    val modelInventory: WakeModelInventory? = null
)

/**
 * Decoupled visual lifecycle contract for a future 3D Doctor Doom holographic avatar.
 * Rendering remains completely inactive in STANDBY; this phase flow exposes state transitions
 * without coupling the wake-word engine to any graphics library or 3D assets.
 *
 * Target sequence:
 *   STANDBY -> WAKE_DETECTED -> HOLOGRAM_APPEARS -> SPEAKING_YES_SIR -> ACTIVE_LISTENING
 *   ACTIVE_LISTENING -> DISMISSING -> STANDBY
 */
enum class AvatarVisualPhase {
    INACTIVE,
    STANDBY,
    WAKE_DETECTED,
    HOLOGRAM_APPEARS,
    SPEAKING_YES_SIR,
    ACTIVE_LISTENING,
    DISMISSING
}

/**
 * Optional observer interface for a future 3D holographic avatar renderer.
 * No renderer is instantiated or loaded in this phase.
 */
interface AvatarVisualBridge {
    fun onPhaseChanged(phase: AvatarVisualPhase, phrase: String = "")
}

/**
 * Contract for local acoustic wake-word engines.
 * Implementations MUST run strictly in standby, NEVER transmit audio externally,
 * and NEVER silently fall back to continuous cloud or system SpeechRecognizer.
 */
interface WakeWordEngine {
    val status: StateFlow<WakeEngineStatus>
    val events: SharedFlow<WakeDetectionEvent>
    val telemetry: StateFlow<WakeTelemetrySnapshot>

    fun inspectModels(config: WakeWordConfig): WakeModelInventory
    fun updateConfig(config: WakeWordConfig)
    fun start(config: WakeWordConfig): WakeEngineStatus
    fun stop(reason: String = "stopped")
    fun pauseForTts()
    fun resumeAfterTts(tailGuardMs: Long)
}

/**
 * Abstraction for 16 kHz mono PCM16 audio capture (80 ms chunks = 1280 samples)
 * so AudioRecord ownership and cleanup can be tested deterministically on the JVM.
 */
interface AudioFrameSource {
    val isCapturing: Boolean
    fun start(onPermissionDenied: () -> Unit = {}): Result<Unit>
    /**
     * Reads up to [outBuffer].size samples. Returns sample count (>0), 0 for retryable empty read,
     * or negative error code on unrecoverable failure.
     */
    fun readFrame(outBuffer: ShortArray): Int
    fun stopAndRelease()
}

/**
 * Abstraction for local acoustic feature extraction + per-phrase classifier scoring.
 * Real implementation runs LiteRT Interpreters (melspectrogram -> embedding -> phrase heads).
 */
interface WakeInferenceRunner {
    val activeModels: List<WakeModelId>
    val isInitialized: Boolean
    fun initialize(config: WakeWordConfig): Result<List<WakeModelId>>
    /**
     * Processes one 80 ms PCM16 frame (1280 samples @ 16 kHz) and returns the latest
     * probability score [0..1] for each active wake-word head.
     */
    fun processFrame(pcm16Frame: ShortArray): Map<WakeModelId, Float>
    /**
     * Advances the streaming overlap, melspectrogram, embedding, and head-history buffers
     * for one 80 ms PCM16 frame. When [scoreHeads] is false (e.g., sustained silence gated
     * by VAD), buffer progression still runs identically while classifier head evaluation
     * may be skipped to save CPU without freezing temporal context.
     */
    fun processFrame(pcm16Frame: ShortArray, scoreHeads: Boolean): Map<WakeModelId, Float> =
        processFrame(pcm16Frame)
    fun resetBuffers()
    fun close()
}
