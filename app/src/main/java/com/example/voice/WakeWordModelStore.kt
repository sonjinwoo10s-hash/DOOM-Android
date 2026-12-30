package com.example.voice

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Discovers, hashes, validates, and memory-maps local LiteRT (.tflite) wake-word assets from:
 * 1. App-private validated directory: `filesDir/wakeword/` (allows local user import of model data)
 * 2. Bundled APK assets: `assets/wakeword/`
 *
 * Security & honesty rules:
 * - Never downloads models or executable code at runtime.
 * - Rejects empty, oversized, or invalid-header files (expects FlatBuffer 'TFL3' identifier at bytes 4..7).
 * - Requires a valid version-1 sidecar manifest (`<head>.manifest.json`), matching SHA-256 hashes
 *   (classifier + both backbones), and a FlatBuffer graph verified to end in `LOGISTIC` (sigmoid)
 *   before reporting any classifier head as usable.
 * - Reports explicit [WakeDiagnosticCode] values instead of silently falling back.
 */
class WakeWordModelStore(private val context: Context) {

    val privateModelDir: File
        get() = File(context.filesDir, MODEL_DIR_NAME)

    fun inspect(config: WakeWordConfig): WakeModelInventory {
        val mel = inspectBackbone(MEL_MODEL_FILE, "Melspectrogram Backbone")
        val emb = inspectBackbone(EMBEDDING_MODEL_FILE, "Speech Embedding Backbone")
        val en = inspectClassifierHead(
            modelId = WakeModelId.ENGLISH_DOOM,
            displayName = "English \"${WakeModelId.ENGLISH_DOOM.displayPhrase}\" Head",
            melSha256 = mel.sha256.takeIf { mel.usable },
            embSha256 = emb.sha256.takeIf { emb.usable }
        )
        val ar = inspectClassifierHead(
            modelId = WakeModelId.ARABIC_YA_DOOM,
            displayName = "Arabic \"${WakeModelId.ARABIC_YA_DOOM.displayPhrase}\" Head",
            melSha256 = mel.sha256.takeIf { mel.usable },
            embSha256 = emb.sha256.takeIf { emb.usable }
        )
        return WakeModelInventory(
            melSpectrogram = mel,
            embeddingModel = emb,
            englishDoom = en,
            arabicYaDoom = ar
        )
    }

    /** Loads raw read-only bytes for `<head>.manifest.json` from private storage first, then assets. */
    fun loadManifestText(modelFileName: String): Result<String> = runCatching {
        val manifestName = WakeManifestParser.manifestFileNameFor(modelFileName)
        val privateFile = File(privateModelDir, manifestName)
        if (privateFile.exists() && privateFile.isFile) {
            if (privateFile.length() !in 2L..MAX_MANIFEST_BYTES) {
                throw WakeValidationException(
                    WakeDiagnosticCode.MANIFEST_INVALID,
                    "Invalid manifest size for $manifestName (${privateFile.length()} bytes)"
                )
            }
            return@runCatching privateFile.readText(Charsets.UTF_8)
        }
        val assetPath = "$MODEL_DIR_NAME/$manifestName"
        try {
            context.assets.open(assetPath).use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size.toLong() !in 2L..MAX_MANIFEST_BYTES) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.MANIFEST_INVALID,
                        "Invalid manifest asset size for $manifestName (${bytes.size} bytes)"
                    )
                }
                String(bytes, Charsets.UTF_8)
            }
        } catch (e: WakeValidationException) {
            throw e
        } catch (e: Exception) {
            throw WakeValidationException(
                WakeDiagnosticCode.MANIFEST_MISSING,
                "Missing required sidecar manifest $manifestName",
                cause = e
            )
        }
    }

    fun loadMappedBuffer(fileName: String): Result<ByteBuffer> = runCatching {
        val privateFile = File(privateModelDir, fileName)
        if (privateFile.exists() && privateFile.isFile) {
            val len = privateFile.length()
            if (len !in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                throw WakeValidationException(
                    WakeDiagnosticCode.FILE_SIZE_INVALID,
                    "Invalid model size for $fileName ($len bytes)"
                )
            }
            FileInputStream(privateFile).use { fis ->
                val mapped = fis.channel.map(FileChannel.MapMode.READ_ONLY, 0, len)
                if (!hasTfliteMagic(mapped)) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.TFL3_HEADER_INVALID,
                        "File $fileName is not a valid TFLite/LiteRT FlatBuffer (missing TFL3 header)."
                    )
                }
                mapped.rewind()
                return@runCatching mapped
            }
        }

        val assetPath = "$MODEL_DIR_NAME/$fileName"
        val assetExists = runCatching { context.assets.open(assetPath).close(); true }.getOrDefault(false)
        if (!assetExists) {
            throw WakeValidationException(
                WakeDiagnosticCode.FILE_MISSING,
                "Model file $fileName not found in files/$MODEL_DIR_NAME/ or assets/$MODEL_DIR_NAME/"
            )
        }

        val assetBytes = runCatching {
            context.assets.openFd(assetPath).use { afd ->
                if (afd.declaredLength !in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.FILE_SIZE_INVALID,
                        "Invalid asset model size for $fileName (${afd.declaredLength} bytes)"
                    )
                }
                FileInputStream(afd.fileDescriptor).use { fis ->
                    val mapped = fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                    if (!hasTfliteMagic(mapped)) {
                        throw WakeValidationException(
                            WakeDiagnosticCode.TFL3_HEADER_INVALID,
                            "Asset $fileName missing TFL3 header."
                        )
                    }
                    mapped.rewind()
                    mapped
                }
            }
        }.getOrElse { firstErr ->
            if (firstErr is WakeValidationException) throw firstErr
            // Compressed asset fallback (reads into direct ByteBuffer).
            context.assets.open(assetPath).use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size.toLong() !in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.FILE_SIZE_INVALID,
                        "Invalid compressed asset size for $fileName (${bytes.size} bytes)"
                    )
                }
                val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
                direct.put(bytes)
                direct.rewind()
                if (!hasTfliteMagic(direct)) {
                    throw WakeValidationException(
                        WakeDiagnosticCode.TFL3_HEADER_INVALID,
                        "Asset $fileName missing TFL3 header."
                    )
                }
                direct.rewind()
                direct
            }
        }
        assetBytes
    }

    /** Returns the source location (`PRIVATE_STORAGE`, `ASSETS`, or `NONE`) without altering state. */
    fun locateSource(fileName: String): WakeModelSource {
        val privateFile = File(privateModelDir, fileName)
        if (privateFile.exists() && privateFile.isFile) return WakeModelSource.PRIVATE_STORAGE
        val existsInAssets = runCatching {
            context.assets.open("$MODEL_DIR_NAME/$fileName").close()
            true
        }.getOrDefault(false)
        return if (existsInAssets) WakeModelSource.ASSETS else WakeModelSource.NONE
    }

    private fun inspectBackbone(fileName: String, displayName: String): WakeModelAvailability {
        val source = locateSource(fileName)
        if (source == WakeModelSource.NONE) {
            return WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = false,
                valid = false,
                source = WakeModelSource.NONE,
                sizeBytes = 0L,
                detail = "Not installed (place in assets/$MODEL_DIR_NAME/ or files/$MODEL_DIR_NAME/)",
                diagnosticCode = WakeDiagnosticCode.FILE_MISSING
            )
        }
        return try {
            val buf = loadMappedBuffer(fileName).getOrThrow()
            val size = buf.remaining().toLong()
            val sha = WakeCryptoHash.sha256Hex(buf)
            WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = true,
                valid = true,
                source = source,
                sizeBytes = size,
                detail = "TFL3 validated (sha256:${sha.take(10)}…)",
                diagnosticCode = WakeDiagnosticCode.OK,
                sha256 = sha
            )
        } catch (e: WakeValidationException) {
            WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = true,
                valid = false,
                source = source,
                detail = e.message,
                diagnosticCode = e.code
            )
        } catch (e: Exception) {
            WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = true,
                valid = false,
                source = source,
                detail = e.localizedMessage ?: "Validation error",
                diagnosticCode = WakeDiagnosticCode.UNEXPECTED_ERROR
            )
        }
    }

    private fun inspectClassifierHead(
        modelId: WakeModelId,
        displayName: String,
        melSha256: String?,
        embSha256: String?
    ): WakeModelAvailability {
        val fileName = modelId.fileName
        val source = locateSource(fileName)
        if (source == WakeModelSource.NONE) {
            return WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = false,
                valid = false,
                source = WakeModelSource.NONE,
                detail = "Not installed (requires $fileName + ${WakeManifestParser.manifestFileNameFor(fileName)})",
                diagnosticCode = WakeDiagnosticCode.FILE_MISSING
            )
        }

        var manifestPresent = false
        var manifestValid = false
        var modelSha = ""
        var modelSize = 0L

        return try {
            val buf = loadMappedBuffer(fileName).getOrThrow()
            modelSize = buf.remaining().toLong()
            modelSha = WakeCryptoHash.sha256Hex(buf)

            val manifestJson = loadManifestText(fileName).getOrThrow()
            manifestPresent = true
            val manifest = WakeManifestParser.parse(manifestJson, modelId)
            manifestValid = true

            // Verify classifier SHA-256 against manifest BEFORE trusting graph metadata.
            if (!manifest.modelSha256.equals(modelSha, ignoreCase = true)) {
                throw WakeValidationException(
                    WakeDiagnosticCode.HASH_MISMATCH_CLASSIFIER,
                    "$fileName: SHA-256 mismatch against manifest (expected ${manifest.modelSha256.take(12)}…, actual ${modelSha.take(12)}…)"
                )
            }
            if (melSha256 != null && !manifest.melBackboneSha256.equals(melSha256, ignoreCase = true)) {
                throw WakeValidationException(
                    WakeDiagnosticCode.HASH_MISMATCH_BACKBONE,
                    "$fileName: melspectrogram backbone SHA-256 mismatch (manifest ${manifest.melBackboneSha256.take(12)}…, installed ${melSha256.take(12)}…)"
                )
            }
            if (embSha256 != null && !manifest.embeddingBackboneSha256.equals(embSha256, ignoreCase = true)) {
                throw WakeValidationException(
                    WakeDiagnosticCode.HASH_MISMATCH_BACKBONE,
                    "$fileName: embedding backbone SHA-256 mismatch (manifest ${manifest.embeddingBackboneSha256.take(12)}…, installed ${embSha256.take(12)}…)"
                )
            }

            // Inspect actual FlatBuffer operator graph and verify terminal SIGMOID/LOGISTIC op.
            val graph = TfliteFlatBufferInspector.inspect(buf, fileName)
            WakeModelValidator.validateClassifierGraphAndManifest(fileName, manifest, graph)

            WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = true,
                valid = true,
                source = source,
                sizeBytes = modelSize,
                detail = "Manifest + SIGMOID graph verified (sha256:${modelSha.take(10)}…)",
                diagnosticCode = WakeDiagnosticCode.OK,
                sha256 = modelSha,
                manifestPresent = true,
                manifestValid = true
            )
        } catch (e: WakeValidationException) {
            WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = true,
                valid = false,
                source = source,
                sizeBytes = modelSize,
                detail = "${e.code.name}: ${e.message}",
                diagnosticCode = e.code,
                sha256 = modelSha,
                manifestPresent = manifestPresent,
                manifestValid = manifestValid
            )
        } catch (e: Exception) {
            WakeModelAvailability(
                fileName = fileName,
                displayName = displayName,
                present = true,
                valid = false,
                source = source,
                sizeBytes = modelSize,
                detail = e.localizedMessage ?: "Validation error",
                diagnosticCode = WakeDiagnosticCode.UNEXPECTED_ERROR,
                sha256 = modelSha,
                manifestPresent = manifestPresent,
                manifestValid = manifestValid
            )
        }
    }

    private fun hasTfliteMagic(buffer: ByteBuffer): Boolean {
        if (buffer.remaining() < 8) return false
        val pos = buffer.position()
        return buffer.get(pos + 4).toInt().toChar() == 'T' &&
            buffer.get(pos + 5).toInt().toChar() == 'F' &&
            buffer.get(pos + 6).toInt().toChar() == 'L' &&
            buffer.get(pos + 7).toInt().toChar() == '3'
    }

    companion object {
        const val MODEL_DIR_NAME = "wakeword"
        const val MEL_MODEL_FILE = "melspectrogram.tflite"
        const val EMBEDDING_MODEL_FILE = "embedding_model.tflite"
        private const val MIN_MODEL_BYTES = 16L
        private const val MAX_MODEL_BYTES = 64L * 1024L * 1024L
        private const val MAX_MANIFEST_BYTES = 64L * 1024L
    }
}
