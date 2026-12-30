package com.example.update

import com.example.BuildConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class HttpTextResponse(
    val statusCode: Int,
    val body: String,
    val rateLimitRemaining: String? = null
)

interface UpdateHttpTransport {
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String>): HttpTextResponse
}

class DefaultUpdateHttpTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 20_000
) : UpdateHttpTransport {
    override fun get(url: String, headers: Map<String, String>): HttpTextResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            HttpTextResponse(
                statusCode = code,
                body = body,
                rateLimitRemaining = conn.getHeaderField("X-RateLimit-Remaining")
            )
        } finally {
            conn.disconnect()
        }
    }
}

class GitHubReleaseApi(
    private val transport: UpdateHttpTransport = DefaultUpdateHttpTransport(),
    private val latestReleaseEndpoint: String = UpdateConfig.LATEST_RELEASE_API_URL,
    private val expectedDownloadPrefix: String = UpdateConfig.EXPECTED_DOWNLOAD_PREFIX
) {
    private val defaultHeaders = mapOf(
        "Accept" to "application/vnd.github+json",
        "User-Agent" to "DOOM-Android/${BuildConfig.VERSION_NAME}"
    )

    suspend fun fetchLatestStableRelease(): ReleaseFetchOutcome = withContext(Dispatchers.IO) {
        val response = try {
            transport.get(latestReleaseEndpoint, defaultHeaders)
        } catch (e: IOException) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.NO_INTERNET,
                "Offline or unreachable GitHub Releases API (${e.message ?: "network error"})."
            )
        } catch (e: Exception) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.UPDATE_FAILED,
                "Failed querying GitHub Releases: ${e.message ?: "unexpected error"}."
            )
        }

        when (response.statusCode) {
            404 -> return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.RELEASE_NOT_FOUND,
                "No published stable DOOM release exists yet on GitHub Releases."
            )
            403, 429 -> {
                val limitMsg = if (response.rateLimitRemaining == "0") {
                    "GitHub API rate limit exceeded. Try again later."
                } else {
                    "GitHub API denied request (HTTP ${response.statusCode})."
                }
                return@withContext ReleaseFetchOutcome.Error(UpdateCheckStatus.UPDATE_FAILED, limitMsg)
            }
            !in 200..299 -> return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.UPDATE_FAILED,
                "GitHub Releases API returned HTTP ${response.statusCode}."
            )
        }

        val releaseJson = try {
            JSONObject(response.body)
        } catch (_: JSONException) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Malformed JSON response from GitHub Releases API."
            )
        }

        val draft = releaseJson.optBoolean("draft", false)
        val prerelease = releaseJson.optBoolean("prerelease", false)
        if (draft || prerelease) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.RELEASE_NOT_FOUND,
                "Latest GitHub Release entry is draft/prerelease and ignored for production updates."
            )
        }

        val tagName = releaseJson.optString("tag_name", "").trim()
        if (!STRICT_SEMVER_TAG_REGEX.matches(tagName)) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Release tag '$tagName' is invalid; expected vMAJOR.MINOR.PATCH."
            )
        }

        val releaseName = releaseJson.optString("name", tagName).ifBlank { tagName }
        val publishedAt = releaseJson.optString("published_at", "").trim()
        val releaseNotes = releaseJson.optString("body", "").trim()
        val htmlUrl = releaseJson.optString("html_url", "").trim()

        val assetsArray = releaseJson.optJSONArray("assets") ?: JSONArray()
        val parsedAssets = mutableListOf<ReleaseAssetInfo>()
        for (i in 0 until assetsArray.length()) {
            val a = assetsArray.optJSONObject(i) ?: continue
            val name = a.optString("name", "").trim()
            val url = a.optString("browser_download_url", "").trim()
            val size = a.optLong("size", 0L)
            if (name.isNotEmpty() && url.isNotEmpty()) {
                parsedAssets += ReleaseAssetInfo(name = name, downloadUrl = url, sizeBytes = size)
            }
        }

        val apkValidation = validateAndSelectCanonicalApk(parsedAssets)
        val apkAsset = when (apkValidation) {
            is ApkAssetValidation.Valid -> apkValidation.asset
            is ApkAssetValidation.Invalid -> return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Release $tagName rejected: ${apkValidation.reason}"
            )
        }

        if (apkAsset.sizeBytes <= 0L) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Release $tagName asset ${apkAsset.name} has invalid size (${apkAsset.sizeBytes})."
            )
        }

        if (!isOfficialDownloadUrl(apkAsset.downloadUrl)) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Rejected APK download URL outside official repository release domain."
            )
        }

        val checksumAsset = parsedAssets.firstOrNull {
            it.name.equals(UpdateConfig.CHECKSUM_ASSET, ignoreCase = true)
        }
        val metadataAsset = parsedAssets.firstOrNull {
            it.name.equals(UpdateConfig.METADATA_ASSET, ignoreCase = true)
        }

        var sidecarMetadataJson: JSONObject? = null
        if (metadataAsset != null && isOfficialDownloadUrl(metadataAsset.downloadUrl)) {
            val metaResp = runCatching { transport.get(metadataAsset.downloadUrl, defaultHeaders) }.getOrNull()
            if (metaResp != null && metaResp.statusCode in 200..299) {
                sidecarMetadataJson = runCatching { JSONObject(metaResp.body) }.getOrNull()
            }
        }

        val checksumAssetUrl = checksumAsset?.downloadUrl
        var expectedSha256 = ""
        if (checksumAssetUrl != null) {
            if (!isOfficialDownloadUrl(checksumAssetUrl)) {
                return@withContext ReleaseFetchOutcome.Error(
                    UpdateCheckStatus.INVALID_RELEASE,
                    "Rejected SHA256SUMS URL outside official repository release domain."
                )
            }
            val sumResp = try {
                transport.get(checksumAssetUrl, defaultHeaders)
            } catch (e: IOException) {
                return@withContext ReleaseFetchOutcome.Error(
                    UpdateCheckStatus.NO_INTERNET,
                    "Failed fetching SHA256SUMS.txt (${e.message ?: "network error"})."
                )
            }
            if (sumResp.statusCode !in 200..299) {
                return@withContext ReleaseFetchOutcome.Error(
                    UpdateCheckStatus.INVALID_RELEASE,
                    "Release $tagName SHA256SUMS.txt unavailable (HTTP ${sumResp.statusCode})."
                )
            }
            expectedSha256 = parseSha256ForAsset(sumResp.body, apkAsset.name)
        }

        if (expectedSha256.isEmpty() && sidecarMetadataJson != null) {
            expectedSha256 = UpdateConfig.normalizeSha256(sidecarMetadataJson.optString("apkSha256", ""))
        }
        if (expectedSha256.isEmpty()) {
            expectedSha256 = parseSha256FromReleaseBody(releaseNotes)
        }
        if (expectedSha256.isEmpty()) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Release $tagName is missing a valid SHA-256 checksum for ${apkAsset.name}."
            )
        }

        val versionCode = resolveAuthoritativeVersionCode(sidecarMetadataJson, releaseNotes)
        if (versionCode <= 0L) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Release $tagName is missing an authoritative positive Android versionCode."
            )
        }

        val expectedAppId = sidecarMetadataJson
            ?.optString("applicationId", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: parseApplicationIdFromReleaseBody(releaseNotes)
            ?: BuildConfig.APPLICATION_ID

        val tagVersionName = tagName.removePrefix("v")
        val bodyGitTag = parseGitTagFromReleaseBody(releaseNotes)
        if (bodyGitTag != null && bodyGitTag != tagName) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Release metadata Git Tag '$bodyGitTag' does not match tag_name '$tagName'."
            )
        }

        val versionName = sidecarMetadataJson
            ?.optString("versionName", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: parseVersionNameFromReleaseBody(releaseNotes)
            ?: tagVersionName

        if (versionName != tagVersionName) {
            return@withContext ReleaseFetchOutcome.Error(
                UpdateCheckStatus.INVALID_RELEASE,
                "Release metadata versionName '$versionName' does not match tag '$tagName'."
            )
        }

        ReleaseFetchOutcome.Success(
            ReleaseMetadata(
                tagName = tagName,
                releaseName = releaseName,
                versionName = versionName,
                versionCode = versionCode,
                publishedAt = publishedAt,
                releaseNotes = releaseNotes,
                htmlUrl = htmlUrl,
                apkAsset = apkAsset,
                expectedApkSha256 = expectedSha256,
                checksumAssetUrl = checksumAssetUrl,
                expectedApplicationId = expectedAppId,
                draft = false,
                prerelease = false
            )
        )
    }

    fun isOfficialDownloadUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) && !expectedDownloadPrefix.startsWith("http://127.0.0.1")) {
            return false
        }
        if (rawUrl.contains("/actions/artifacts", ignoreCase = true)) {
            return false
        }
        return rawUrl.startsWith(expectedDownloadPrefix, ignoreCase = false)
    }

    companion object {
        private val STRICT_SEMVER_TAG_REGEX = Regex("^v\\d+\\.\\d+\\.\\d+$")
        private val FORBIDDEN_ASSET_EXTENSIONS = listOf(
            ".zip", ".tar", ".gz", ".bz2", ".xz", ".aab", ".map", ".jks", ".keystore", ".p12"
        )

        internal sealed class ApkAssetValidation {
            data class Valid(val asset: ReleaseAssetInfo) : ApkAssetValidation()
            data class Invalid(val reason: String) : ApkAssetValidation()
        }

        internal fun validateAndSelectCanonicalApk(assets: List<ReleaseAssetInfo>): ApkAssetValidation {
            val forbidden = assets.filter { asset ->
                val lower = asset.name.lowercase()
                FORBIDDEN_ASSET_EXTENSIONS.any { lower.endsWith(it) }
            }
            if (forbidden.isNotEmpty()) {
                return ApkAssetValidation.Invalid(
                    "unexpected non-APK distribution asset(s): ${forbidden.joinToString { it.name }}"
                )
            }

            val allApks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
            if (allApks.isEmpty()) {
                return ApkAssetValidation.Invalid("missing required ${UpdateConfig.PREFERRED_APK_ASSET} asset.")
            }
            if (allApks.size > 1) {
                return ApkAssetValidation.Invalid(
                    "multiple or duplicated APK assets found: ${allApks.joinToString { it.name }}."
                )
            }

            val candidate = allApks.single()
            if (candidate.name.contains("unsigned", ignoreCase = true) ||
                candidate.name.contains("debug", ignoreCase = true)
            ) {
                return ApkAssetValidation.Invalid("debug or unsigned APK asset '${candidate.name}' is forbidden.")
            }
            if (candidate.name != UpdateConfig.PREFERRED_APK_ASSET) {
                return ApkAssetValidation.Invalid(
                    "unexpected APK asset name '${candidate.name}'; expected exact '${UpdateConfig.PREFERRED_APK_ASSET}'."
                )
            }
            return ApkAssetValidation.Valid(candidate)
        }

        internal fun selectApkAsset(assets: List<ReleaseAssetInfo>): ReleaseAssetInfo? =
            (validateAndSelectCanonicalApk(assets) as? ApkAssetValidation.Valid)?.asset

        internal fun parseSha256ForAsset(sumsText: String, apkName: String): String {
            val lines = sumsText.lines()
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val m = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$").find(trimmed) ?: continue
                val digest = UpdateConfig.normalizeSha256(m.groupValues[1])
                val fileRef = m.groupValues[2].trim().substringAfterLast('/')
                if (digest.isNotEmpty() && fileRef.equals(apkName, ignoreCase = true)) {
                    return digest
                }
            }
            return ""
        }

        internal fun parseSha256FromReleaseBody(body: String): String {
            val pat = Regex("APK SHA-256\\D+([0-9a-fA-F]{64})", RegexOption.IGNORE_CASE)
            val m = pat.find(body) ?: return ""
            return UpdateConfig.normalizeSha256(m.groupValues[1])
        }

        internal fun resolveAuthoritativeVersionCode(
            metadataJson: JSONObject?,
            releaseBody: String
        ): Long {
            val fromJson = metadataJson?.optLong("versionCode", -1L) ?: -1L
            if (fromJson > 0L) return fromJson
            val patterns = listOf(
                Regex("Version Code\\D+(\\d+)", RegexOption.IGNORE_CASE),
                Regex("versionCode\\D+(\\d+)", RegexOption.IGNORE_CASE)
            )
            for (p in patterns) {
                val match = p.find(releaseBody) ?: continue
                val parsed = match.groupValues[1].toLongOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            return -1L
        }

        internal fun parseApplicationIdFromReleaseBody(body: String): String? {
            val m = Regex("Application ID\\s*:?\\*{0,2}\\s*`?([a-zA-Z0-9_.]+)`?", RegexOption.IGNORE_CASE).find(body)
            return m?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.contains('.') }
        }

        internal fun parseVersionNameFromReleaseBody(body: String): String? {
            val m = Regex("Version Name\\s*:?\\*{0,2}\\s*`?(\\d+\\.\\d+\\.\\d+)`?", RegexOption.IGNORE_CASE).find(body)
            return m?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }

        internal fun parseGitTagFromReleaseBody(body: String): String? {
            val m = Regex("Git Tag\\s*:?\\*{0,2}\\s*`?(v\\d+\\.\\d+\\.\\d+)`?", RegexOption.IGNORE_CASE).find(body)
            return m?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
}
