package com.example.ai.offline

import android.content.Context
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class ModelDownloadManager(
    private val context: Context,
    private val allowHttpForLocalTest: Boolean = false,
    private val availableStorageBytesProvider: ((File) -> Long)? = null
) {
    private val _progress = MutableStateFlow(
        ModelDownloadProgress(DownloadState.IDLE, 0L, 0L, 0f)
    )
    val progress: StateFlow<ModelDownloadProgress> = _progress.asStateFlow()

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    @Volatile
    private var cancelled = false

    fun modelsDirectory(): File = File(context.filesDir, "offline_models").apply { mkdirs() }

    fun cancelDownload() {
        cancelled = true
        runCatching { activeConnection?.disconnect() }
        val current = _progress.value
        _progress.value = current.copy(
            state = DownloadState.CANCELLED,
            errorMessage = "Download cancelled by user.",
            errorCategory = OfflineErrorCategory.CANCELLED
        )
    }

    fun resetProgress() {
        _progress.value = ModelDownloadProgress(DownloadState.IDLE, 0L, 0L, 0f)
    }

    fun resolveSafeModelFile(entry: ModelManifestEntry): Result<File> {
        if (!CatalogValidator.isSafeToken(entry.variantId) ||
            !CatalogValidator.isSafeToken(entry.versionName) ||
            !CatalogValidator.isSafeToken(entry.formatExtension)
        ) {
            return Result.failure(SecurityException("Rejected unsafe model file identifier."))
        }
        val dir = modelsDirectory()
        val target = File(dir, "${entry.variantId}_${entry.versionName}.${entry.formatExtension}")
        val dirCanonical = dir.canonicalPath
        val targetCanonical = target.canonicalPath
        if (!targetCanonical.startsWith(dirCanonical + File.separator)) {
            return Result.failure(SecurityException("Path traversal detected for model file."))
        }
        return Result.success(target)
    }

    suspend fun downloadAndInstall(
        entry: ModelManifestEntry,
        previousWorkingFile: File? = null,
        postInstallVerifier: ((File) -> Boolean)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelled = false

        val manifestValidation = CatalogValidator.validateManifestForInstall(entry, allowHttpForLocalTest)
        if (manifestValidation.isFailure) {
            val err = manifestValidation.exceptionOrNull()?.message ?: "Invalid model manifest."
            val cat = if (entry.artifactStatus != ArtifactAvailabilityStatus.AVAILABLE || err.contains("MODEL_ARTIFACT_MISSING")) {
                OfflineErrorCategory.MODEL_ARTIFACT_MISSING
            } else {
                OfflineErrorCategory.CONTAINER_INVALID
            }
            _progress.value = ModelDownloadProgress(DownloadState.FAILED, 0L, entry.fileSize, 0f, err, errorCategory = cat)
            return@withContext Result.failure(manifestValidation.exceptionOrNull()!!)
        }

        val targetFile = resolveSafeModelFile(entry).getOrElse { err ->
            _progress.value = ModelDownloadProgress(DownloadState.FAILED, 0L, entry.fileSize, 0f, err.message, errorCategory = OfflineErrorCategory.CONTAINER_INVALID)
            return@withContext Result.failure(err)
        }
        val dir = modelsDirectory()
        val partFile = File(dir, "${entry.variantId}_${entry.versionName}.part")
        if (!partFile.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            val err = SecurityException("Unsafe partial download path.")
            _progress.value = ModelDownloadProgress(DownloadState.FAILED, 0L, entry.fileSize, 0f, err.message, errorCategory = OfflineErrorCategory.CONTAINER_INVALID)
            return@withContext Result.failure(err)
        }

        // Check available internal storage before writing.
        val existingPartLen = if (partFile.exists()) partFile.length() else 0L
        val freeBytes = queryAvailableBytes(dir)
        val requiredStorageBytes = maxOf(
            entry.requiredStorageMb * 1024L * 1024L,
            (entry.fileSize - existingPartLen).coerceAtLeast(0L)
        )
        if (freeBytes < requiredStorageBytes) {
            val err = "Insufficient storage: required ${requiredStorageBytes / (1024L * 1024L)} MB, available ${freeBytes / (1024L * 1024L)} MB."
            _progress.value = ModelDownloadProgress(DownloadState.FAILED, 0L, entry.fileSize, 0f, err, errorCategory = OfflineErrorCategory.INSUFFICIENT_STORAGE)
            return@withContext Result.failure(IllegalStateException(err))
        }

        if (existingPartLen > entry.fileSize) {
            partFile.delete()
        }

        var conn: HttpURLConnection? = null
        var resumedOffsetBytes = 0L
        try {
            val currentPartLen = if (partFile.exists()) partFile.length() else 0L
            if (currentPartLen < entry.fileSize) {
                val (openedConn, responseCode, appendMode, initialBytes) = openConnectionWithResume(
                    startUrl = entry.downloadUrl,
                    resumeOffset = currentPartLen
                )
                conn = openedConn
                activeConnection = conn

                if (responseCode == 416 && currentPartLen > 0L) {
                    conn.disconnect()
                    partFile.delete()
                    val (retryConn, retryCode, retryAppend, retryInitial) = openConnectionWithResume(
                        startUrl = entry.downloadUrl,
                        resumeOffset = 0L
                    )
                    conn = retryConn
                    activeConnection = retryConn
                    if (retryCode !in 200..299) {
                        val err = "Download failed with HTTP $retryCode"
                        _progress.value = ModelDownloadProgress(
                            state = DownloadState.FAILED,
                            bytesDownloaded = 0L,
                            totalBytes = entry.fileSize,
                            percent = 0f,
                            errorMessage = err,
                            errorCategory = OfflineErrorCategory.DOWNLOAD_FAILED
                        )
                        return@withContext Result.failure(IllegalStateException(err))
                    }
                    resumedOffsetBytes = retryInitial
                    streamBodyToPart(retryConn, partFile, retryAppend, retryInitial, entry.fileSize)
                } else if (responseCode !in 200..299) {
                    val err = "Download failed with HTTP $responseCode"
                    _progress.value = ModelDownloadProgress(
                        state = DownloadState.FAILED,
                        bytesDownloaded = currentPartLen,
                        totalBytes = entry.fileSize,
                        percent = 0f,
                        errorMessage = err,
                        errorCategory = OfflineErrorCategory.DOWNLOAD_FAILED
                    )
                    return@withContext Result.failure(IllegalStateException(err))
                } else {
                    resumedOffsetBytes = initialBytes
                    streamBodyToPart(conn, partFile, appendMode, initialBytes, entry.fileSize)
                }
            } else {
                resumedOffsetBytes = currentPartLen
            }

            if (cancelled) {
                return@withContext Result.failure(InterruptedException("Download cancelled."))
            }

            val actualSize = partFile.length()
            if (actualSize != entry.fileSize) {
                partFile.delete()
                val err = "Downloaded size mismatch: expected ${entry.fileSize} bytes, got $actualSize bytes."
                _progress.value = ModelDownloadProgress(DownloadState.FAILED, actualSize, entry.fileSize, 0f, err, errorCategory = OfflineErrorCategory.CHECKSUM_MISMATCH)
                return@withContext Result.failure(IllegalStateException(err))
            }

            // Strict mandatory SHA-256 verification (ZERO bypasses).
            _progress.value = ModelDownloadProgress(
                state = DownloadState.VERIFYING,
                bytesDownloaded = actualSize,
                totalBytes = actualSize,
                percent = 100f,
                resumedFromBytes = resumedOffsetBytes
            )
            val expectedHash = entry.sha256.trim().lowercase()
            val actualHash = computeSha256(partFile)
            if (actualHash != expectedHash) {
                partFile.delete()
                val err = "SHA-256 checksum mismatch! Expected $expectedHash, got $actualHash"
                _progress.value = ModelDownloadProgress(DownloadState.FAILED, 0L, entry.fileSize, 0f, err, errorCategory = OfflineErrorCategory.CHECKSUM_MISMATCH)
                return@withContext Result.failure(SecurityException(err))
            }

            // Backup previous working model for atomic swap + automatic rollback.
            val backupSource = previousWorkingFile?.takeIf { it.exists() }
                ?: targetFile.takeIf { it.exists() }
            val backupFile = backupSource?.let { File(dir, "${it.name}.bak") }
            if (backupSource != null && backupFile != null) {
                if (backupFile.exists()) backupFile.delete()
                backupSource.copyTo(backupFile, overwrite = true)
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            val postHashOk = targetFile.exists() &&
                targetFile.length() == entry.fileSize &&
                computeSha256(targetFile) == expectedHash
            val verifierOk = postInstallVerifier?.invoke(targetFile) ?: true

            if (!postHashOk || !verifierOk) {
                targetFile.delete()
                val cat = if (!postHashOk) OfflineErrorCategory.CHECKSUM_MISMATCH else OfflineErrorCategory.CONTAINER_INVALID
                if (backupSource != null && backupFile != null && backupFile.exists()) {
                    backupFile.copyTo(backupSource, overwrite = true)
                    backupFile.delete()
                    val msg = "Model post-install verification failed; automatically rolled back to previous working model."
                    _progress.value = ModelDownloadProgress(DownloadState.ROLLED_BACK, 0L, entry.fileSize, 0f, msg, errorCategory = cat)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val msg = "Model post-install verification failed."
                _progress.value = ModelDownloadProgress(DownloadState.FAILED, 0L, entry.fileSize, 0f, msg, errorCategory = cat)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            backupFile?.delete()
            _progress.value = ModelDownloadProgress(
                state = DownloadState.INSTALLED,
                bytesDownloaded = targetFile.length(),
                totalBytes = targetFile.length(),
                percent = 100f,
                resumedFromBytes = resumedOffsetBytes,
                verifiedSha256 = actualHash
            )
            Result.success(targetFile)
        } catch (e: InterruptedException) {
            val len = if (partFile.exists()) partFile.length() else 0L
            _progress.value = ModelDownloadProgress(
                state = DownloadState.CANCELLED,
                bytesDownloaded = len,
                totalBytes = entry.fileSize,
                percent = if (entry.fileSize > 0) (len.toFloat() / entry.fileSize * 100f).coerceIn(0f, 100f) else 0f,
                errorMessage = "Download paused/cancelled; partial progress preserved for resume.",
                errorCategory = OfflineErrorCategory.CANCELLED
            )
            Result.failure(e)
        } catch (e: Exception) {
            val len = if (partFile.exists()) partFile.length() else 0L
            val msg = e.localizedMessage ?: "Download error"
            val category = if (msg.contains("size limit", ignoreCase = true)) {
                OfflineErrorCategory.CONTAINER_INVALID
            } else {
                OfflineErrorCategory.DOWNLOAD_FAILED
            }
            _progress.value = ModelDownloadProgress(
                state = DownloadState.FAILED,
                bytesDownloaded = len,
                totalBytes = entry.fileSize,
                percent = if (entry.fileSize > 0) (len.toFloat() / entry.fileSize * 100f).coerceIn(0f, 100f) else 0f,
                errorMessage = msg,
                errorCategory = category
            )
            Result.failure(e)
        } finally {
            runCatching { conn?.disconnect() }
            activeConnection = null
        }
    }

    private fun streamBodyToPart(
        conn: HttpURLConnection,
        partFile: File,
        appendMode: Boolean,
        initialOffset: Long,
        expectedTotalBytes: Long
    ) {
        val totalExpected = if (expectedTotalBytes > 0L) expectedTotalBytes else conn.contentLengthLong
        _progress.value = ModelDownloadProgress(
            state = DownloadState.DOWNLOADING,
            bytesDownloaded = initialOffset,
            totalBytes = totalExpected,
            percent = if (totalExpected > 0L) (initialOffset.toFloat() / totalExpected * 100f).coerceIn(0f, 100f) else 0f,
            resumedFromBytes = initialOffset
        )

        val maxAllowedBytes = expectedTotalBytes + (16L * 1024L * 1024L)
        conn.inputStream.use { input ->
            FileOutputStream(partFile, appendMode).use { output ->
                val buffer = ByteArray(16384)
                var totalDownloaded = initialOffset
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } != -1) {
                    if (cancelled) {
                        output.flush()
                        throw InterruptedException("Download cancelled.")
                    }
                    totalDownloaded += bytesRead
                    if (totalDownloaded > maxAllowedBytes) {
                        throw SecurityException("Download stream exceeded declared manifest file size limit.")
                    }
                    output.write(buffer, 0, bytesRead)
                    val pct = if (totalExpected > 0L) {
                        ((totalDownloaded.toFloat() / totalExpected.toFloat()) * 100f).coerceIn(0f, 100f)
                    } else {
                        0f
                    }
                    _progress.value = ModelDownloadProgress(
                        state = DownloadState.DOWNLOADING,
                        bytesDownloaded = totalDownloaded,
                        totalBytes = totalExpected,
                        percent = pct,
                        resumedFromBytes = initialOffset
                    )
                }
                output.flush()
            }
        }
    }

    private data class OpenedResponse(
        val connection: HttpURLConnection,
        val responseCode: Int,
        val append: Boolean,
        val initialBytes: Long
    )

    private fun openConnectionWithResume(startUrl: String, resumeOffset: Long): OpenedResponse {
        var currentUrl = startUrl
        repeat(4) { hop ->
            validateConnectionUrl(currentUrl)
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = false
                if (resumeOffset > 0L) {
                    setRequestProperty("Range", "bytes=$resumeOffset-")
                }
            }
            conn.connect()
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || hop == 3) {
                    throw SecurityException("Redirect blocked or exceeded maximum redirect hops.")
                }
                val resolved = URI(currentUrl).resolve(location).toString()
                validateConnectionUrl(resolved)
                currentUrl = resolved
            } else {
                val append = (code == 206 && resumeOffset > 0L)
                val initial = if (append) resumeOffset else 0L
                return OpenedResponse(conn, code, append, initial)
            }
        }
        throw SecurityException("Too many HTTP redirects.")
    }

    private fun validateConnectionUrl(urlStr: String) {
        val uri = URI(urlStr)
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        val ok = if (allowHttpForLocalTest) {
            scheme == "https" || (scheme == "http" && (host == "127.0.0.1" || host == "localhost"))
        } else {
            scheme == "https"
        }
        if (!ok || host.isBlank()) {
            throw SecurityException("Blocked non-HTTPS or invalid redirect target: $urlStr")
        }
    }

    private fun queryAvailableBytes(dir: File): Long {
        availableStorageBytesProvider?.let { return it(dir) }
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong
        }.getOrDefault(0L)
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16384)
            var bytesRead: Int
            while (input.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
