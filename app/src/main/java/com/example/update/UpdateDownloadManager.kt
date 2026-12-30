package com.example.update

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed class DownloadOutcome {
    data class Verified(val apkFile: File, val sha256: String, val byteCount: Long) : DownloadOutcome()
    data class Failed(val status: UpdateCheckStatus, val message: String) : DownloadOutcome()
}

class UpdateDownloadManager(
    private val updatesDir: File,
    private val allowedDownloadPrefix: String = UpdateConfig.EXPECTED_DOWNLOAD_PREFIX,
    private val allowedRedirectHosts: Set<String> = UpdateConfig.ALLOWED_REDIRECT_HOSTS,
    private val allowLoopbackForTest: Boolean = false
) {
    constructor(context: Context) : this(
        updatesDir = File(context.filesDir, "apk_updates")
    )

    private val downloadMutex = Mutex()

    fun isDownloadActive(): Boolean = downloadMutex.isLocked

    suspend fun downloadAndVerify(
        release: ReleaseMetadata,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): DownloadOutcome {
        if (!downloadMutex.tryLock()) {
            return DownloadOutcome.Failed(
                UpdateCheckStatus.DOWNLOAD_FAILED,
                "An update download is already in progress."
            )
        }
        return try {
            withContext(Dispatchers.IO) {
                executeDownload(release, onProgress)
            }
        } finally {
            downloadMutex.unlock()
        }
    }

    suspend fun hasVerifiedExistingApk(
        apkPath: String,
        expectedSha256: String
    ): Boolean = withContext(Dispatchers.IO) {
        val file = File(apkPath)
        val normalized = UpdateConfig.normalizeSha256(expectedSha256)
        if (!file.isFile || file.length() <= 0L || normalized.isEmpty()) return@withContext false
        computeFileSha256(file).equals(normalized, ignoreCase = true)
    }

    fun cleanupAllExcept(keepFile: File? = null) {
        if (!updatesDir.isDirectory) return
        updatesDir.listFiles()?.forEach { child ->
            if (keepFile == null || child.absolutePath != keepFile.absolutePath) {
                runCatching { child.delete() }
            }
        }
    }

    private suspend fun executeDownload(
        release: ReleaseMetadata,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): DownloadOutcome {
        val url = release.apkAsset.downloadUrl.trim()
        val expectedSha = UpdateConfig.normalizeSha256(release.expectedApkSha256)
        if (expectedSha.isEmpty()) {
            return DownloadOutcome.Failed(
                UpdateCheckStatus.INVALID_RELEASE,
                "Missing valid SHA-256 checksum for ${release.apkAsset.name}."
            )
        }
        if (!isAllowedInitialUrl(url)) {
            return DownloadOutcome.Failed(
                UpdateCheckStatus.INVALID_RELEASE,
                "Blocked APK URL outside official repository release domain."
            )
        }

        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return DownloadOutcome.Failed(
                UpdateCheckStatus.DOWNLOAD_FAILED,
                "Unable to create OTA update storage directory."
            )
        }

        val finalApk = File(updatesDir, "doom_update_${release.versionCode}.apk")
        val partFile = File(updatesDir, "doom_update_${release.versionCode}.apk.part")

        // Reuse existing verified APK cleanly to prevent duplicate downloads.
        if (finalApk.isFile && finalApk.length() > 0L &&
            (release.apkAsset.sizeBytes <= 0L || finalApk.length() == release.apkAsset.sizeBytes) &&
            computeFileSha256(finalApk).equals(expectedSha, ignoreCase = true)
        ) {
            return DownloadOutcome.Verified(finalApk, expectedSha, finalApk.length())
        }

        partFile.delete()
        var conn: HttpURLConnection? = null
        try {
            conn = openValidatedConnection(url)
            val code = conn.responseCode
            if (code !in 200..299) {
                return DownloadOutcome.Failed(
                    UpdateCheckStatus.DOWNLOAD_FAILED,
                    "APK download failed with HTTP $code."
                )
            }

            val contentLength = conn.contentLengthLong
            val expectedBytes = when {
                release.apkAsset.sizeBytes > 0L -> release.apkAsset.sizeBytes
                contentLength > 0L -> contentLength
                else -> -1L
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            val buffer = ByteArray(16 * 1024)
            var lastUiReport = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastUiReport >= 65_536L || downloaded == expectedBytes) {
                            lastUiReport = downloaded
                            onProgress(downloaded, expectedBytes.coerceAtLeast(downloaded))
                        }
                    }
                    output.fd.sync()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return DownloadOutcome.Failed(
                    UpdateCheckStatus.DOWNLOAD_FAILED,
                    "Downloaded APK was empty."
                )
            }

            if (release.apkAsset.sizeBytes > 0L && downloaded != release.apkAsset.sizeBytes) {
                partFile.delete()
                return DownloadOutcome.Failed(
                    UpdateCheckStatus.DOWNLOAD_FAILED,
                    "Incomplete APK download ($downloaded / ${release.apkAsset.sizeBytes} bytes)."
                )
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                partFile.delete()
                return DownloadOutcome.Failed(
                    UpdateCheckStatus.DOWNLOAD_FAILED,
                    "APK SHA-256 checksum mismatch; corrupt or tampered file discarded."
                )
            }

            if (finalApk.exists()) finalApk.delete()
            if (!partFile.renameTo(finalApk)) {
                partFile.copyTo(finalApk, overwrite = true)
                partFile.delete()
            }
            cleanupAllExcept(keepFile = finalApk)
            return DownloadOutcome.Verified(finalApk, actualSha, downloaded)
        } catch (ce: CancellationException) {
            partFile.delete()
            throw ce
        } catch (e: IOException) {
            partFile.delete()
            return DownloadOutcome.Failed(
                UpdateCheckStatus.NO_INTERNET,
                "Download interrupted by network error (${e.message ?: "I/O error"})."
            )
        } catch (e: Exception) {
            partFile.delete()
            return DownloadOutcome.Failed(
                UpdateCheckStatus.DOWNLOAD_FAILED,
                "APK download failed: ${e.message ?: "unexpected error"}."
            )
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun openValidatedConnection(startUrl: String): HttpURLConnection {
        var current = startUrl
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "DOOM-Android-OTA")
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location").orEmpty().trim()
                conn.disconnect()
                if (location.isEmpty() || !isAllowedRedirectUrl(location)) {
                    throw SecurityException("Blocked redirect to untrusted download host: $location")
                }
                current = location
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects while downloading APK.")
    }

    private fun isAllowedInitialUrl(url: String): Boolean {
        if (url.contains("/actions/artifacts", ignoreCase = true)) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        val isAllowedLoopback = allowLoopbackForTest && (host == "127.0.0.1" || host == "localhost")
        if (!uri.scheme.equals("https", ignoreCase = true) && !isAllowedLoopback) return false
        return url.startsWith(allowedDownloadPrefix)
    }

    private fun isAllowedRedirectUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        if (allowLoopbackForTest && (host == "127.0.0.1" || host == "localhost")) {
            return true
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        return allowedRedirectHosts.any { allowed ->
            host == allowed || host.endsWith(".$allowed")
        }
    }

    companion object {
        fun computeFileSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r == -1) break
                    digest.update(buf, 0, r)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
