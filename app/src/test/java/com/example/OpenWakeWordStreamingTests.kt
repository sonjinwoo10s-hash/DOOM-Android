package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.voice.AudioChunkAccumulator
import com.example.voice.AudioFrameSource
import com.example.voice.ClassifierOutputContract
import com.example.voice.LiteRtWakeInferenceRunner
import com.example.voice.OpenWakeWordLiteRtEngine
import com.example.voice.StreamingPcmOverlapBuffer
import com.example.voice.TensorElementType
import com.example.voice.TensorSpec
import com.example.voice.TfliteFlatBufferInspector
import com.example.voice.WakeCryptoHash
import com.example.voice.WakeDiagnosticCode
import com.example.voice.WakeEngineStatus
import com.example.voice.WakeInferenceRunner
import com.example.voice.WakeManifestParser
import com.example.voice.WakeModelId
import com.example.voice.WakeModelValidator
import com.example.voice.WakeTensorModel
import com.example.voice.WakeValidationException
import com.example.voice.WakeWordAudioConstants
import com.example.voice.WakeWordConfig
import com.example.voice.WakeWordModelStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Deterministic tests verifying pre-training hardening against openWakeWord v0.5.1:
 * - Exact first-chunk [1, 1280] -> [1, 1, 5, 32] (no artificial 480-sample zero prefix)
 * - Exact subsequent chunk [1, 1760] -> [1, 1, 8, 32] (480 overlap + 1280 new)
 * - Reset and repeated streaming session determinism
 * - Versioned sidecar manifest, SHA-256 hash binding, and FlatBuffer operator-graph verification
 * - Zero numerical dry-run probe heuristics; strict runtime non-finite / out-of-range rejection
 * - Safe VAD default (disabled = 0.0f), configurable RMS gating, quiet speech, noise, long silence
 * - Structured non-secret diagnostic reporting
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenWakeWordStreamingTests {

    private lateinit var app: Application
    private lateinit var modelDir: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        modelDir = File(app.filesDir, WakeWordModelStore.MODEL_DIR_NAME)
        modelDir.deleteRecursively()
    }

    @After
    fun tearDown() {
        modelDir.deleteRecursively()
    }

    private fun writeBackboneStubs(): Pair<String, String> {
        modelDir.mkdirs()
        val mel = ByteArray(64).apply {
            this[4] = 'T'.code.toByte(); this[5] = 'F'.code.toByte(); this[6] = 'L'.code.toByte(); this[7] = '3'.code.toByte()
            this[63] = 1
        }
        val emb = ByteArray(64).apply {
            this[4] = 'T'.code.toByte(); this[5] = 'F'.code.toByte(); this[6] = 'L'.code.toByte(); this[7] = '3'.code.toByte()
            this[63] = 2
        }
        File(modelDir, WakeWordModelStore.MEL_MODEL_FILE).writeBytes(mel)
        File(modelDir, WakeWordModelStore.EMBEDDING_MODEL_FILE).writeBytes(emb)
        return WakeCryptoHash.sha256Hex(mel) to WakeCryptoHash.sha256Hex(emb)
    }

    private fun fbToBytes(bb: ByteBuffer): ByteArray {
        val dup = bb.duplicate()
        val out = ByteArray(dup.remaining())
        dup.get(out)
        return out
    }

    private fun writeClassifierWithManifest(
        modelId: WakeModelId = WakeModelId.ENGLISH_DOOM,
        melSha: String,
        embSha: String,
        modelBytes: ByteArray,
        schemaVersion: Int = 1,
        activation: String = "SIGMOID",
        inputShapeJson: String = "[1, 16, 96]",
        outputShapeJson: String = "[1, 1]",
        overrideModelSha: String? = null,
        omitManifest: Boolean = false
    ) {
        modelDir.mkdirs()
        File(modelDir, modelId.fileName).writeBytes(modelBytes)
        if (omitManifest) return
        val sha = overrideModelSha ?: WakeCryptoHash.sha256Hex(modelBytes)
        val manifest = """
            {
              "schema_version": $schemaVersion,
              "model_id": "${modelId.fileName}",
              "phrase": "${modelId.displayPhrase}",
              "locale": "${modelId.localeTag}",
              "model_sha256": "$sha",
              "mel_backbone_sha256": "$melSha",
              "embedding_backbone_sha256": "$embSha",
              "input_shape": $inputShapeJson,
              "output_shape": $outputShapeJson,
              "input_dtype": "FLOAT32",
              "output_dtype": "FLOAT32",
              "output_activation": "$activation"
            }
        """.trimIndent()
        File(modelDir, WakeManifestParser.manifestFileNameFor(modelId.fileName)).writeText(manifest)
    }

    private fun validSigmoidHeadBytes(
        inputShape: IntArray = intArrayOf(1, 16, 96),
        outputShape: IntArray = intArrayOf(1, 1),
        ops: IntArray = intArrayOf(TfliteFlatBufferInspector.OP_LOGISTIC),
        useExtendedCode: Boolean = false
    ): ByteArray = fbToBytes(
        TfliteFlatBufferInspector.buildTestFlatBuffer(
            inputShape = inputShape,
            outputShape = outputShape,
            terminalOpCodes = ops,
            useExtendedBuiltinCode = useExtendedCode
        )
    )

    // --- 1. Exact first chunk (1280 unpadded) -> subsequent chunks (1760) -> reset -> repeat ---
    @Test
    fun overlapBuffer_firstChunk1280Unpadded_subsequent1760_resetAndSilenceFlush() {
        assertEquals(5, WakeWordAudioConstants.expectedMelFrames(1280))
        assertEquals(8, WakeWordAudioConstants.expectedMelFrames(1760))

        val buf = StreamingPcmOverlapBuffer()
        val c0 = ShortArray(1280) { (it + 1).toShort() }
        val c1 = ShortArray(1280) { (1281 + it).toShort() }
        val silence = ShortArray(1280) { 0 }
        val c3 = ShortArray(1280) { (5000 + it).toShort() }

        // Chunk 0: EXACTLY 1280 samples, NO artificial 480-sample zero prefix.
        val len0 = buf.pushChunk(c0)
        assertEquals(1280, len0)
        assertEquals(1.toShort(), buf.windowBuffer[0])
        assertEquals(1280.toShort(), buf.windowBuffer[1279])

        // Chunk 1: EXACTLY 1760 samples = [801..1280] + [1281..2560].
        val len1 = buf.pushChunk(c1)
        assertEquals(1760, len1)
        assertEquals(801.toShort(), buf.windowBuffer[0])
        assertEquals(1280.toShort(), buf.windowBuffer[479])
        assertEquals(1281.toShort(), buf.windowBuffer[480])
        assertEquals(2560.toShort(), buf.windowBuffer[1759])

        // Chunk 2 (silence): [2081..2560] + 1280 zeros; overlap tail is now all zeros.
        val len2 = buf.pushChunk(silence)
        assertEquals(1760, len2)
        val tail = ShortArray(480)
        buf.copyOverlapInto(tail)
        assertTrue(tail.all { it == 0.toShort() })

        // Chunk 3 (new speech after silence): clean 480 zeros from actual silence + new speech.
        val len3 = buf.pushChunk(c3)
        assertEquals(1760, len3)
        for (i in 0 until 480) assertEquals(0.toShort(), buf.windowBuffer[i])
        assertEquals(5000.toShort(), buf.windowBuffer[480])

        // Reset -> next session starts again at exact 1280 unpadded samples.
        buf.reset()
        val lenSession2 = buf.pushChunk(c3)
        assertEquals(1280, lenSession2)
        assertEquals(5000.toShort(), buf.windowBuffer[0])
        assertEquals(6279.toShort(), buf.windowBuffer[1279])
    }

    // --- 2. Partial AudioRecord reads ---
    @Test
    fun chunkAccumulator_handlesVariablePartialReadsWithoutStaleTail() {
        val acc = AudioChunkAccumulator(1280)
        val stream = ShortArray(2560) { (it + 1).toShort() }
        val emitted = mutableListOf<ShortArray>()

        for (range in listOf(0 until 333, 333 until 900, 900 until 1280, 1280 until 1900, 1900 until 2560)) {
            val part = stream.copyOfRange(range.first, range.last + 1)
            acc.append(part, part.size) { emitted.add(it.copyOf()) }
        }
        assertEquals(2, emitted.size)
        assertEquals(0, acc.bufferedSamples)
        assertArrayEquals(stream.copyOfRange(0, 1280), emitted[0])
        assertArrayEquals(stream.copyOfRange(1280, 2560), emitted[1])
    }

    // --- 3. Full runner: chunk0=[1,1280]->5 frames, chunk1+=[1,1760]->8 frames, 1.0f init, NO dry-run probes ---
    @Test
    fun liteRtRunner_exactFirstChunk1280_then1760_repeatedSessions_andZeroProbeRuns() {
        val (melSha, embSha) = writeBackboneStubs()
        writeClassifierWithManifest(
            melSha = melSha,
            embSha = embSha,
            modelBytes = validSigmoidHeadBytes()
        )
        val melFake = DynamicRecordingMelModel()
        val embFake = RecordingEmbeddingModel()
        val headFake = RecordingHeadModel(
            fileName = WakeModelId.ENGLISH_DOOM.fileName,
            inputShape = intArrayOf(1, 16, 96),
            outputShape = intArrayOf(1, 1),
            scoreProvider = { 0.44f }
        )

        val runner = LiteRtWakeInferenceRunner(
            modelStore = WakeWordModelStore(app),
            modelLoader = { name, _ ->
                when (name) {
                    WakeWordModelStore.MEL_MODEL_FILE -> melFake
                    WakeWordModelStore.EMBEDDING_MODEL_FILE -> embFake
                    WakeModelId.ENGLISH_DOOM.fileName -> headFake
                    else -> error("Unexpected $name")
                }
            }
        )

        val initRes = runner.initialize(WakeWordConfig(englishEnabled = true, arabicEnabled = false))
        assertTrue("Init failed: ${runner.lastDiagnostic}", initRes.isSuccess)
        assertEquals(WakeDiagnosticCode.OK, runner.lastDiagnosticCode)
        assertEquals(
            ClassifierOutputContract.SIGMOID_GRAPH_AND_MANIFEST_VERIFIED,
            runner.headContracts[WakeModelId.ENGLISH_DOOM]
        )
        // NO numerical dry-run probes should have run during initialize().
        assertEquals(0, headFake.runHistory.size)
        // Mel must be left initialized at [1, 1280] for chunk 0.
        assertArrayEquals(intArrayOf(1, 1280), melFake.currentInputDims)

        // Session 1: 16 chunks.
        for (c in 0 until 16) {
            val chunk = ShortArray(1280) { (c * 10 + (it % 10)).toShort() }
            val scores = runner.processFrame(chunk, scoreHeads = true)
            if (c < 15) {
                assertTrue(runner.isWarmupActive)
                assertEquals(c + 1, runner.warmupFramesCollected)
                assertTrue(scores.isEmpty())
            } else {
                assertFalse(runner.isWarmupActive)
                assertEquals(16, runner.warmupFramesCollected)
                assertEquals(0.44f, scores[WakeModelId.ENGLISH_DOOM]!!, 1e-6f)
            }
        }

        // Chunk 0: 1280 samples (5 mel frames), NO zero prefix.
        assertEquals(1280, melFake.inputs[0].size)
        assertEquals(0f, melFake.inputs[0][0], 0f)
        assertEquals(9f, melFake.inputs[0][1279], 0f)
        // Chunk 1: 1760 samples (8 mel frames), 480-sample overlap from chunk 0 tail.
        assertEquals(1760, melFake.inputs[1].size)
        assertEquals(0f, melFake.inputs[1][0], 0f)
        assertEquals(9f, melFake.inputs[1][479], 0f)
        assertEquals(10f, melFake.inputs[1][480], 0f)
        // Resize to [1, 1760] happened ONLY ONCE (between chunk 0 and chunk 1) in session 1!
        val resizesSession1 = melFake.resizeHistory.map { it.contentToString() }
        assertEquals(listOf("[1, 1760]", "[1, 1280]", "[1, 1760]"), resizesSession1)

        // Chronological mel window on chunk 0: 71 rows of 1.0f + 5 scaled rows.
        val embIn0 = embFake.inputs[0]
        for (row in 0 until 71) assertEquals(1.0f, embIn0[row * 32], 0f)
        for (f in 0 until 5) assertEquals(WakeWordAudioConstants.scaleMelValue(f.toFloat()), embIn0[(71 + f) * 32], 1e-5f)
        // Chunk 1: 63 rows of 1.0f + 5 rows (chunk 0) + 8 rows (chunk 1).
        val embIn1 = embFake.inputs[1]
        for (row in 0 until 63) assertEquals(1.0f, embIn1[row * 32], 0f)
        for (f in 0 until 5) assertEquals(WakeWordAudioConstants.scaleMelValue(f.toFloat()), embIn1[(63 + f) * 32], 1e-5f)
        for (f in 0 until 8) assertEquals(WakeWordAudioConstants.scaleMelValue((10 + f).toFloat()), embIn1[(68 + f) * 32], 1e-5f)

        // Reset -> Session 2 must repeat identical chunk-0 [1, 1280]->5 then chunk-1 [1, 1760]->8 behavior!
        melFake.inputs.clear()
        embFake.inputs.clear()
        melFake.resizeHistory.clear()
        runner.resetBuffers()
        assertEquals(0, runner.warmupFramesCollected)
        assertArrayEquals(intArrayOf(1, 1280), melFake.currentInputDims)

        runner.processFrame(ShortArray(1280) { 55 })
        runner.processFrame(ShortArray(1280) { 66 })
        assertEquals(1280, melFake.inputs[0].size)
        assertEquals(1760, melFake.inputs[1].size)
        assertEquals(55f, melFake.inputs[0][0], 0f)
        assertEquals(55f, melFake.inputs[1][479], 0f)
        assertEquals(66f, melFake.inputs[1][480], 0f)
        for (row in 0 until 71) assertEquals(1.0f, embFake.inputs[0][row * 32], 0f)

        runner.close()
    }

    // --- 4. Strict manifest + SHA-256 + FlatBuffer graph rejection codes ---
    @Test
    fun modelStore_enforcesManifestHashesAndFlatBufferTerminalSigmoidOp() {
        val (melSha, embSha) = writeBackboneStubs()
        val store = WakeWordModelStore(app)
        val cfg = WakeWordConfig()

        // 1. Missing manifest -> MANIFEST_MISSING
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = validSigmoidHeadBytes(), omitManifest = true)
        assertEquals(WakeDiagnosticCode.MANIFEST_MISSING, store.inspect(cfg).englishDoom.diagnosticCode)
        assertFalse(store.inspect(cfg).englishDoom.usable)

        // 2. Wrong schema version -> MANIFEST_SCHEMA_UNSUPPORTED
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = validSigmoidHeadBytes(), schemaVersion = 2)
        assertEquals(WakeDiagnosticCode.MANIFEST_SCHEMA_UNSUPPORTED, store.inspect(cfg).englishDoom.diagnosticCode)

        // 3. Classifier SHA-256 mismatch -> HASH_MISMATCH_CLASSIFIER
        writeClassifierWithManifest(
            melSha = melSha, embSha = embSha, modelBytes = validSigmoidHeadBytes(),
            overrideModelSha = "a".repeat(64)
        )
        assertEquals(WakeDiagnosticCode.HASH_MISMATCH_CLASSIFIER, store.inspect(cfg).englishDoom.diagnosticCode)

        // 4. Mel backbone SHA-256 mismatch -> HASH_MISMATCH_BACKBONE
        writeClassifierWithManifest(melSha = "b".repeat(64), embSha = embSha, modelBytes = validSigmoidHeadBytes())
        assertEquals(WakeDiagnosticCode.HASH_MISMATCH_BACKBONE, store.inspect(cfg).englishDoom.diagnosticCode)

        // 5. Manifest declares RAW_LOGITS -> ACTIVATION_UNSUPPORTED
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = validSigmoidHeadBytes(), activation = "RAW_LOGITS")
        assertEquals(WakeDiagnosticCode.ACTIVATION_UNSUPPORTED, store.inspect(cfg).englishDoom.diagnosticCode)

        // 6. FlatBuffer ends in SOFTMAX -> ACTIVATION_UNSUPPORTED
        writeClassifierWithManifest(
            melSha = melSha, embSha = embSha,
            modelBytes = validSigmoidHeadBytes(ops = intArrayOf(TfliteFlatBufferInspector.OP_SOFTMAX))
        )
        assertEquals(WakeDiagnosticCode.ACTIVATION_UNSUPPORTED, store.inspect(cfg).englishDoom.diagnosticCode)

        // 7. FlatBuffer ends in FULLY_CONNECTED (raw logits) -> GRAPH_OUTPUT_OP_UNSUPPORTED
        writeClassifierWithManifest(
            melSha = melSha, embSha = embSha,
            modelBytes = validSigmoidHeadBytes(ops = intArrayOf(TfliteFlatBufferInspector.OP_FULLY_CONNECTED))
        )
        assertEquals(WakeDiagnosticCode.GRAPH_OUTPUT_OP_UNSUPPORTED, store.inspect(cfg).englishDoom.diagnosticCode)

        // 8. FlatBuffer FULLY_CONNECTED -> RESHAPE (masked raw logits) -> GRAPH_OUTPUT_OP_UNSUPPORTED
        writeClassifierWithManifest(
            melSha = melSha, embSha = embSha,
            modelBytes = validSigmoidHeadBytes(ops = intArrayOf(TfliteFlatBufferInspector.OP_FULLY_CONNECTED, TfliteFlatBufferInspector.OP_RESHAPE))
        )
        assertEquals(WakeDiagnosticCode.GRAPH_OUTPUT_OP_UNSUPPORTED, store.inspect(cfg).englishDoom.diagnosticCode)

        // 9. FlatBuffer LOGISTIC -> RESHAPE (valid Keras sigmoid head) -> OK
        writeClassifierWithManifest(
            melSha = melSha, embSha = embSha,
            modelBytes = validSigmoidHeadBytes(ops = intArrayOf(TfliteFlatBufferInspector.OP_LOGISTIC, TfliteFlatBufferInspector.OP_RESHAPE))
        )
        val okReshape = store.inspect(cfg).englishDoom
        assertEquals(WakeDiagnosticCode.OK, okReshape.diagnosticCode)
        assertTrue(okReshape.usable)

        // 10. Extended builtin_code (deprecated=127, ext=14 LOGISTIC) -> OK
        writeClassifierWithManifest(
            melSha = melSha, embSha = embSha,
            modelBytes = validSigmoidHeadBytes(useExtendedCode = true)
        )
        assertEquals(WakeDiagnosticCode.OK, store.inspect(cfg).englishDoom.diagnosticCode)

        // 11. CUSTOM op -> GRAPH_OUTPUT_OP_UNSUPPORTED
        val customBytes = fbToBytes(
            TfliteFlatBufferInspector.buildTestFlatBuffer(
                inputShape = intArrayOf(1, 16, 96),
                outputShape = intArrayOf(1, 1),
                terminalOpCodes = intArrayOf(TfliteFlatBufferInspector.OP_CUSTOM),
                customCode = "MyWeirdOp"
            )
        )
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = customBytes)
        assertEquals(WakeDiagnosticCode.GRAPH_OUTPUT_OP_UNSUPPORTED, store.inspect(cfg).englishDoom.diagnosticCode)

        // 12. Multi-subgraph ambiguity -> GRAPH_SUBGRAPH_AMBIGUOUS
        val multiSgBytes = fbToBytes(
            TfliteFlatBufferInspector.buildTestFlatBuffer(
                inputShape = intArrayOf(1, 16, 96),
                outputShape = intArrayOf(1, 1),
                subgraphCount = 2
            )
        )
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = multiSgBytes)
        assertEquals(WakeDiagnosticCode.GRAPH_SUBGRAPH_AMBIGUOUS, store.inspect(cfg).englishDoom.diagnosticCode)

        // 13. Non-FLOAT32 dtype -> TENSOR_DTYPE_INVALID
        val int8Bytes = fbToBytes(
            TfliteFlatBufferInspector.buildTestFlatBuffer(
                inputShape = intArrayOf(1, 16, 96),
                outputShape = intArrayOf(1, 1),
                inputType = 9 // INT8
            )
        )
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = int8Bytes)
        assertEquals(WakeDiagnosticCode.TENSOR_DTYPE_INVALID, store.inspect(cfg).englishDoom.diagnosticCode)

        // 14. Corrupt truncated FlatBuffer -> FLATBUFFER_PARSE_FAILED
        val corrupt = ByteArray(48).apply {
            this[4] = 'T'.code.toByte(); this[5] = 'F'.code.toByte(); this[6] = 'L'.code.toByte(); this[7] = '3'.code.toByte()
            this[0] = 0x7F; this[1] = 0x7F
        }
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = corrupt)
        assertEquals(WakeDiagnosticCode.FLATBUFFER_PARSE_FAILED, store.inspect(cfg).englishDoom.diagnosticCode)
    }

    // --- 5. Runtime non-finite & out-of-range outputs never clamped ---
    @Test
    fun runtimeGuard_rejectsNonFiniteAndOutOfRangeWithoutClamping() {
        try {
            WakeModelValidator.validateProbabilityScore("doom_en.tflite", Float.NaN)
            fail("Expected RUNTIME_OUTPUT_NON_FINITE")
        } catch (e: WakeValidationException) {
            assertEquals(WakeDiagnosticCode.RUNTIME_OUTPUT_NON_FINITE, e.code)
        }
        try {
            WakeModelValidator.validateProbabilityScore("doom_en.tflite", 1.85f)
            fail("Expected RUNTIME_OUTPUT_OUT_OF_RANGE")
        } catch (e: WakeValidationException) {
            assertEquals(WakeDiagnosticCode.RUNTIME_OUTPUT_OUT_OF_RANGE, e.code)
        }
        try {
            WakeModelValidator.validateProbabilityScore("doom_en.tflite", -0.25f)
            fail("Expected RUNTIME_OUTPUT_OUT_OF_RANGE")
        } catch (e: WakeValidationException) {
            assertEquals(WakeDiagnosticCode.RUNTIME_OUTPUT_OUT_OF_RANGE, e.code)
        }
    }

    // --- 6. Safe VAD default (0.0f = quiet speech safe) + configurable RMS noise / long silence ---
    @Test
    fun engine_defaultVadDisabledPreservesQuietSpeech_andEnabledRmsLogsSuppressionAcrossLongSilence() {
        val (melSha, embSha) = writeBackboneStubs()
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = validSigmoidHeadBytes())

        // Default config MUST have vadRmsThreshold == 0.0f (safe for quiet/whispered speech).
        assertEquals(0.0f, WakeWordConfig().vadRmsThreshold, 0f)

        val quietSpeech = ShortArray(1280) { 60 } // RMS ~ 0.0018 (below old 0.008 threshold!)
        val bgNoise = ShortArray(1280) { 120 }     // RMS ~ 0.0036
        val speech = ShortArray(1280) { 4000 }     // RMS ~ 0.122
        val silence = ShortArray(1280) { 0 }

        // A. With default config (VAD disabled), quiet speech MUST be scored continuously.
        val qA = ArrayDeque<ShortArray>().apply { addLast(quietSpeech); addLast(quietSpeech); addLast(silence) }
        val rA = TrackingFakeRunner()
        val eA = OpenWakeWordLiteRtEngine(WakeWordModelStore(app), QueueAudioSource(qA), rA, { 1000L }, { 10L })
        assertEquals(WakeEngineStatus.LISTENING, eA.start(WakeWordConfig(englishEnabled = true, arabicEnabled = false)))
        waitUntil { eA.telemetry.value.framesProcessed >= 3L }
        assertEquals(3L, eA.telemetry.value.classifierScoringCalls)
        assertEquals(0L, eA.telemetry.value.vadSkippedFrames)
        assertFalse(eA.telemetry.value.vadEnabled)
        assertTrue(eA.telemetry.value.vadModeLabel.contains("DISABLED"))
        eA.stop("done")

        // B. With RMS gate enabled: noise -> speech -> 1 hangover frame -> 10 long silence frames.
        val qB = ArrayDeque<ShortArray>().apply {
            addLast(bgNoise) // suppressed (event #1)
            addLast(speech)  // scored (resets hangover=1)
            addLast(silence) // hangover frame -> still scored
            repeat(10) { addLast(silence) } // sustained silence -> suppressed (event #2), features STILL advance
        }
        val rB = TrackingFakeRunner()
        val eB = OpenWakeWordLiteRtEngine(WakeWordModelStore(app), QueueAudioSource(qB), rB, { 1000L }, { 10L })
        assertEquals(
            WakeEngineStatus.LISTENING,
            eB.start(WakeWordConfig(englishEnabled = true, arabicEnabled = false, vadRmsThreshold = 0.01f, vadHangoverFrames = 1))
        )
        waitUntil { eB.telemetry.value.framesProcessed >= 13L }
        val snap = eB.telemetry.value
        assertTrue(snap.vadEnabled)
        assertTrue(snap.vadModeLabel.contains("NOT Silero"))
        assertEquals(13, rB.totalBufferAdvanceCalls.get())
        assertEquals(2L, snap.classifierScoringCalls)
        assertEquals(11L, snap.vadSkippedFrames)
        assertEquals(2L, snap.vadSuppressionEvents)
        eB.stop("done")
    }

    // --- 7. Diagnostic exposure: duplicate start conflict & runtime contract error ---
    @Test
    fun engine_reportsMicConflict_andStopsWithExplicitCodeOnRuntimeOutOfRange() {
        val (melSha, embSha) = writeBackboneStubs()
        writeClassifierWithManifest(melSha = melSha, embSha = embSha, modelBytes = validSigmoidHeadBytes())

        val source = QueueAudioSource(ArrayDeque<ShortArray>().apply { addLast(ShortArray(1280) { 3000 }) })
        val runner = TrackingFakeRunner(failWithOutOfRange = true)
        val engine = OpenWakeWordLiteRtEngine(WakeWordModelStore(app), source, runner, { 1000L }, { 10L })

        assertEquals(WakeEngineStatus.LISTENING, engine.start(WakeWordConfig(englishEnabled = true, arabicEnabled = false)))
        // Duplicate start reports MIC_OWNERSHIP_CONFLICT without opening second AudioRecord.
        assertEquals(WakeEngineStatus.LISTENING, engine.start(WakeWordConfig(englishEnabled = true, arabicEnabled = false)))
        assertTrue(engine.telemetry.value.micConflictDetected)
        assertEquals(1, source.startCount.get())

        waitUntil { engine.status.value != WakeEngineStatus.LISTENING }
        assertEquals(WakeEngineStatus.ERROR, engine.status.value)
        assertEquals(WakeDiagnosticCode.RUNTIME_OUTPUT_OUT_OF_RANGE, engine.telemetry.value.lastDiagnosticCode)
        assertTrue(source.released.get())
        assertTrue(runner.closed.get())
    }

    private fun waitUntil(timeoutMs: Long = 2000L, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!cond() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L)
        }
        assertTrue("Timed out waiting for condition", cond())
    }

    // --- Test Fakes ---

    private class DynamicRecordingMelModel : WakeTensorModel {
        override val fileName: String = WakeWordModelStore.MEL_MODEL_FILE
        override val inputTensorCount: Int = 1
        override val outputTensorCount: Int = 1
        var currentInputDims: IntArray = intArrayOf(1, 1)
        val resizeHistory = mutableListOf<IntArray>()
        val inputs = mutableListOf<FloatArray>()
        private var callIndex = 0

        override fun getInputTensorSpec(index: Int) = TensorSpec(
            0, "serving_default_input:0", currentInputDims.copyOf(), intArrayOf(-1, -1), TensorElementType.FLOAT32
        )

        override fun getOutputTensorSpec(index: Int): TensorSpec {
            val frames = WakeWordAudioConstants.expectedMelFrames(currentInputDims[1])
            return TensorSpec(
                0, "PartitionedCall:0", intArrayOf(1, 1, frames, 32), intArrayOf(-1, 1, -1, 32), TensorElementType.FLOAT32
            )
        }

        override fun resizeInput(index: Int, dims: IntArray) {
            currentInputDims = dims.copyOf()
            resizeHistory.add(dims.copyOf())
        }

        override fun allocateTensors() = Unit

        override fun run(input: FloatBuffer, output: FloatBuffer) {
            val arr = FloatArray(input.remaining())
            input.get(arr)
            inputs.add(arr)
            val frames = WakeWordAudioConstants.expectedMelFrames(arr.size)
            output.clear()
            val base = callIndex * 10
            for (f in 0 until frames) {
                for (b in 0 until 32) {
                    output.put((base + f).toFloat())
                }
            }
            output.rewind()
            callIndex++
        }

        override fun close() = Unit
    }

    private class RecordingEmbeddingModel : WakeTensorModel {
        override val fileName: String = WakeWordModelStore.EMBEDDING_MODEL_FILE
        override val inputTensorCount: Int = 1
        override val outputTensorCount: Int = 1
        val inputs = mutableListOf<FloatArray>()
        private var callIndex = 0

        override fun getInputTensorSpec(index: Int) = TensorSpec(
            0, "serving_default_input_1:0", intArrayOf(1, 76, 32, 1), intArrayOf(-1, 76, 32, 1), TensorElementType.FLOAT32
        )

        override fun getOutputTensorSpec(index: Int) = TensorSpec(
            0, "StatefulPartitionedCall:0", intArrayOf(1, 1, 1, 96), intArrayOf(-1, 1, 1, 96), TensorElementType.FLOAT32
        )

        override fun resizeInput(index: Int, dims: IntArray) = Unit
        override fun allocateTensors() = Unit

        override fun run(input: FloatBuffer, output: FloatBuffer) {
            val arr = FloatArray(input.remaining())
            input.get(arr)
            inputs.add(arr)
            callIndex++
            output.clear()
            for (i in 0 until 96) output.put(callIndex.toFloat())
            output.rewind()
        }

        override fun close() = Unit
    }

    private class RecordingHeadModel(
        override val fileName: String,
        private val inputShape: IntArray,
        private val outputShape: IntArray,
        private val scoreProvider: () -> Float
    ) : WakeTensorModel {
        override val inputTensorCount: Int = 1
        override val outputTensorCount: Int = 1
        val runHistory = mutableListOf<FloatArray>()

        override fun getInputTensorSpec(index: Int) = TensorSpec(
            0, "input:0", inputShape.copyOf(), inputShape.copyOf(), TensorElementType.FLOAT32
        )

        override fun getOutputTensorSpec(index: Int) = TensorSpec(
            0, "output:0", outputShape.copyOf(), outputShape.copyOf(), TensorElementType.FLOAT32
        )

        override fun resizeInput(index: Int, dims: IntArray) = Unit
        override fun allocateTensors() = Unit

        override fun run(input: FloatBuffer, output: FloatBuffer) {
            val arr = FloatArray(input.remaining())
            input.get(arr)
            runHistory.add(arr)
            output.clear()
            output.put(scoreProvider())
            output.rewind()
        }

        override fun close() = Unit
    }

    private class QueueAudioSource(
        private val queue: ArrayDeque<ShortArray>
    ) : AudioFrameSource {
        private val capturing = AtomicBoolean(false)
        val released = AtomicBoolean(false)
        val startCount = AtomicInteger(0)
        override val isCapturing: Boolean get() = capturing.get()

        override fun start(onPermissionDenied: () -> Unit): Result<Unit> {
            startCount.incrementAndGet()
            capturing.set(true)
            released.set(false)
            return Result.success(Unit)
        }

        override fun readFrame(outBuffer: ShortArray): Int {
            if (!capturing.get()) return -1
            val next = synchronized(queue) { if (queue.isEmpty()) null else queue.removeFirst() }
            return if (next != null) {
                System.arraycopy(next, 0, outBuffer, 0, minOf(next.size, outBuffer.size))
                minOf(next.size, outBuffer.size)
            } else {
                Thread.sleep(10L)
                0
            }
        }

        override fun stopAndRelease() {
            capturing.set(false)
            released.set(true)
        }
    }

    private class TrackingFakeRunner(
        private val failWithOutOfRange: Boolean = false
    ) : WakeInferenceRunner {
        override var activeModels: List<WakeModelId> = emptyList()
        override var isInitialized: Boolean = false
        val totalBufferAdvanceCalls = AtomicInteger(0)
        val closed = AtomicBoolean(false)

        override fun initialize(config: WakeWordConfig): Result<List<WakeModelId>> {
            activeModels = listOf(WakeModelId.ENGLISH_DOOM)
            isInitialized = true
            return Result.success(activeModels)
        }

        override fun processFrame(pcm16Frame: ShortArray): Map<WakeModelId, Float> =
            processFrame(pcm16Frame, scoreHeads = true)

        override fun processFrame(pcm16Frame: ShortArray, scoreHeads: Boolean): Map<WakeModelId, Float> {
            totalBufferAdvanceCalls.incrementAndGet()
            if (!scoreHeads) return emptyMap()
            if (failWithOutOfRange) {
                WakeModelValidator.validateProbabilityScore("doom_en.tflite", 3.1f, "streaming inference")
            }
            return mapOf(WakeModelId.ENGLISH_DOOM to 0.1f)
        }

        override fun resetBuffers() = Unit

        override fun close() {
            isInitialized = false
            closed.set(true)
        }
    }
}
