package com.example.voice

import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Pure-Kotlin signal math, rolling feature buffers, and trigger gating for the
 * LiteRT / openWakeWord v0.5.1 streaming pipeline.
 *
 * Verified openWakeWord v0.5.1 streaming dimensions (16 kHz mono PCM16):
 * - New audio chunk: 1280 samples (80 ms)
 * - Previous audio overlap: 480 samples (160 * 3 = 30 ms)
 * - Melspectrogram input tensor: [1, 1760] (480 overlap + 1280 new)
 * - Melspectrogram output tensor: [1, 1, 8, 32] (8 frames per 80 ms chunk)
 * - Cold-start melspectrogram window: 76 × 32 initialized to 1.0f (np.ones((76, 32)))
 * - Google Speech Embedding input/output: [1, 76, 32, 1] -> [1, 1, 1, 96]
 */
object WakeWordAudioConstants {
    const val SAMPLE_RATE_HZ = 16_000
    const val CHUNK_SAMPLES = 1280 // 80 ms at 16 kHz
    const val MEL_HOP_SAMPLES = 160 // 10 ms hop at 16 kHz
    const val MEL_OVERLAP_FRAMES = 3
    const val MEL_OVERLAP_SAMPLES = MEL_HOP_SAMPLES * MEL_OVERLAP_FRAMES // 480 samples (30 ms)
    const val MEL_INPUT_SAMPLES = CHUNK_SAMPLES + MEL_OVERLAP_SAMPLES // 1760 samples (110 ms)
    const val MEL_FRAMES_PER_CHUNK = 8 // ceil(1760 / 160 - 3) = 8
    const val MEL_BINS = 32
    const val MEL_WINDOW_FRAMES = 76
    const val MEL_INIT_VALUE = 1.0f
    const val EMBEDDING_DIM = 96
    const val DEFAULT_HEAD_FRAMES = 16
    /** Keeps classifier scoring active briefly after speech energy drops to preserve word tails. */
    const val DEFAULT_VAD_HANGOVER_FRAMES = 6

    /** Upstream openWakeWord formula for mel frame count emitted from [inputSamples] @ 16 kHz. */
    fun expectedMelFrames(inputSamples: Int): Int {
        if (inputSamples <= MEL_OVERLAP_SAMPLES) return 0
        return ceil(inputSamples.toDouble() / MEL_HOP_SAMPLES.toDouble() - MEL_OVERLAP_FRAMES.toDouble())
            .toInt()
            .coerceAtLeast(0)
    }

    fun pcmRmsNormalized(pcm16: ShortArray, count: Int = pcm16.size): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val s = pcm16[i].toDouble() / 32768.0
            sumSq += s * s
        }
        return sqrt(sumSq / count.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    /** openWakeWord v0.5.1 mel scaling: raw mel output / 10.0 + 2.0 */
    fun scaleMelValue(raw: Float): Float = (raw / 10.0f) + 2.0f
}

/**
 * Fixed-capacity ring buffer storing flattened 2D rows of width [rowWidth]
 * for sliding-window openWakeWord melspectrogram ([76, 32]) and embedding ([N, 96]) tensors.
 *
 * Rows are stored chronologically (oldest at row 0, newest at row maxRows - 1).
 * For the melspectrogram window, pass [initFillValue] = 1.0f and [startPreFilled] = true
 * to match upstream `np.ones((76, 32))`.
 */
class SlidingWindow2D(
    val maxRows: Int,
    val rowWidth: Int,
    private val initFillValue: Float = 0f,
    private val startPreFilled: Boolean = false
) {
    private val data = FloatArray(maxRows * rowWidth)
    var rowsFilled: Int = 0
        private set

    init {
        clear()
    }

    fun pushRow(row: FloatArray, offset: Int = 0) {
        if (rowWidth <= 0 || maxRows <= 0) return
        if (offset < 0 || offset + rowWidth > row.size) return
        // Shift older rows up by 1 row.
        System.arraycopy(data, rowWidth, data, 0, (maxRows - 1) * rowWidth)
        // Copy new row at the tail.
        System.arraycopy(row, offset, data, (maxRows - 1) * rowWidth, rowWidth)
        if (rowsFilled < maxRows) rowsFilled++
    }

    val isFull: Boolean get() = rowsFilled >= maxRows

    fun copyInto(out: FloatArray) {
        val len = minOf(out.size, data.size)
        System.arraycopy(data, 0, out, 0, len)
    }

    fun clear() {
        data.fill(initFillValue)
        rowsFilled = if (startPreFilled) maxRows else 0
    }
}

/**
 * Zero-allocation PCM16 overlap buffer matching openWakeWord v0.5.1's exact streaming window:
 * - Chunk 0 (cold start or after [reset]): emits **1280** unpadded samples (NO 480-sample zero prefix),
 *   matching `list(self.raw_data_buffer)[-1280 - 160*3:]` in `openwakeword/utils.py:384`.
 * - Chunks k >= 1: emits **1760** samples = [last 480 samples from previous chunk] + [1280 new samples].
 *
 * Silence behavior:
 * - Feeding silent chunks pushes zeros naturally through the overlap tail, completely replacing
 *   prior speech after 480 samples (30 ms) so no stale audio remains.
 */
class StreamingPcmOverlapBuffer(
    private val chunkSamples: Int = WakeWordAudioConstants.CHUNK_SAMPLES,
    private val overlapSamples: Int = WakeWordAudioConstants.MEL_OVERLAP_SAMPLES
) {
    val totalWindowSamples: Int = chunkSamples + overlapSamples
    private val overlap = ShortArray(overlapSamples)
    private val windowPcm16 = ShortArray(totalWindowSamples)
    private var hasPreviousChunk = false

    /** Length of the most recently emitted window (0 before first chunk, 1280 on chunk 0, 1760 on k>=1). */
    var lastWindowLength: Int = 0
        private set

    /** Direct read-only view of the active sample array (valid indices: `0 until lastWindowLength`). */
    val windowBuffer: ShortArray get() = windowPcm16

    /**
     * Advances the overlap buffer using [chunk].
     * @return Exact window sample count emitted (`1280` on chunk 0, `1760` on chunk k >= 1 for full chunks).
     */
    fun pushChunk(chunk: ShortArray, count: Int = chunk.size): Int {
        val validCount = count.coerceIn(0, minOf(chunk.size, chunkSamples))
        if (!hasPreviousChunk) {
            if (validCount > 0) {
                System.arraycopy(chunk, 0, windowPcm16, 0, validCount)
            }
            if (validCount >= overlapSamples) {
                System.arraycopy(windowPcm16, validCount - overlapSamples, overlap, 0, overlapSamples)
            } else {
                overlap.fill(0)
                if (validCount > 0) {
                    System.arraycopy(windowPcm16, 0, overlap, overlapSamples - validCount, validCount)
                }
            }
            hasPreviousChunk = validCount > 0
            lastWindowLength = validCount
            return validCount
        }

        // Subsequent chunk: [previous 480 samples] + [new chunk samples].
        System.arraycopy(overlap, 0, windowPcm16, 0, overlapSamples)
        if (validCount > 0) {
            System.arraycopy(chunk, 0, windowPcm16, overlapSamples, validCount)
        }
        val outLen = overlapSamples + validCount
        if (outLen >= overlapSamples) {
            System.arraycopy(windowPcm16, outLen - overlapSamples, overlap, 0, overlapSamples)
        }
        lastWindowLength = outLen
        return outLen
    }

    /**
     * Advances the overlap buffer and writes raw PCM16 int16 amplitude cast directly to
     * float32 ([-32768.0, 32767.0], matching upstream openWakeWord) into [dst].
     * Sets `dst.limit(emittedLength)` and rewinds so `dst.remaining()` equals the exact input length.
     */
    fun fillFloatWindow(chunk: ShortArray, dst: FloatBuffer, count: Int = chunk.size): Int {
        val winLen = pushChunk(chunk, count)
        dst.clear()
        dst.limit(winLen)
        for (i in 0 until winLen) {
            dst.put(windowPcm16[i].toFloat())
        }
        dst.rewind()
        return winLen
    }

    /** Writes the exact already-computed window into [dst] without advancing state again. */
    fun copyLastWindowToFloatBuffer(dst: FloatBuffer) {
        val winLen = lastWindowLength
        dst.clear()
        dst.limit(winLen)
        for (i in 0 until winLen) {
            dst.put(windowPcm16[i].toFloat())
        }
        dst.rewind()
    }

    /** Copies the most recent overlap tail into [out] (for diagnostic assertions/tests). */
    fun copyOverlapInto(out: ShortArray) {
        val len = minOf(out.size, overlapSamples)
        System.arraycopy(overlap, 0, out, 0, len)
    }

    fun reset() {
        overlap.fill(0)
        windowPcm16.fill(0)
        hasPreviousChunk = false
        lastWindowLength = 0
    }
}

/**
 * Zero-allocation accumulator converting variable-length AudioRecord reads into exact
 * contiguous 1280-sample chunks (matching upstream `raw_data_remainder` / `accumulated_samples`).
 * Ensures partial reads never feed stale tail samples into the wake-word pipeline.
 */
class AudioChunkAccumulator(
    private val chunkSamples: Int = WakeWordAudioConstants.CHUNK_SAMPLES
) {
    private val chunkBuffer = ShortArray(chunkSamples)
    private var filled = 0

    val bufferedSamples: Int get() = filled

    fun append(src: ShortArray, count: Int, onChunk: (ShortArray) -> Unit) {
        var offset = 0
        val safeCount = count.coerceIn(0, src.size)
        while (offset < safeCount) {
            val needed = chunkSamples - filled
            val toCopy = minOf(needed, safeCount - offset)
            System.arraycopy(src, offset, chunkBuffer, filled, toCopy)
            filled += toCopy
            offset += toCopy
            if (filled == chunkSamples) {
                onChunk(chunkBuffer)
                filled = 0
            }
        }
    }

    fun reset() {
        chunkBuffer.fill(0)
        filled = 0
    }
}

sealed interface GateDecision {
    data object Idle : GateDecision
    data class SuppressedCooldown(val modelId: WakeModelId, val score: Float) : GateDecision
    data class SuppressedTts(val modelId: WakeModelId, val score: Float) : GateDecision
    data class Confirmed(
        val modelId: WakeModelId,
        val phrase: String,
        val score: Float,
        val latencyMs: Long
    ) : GateDecision
}

/**
 * Deterministic multi-frame confirmation, cooldown, and TTS self-trigger suppression gate.
 * Prevents single-frame spikes, similar-word transient bumps, and speaker feedback from
 * causing false wake activations.
 */
class WakeTriggerGate(
    private var config: WakeWordConfig = WakeWordConfig()
) {
    private val consecutiveCounts = mutableMapOf<WakeModelId, Int>()
    private val firstHitAtMs = mutableMapOf<WakeModelId, Long>()
    private var lastTriggerAtMs: Long = Long.MIN_VALUE / 4
    private var ttsActive: Boolean = false
    private var suppressUntilMs: Long = 0L

    fun updateConfig(newConfig: WakeWordConfig) {
        config = newConfig.sanitized
    }

    fun onTtsStarted() {
        ttsActive = true
        resetStreaks()
    }

    fun onTtsFinished(nowMs: Long, tailGuardMs: Long = config.ttsTailGuardMs) {
        ttsActive = false
        suppressUntilMs = maxOf(suppressUntilMs, nowMs + tailGuardMs.coerceAtLeast(0L))
        resetStreaks()
    }

    fun resetAll() {
        resetStreaks()
        ttsActive = false
        suppressUntilMs = 0L
        lastTriggerAtMs = Long.MIN_VALUE / 4
    }

    private fun resetStreaks() {
        consecutiveCounts.clear()
        firstHitAtMs.clear()
    }

    /**
     * Evaluates a single frame's probability scores for all active wake heads.
     * Picks the highest-scoring head if multiple phrases trigger simultaneously.
     */
    fun evaluate(scores: Map<WakeModelId, Float>, nowMs: Long): GateDecision {
        if (scores.isEmpty()) {
            resetStreaks()
            return GateDecision.Idle
        }
        val threshold = config.triggerThreshold
        val requiredHits = config.consecutiveHitsRequired

        var bestConfirmed: Pair<WakeModelId, Float>? = null
        var suppressedTtsCandidate: Pair<WakeModelId, Float>? = null
        var suppressedCooldownCandidate: Pair<WakeModelId, Float>? = null

        // Reset streaks for models absent from this evaluation.
        val absent = consecutiveCounts.keys.filter { it !in scores.keys }
        absent.forEach {
            consecutiveCounts.remove(it)
            firstHitAtMs.remove(it)
        }

        for ((id, rawScore) in scores) {
            val score = rawScore.coerceIn(0f, 1f)
            if (score < threshold) {
                consecutiveCounts[id] = 0
                firstHitAtMs.remove(id)
                continue
            }

            if (ttsActive || nowMs < suppressUntilMs) {
                consecutiveCounts[id] = 0
                firstHitAtMs.remove(id)
                if (suppressedTtsCandidate == null || score > suppressedTtsCandidate.second) {
                    suppressedTtsCandidate = id to score
                }
                continue
            }

            val hits = (consecutiveCounts[id] ?: 0) + 1
            consecutiveCounts[id] = hits
            if (hits == 1) firstHitAtMs[id] = nowMs

            if (hits >= requiredHits) {
                val elapsedSinceLast = nowMs - lastTriggerAtMs
                if (elapsedSinceLast < config.cooldownMs) {
                    consecutiveCounts[id] = 0
                    firstHitAtMs.remove(id)
                    if (suppressedCooldownCandidate == null || score > suppressedCooldownCandidate.second) {
                        suppressedCooldownCandidate = id to score
                    }
                } else if (bestConfirmed == null || score > bestConfirmed.second) {
                    bestConfirmed = id to score
                }
            }
        }

        return when {
            bestConfirmed != null -> {
                val (id, score) = bestConfirmed
                val startMs = firstHitAtMs[id] ?: nowMs
                val latency = (nowMs - startMs).coerceAtLeast(0L)
                lastTriggerAtMs = nowMs
                resetStreaks()
                GateDecision.Confirmed(id, id.displayPhrase, score, latency)
            }
            suppressedTtsCandidate != null -> {
                GateDecision.SuppressedTts(suppressedTtsCandidate.first, suppressedTtsCandidate.second)
            }
            suppressedCooldownCandidate != null -> {
                GateDecision.SuppressedCooldown(suppressedCooldownCandidate.first, suppressedCooldownCandidate.second)
            }
            else -> GateDecision.Idle
        }
    }
}
