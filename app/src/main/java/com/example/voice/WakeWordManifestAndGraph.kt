package com.example.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Precise, non-secret diagnostic codes for wake-word model acceptance, audio capture,
 * and runtime pipeline safety.
 */
enum class WakeDiagnosticCode {
    OK,
    FILE_MISSING,
    FILE_SIZE_INVALID,
    TFL3_HEADER_INVALID,
    MANIFEST_MISSING,
    MANIFEST_INVALID,
    MANIFEST_SCHEMA_UNSUPPORTED,
    HASH_MISMATCH_CLASSIFIER,
    HASH_MISMATCH_BACKBONE,
    ACTIVATION_UNSUPPORTED,
    ACTIVATION_AMBIGUOUS,
    FLATBUFFER_PARSE_FAILED,
    GRAPH_SUBGRAPH_AMBIGUOUS,
    GRAPH_OUTPUT_OP_UNSUPPORTED,
    TENSOR_COUNT_INVALID,
    TENSOR_DTYPE_INVALID,
    TENSOR_SHAPE_INVALID,
    TENSOR_RESIZE_FAILED,
    RUNTIME_OUTPUT_NON_FINITE,
    RUNTIME_OUTPUT_OUT_OF_RANGE,
    AUDIO_INIT_FAILED,
    MIC_PERMISSION_DENIED,
    MIC_OWNERSHIP_CONFLICT,
    MIC_PREEMPTED,
    UNEXPECTED_ERROR
}

/**
 * Exception carrying an explicit [WakeDiagnosticCode] for deterministic rejection reporting.
 */
class WakeValidationException(
    val code: WakeDiagnosticCode,
    override val message: String,
    val unsupportedOperators: List<String> = emptyList(),
    cause: Throwable? = null
) : IllegalStateException(message, cause)

enum class ClassifierActivationDeclaration {
    SIGMOID,
    RAW_LOGITS,
    SOFTMAX,
    UNSUPPORTED
}

/**
 * Parsed version-1 sidecar manifest (`<model>.manifest.json`) required before any
 * custom wake-word classifier head is accepted for inference.
 */
data class WakeClassifierManifest(
    val schemaVersion: Int,
    val modelId: String,
    val phrase: String,
    val locale: String,
    val modelSha256: String,
    val melBackboneSha256: String,
    val embeddingBackboneSha256: String,
    val inputShape: IntArray,
    val outputShape: IntArray,
    val inputDtype: String,
    val outputDtype: String,
    val outputActivationRaw: String,
    val outputActivation: ClassifierActivationDeclaration,
    val calibrationThreshold: Float? = null
)

data class TfliteGraphInspection(
    val subgraphCount: Int,
    val inputCount: Int,
    val outputCount: Int,
    val inputTensorName: String,
    val outputTensorName: String,
    val inputShape: IntArray,
    val outputShape: IntArray,
    val inputType: TensorElementType,
    val outputType: TensorElementType,
    val terminalOpCode: Int,
    val terminalOpName: String,
    val resolvedActivationOpCode: Int,
    val resolvedActivationOpName: String,
    val allOpNames: List<String>,
    val customOps: List<String>,
    val unsupportedOps: List<String>,
    val isAmbiguous: Boolean,
    val ambiguityReason: String = ""
)

object WakeCryptoHash {
    private val HEX = "0123456789abcdef".toCharArray()

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return toHex(digest)
    }

    fun sha256Hex(buffer: ByteBuffer): String {
        val md = MessageDigest.getInstance("SHA-256")
        val dup = buffer.duplicate()
        val chunk = ByteArray(8192)
        while (dup.hasRemaining()) {
            val len = minOf(chunk.size, dup.remaining())
            dup.get(chunk, 0, len)
            md.update(chunk, 0, len)
        }
        return toHex(md.digest())
    }

    fun isValidSha256Hex(value: String): Boolean {
        if (value.length != 64) return false
        return value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    private fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX[v ushr 4]
            out[i * 2 + 1] = HEX[v and 0x0F]
        }
        return String(out)
    }
}

/**
 * Strict parser for versioned classifier sidecar manifests (`<model>.manifest.json`).
 * Never falls back permissively on missing, malformed, or unsupported declarations.
 */
object WakeManifestParser {
    const val SUPPORTED_SCHEMA_VERSION = 1

    fun manifestFileNameFor(modelFileName: String): String {
        return "${modelFileName.removeSuffix(".tflite")}.manifest.json"
    }

    fun parse(jsonText: String, expectedModelId: WakeModelId): WakeClassifierManifest {
        val obj = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Invalid JSON in ${manifestFileNameFor(expectedModelId.fileName)}: ${e.message}",
                cause = e
            )
        }

        if (!obj.has("schema_version") || obj.isNull("schema_version")) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Manifest missing required 'schema_version' field"
            )
        }
        val schemaVersion = obj.optInt("schema_version", -1)
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_SCHEMA_UNSUPPORTED,
                "Unsupported manifest schema_version=$schemaVersion (expected $SUPPORTED_SCHEMA_VERSION)"
            )
        }

        val modelId = requireNonBlank(obj, "model_id")
        val idMatches = modelId.equals(expectedModelId.name, ignoreCase = true) ||
            modelId.equals(expectedModelId.fileName, ignoreCase = true) ||
            modelId.equals(expectedModelId.fileName.removeSuffix(".tflite"), ignoreCase = true)
        if (!idMatches) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Manifest model_id '$modelId' does not match expected '${expectedModelId.fileName}'"
            )
        }

        val phrase = requireNonBlank(obj, "phrase")
        val locale = requireNonBlank(obj, "locale")
        val modelSha = requireSha256(obj, "model_sha256")
        val melSha = requireSha256(obj, "mel_backbone_sha256")
        val embSha = requireSha256(obj, "embedding_backbone_sha256")
        val inputShape = requireIntArray(obj, "input_shape")
        val outputShape = requireIntArray(obj, "output_shape")
        val inputDtype = requireNonBlank(obj, "input_dtype").uppercase()
        val outputDtype = requireNonBlank(obj, "output_dtype").uppercase()

        if (inputDtype != "FLOAT32" || outputDtype != "FLOAT32") {
            throw WakeValidationException(
                WakeDiagnosticCode.TENSOR_DTYPE_INVALID,
                "Manifest declares unsupported dtypes input=$inputDtype output=$outputDtype (expected FLOAT32/FLOAT32)"
            )
        }

        val activationRaw = requireNonBlank(obj, "output_activation").uppercase()
        val activation = when (activationRaw) {
            "SIGMOID", "LOGISTIC" -> ClassifierActivationDeclaration.SIGMOID
            "RAW_LOGITS", "LOGITS", "LOGIT" -> ClassifierActivationDeclaration.RAW_LOGITS
            "SOFTMAX", "SOFTMAX_BINARY" -> ClassifierActivationDeclaration.SOFTMAX
            else -> ClassifierActivationDeclaration.UNSUPPORTED
        }
        if (activation != ClassifierActivationDeclaration.SIGMOID) {
            throw WakeValidationException(
                WakeDiagnosticCode.ACTIVATION_UNSUPPORTED,
                "Manifest declares output_activation='$activationRaw'; only verified SIGMOID classifiers are accepted"
            )
        }

        val calThreshold = if (obj.has("calibration_threshold") && !obj.isNull("calibration_threshold")) {
            val v = obj.optDouble("calibration_threshold", Double.NaN).toFloat()
            if (!v.isFinite() || v <= 0f || v >= 1f) {
                throw WakeValidationException(
                    WakeDiagnosticCode.MANIFEST_INVALID,
                    "Manifest calibration_threshold=$v must be strictly between 0.0 and 1.0"
                )
            }
            v
        } else {
            null
        }

        return WakeClassifierManifest(
            schemaVersion = schemaVersion,
            modelId = modelId,
            phrase = phrase,
            locale = locale,
            modelSha256 = modelSha.lowercase(),
            melBackboneSha256 = melSha.lowercase(),
            embeddingBackboneSha256 = embSha.lowercase(),
            inputShape = inputShape,
            outputShape = outputShape,
            inputDtype = inputDtype,
            outputDtype = outputDtype,
            outputActivationRaw = activationRaw,
            outputActivation = activation,
            calibrationThreshold = calThreshold
        )
    }

    private fun requireNonBlank(obj: JSONObject, key: String): String {
        if (!obj.has(key) || obj.isNull(key)) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Manifest missing required field '$key'"
            )
        }
        val value = obj.optString(key, "").trim()
        if (value.isEmpty()) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Manifest field '$key' must not be empty"
            )
        }
        return value
    }

    private fun requireSha256(obj: JSONObject, key: String): String {
        val hex = requireNonBlank(obj, key)
        if (!WakeCryptoHash.isValidSha256Hex(hex)) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Manifest field '$key' is not a valid 64-character SHA-256 hex digest"
            )
        }
        return hex
    }

    private fun requireIntArray(obj: JSONObject, key: String): IntArray {
        val arr: JSONArray = obj.optJSONArray(key)
            ?: throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Manifest field '$key' must be a JSON integer array"
            )
        if (arr.length() == 0) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_INVALID,
                "Manifest field '$key' must not be empty"
            )
        }
        return IntArray(arr.length()) { idx ->
            val v = arr.optInt(idx, Int.MIN_VALUE)
            if (v <= 0) {
                throw WakeValidationException(
                    WakeDiagnosticCode.TENSOR_SHAPE_INVALID,
                    "Manifest field '$key' contains non-positive dimension at index $idx"
                )
            }
            v
        }
    }
}

/**
 * Pure-Kotlin bounds-checked TFLite FlatBuffer v3 operator-graph inspector.
 *
 * Inspects actual `OperatorCode`, `SubGraph`, `Tensor`, and `Operator` tables without loading
 * native libraries so unsupported activations (RAW_LOGITS/FULLY_CONNECTED, SOFTMAX), custom ops,
 * multi-subgraph ambiguity, or corrupt graphs are rejected deterministically before inference.
 */
object TfliteFlatBufferInspector {
    // Official TFLite BuiltinOperator numeric codes (schema_v3.fbs).
    const val OP_ADD = 0
    const val OP_CONV_2D = 3
    const val OP_FULLY_CONNECTED = 9
    const val OP_LOGISTIC = 14 // Sigmoid
    const val OP_RESHAPE = 22
    const val OP_SOFTMAX = 25
    const val OP_CUSTOM = 32
    const val OP_SQUEEZE = 43
    const val OP_EXPAND_DIMS = 70
    const val OP_DEQUANTIZE = 6
    const val OP_QUANTIZE = 114

    private val SHAPE_PASSTHROUGH_OPS = setOf(OP_RESHAPE, OP_SQUEEZE, OP_EXPAND_DIMS)

    // Official TFLite TensorType numeric codes.
    private const val TENSOR_FLOAT32 = 0
    private const val TENSOR_INT32 = 2
    private const val TENSOR_UINT8 = 3
    private const val TENSOR_INT64 = 4
    private const val TENSOR_INT16 = 7
    private const val TENSOR_INT8 = 9

    private const val MAX_SHAPE_WALK_DEPTH = 6

    fun opName(code: Int): String = when (code) {
        OP_ADD -> "ADD"
        1 -> "AVERAGE_POOL_2D"
        2 -> "CONCATENATION"
        OP_CONV_2D -> "CONV_2D"
        4 -> "DEPTHWISE_CONV_2D"
        OP_DEQUANTIZE -> "DEQUANTIZE"
        OP_FULLY_CONNECTED -> "FULLY_CONNECTED"
        OP_LOGISTIC -> "LOGISTIC"
        17 -> "MAX_POOL_2D"
        18 -> "MUL"
        19 -> "RELU"
        21 -> "RELU6"
        OP_RESHAPE -> "RESHAPE"
        OP_SOFTMAX -> "SOFTMAX"
        28 -> "TANH"
        OP_CUSTOM -> "CUSTOM"
        OP_SQUEEZE -> "SQUEEZE"
        55 -> "MEAN"
        OP_EXPAND_DIMS -> "EXPAND_DIMS"
        OP_QUANTIZE -> "QUANTIZE"
        else -> "BUILTIN_$code"
    }

    fun inspect(rawBuffer: ByteBuffer, fileName: String): TfliteGraphInspection {
        val buf = rawBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 16) {
            throw WakeValidationException(
                WakeDiagnosticCode.TFL3_HEADER_INVALID,
                "$fileName: buffer too small (${buf.remaining()} bytes) to be a valid TFLite FlatBuffer"
            )
        }
        val base = buf.position()
        val magicOk = buf.get(base + 4).toInt().toChar() == 'T' &&
            buf.get(base + 5).toInt().toChar() == 'F' &&
            buf.get(base + 6).toInt().toChar() == 'L' &&
            buf.get(base + 7).toInt().toChar() == '3'
        if (!magicOk) {
            throw WakeValidationException(
                WakeDiagnosticCode.TFL3_HEADER_INVALID,
                "$fileName: missing FlatBuffer 'TFL3' identifier at bytes 4..7"
            )
        }

        // Convert to a 0-based slice so offsets are validated cleanly.
        val bytes = ByteArray(buf.remaining())
        buf.get(bytes)
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        return try {
            val root = readInt(fb, 0)
            checkOffset(fb, root, 4)

            // Model table: field 1 = operator_codes, field 2 = subgraphs.
            val opCodesVec = fieldTableVectorOffset(fb, root, 1)
            val subgraphsVec = fieldTableVectorOffset(fb, root, 2)

            val opCodes = mutableListOf<Pair<Int, String>>()
            if (opCodesVec != 0) {
                val nCodes = readVectorLen(fb, opCodesVec)
                for (i in 0 until nCodes) {
                    val codeTbl = readIndirectTable(fb, opCodesVec, i)
                    val depCode = fieldByte(fb, codeTbl, 0, 0).toInt()
                    val extCode = fieldInt(fb, codeTbl, 3, 0)
                    val code = if (depCode == 127 || (depCode == 0 && extCode != 0)) extCode else depCode
                    val customCode = if (code == OP_CUSTOM) fieldString(fb, codeTbl, 2) else ""
                    val label = if (code == OP_CUSTOM && customCode.isNotEmpty()) "CUSTOM:$customCode" else opName(code)
                    opCodes.add(code to label)
                }
            }

            if (subgraphsVec == 0) {
                throw WakeValidationException(
                    WakeDiagnosticCode.GRAPH_SUBGRAPH_AMBIGUOUS,
                    "$fileName: FlatBuffer contains zero subgraphs"
                )
            }
            val subgraphCount = readVectorLen(fb, subgraphsVec)
            if (subgraphCount != 1) {
                throw WakeValidationException(
                    WakeDiagnosticCode.GRAPH_SUBGRAPH_AMBIGUOUS,
                    "$fileName: expected exactly 1 subgraph, found $subgraphCount"
                )
            }

            val sgTbl = readIndirectTable(fb, subgraphsVec, 0)
            val tensorsVec = fieldTableVectorOffset(fb, sgTbl, 0)
            val inputsVec = fieldTableVectorOffset(fb, sgTbl, 1)
            val outputsVec = fieldTableVectorOffset(fb, sgTbl, 2)
            val opsVec = fieldTableVectorOffset(fb, sgTbl, 3)

            if (tensorsVec == 0 || inputsVec == 0 || outputsVec == 0 || opsVec == 0) {
                throw WakeValidationException(
                    WakeDiagnosticCode.FLATBUFFER_PARSE_FAILED,
                    "$fileName: subgraph is missing required tensors/inputs/outputs/operators vectors"
                )
            }

            val tensorCount = readVectorLen(fb, tensorsVec)
            val inputCount = readVectorLen(fb, inputsVec)
            val outputCount = readVectorLen(fb, outputsVec)
            if (inputCount != 1) {
                throw WakeValidationException(
                    WakeDiagnosticCode.TENSOR_COUNT_INVALID,
                    "$fileName: expected exactly 1 subgraph input tensor, found $inputCount"
                )
            }
            if (outputCount != 1) {
                throw WakeValidationException(
                    WakeDiagnosticCode.TENSOR_COUNT_INVALID,
                    "$fileName: expected exactly 1 subgraph output tensor, found $outputCount"
                )
            }

            val inTensorIdx = readVectorInt(fb, inputsVec, 0)
            val outTensorIdx = readVectorInt(fb, outputsVec, 0)
            if (inTensorIdx !in 0 until tensorCount || outTensorIdx !in 0 until tensorCount) {
                throw WakeValidationException(
                    WakeDiagnosticCode.FLATBUFFER_PARSE_FAILED,
                    "$fileName: subgraph input/output tensor index out of bounds"
                )
            }

            val inTensorTbl = readIndirectTable(fb, tensorsVec, inTensorIdx)
            val outTensorTbl = readIndirectTable(fb, tensorsVec, outTensorIdx)

            val inShape = readShapeArray(fb, inTensorTbl)
            val outShape = readShapeArray(fb, outTensorTbl)
            val inType = mapTensorType(fieldByte(fb, inTensorTbl, 1, 0).toInt())
            val outType = mapTensorType(fieldByte(fb, outTensorTbl, 1, 0).toInt())
            val inName = fieldString(fb, inTensorTbl, 3)
            val outName = fieldString(fb, outTensorTbl, 3)

            data class ParsedOp(val opCode: Int, val label: String, val inputs: IntArray, val outputs: IntArray)

            val opsCount = readVectorLen(fb, opsVec)
            val ops = ArrayList<ParsedOp>(opsCount)
            val allOpNames = mutableListOf<String>()
            val customOps = mutableListOf<String>()
            val producersByTensor = mutableMapOf<Int, MutableList<ParsedOp>>()

            for (i in 0 until opsCount) {
                val opTbl = readIndirectTable(fb, opsVec, i)
                val opIdx = fieldInt(fb, opTbl, 0, 0)
                if (opIdx !in opCodes.indices) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.FLATBUFFER_PARSE_FAILED,
                        "$fileName: operator[$i] references invalid opcode index $opIdx"
                    )
                }
                val (code, label) = opCodes[opIdx]
                allOpNames.add(label)
                if (code == OP_CUSTOM) customOps.add(label)
                val opInputs = readIntVectorField(fb, opTbl, 1)
                val opOutputs = readIntVectorField(fb, opTbl, 2)
                val parsed = ParsedOp(code, label, opInputs, opOutputs)
                ops.add(parsed)
                for (outT in opOutputs) {
                    producersByTensor.getOrPut(outT) { mutableListOf() }.add(parsed)
                }
            }

            val terminalProducers = producersByTensor[outTensorIdx].orEmpty()
            if (terminalProducers.isEmpty()) {
                return TfliteGraphInspection(
                    subgraphCount, inputCount, outputCount, inName, outName,
                    inShape, outShape, inType, outType,
                    terminalOpCode = -1, terminalOpName = "NONE",
                    resolvedActivationOpCode = -1, resolvedActivationOpName = "NONE",
                    allOpNames = allOpNames, customOps = customOps,
                    unsupportedOps = customOps,
                    isAmbiguous = true,
                    ambiguityReason = "Output tensor '$outName' (index $outTensorIdx) has no producing operator"
                )
            }
            if (terminalProducers.size > 1) {
                return TfliteGraphInspection(
                    subgraphCount, inputCount, outputCount, inName, outName,
                    inShape, outShape, inType, outType,
                    terminalOpCode = -1, terminalOpName = "MULTIPLE",
                    resolvedActivationOpCode = -1, resolvedActivationOpName = "MULTIPLE",
                    allOpNames = allOpNames, customOps = customOps,
                    unsupportedOps = customOps,
                    isAmbiguous = true,
                    ambiguityReason = "Output tensor '$outName' has ${terminalProducers.size} producing operators"
                )
            }

            val terminalOp = terminalProducers[0]
            var currentOp = terminalOp
            var depth = 0
            var ambiguous = false
            var ambiguityReason = ""
            while (currentOp.opCode in SHAPE_PASSTHROUGH_OPS && depth < MAX_SHAPE_WALK_DEPTH) {
                if (currentOp.inputs.isEmpty()) {
                    ambiguous = true
                    ambiguityReason = "Pass-through op ${currentOp.label} has no input tensor"
                    break
                }
                val upstreamProducers = producersByTensor[currentOp.inputs[0]].orEmpty()
                if (upstreamProducers.size != 1) {
                    ambiguous = true
                    ambiguityReason = "Pass-through op ${currentOp.label} has ${upstreamProducers.size} upstream producers"
                    break
                }
                currentOp = upstreamProducers[0]
                depth++
            }
            if (depth >= MAX_SHAPE_WALK_DEPTH && currentOp.opCode in SHAPE_PASSTHROUGH_OPS) {
                ambiguous = true
                ambiguityReason = "Exceeded max shape pass-through walk depth ($MAX_SHAPE_WALK_DEPTH)"
            }

            val unsupportedOps = customOps.toMutableList()
            if (currentOp.opCode != OP_LOGISTIC && currentOp.opCode != OP_CUSTOM) {
                // Keep caller free to decide whether non-LOGISTIC is allowed (backbones vs classifier heads).
            }

            TfliteGraphInspection(
                subgraphCount = subgraphCount,
                inputCount = inputCount,
                outputCount = outputCount,
                inputTensorName = inName,
                outputTensorName = outName,
                inputShape = inShape,
                outputShape = outShape,
                inputType = inType,
                outputType = outType,
                terminalOpCode = terminalOp.opCode,
                terminalOpName = terminalOp.label,
                resolvedActivationOpCode = currentOp.opCode,
                resolvedActivationOpName = currentOp.label,
                allOpNames = allOpNames,
                customOps = customOps,
                unsupportedOps = unsupportedOps,
                isAmbiguous = ambiguous,
                ambiguityReason = ambiguityReason
            )
        } catch (e: WakeValidationException) {
            throw e
        } catch (e: Exception) {
            throw WakeValidationException(
                WakeDiagnosticCode.FLATBUFFER_PARSE_FAILED,
                "$fileName: malformed TFLite FlatBuffer structure (${e.message})",
                cause = e
            )
        }
    }

    /**
     * Minimal FlatBuffer v3 builder strictly for JVM unit tests (NOT used at runtime for inference).
     * Creates a valid binary FlatBuffer with chosen opcodes, tensor shapes/types, and output chain.
     */
    internal fun buildTestFlatBuffer(
        inputShape: IntArray,
        outputShape: IntArray,
        inputType: Int = TENSOR_FLOAT32,
        outputType: Int = TENSOR_FLOAT32,
        terminalOpCodes: IntArray = intArrayOf(OP_LOGISTIC),
        subgraphCount: Int = 1,
        customCode: String? = null,
        inputCount: Int = 1,
        outputCount: Int = 1,
        useExtendedBuiltinCode: Boolean = false
    ): ByteBuffer {
        val bb = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        var cursor = 16 // Reserve root offset + 'TFL3' magic + padding

        fun align4() {
            while (cursor % 4 != 0) cursor++
        }

        fun writeString(s: String): Int {
            align4()
            val pos = cursor
            val b = s.toByteArray(Charsets.UTF_8)
            bb.putInt(cursor, b.size)
            cursor += 4
            bb.position(cursor)
            bb.put(b)
            cursor += b.size
            bb.put(cursor, 0)
            cursor++
            align4()
            return pos
        }

        fun writeIntVector(values: IntArray): Int {
            align4()
            val pos = cursor
            bb.putInt(cursor, values.size)
            cursor += 4
            for (v in values) {
                bb.putInt(cursor, v)
                cursor += 4
            }
            return pos
        }

        fun writeOffsetVector(offsets: IntArray): Int {
            align4()
            val pos = cursor
            bb.putInt(cursor, offsets.size)
            cursor += 4
            for (off in offsets) {
                val rel = off - cursor
                bb.putInt(cursor, rel)
                cursor += 4
            }
            return pos
        }

        // Helper to write a FlatBuffer table given field specs: (fieldIdx, typeSize, writer).
        // Stores slot offsets in ascending order with a simple 4-byte-aligned body.
        fun writeTable(numSlots: Int, populate: (vtableStart: Int, tableStart: Int) -> Unit): Int {
            align4()
            val vtableLen = 4 + numSlots * 2
            val vtableStart = cursor
            bb.putShort(vtableStart, vtableLen.toShort())
            cursor += vtableLen
            align4()
            val tableStart = cursor
            bb.putInt(tableStart, tableStart - vtableStart) // soffset to vtable
            cursor += 4
            populate(vtableStart, tableStart)
            align4()
            bb.putShort(vtableStart + 2, (cursor - tableStart).toShort())
            return tableStart
        }

        fun putSlot(vtableStart: Int, tableStart: Int, fieldIdx: Int, fieldPos: Int) {
            bb.putShort(vtableStart + 4 + fieldIdx * 2, (fieldPos - tableStart).toShort())
        }

        val customStrOff = if (customCode != null) writeString(customCode) else 0
        val opCodeTables = IntArray(terminalOpCodes.size) { i ->
            val code = terminalOpCodes[i]
            writeTable(4) { vt, tb ->
                val f0 = cursor
                bb.put(f0, if (useExtendedBuiltinCode) 127.toByte() else code.toByte())
                cursor += 4
                putSlot(vt, tb, 0, f0)
                if (code == OP_CUSTOM && customStrOff != 0) {
                    val f2 = cursor
                    bb.putInt(f2, customStrOff - f2)
                    cursor += 4
                    putSlot(vt, tb, 2, f2)
                }
                if (useExtendedBuiltinCode) {
                    val f3 = cursor
                    bb.putInt(f3, code)
                    cursor += 4
                    putSlot(vt, tb, 3, f3)
                }
            }
        }
        val opCodesVecOff = writeOffsetVector(opCodeTables)

        // Build chain of tensors: 0 = input, 1..k = intermediates/output.
        val totalTensors = maxOf(2, terminalOpCodes.size + 1, inputCount + outputCount)
        val inNameOff = writeString("input:0")
        val outNameOff = writeString("output:0")
        val inShapeOff = writeIntVector(inputShape)
        val outShapeOff = writeIntVector(outputShape)

        val tensorTables = IntArray(totalTensors) { idx ->
            val isInput = idx == 0
            val shpOff = if (isInput) inShapeOff else outShapeOff
            val tType = if (isInput) inputType else outputType
            val nOff = if (isInput) inNameOff else outNameOff
            writeTable(4) { vt, tb ->
                val f0 = cursor; bb.putInt(f0, shpOff - f0); cursor += 4; putSlot(vt, tb, 0, f0)
                val f1 = cursor; bb.put(f1, tType.toByte()); cursor += 4; putSlot(vt, tb, 1, f1)
                val f3 = cursor; bb.putInt(f3, nOff - f3); cursor += 4; putSlot(vt, tb, 3, f3)
            }
        }
        val tensorsVecOff = writeOffsetVector(tensorTables)

        val inIdxVec = writeIntVector(IntArray(inputCount) { it })
        val outIdxVec = writeIntVector(IntArray(outputCount) { if (it == 0) terminalOpCodes.size else it })

        val opTables = IntArray(terminalOpCodes.size) { i ->
            val oiVec = writeIntVector(intArrayOf(i))
            val ooVec = writeIntVector(intArrayOf(i + 1))
            writeTable(3) { vt, tb ->
                val f0 = cursor; bb.putInt(f0, i); cursor += 4; putSlot(vt, tb, 0, f0)
                val f1 = cursor; bb.putInt(f1, oiVec - f1); cursor += 4; putSlot(vt, tb, 1, f1)
                val f2 = cursor; bb.putInt(f2, ooVec - f2); cursor += 4; putSlot(vt, tb, 2, f2)
            }
        }
        val opsVecOff = writeOffsetVector(opTables)

        val sgTables = IntArray(subgraphCount) {
            writeTable(4) { vt, tb ->
                val f0 = cursor; bb.putInt(f0, tensorsVecOff - f0); cursor += 4; putSlot(vt, tb, 0, f0)
                val f1 = cursor; bb.putInt(f1, inIdxVec - f1); cursor += 4; putSlot(vt, tb, 1, f1)
                val f2 = cursor; bb.putInt(f2, outIdxVec - f2); cursor += 4; putSlot(vt, tb, 2, f2)
                val f3 = cursor; bb.putInt(f3, opsVecOff - f3); cursor += 4; putSlot(vt, tb, 3, f3)
            }
        }
        val subgraphsVecOff = writeOffsetVector(sgTables)

        val modelTable = writeTable(3) { vt, tb ->
            val f1 = cursor; bb.putInt(f1, opCodesVecOff - f1); cursor += 4; putSlot(vt, tb, 1, f1)
            val f2 = cursor; bb.putInt(f2, subgraphsVecOff - f2); cursor += 4; putSlot(vt, tb, 2, f2)
        }

        bb.putInt(0, modelTable)
        bb.put(4, 'T'.code.toByte())
        bb.put(5, 'F'.code.toByte())
        bb.put(6, 'L'.code.toByte())
        bb.put(7, '3'.code.toByte())
        bb.position(0)
        bb.limit(cursor)
        return bb.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun readShapeArray(fb: ByteBuffer, tensorTbl: Int): IntArray {
        val vecOff = fieldTableVectorOffset(fb, tensorTbl, 0)
        if (vecOff == 0) return IntArray(0)
        val len = readVectorLen(fb, vecOff)
        return IntArray(len) { readVectorInt(fb, vecOff, it) }
    }

    private fun readIntVectorField(fb: ByteBuffer, tbl: Int, fieldIdx: Int): IntArray {
        val vecOff = fieldTableVectorOffset(fb, tbl, fieldIdx)
        if (vecOff == 0) return IntArray(0)
        val len = readVectorLen(fb, vecOff)
        return IntArray(len) { readVectorInt(fb, vecOff, it) }
    }

    private fun mapTensorType(raw: Int): TensorElementType = when (raw) {
        TENSOR_FLOAT32 -> TensorElementType.FLOAT32
        TENSOR_INT8 -> TensorElementType.INT8
        TENSOR_UINT8 -> TensorElementType.UINT8
        TENSOR_INT16 -> TensorElementType.INT16
        TENSOR_INT32 -> TensorElementType.INT32
        TENSOR_INT64 -> TensorElementType.INT64
        else -> TensorElementType.OTHER
    }

    private fun checkOffset(fb: ByteBuffer, pos: Int, size: Int) {
        require(pos >= 0 && size >= 0 && pos + size <= fb.limit()) {
            "FlatBuffer offset out of bounds (pos=$pos, size=$size, limit=${fb.limit()})"
        }
    }

    private fun readInt(fb: ByteBuffer, pos: Int): Int {
        checkOffset(fb, pos, 4)
        return fb.getInt(pos)
    }

    private fun readShort(fb: ByteBuffer, pos: Int): Int {
        checkOffset(fb, pos, 2)
        return fb.getShort(pos).toInt() and 0xFFFF
    }

    private fun fieldOffset(fb: ByteBuffer, tablePos: Int, fieldIdx: Int): Int {
        val vtableRel = readInt(fb, tablePos)
        val vtablePos = tablePos - vtableRel
        checkOffset(fb, vtablePos, 4)
        val vtableLen = readShort(fb, vtablePos)
        val slotPos = vtablePos + 4 + fieldIdx * 2
        if (slotPos + 2 > vtablePos + vtableLen) return 0
        val rel = readShort(fb, slotPos)
        return if (rel == 0) 0 else tablePos + rel
    }

    private fun fieldByte(fb: ByteBuffer, tablePos: Int, fieldIdx: Int, default: Byte): Byte {
        val p = fieldOffset(fb, tablePos, fieldIdx)
        if (p == 0) return default
        checkOffset(fb, p, 1)
        return fb.get(p)
    }

    private fun fieldInt(fb: ByteBuffer, tablePos: Int, fieldIdx: Int, default: Int): Int {
        val p = fieldOffset(fb, tablePos, fieldIdx)
        return if (p == 0) default else readInt(fb, p)
    }

    private fun fieldTableVectorOffset(fb: ByteBuffer, tablePos: Int, fieldIdx: Int): Int {
        val p = fieldOffset(fb, tablePos, fieldIdx)
        if (p == 0) return 0
        val target = p + readInt(fb, p)
        checkOffset(fb, target, 4)
        return target
    }

    private fun fieldString(fb: ByteBuffer, tablePos: Int, fieldIdx: Int): String {
        val p = fieldOffset(fb, tablePos, fieldIdx)
        if (p == 0) return ""
        val strPos = p + readInt(fb, p)
        val len = readInt(fb, strPos)
        checkOffset(fb, strPos + 4, len)
        val b = ByteArray(len)
        for (i in 0 until len) b[i] = fb.get(strPos + 4 + i)
        return String(b, Charsets.UTF_8)
    }

    private fun readVectorLen(fb: ByteBuffer, vecPos: Int): Int = readInt(fb, vecPos).also {
        require(it in 0..100_000) { "Invalid FlatBuffer vector length: $it" }
    }

    private fun readVectorInt(fb: ByteBuffer, vecPos: Int, index: Int): Int {
        val p = vecPos + 4 + index * 4
        return readInt(fb, p)
    }

    private fun readIndirectTable(fb: ByteBuffer, vecPos: Int, index: Int): Int {
        val elemPos = vecPos + 4 + index * 4
        val rel = readInt(fb, elemPos)
        val tbl = elemPos + rel
        checkOffset(fb, tbl, 4)
        return tbl
    }
}
