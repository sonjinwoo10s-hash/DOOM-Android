package com.example.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import org.tensorflow.lite.Interpreter

/**
 * LiteRT (TensorFlow Lite 1.4.x Apache 2.0) implementation of the exact openWakeWord v0.5.1
 * 3-stage streaming pipeline:
 * 1. `melspectrogram.tflite`:
 *    - Chunk 0 (cold start / after [resetBuffers]): `[1, 1280]` (NO 480-sample zero prefix)
 *      -> `[1, 1, 5, 32]` (5 mel frames).
 *    - Chunks k >= 1: `[1, 1760]` (480 overlap + 1280 new)
 *      -> `[1, 1, 8, 32]` (8 mel frames).
 *    All mel values scaled by `x / 10.0 + 2.0`.
 * 2. `embedding_model.tflite`: rolling `[1, 76, 32, 1]` mel window (initialized to `1.0f`)
 *    -> `[1, 1, 1, 96]` embedding.
 * 3. Verified `doom_en.tflite` / `ya_doom_ar.tflite`: rolling `[1, T, 96]` embeddings
 *    -> binary sigmoid probability `[0..1]` verified via version-1 sidecar manifest, SHA-256
 *    hashes (classifier + both backbones), FlatBuffer `LOGISTIC` terminal-op inspection, and
 *    strict runtime finite/range checks (zero silent clamping, zero dry-run probe heuristics).
 */
class LiteRtWakeInferenceRunner(
    private val modelStore: WakeWordModelStore,
    private val modelLoader: (fileName: String, buffer: ByteBuffer) -> WakeTensorModel = { fileName, buffer ->
        LiteRtTensorModel(
            fileName = fileName,
            buffer = buffer,
            options = Interpreter.Options().apply { setNumThreads(2) }
        )
    }
) : WakeInferenceRunner {

    private class PhraseHead(
        val id: WakeModelId,
        val model: WakeTensorModel,
        val metadata: ValidatedHeadMetadata,
        val inputBuffer: FloatBuffer,
        val outputBuffer: FloatBuffer,
        val embeddingArray: FloatArray
    )

    private var melModel: WakeTensorModel? = null
    private var embeddingModel: WakeTensorModel? = null
    private val heads = mutableListOf<PhraseHead>()

    private val overlapBuffer = StreamingPcmOverlapBuffer(
        chunkSamples = WakeWordAudioConstants.CHUNK_SAMPLES,
        overlapSamples = WakeWordAudioConstants.MEL_OVERLAP_SAMPLES
    )

    // Reusable direct buffers for both first chunk [1, 1280] -> [1, 1, 5, 32]
    // and steady-state streaming chunks [1, 1760] -> [1, 1, 8, 32] (zero per-frame allocation).
    private var melFirstInputBuffer: FloatBuffer? = null
    private var melFirstOutputBuffer: FloatBuffer? = null
    private var melStreamInputBuffer: FloatBuffer? = null
    private var melStreamOutputBuffer: FloatBuffer? = null
    private var currentMelInputSamples: Int = 0

    // Upstream openWakeWord v0.5.1 initializes melspectrogram_buffer = np.ones((76, 32)).
    private val melWindow = SlidingWindow2D(
        maxRows = WakeWordAudioConstants.MEL_WINDOW_FRAMES,
        rowWidth = WakeWordAudioConstants.MEL_BINS,
        initFillValue = WakeWordAudioConstants.MEL_INIT_VALUE,
        startPreFilled = true
    )

    private var embInputBuffer: FloatBuffer? = null
    private var embOutputBuffer: FloatBuffer? = null
    private var embOutputFloats = WakeWordAudioConstants.EMBEDDING_DIM
    private val embFlatScratch =
        FloatArray(WakeWordAudioConstants.MEL_WINDOW_FRAMES * WakeWordAudioConstants.MEL_BINS)
    private val embRowScratch = FloatArray(WakeWordAudioConstants.EMBEDDING_DIM)
    private val melRowScratch = FloatArray(WakeWordAudioConstants.MEL_BINS)

    // Independent embedding history per head (keeps frame counts exact even if models differ).
    private val headWindows = mutableMapOf<WakeModelId, SlidingWindow2D>()

    // Reusable output map to avoid per-frame map allocations during standby.
    private val reusableScores = mutableMapOf<WakeModelId, Float>()

    @Volatile
    override var activeModels: List<WakeModelId> = emptyList()
        private set

    @Volatile
    override var isInitialized: Boolean = false
        private set

    @Volatile
    var lastDiagnostic: String = ""
        private set

    @Volatile
    var lastDiagnosticCode: WakeDiagnosticCode = WakeDiagnosticCode.OK
        private set

    @Volatile
    var unsupportedOperators: List<String> = emptyList()
        private set

    @Volatile
    var melMetadata: ValidatedMelMetadata? = null
        private set

    @Volatile
    var embeddingMetadata: ValidatedEmbeddingMetadata? = null
        private set

    @Volatile
    var headContracts: Map<WakeModelId, ClassifierOutputContract> = emptyMap()
        private set

    @Volatile
    var warmupFramesCollected: Int = 0
        private set

    @Volatile
    var warmupTargetFrames: Int = 0
        private set

    val isWarmupActive: Boolean
        get() = warmupTargetFrames > 0 && warmupFramesCollected < warmupTargetFrames

    override fun initialize(config: WakeWordConfig): Result<List<WakeModelId>> {
        close()
        val inventory = modelStore.inspect(config)
        val usableHeadIds = inventory.usableHeads(config)
        if (!inventory.backbonesReady || usableHeadIds.isEmpty()) {
            val firstProblem = listOf(
                inventory.melSpectrogram,
                inventory.embeddingModel,
                inventory.englishDoom,
                inventory.arabicYaDoom
            ).firstOrNull { !it.usable }
            lastDiagnosticCode = firstProblem?.diagnosticCode ?: WakeDiagnosticCode.FILE_MISSING
            lastDiagnostic = inventory.missingFilesSummary
            return Result.failure(WakeValidationException(lastDiagnosticCode, lastDiagnostic))
        }

        val loadedTempHeads = mutableListOf<PhraseHead>()
        var tempMel: WakeTensorModel? = null
        var tempEmb: WakeTensorModel? = null

        return runCatching {
            val melBuf = modelStore.loadMappedBuffer(WakeWordModelStore.MEL_MODEL_FILE).getOrThrow()
            val melSha = WakeCryptoHash.sha256Hex(melBuf)
            val melLoaded = modelLoader(WakeWordModelStore.MEL_MODEL_FILE, melBuf)
            tempMel = melLoaded
            val melMeta = WakeModelValidator.validateAndPrepareMel(melLoaded)

            val embBuf = modelStore.loadMappedBuffer(WakeWordModelStore.EMBEDDING_MODEL_FILE).getOrThrow()
            val embSha = WakeCryptoHash.sha256Hex(embBuf)
            val embLoaded = modelLoader(WakeWordModelStore.EMBEDDING_MODEL_FILE, embBuf)
            tempEmb = embLoaded
            val embMeta = WakeModelValidator.validateAndPrepareEmbedding(embLoaded)

            for (headId in usableHeadIds) {
                val headBuf = modelStore.loadMappedBuffer(headId.fileName).getOrThrow()
                val manifestText = modelStore.loadManifestText(headId.fileName).getOrThrow()
                val manifest = WakeManifestParser.parse(manifestText, headId)
                val headModel = modelLoader(headId.fileName, headBuf)
                try {
                    val headMeta = WakeModelValidator.validateAndPrepareHead(
                        model = headModel,
                        modelBytes = headBuf,
                        manifest = manifest,
                        melBackboneSha256 = melSha,
                        embeddingBackboneSha256 = embSha
                    )
                    loadedTempHeads.add(
                        PhraseHead(
                            id = headId,
                            model = headModel,
                            metadata = headMeta,
                            inputBuffer = allocateDirectFloatBuffer(headMeta.totalInputFloats),
                            outputBuffer = allocateDirectFloatBuffer(1),
                            embeddingArray = FloatArray(headMeta.totalInputFloats)
                        )
                    )
                } catch (e: Exception) {
                    runCatching { headModel.close() }
                    throw e
                }
            }

            melModel = tempMel
            embeddingModel = tempEmb
            tempMel = null
            tempEmb = null

            melMetadata = melMeta
            embeddingMetadata = embMeta
            currentMelInputSamples = WakeWordAudioConstants.CHUNK_SAMPLES
            melFirstInputBuffer = allocateDirectFloatBuffer(WakeWordAudioConstants.CHUNK_SAMPLES)
            melFirstOutputBuffer = allocateDirectFloatBuffer(melMeta.firstChunkFrames * melMeta.melBins)
            melStreamInputBuffer = allocateDirectFloatBuffer(WakeWordAudioConstants.MEL_INPUT_SAMPLES)
            melStreamOutputBuffer = allocateDirectFloatBuffer(melMeta.streamFrames * melMeta.melBins)
            embInputBuffer = allocateDirectFloatBuffer(
                WakeWordAudioConstants.MEL_WINDOW_FRAMES * WakeWordAudioConstants.MEL_BINS
            )
            embOutputBuffer = allocateDirectFloatBuffer(embMeta.embeddingDim)
            embOutputFloats = embMeta.embeddingDim

            heads.addAll(loadedTempHeads)
            loadedTempHeads.clear()
            headWindows.clear()
            heads.forEach { h ->
                headWindows[h.id] = SlidingWindow2D(
                    maxRows = h.metadata.requiredFrames,
                    rowWidth = WakeWordAudioConstants.EMBEDDING_DIM,
                    initFillValue = 0f,
                    startPreFilled = false
                )
            }
            overlapBuffer.reset()
            melWindow.clear()
            reusableScores.clear()
            warmupFramesCollected = 0
            warmupTargetFrames = heads.maxOfOrNull { it.metadata.requiredFrames } ?: 0

            headContracts = heads.associate { it.id to it.metadata.outputContract }
            activeModels = heads.map { it.id }
            unsupportedOperators = emptyList()
            lastDiagnosticCode = WakeDiagnosticCode.OK
            lastDiagnostic = "Validated ${activeModels.size} SIGMOID head(s): " +
                "mel chunk0=${melMeta.firstChunkInputShape.contentToString()}->${melMeta.firstChunkOutputShape.contentToString()}, " +
                "stream=${melMeta.streamInputShape.contentToString()}->${melMeta.streamOutputShape.contentToString()}, " +
                "emb=${embMeta.inputShape.contentToString()}->${embMeta.outputShape.contentToString()}"
            isInitialized = true
            activeModels
        }.onFailure { err ->
            if (err is WakeValidationException) {
                lastDiagnosticCode = err.code
                unsupportedOperators = err.unsupportedOperators
                lastDiagnostic = "${err.code.name}: ${err.message}"
            } else {
                lastDiagnosticCode = WakeDiagnosticCode.UNEXPECTED_ERROR
                unsupportedOperators = emptyList()
                lastDiagnostic = err.localizedMessage ?: err::class.simpleName ?: "Model validation failed"
            }
            runCatching { tempMel?.close() }
            runCatching { tempEmb?.close() }
            loadedTempHeads.forEach { runCatching { it.model.close() } }
            val savedCode = lastDiagnosticCode
            val savedMsg = lastDiagnostic
            val savedOps = unsupportedOperators
            close()
            lastDiagnosticCode = savedCode
            lastDiagnostic = savedMsg
            unsupportedOperators = savedOps
        }
    }

    override fun processFrame(pcm16Frame: ShortArray): Map<WakeModelId, Float> =
        processFrame(pcm16Frame, scoreHeads = true)

    override fun processFrame(pcm16Frame: ShortArray, scoreHeads: Boolean): Map<WakeModelId, Float> {
        val mel = melModel ?: return emptyMap()
        val emb = embeddingModel ?: return emptyMap()
        val embIn = embInputBuffer ?: return emptyMap()
        val embOut = embOutputBuffer ?: return emptyMap()
        if (!isInitialized || heads.isEmpty()) return emptyMap()

        // 1. Exact openWakeWord v0.5.1 streaming window:
        //    - Chunk 0: 1280 unpadded samples -> [1, 1, 5, 32] (5 frames).
        //    - Chunks k >= 1: 1760 samples (480 overlap + 1280 new) -> [1, 1, 8, 32] (8 frames).
        val winLen = overlapBuffer.pushChunk(pcm16Frame, pcm16Frame.size)
        val expectedFrames = WakeWordAudioConstants.expectedMelFrames(winLen)
        if (expectedFrames <= 0) return emptyMap()

        val melIn: FloatBuffer
        val melOut: FloatBuffer
        if (winLen == WakeWordAudioConstants.CHUNK_SAMPLES) {
            melIn = melFirstInputBuffer ?: return emptyMap()
            melOut = melFirstOutputBuffer ?: return emptyMap()
        } else if (winLen == WakeWordAudioConstants.MEL_INPUT_SAMPLES) {
            melIn = melStreamInputBuffer ?: return emptyMap()
            melOut = melStreamOutputBuffer ?: return emptyMap()
        } else {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${WakeWordModelStore.MEL_MODEL_FILE}: unexpected streaming audio length $winLen (expected 1280 or 1760)"
            )
        }

        ensureMelInputSize(mel, winLen, expectedFrames)
        overlapBuffer.copyLastWindowToFloatBuffer(melIn)
        melOut.clear()
        mel.run(melIn, melOut)
        melOut.rewind()

        for (r in 0 until expectedFrames) {
            for (b in 0 until WakeWordAudioConstants.MEL_BINS) {
                val raw = WakeModelValidator.requireFiniteTensor(
                    WakeWordModelStore.MEL_MODEL_FILE,
                    melOut.get(),
                    stage = "mel frame $r bin $b"
                )
                melRowScratch[b] = WakeWordAudioConstants.scaleMelValue(raw)
            }
            melWindow.pushRow(melRowScratch)
        }

        // 2. Google Speech Embedding extraction ([1, 76, 32, 1] -> [1, 1, 1, 96]).
        embIn.clear()
        melWindow.copyInto(embFlatScratch)
        embIn.put(embFlatScratch)
        embIn.rewind()
        embOut.clear()
        emb.run(embIn, embOut)
        embOut.rewind()
        for (i in 0 until embOutputFloats) {
            embRowScratch[i] = WakeModelValidator.requireFiniteTensor(
                WakeWordModelStore.EMBEDDING_MODEL_FILE,
                embOut.get(),
                stage = "embedding[$i]"
            )
        }

        // 3. Always advance every head's chronological embedding history across speech & silence.
        reusableScores.clear()
        var minFilled = Int.MAX_VALUE
        for (head in heads) {
            val window = headWindows[head.id] ?: continue
            window.pushRow(embRowScratch)
            if (window.rowsFilled < minFilled) minFilled = window.rowsFilled
            if (!scoreHeads || !window.isFull) continue

            window.copyInto(head.embeddingArray)
            head.inputBuffer.clear()
            head.inputBuffer.put(head.embeddingArray)
            head.inputBuffer.rewind()
            head.outputBuffer.clear()
            head.model.run(head.inputBuffer, head.outputBuffer)
            head.outputBuffer.rewind()
            val rawScore = head.outputBuffer.get()
            reusableScores[head.id] = WakeModelValidator.validateProbabilityScore(
                modelName = head.metadata.fileName,
                rawValue = rawScore,
                stage = "streaming inference"
            )
        }
        if (minFilled != Int.MAX_VALUE) {
            warmupFramesCollected = minFilled
        }
        return if (reusableScores.isEmpty()) emptyMap() else reusableScores
    }

    private fun ensureMelInputSize(mel: WakeTensorModel, inputSamples: Int, expectedFrames: Int) {
        if (currentMelInputSamples == inputSamples) return
        val targetIn = intArrayOf(1, inputSamples)
        val expectedOut = intArrayOf(1, 1, expectedFrames, WakeWordAudioConstants.MEL_BINS)
        try {
            mel.resizeInput(0, targetIn)
            mel.allocateTensors()
        } catch (e: Exception) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_RESIZE_FAILED,
                "${WakeWordModelStore.MEL_MODEL_FILE}: failed resizing to ${targetIn.contentToString()}: ${e.message}",
                cause = e
            )
        }
        val postIn = mel.getInputTensorSpec(0)
        val postOut = mel.getOutputTensorSpec(0)
        if (!postIn.shape.contentEquals(targetIn) || !postOut.shape.contentEquals(expectedOut)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${WakeWordModelStore.MEL_MODEL_FILE}: shape mismatch after resize to $inputSamples (in=${postIn.shape.contentToString()}, out=${postOut.shape.contentToString()}, expectedOut=${expectedOut.contentToString()})"
            )
        }
        currentMelInputSamples = inputSamples
    }

    override fun resetBuffers() {
        overlapBuffer.reset()
        melWindow.clear()
        headWindows.values.forEach { it.clear() }
        reusableScores.clear()
        warmupFramesCollected = 0
        val mel = melModel
        if (mel != null && isInitialized && currentMelInputSamples != WakeWordAudioConstants.CHUNK_SAMPLES) {
            runCatching {
                ensureMelInputSize(
                    mel,
                    WakeWordAudioConstants.CHUNK_SAMPLES,
                    WakeModelValidator.FIRST_CHUNK_MEL_FRAMES
                )
            }.onFailure { err ->
                lastDiagnosticCode = WakeDiagnosticCode.TENSOR_RESIZE_FAILED
                lastDiagnostic = err.localizedMessage ?: "Failed resetting mel model to [1, 1280]"
            }
        }
    }

    override fun close() {
        isInitialized = false
        activeModels = emptyList()
        runCatching { melModel?.close() }
        runCatching { embeddingModel?.close() }
        melModel = null
        embeddingModel = null
        heads.forEach { runCatching { it.model.close() } }
        heads.clear()
        headWindows.clear()
        reusableScores.clear()
        overlapBuffer.reset()
        melWindow.clear()
        melFirstInputBuffer = null
        melFirstOutputBuffer = null
        melStreamInputBuffer = null
        melStreamOutputBuffer = null
        currentMelInputSamples = 0
        embInputBuffer = null
        embOutputBuffer = null
        melMetadata = null
        embeddingMetadata = null
        headContracts = emptyMap()
        warmupFramesCollected = 0
        warmupTargetFrames = 0
        lastDiagnosticCode = WakeDiagnosticCode.OK
        lastDiagnostic = ""
        unsupportedOperators = emptyList()
    }

    private fun allocateDirectFloatBuffer(count: Int): FloatBuffer {
        return ByteBuffer.allocateDirect(count * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
    }
}
