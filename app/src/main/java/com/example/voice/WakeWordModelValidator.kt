package com.example.voice

import java.nio.ByteBuffer
import java.nio.FloatBuffer
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

/**
 * Tensor element types inspected before running any LiteRT wake-word model.
 */
enum class TensorElementType {
    FLOAT32,
    INT8,
    UINT8,
    INT16,
    INT32,
    INT64,
    OTHER
}

/**
 * Immutable metadata snapshot for a single model input or output tensor.
 */
data class TensorSpec(
    val index: Int,
    val name: String,
    val shape: IntArray,
    val signatureShape: IntArray = shape,
    val dataType: TensorElementType
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TensorSpec) return false
        return index == other.index &&
            name == other.name &&
            shape.contentEquals(other.shape) &&
            signatureShape.contentEquals(other.signatureShape) &&
            dataType == other.dataType
    }

    override fun hashCode(): Int {
        var result = index
        result = 31 * result + name.hashCode()
        result = 31 * result + shape.contentHashCode()
        result = 31 * result + signatureShape.contentHashCode()
        result = 31 * result + dataType.hashCode()
        return result
    }
}

/**
 * Verified activation contract for a binary wake-word classifier head.
 * Only [SIGMOID_GRAPH_AND_MANIFEST_VERIFIED] is accepted; no numerical probe heuristics exist.
 */
enum class ClassifierOutputContract {
    SIGMOID_GRAPH_AND_MANIFEST_VERIFIED
}

data class ValidatedMelMetadata(
    val firstChunkInputShape: IntArray,
    val firstChunkOutputShape: IntArray,
    val firstChunkFrames: Int,
    val streamInputShape: IntArray,
    val streamOutputShape: IntArray,
    val streamFrames: Int,
    val melBins: Int
)

data class ValidatedEmbeddingMetadata(
    val inputShape: IntArray,
    val outputShape: IntArray,
    val embeddingDim: Int
)

data class ValidatedHeadMetadata(
    val fileName: String,
    val inputShape: IntArray,
    val outputShape: IntArray,
    val requiredFrames: Int,
    val totalInputFloats: Int,
    val outputContract: ClassifierOutputContract,
    val outputTensorName: String,
    val terminalOpName: String,
    val resolvedActivationOpName: String,
    val modelSha256: String,
    val calibrationThreshold: Float?
)

/**
 * Thin backend wrapper around LiteRT [Interpreter] so tensor validation, dynamic resizing,
 * buffer ordering, and runtime contract errors can be tested deterministically on the JVM
 * without bundling fake `.tflite` binaries.
 */
interface WakeTensorModel {
    val fileName: String
    val inputTensorCount: Int
    val outputTensorCount: Int
    fun getInputTensorSpec(index: Int): TensorSpec
    fun getOutputTensorSpec(index: Int): TensorSpec
    fun resizeInput(index: Int, dims: IntArray)
    fun allocateTensors()
    fun run(input: FloatBuffer, output: FloatBuffer)
    fun close()
}

/**
 * Production LiteRT [Interpreter] adapter implementing [WakeTensorModel].
 */
class LiteRtTensorModel(
    override val fileName: String,
    buffer: ByteBuffer,
    options: Interpreter.Options
) : WakeTensorModel {

    private val interpreter = Interpreter(buffer, options)

    override val inputTensorCount: Int
        get() = interpreter.inputTensorCount

    override val outputTensorCount: Int
        get() = interpreter.outputTensorCount

    override fun getInputTensorSpec(index: Int): TensorSpec {
        val t = interpreter.getInputTensor(index)
        return TensorSpec(
            index = index,
            name = t.name().orEmpty(),
            shape = t.shape().copyOf(),
            signatureShape = t.shapeSignature().copyOf(),
            dataType = mapDataType(t.dataType())
        )
    }

    override fun getOutputTensorSpec(index: Int): TensorSpec {
        val t = interpreter.getOutputTensor(index)
        return TensorSpec(
            index = index,
            name = t.name().orEmpty(),
            shape = t.shape().copyOf(),
            signatureShape = t.shapeSignature().copyOf(),
            dataType = mapDataType(t.dataType())
        )
    }

    override fun resizeInput(index: Int, dims: IntArray) {
        interpreter.resizeInput(index, dims, /* strict = */ true)
    }

    override fun allocateTensors() {
        interpreter.allocateTensors()
    }

    override fun run(input: FloatBuffer, output: FloatBuffer) {
        interpreter.run(input, output)
    }

    override fun close() {
        interpreter.close()
    }

    private fun mapDataType(type: DataType): TensorElementType = when (type) {
        DataType.FLOAT32 -> TensorElementType.FLOAT32
        DataType.INT8 -> TensorElementType.INT8
        DataType.UINT8 -> TensorElementType.UINT8
        DataType.INT16 -> TensorElementType.INT16
        DataType.INT32 -> TensorElementType.INT32
        DataType.INT64 -> TensorElementType.INT64
        else -> TensorElementType.OTHER
    }
}

/**
 * Strict manifest + FlatBuffer operator-graph + tensor validator for openWakeWord v0.5.1.
 * Does NOT use numerical dry-run probes to infer sigmoid semantics.
 */
object WakeModelValidator {

    const val PROBABILITY_EPSILON = 1e-4f
    const val FIRST_CHUNK_MEL_FRAMES = 5 // ceil(1280 / 160 - 3) = 5

    /**
     * Validates `melspectrogram.tflite` for BOTH upstream openWakeWord v0.5.1 streaming shapes:
     * - Streaming chunks `k >= 1`: `[1, 1760] -> [1, 1, 8, 32]`
     * - First chunk `k == 0`: `[1, 1280] -> [1, 1, 5, 32]`
     *
     * Leaves the interpreter allocated at `[1, 1280]` so chunk 0 runs with zero artificial padding.
     */
    fun validateAndPrepareMel(model: WakeTensorModel): ValidatedMelMetadata {
        requireSingleFloatIo(model)

        val preIn = model.getInputTensorSpec(0)
        if (preIn.shape.size != 2) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${model.fileName}: expected rank-2 input [batch, samples], got ${preIn.shape.contentToString()}"
            )
        }
        val batchSig = preIn.signatureShape.getOrElse(0) { preIn.shape[0] }
        val sampleSig = preIn.signatureShape.getOrElse(1) { preIn.shape[1] }
        if (batchSig != -1 && batchSig != 1) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${model.fileName}: incompatible batch dimension in signature ${preIn.signatureShape.contentToString()} (expected 1 or -1)"
            )
        }
        if (sampleSig != -1) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_RESIZE_FAILED,
                "${model.fileName}: input must be dynamically resizable (-1) to accept both 1280 (first chunk) and 1760 (streaming) samples; signature=${preIn.signatureShape.contentToString()}"
            )
        }

        // 1. Validate streaming chunk shape [1, 1760] -> [1, 1, 8, 32].
        val streamIn = intArrayOf(1, WakeWordAudioConstants.MEL_INPUT_SAMPLES)
        val streamOutExpected = intArrayOf(1, 1, WakeWordAudioConstants.MEL_FRAMES_PER_CHUNK, WakeWordAudioConstants.MEL_BINS)
        val (postStreamIn, postStreamOut) = resizeAndVerifyMel(model, streamIn, streamOutExpected)

        // 2. Validate and leave initialized at first-chunk shape [1, 1280] -> [1, 1, 5, 32].
        val firstIn = intArrayOf(1, WakeWordAudioConstants.CHUNK_SAMPLES)
        val firstOutExpected = intArrayOf(1, 1, FIRST_CHUNK_MEL_FRAMES, WakeWordAudioConstants.MEL_BINS)
        val (postFirstIn, postFirstOut) = resizeAndVerifyMel(model, firstIn, firstOutExpected)

        return ValidatedMelMetadata(
            firstChunkInputShape = postFirstIn.shape.copyOf(),
            firstChunkOutputShape = postFirstOut.shape.copyOf(),
            firstChunkFrames = FIRST_CHUNK_MEL_FRAMES,
            streamInputShape = postStreamIn.shape.copyOf(),
            streamOutputShape = postStreamOut.shape.copyOf(),
            streamFrames = WakeWordAudioConstants.MEL_FRAMES_PER_CHUNK,
            melBins = WakeWordAudioConstants.MEL_BINS
        )
    }

    private fun resizeAndVerifyMel(
        model: WakeTensorModel,
        targetInput: IntArray,
        expectedOutput: IntArray
    ): Pair<TensorSpec, TensorSpec> {
        try {
            model.resizeInput(0, targetInput)
            model.allocateTensors()
        } catch (e: Exception) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_RESIZE_FAILED,
                "${model.fileName}: failed to resize input to ${targetInput.contentToString()} and allocate tensors: ${e.message}",
                cause = e
            )
        }
        val postIn = model.getInputTensorSpec(0)
        val postOut = model.getOutputTensorSpec(0)
        if (postIn.dataType != TensorElementType.FLOAT32 || postOut.dataType != TensorElementType.FLOAT32) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
                "${model.fileName}: post-resize tensors must be FLOAT32, got in=${postIn.dataType}, out=${postOut.dataType}"
            )
        }
        if (!postIn.shape.contentEquals(targetInput)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${model.fileName}: post-resize input shape mismatch; expected ${targetInput.contentToString()}, got ${postIn.shape.contentToString()}"
            )
        }
        if (!postOut.shape.contentEquals(expectedOutput)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${model.fileName}: post-allocation mel output mismatch for input ${targetInput.contentToString()}; expected ${expectedOutput.contentToString()}, got ${postOut.shape.contentToString()}"
            )
        }
        return postIn to postOut
    }

    /**
     * Validates `embedding_model.tflite` against the exact openWakeWord v0.5.1 contract:
     * 1 FLOAT32 input `[1, 76, 32, 1]` -> 1 FLOAT32 output `[1, 1, 1, 96]`.
     */
    fun validateAndPrepareEmbedding(model: WakeTensorModel): ValidatedEmbeddingMetadata {
        requireSingleFloatIo(model)
        model.allocateTensors()

        val inSpec = model.getInputTensorSpec(0)
        val outSpec = model.getOutputTensorSpec(0)
        if (inSpec.dataType != TensorElementType.FLOAT32 || outSpec.dataType != TensorElementType.FLOAT32) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
                "${model.fileName}: expected FLOAT32 I/O tensors, got input=${inSpec.dataType}, output=${outSpec.dataType}"
            )
        }

        val expectedIn = intArrayOf(1, WakeWordAudioConstants.MEL_WINDOW_FRAMES, WakeWordAudioConstants.MEL_BINS, 1)
        val expectedOut = intArrayOf(1, 1, 1, WakeWordAudioConstants.EMBEDDING_DIM)
        if (!inSpec.shape.contentEquals(expectedIn)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${model.fileName}: unexpected embedding input shape; expected ${expectedIn.contentToString()}, got ${inSpec.shape.contentToString()}"
            )
        }
        if (!outSpec.shape.contentEquals(expectedOut)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${model.fileName}: unexpected embedding output shape; expected ${expectedOut.contentToString()}, got ${outSpec.shape.contentToString()}"
            )
        }

        return ValidatedEmbeddingMetadata(
            inputShape = inSpec.shape.copyOf(),
            outputShape = outSpec.shape.copyOf(),
            embeddingDim = WakeWordAudioConstants.EMBEDDING_DIM
        )
    }

    /**
     * Pure FlatBuffer + sidecar manifest acceptance check for a classifier head.
     * Verifies: single subgraph, 1 FLOAT32 input/output, supported binary scalar output shape,
     * zero custom ops, exact manifest shape match, and terminal `LOGISTIC` (sigmoid, opcode 14)
     * operator (walking backward only through pure shape-only pass-through ops).
     */
    fun validateClassifierGraphAndManifest(
        fileName: String,
        manifest: WakeClassifierManifest,
        graph: TfliteGraphInspection
    ): Int {
        if (graph.subgraphCount != 1) {
            throw WakeValidationException(
                WakeDiagnosticCode.GRAPH_SUBGRAPH_AMBIGUOUS,
                "$fileName: expected exactly 1 subgraph, found ${graph.subgraphCount}"
            )
        }
        if (graph.inputCount != 1 || graph.outputCount != 1) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_COUNT_INVALID,
                "$fileName: expected 1 input and 1 output tensor, found ${graph.inputCount}/${graph.outputCount}"
            )
        }
        if (graph.inputType != TensorElementType.FLOAT32 || graph.outputType != TensorElementType.FLOAT32) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
                "$fileName: FlatBuffer tensors must be FLOAT32, got in=${graph.inputType}, out=${graph.outputType}"
            )
        }
        if (graph.customOps.isNotEmpty()) {
            throw WakeValidationException(
                WakeDiagnosticCode.GRAPH_OUTPUT_OP_UNSUPPORTED,
                "$fileName: unsupported custom operator(s) in classifier graph: ${graph.customOps.joinToString()}",
                unsupportedOperators = graph.customOps
            )
        }
        if (graph.isAmbiguous) {
            throw WakeValidationException(
                WakeDiagnosticCode.ACTIVATION_AMBIGUOUS,
                "$fileName: ambiguous classifier output graph (${graph.ambiguityReason})"
            )
        }

        val requiredFrames = validateClassifierShapes(fileName, graph.inputShape, graph.outputShape)

        if (!graph.inputShape.contentEquals(manifest.inputShape)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "$fileName: manifest input_shape ${manifest.inputShape.contentToString()} does not match FlatBuffer ${graph.inputShape.contentToString()}"
            )
        }
        if (!graph.outputShape.contentEquals(manifest.outputShape)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "$fileName: manifest output_shape ${manifest.outputShape.contentToString()} does not match FlatBuffer ${graph.outputShape.contentToString()}"
            )
        }

        // Strict terminal activation verification: ONLY LOGISTIC (sigmoid, opcode 14) is accepted.
        if (manifest.outputActivation != ClassifierActivationDeclaration.SIGMOID) {
            throw WakeValidationException(
                WakeDiagnosticCode.ACTIVATION_UNSUPPORTED,
                "$fileName: manifest output_activation '${manifest.outputActivationRaw}' is unsupported; only SIGMOID is accepted"
            )
        }
        when (graph.resolvedActivationOpCode) {
            TfliteFlatBufferInspector.OP_LOGISTIC -> Unit // Verified sigmoid!
            TfliteFlatBufferInspector.OP_SOFTMAX -> throw WakeValidationException(
                WakeDiagnosticCode.ACTIVATION_UNSUPPORTED,
                "$fileName: classifier graph terminates in SOFTMAX (25); only verified LOGISTIC/SIGMOID (14) is accepted",
                unsupportedOperators = listOf("SOFTMAX")
            )
            else -> throw WakeValidationException(
                WakeDiagnosticCode.GRAPH_OUTPUT_OP_UNSUPPORTED,
                "$fileName: classifier graph resolves to '${graph.resolvedActivationOpName}' (${graph.resolvedActivationOpCode}); expected LOGISTIC/SIGMOID (14)",
                unsupportedOperators = listOf(graph.resolvedActivationOpName)
            )
        }

        return requiredFrames
    }

    /**
     * Full pre-inference classifier acceptance:
     * 1. Verifies classifier SHA-256 and both backbone SHA-256 hashes against manifest.
     * 2. Inspects the `.tflite` FlatBuffer operator graph directly (verifies `LOGISTIC` op).
     * 3. Allocates LiteRT interpreter and confirms runtime tensor metadata matches manifest & graph.
     *
     * Does NOT run numerical dry-run probes to infer sigmoid semantics.
     */
    fun validateAndPrepareHead(
        model: WakeTensorModel,
        modelBytes: ByteBuffer,
        manifest: WakeClassifierManifest,
        melBackboneSha256: String,
        embeddingBackboneSha256: String
    ): ValidatedHeadMetadata {
        val actualModelSha = WakeCryptoHash.sha256Hex(modelBytes)
        if (!manifest.modelSha256.equals(actualModelSha, ignoreCase = true)) {
            throw WakeValidationException(
                WakeDiagnosticCode.HASH_MISMATCH_CLASSIFIER,
                "${model.fileName}: SHA-256 mismatch (manifest ${manifest.modelSha256.take(12)}…, actual ${actualModelSha.take(12)}…)"
            )
        }
        if (!manifest.melBackboneSha256.equals(melBackboneSha256, ignoreCase = true)) {
            throw WakeValidationException(
                WakeDiagnosticCode.HASH_MISMATCH_BACKBONE,
                "${model.fileName}: melspectrogram backbone SHA-256 mismatch"
            )
        }
        if (!manifest.embeddingBackboneSha256.equals(embeddingBackboneSha256, ignoreCase = true)) {
            throw WakeValidationException(
                WakeDiagnosticCode.HASH_MISMATCH_BACKBONE,
                "${model.fileName}: embedding backbone SHA-256 mismatch"
            )
        }

        val graph = TfliteFlatBufferInspector.inspect(modelBytes, model.fileName)
        validateClassifierGraphAndManifest(model.fileName, manifest, graph)

        requireSingleFloatIo(model)
        model.allocateTensors()

        val inSpec = model.getInputTensorSpec(0)
        val outSpec = model.getOutputTensorSpec(0)
        if (inSpec.dataType != TensorElementType.FLOAT32 || outSpec.dataType != TensorElementType.FLOAT32) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
                "${model.fileName}: runtime tensor dtype must be FLOAT32, got in=${inSpec.dataType}, out=${outSpec.dataType}"
            )
        }
        val requiredFrames = validateClassifierShapes(model.fileName, inSpec.shape, outSpec.shape)
        if (!inSpec.shape.contentEquals(manifest.inputShape) || !outSpec.shape.contentEquals(manifest.outputShape)) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "${model.fileName}: runtime tensor shapes (${inSpec.shape.contentToString()} -> ${outSpec.shape.contentToString()}) " +
                    "do not match manifest (${manifest.inputShape.contentToString()} -> ${manifest.outputShape.contentToString()})"
            )
        }

        return ValidatedHeadMetadata(
            fileName = model.fileName,
            inputShape = inSpec.shape.copyOf(),
            outputShape = outSpec.shape.copyOf(),
            requiredFrames = requiredFrames,
            totalInputFloats = productOfPositive(inSpec.shape),
            outputContract = ClassifierOutputContract.SIGMOID_GRAPH_AND_MANIFEST_VERIFIED,
            outputTensorName = outSpec.name,
            terminalOpName = graph.terminalOpName,
            resolvedActivationOpName = graph.resolvedActivationOpName,
            modelSha256 = actualModelSha,
            calibrationThreshold = manifest.calibrationThreshold
        )
    }

    private fun validateClassifierShapes(fileName: String, inShape: IntArray, outShape: IntArray): Int {
        val requiredFrames = when (inShape.size) {
            3 -> {
                if (inShape[0] != 1 || inShape[1] < 1 || inShape[2] != WakeWordAudioConstants.EMBEDDING_DIM) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                        "$fileName: expected classifier input [1, T, ${WakeWordAudioConstants.EMBEDDING_DIM}], got ${inShape.contentToString()}"
                    )
                }
                inShape[1]
            }
            2 -> {
                if (inShape[0] != 1 || inShape[1] < WakeWordAudioConstants.EMBEDDING_DIM || inShape[1] % WakeWordAudioConstants.EMBEDDING_DIM != 0) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                        "$fileName: expected flattened classifier input [1, T*${WakeWordAudioConstants.EMBEDDING_DIM}], got ${inShape.contentToString()}"
                    )
                }
                inShape[1] / WakeWordAudioConstants.EMBEDDING_DIM
            }
            else -> throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "$fileName: unsupported classifier input rank ${inShape.size} (${inShape.contentToString()})"
            )
        }

        val outTotal = productOfPositive(outShape)
        val isScalarBinary = outTotal == 1 && outShape.all { it == 1 } && outShape.size in 1..3
        if (!isScalarBinary) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                "$fileName: expected single binary scalar output ([1], [1, 1], or [1, 1, 1]), got ${outShape.contentToString()}"
            )
        }
        return requiredFrames
    }

    /**
     * Strict runtime probability range guard without silent clamping.
     * Rejects NaN, Infinity, or values outside `[-1e-4, 1.0001]`.
     */
    fun validateProbabilityScore(modelName: String, rawValue: Float, stage: String = "inference"): Float {
        if (!rawValue.isFinite()) {
            throw WakeValidationException(
                WakeDiagnosticCode.RUNTIME_OUTPUT_NON_FINITE,
                "$modelName: non-finite output ($rawValue) during $stage"
            )
        }
        if (rawValue < -PROBABILITY_EPSILON || rawValue > 1f + PROBABILITY_EPSILON) {
            throw WakeValidationException(
                WakeDiagnosticCode.RUNTIME_OUTPUT_OUT_OF_RANGE,
                "$modelName: output $rawValue during $stage is outside calibrated probability range [0, 1] (never silently clamped)"
            )
        }
        return rawValue
    }

    fun requireFiniteTensor(modelName: String, value: Float, stage: String): Float {
        if (!value.isFinite()) {
            throw WakeValidationException(
                WakeDiagnosticCode.RUNTIME_OUTPUT_NON_FINITE,
                "$modelName: non-finite $stage output ($value)"
            )
        }
        return value
    }

    private fun requireSingleFloatIo(model: WakeTensorModel) {
        if (model.inputTensorCount != 1) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_COUNT_INVALID,
                "${model.fileName}: expected exactly 1 input tensor, got ${model.inputTensorCount}"
            )
        }
        if (model.outputTensorCount != 1) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_COUNT_INVALID,
                "${model.fileName}: expected exactly 1 output tensor, got ${model.outputTensorCount}"
            )
        }
        val inSpec = model.getInputTensorSpec(0)
        val outSpec = model.getOutputTensorSpec(0)
        if (inSpec.dataType != TensorElementType.FLOAT32) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
                "${model.fileName}: input tensor '${inSpec.name}' must be FLOAT32, got ${inSpec.dataType}"
            )
        }
        if (outSpec.dataType != TensorElementType.FLOAT32) {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
                "${model.fileName}: output tensor '${outSpec.name}' must be FLOAT32, got ${outSpec.dataType}"
            )
        }
    }

    private fun productOfPositive(shape: IntArray): Int {
        var acc = 1
        for (dim in shape) {
            if (dim <= 0) return -1
            acc *= dim
        }
        return acc
    }
}
