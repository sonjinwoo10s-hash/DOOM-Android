package com.example.update

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.doomUpdateDataStore by preferencesDataStore(name = "doom_update_cache")

data class CachedUpdateState(
    val lastCheckTimestampMs: Long = 0L,
    val checkIntervalHours: Long = 12L,
    val cachedRelease: ReleaseMetadata? = null,
    val dismissedVersionCode: Long = 0L,
    val downloadedApkPath: String = "",
    val downloadedVersionCode: Long = 0L,
    val downloadedSha256: String = "",
    val pendingInstallVersionCode: Long = 0L
)

class UpdateCacheStore(private val context: Context) {

    private object Keys {
        val LAST_CHECK_MS = longPreferencesKey("last_check_ms")
        val CHECK_INTERVAL_HOURS = longPreferencesKey("check_interval_hours")
        val CACHED_RELEASE_JSON = stringPreferencesKey("cached_release_json")
        val DISMISSED_VERSION_CODE = longPreferencesKey("dismissed_version_code")
        val DOWNLOADED_APK_PATH = stringPreferencesKey("downloaded_apk_path")
        val DOWNLOADED_VERSION_CODE = longPreferencesKey("downloaded_version_code")
        val DOWNLOADED_SHA256 = stringPreferencesKey("downloaded_sha256")
        val PENDING_INSTALL_VERSION_CODE = longPreferencesKey("pending_install_version_code")
    }

    val stateFlow: Flow<CachedUpdateState> = context.doomUpdateDataStore.data.map { p ->
        CachedUpdateState(
            lastCheckTimestampMs = p[Keys.LAST_CHECK_MS] ?: 0L,
            checkIntervalHours = (p[Keys.CHECK_INTERVAL_HOURS] ?: 12L).coerceIn(0L, 168L),
            cachedRelease = decodeRelease(p[Keys.CACHED_RELEASE_JSON]),
            dismissedVersionCode = p[Keys.DISMISSED_VERSION_CODE] ?: 0L,
            downloadedApkPath = p[Keys.DOWNLOADED_APK_PATH].orEmpty(),
            downloadedVersionCode = p[Keys.DOWNLOADED_VERSION_CODE] ?: 0L,
            downloadedSha256 = p[Keys.DOWNLOADED_SHA256].orEmpty(),
            pendingInstallVersionCode = p[Keys.PENDING_INSTALL_VERSION_CODE] ?: 0L
        )
    }

    suspend fun snapshot(): CachedUpdateState = stateFlow.first()

    suspend fun saveLastCheck(timestampMs: Long, release: ReleaseMetadata?) {
        context.doomUpdateDataStore.edit { p ->
            p[Keys.LAST_CHECK_MS] = timestampMs
            if (release != null) {
                p[Keys.CACHED_RELEASE_JSON] = encodeRelease(release)
            }
        }
    }

    suspend fun setCheckIntervalHours(hours: Long) {
        context.doomUpdateDataStore.edit { it[Keys.CHECK_INTERVAL_HOURS] = hours.coerceIn(0L, 168L) }
    }

    suspend fun setDismissedVersionCode(versionCode: Long) {
        context.doomUpdateDataStore.edit { it[Keys.DISMISSED_VERSION_CODE] = versionCode }
    }

    suspend fun saveVerifiedDownload(apkPath: String, versionCode: Long, sha256: String) {
        context.doomUpdateDataStore.edit { p ->
            p[Keys.DOWNLOADED_APK_PATH] = apkPath
            p[Keys.DOWNLOADED_VERSION_CODE] = versionCode
            p[Keys.DOWNLOADED_SHA256] = sha256
        }
    }

    suspend fun clearVerifiedDownload() {
        context.doomUpdateDataStore.edit { p ->
            p.remove(Keys.DOWNLOADED_APK_PATH)
            p.remove(Keys.DOWNLOADED_VERSION_CODE)
            p.remove(Keys.DOWNLOADED_SHA256)
        }
    }

    suspend fun setPendingInstallVersionCode(versionCode: Long) {
        context.doomUpdateDataStore.edit { it[Keys.PENDING_INSTALL_VERSION_CODE] = versionCode }
    }

    companion object {
        internal fun encodeRelease(r: ReleaseMetadata): String = JSONObject().apply {
            put("tagName", r.tagName)
            put("releaseName", r.releaseName)
            put("versionName", r.versionName)
            put("versionCode", r.versionCode)
            put("publishedAt", r.publishedAt)
            put("releaseNotes", r.releaseNotes)
            put("htmlUrl", r.htmlUrl)
            put("apkName", r.apkAsset.name)
            put("apkUrl", r.apkAsset.downloadUrl)
            put("apkSizeBytes", r.apkAsset.sizeBytes)
            put("expectedApkSha256", r.expectedApkSha256)
            put("checksumAssetUrl", r.checksumAssetUrl.orEmpty())
            put("expectedApplicationId", r.expectedApplicationId)
        }.toString()

        internal fun decodeRelease(raw: String?): ReleaseMetadata? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val j = JSONObject(raw)
                val vCode = j.getLong("versionCode")
                val apkUrl = j.getString("apkUrl")
                if (vCode <= 0L || apkUrl.isBlank()) return null
                ReleaseMetadata(
                    tagName = j.getString("tagName"),
                    releaseName = j.optString("releaseName", j.getString("tagName")),
                    versionName = j.getString("versionName"),
                    versionCode = vCode,
                    publishedAt = j.optString("publishedAt", ""),
                    releaseNotes = j.optString("releaseNotes", ""),
                    htmlUrl = j.optString("htmlUrl", ""),
                    apkAsset = ReleaseAssetInfo(
                        name = j.getString("apkName"),
                        downloadUrl = apkUrl,
                        sizeBytes = j.optLong("apkSizeBytes", 0L)
                    ),
                    expectedApkSha256 = j.getString("expectedApkSha256"),
                    checksumAssetUrl = j.optString("checksumAssetUrl", "").takeIf { it.isNotEmpty() },
                    expectedApplicationId = j.optString("expectedApplicationId", "")
                )
            }.getOrNull()
        }
    }
}
