package com.example.ai.offline

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.offlineProfileStore by preferencesDataStore(name = "doom_offline_device_profile")

data class PersistedDeviceProfileState(
    val hardwareSummary: String = "",
    val capabilityTier: String = DeviceCapabilityProfile.UNSUPPORTED.name,
    val selectedVariantId: String = "",
    val selectedBackend: InferenceBackendType = InferenceBackendType.UNAVAILABLE,
    val compatibilityStatus: String = "UNVERIFIED",
    val compatibilityReason: String = "",
    val installedVariantId: String = "",
    val installedVersionName: String = "",
    val installedFilePath: String = "",
    val installedSha256: String = "",
    val rollbackVariantId: String = "",
    val rollbackVersionName: String = "",
    val rollbackFilePath: String = "",
    val rollbackSha256: String = "",
    val downloadConsentAccepted: Boolean = false,
    val lastTestTimestampMs: Long = 0L,
    val lastTestPassed: Boolean = false,
    val lastTestSummary: String = "Not tested"
)

class DeviceProfileManager(private val context: Context) {

    private object Keys {
        val HARDWARE_SUMMARY = stringPreferencesKey("hardware_summary")
        val CAPABILITY_TIER = stringPreferencesKey("capability_tier")
        val SELECTED_VARIANT_ID = stringPreferencesKey("selected_variant_id")
        val SELECTED_BACKEND = stringPreferencesKey("selected_backend")
        val COMPATIBILITY_STATUS = stringPreferencesKey("compatibility_status")
        val COMPATIBILITY_REASON = stringPreferencesKey("compatibility_reason")
        val INSTALLED_VARIANT_ID = stringPreferencesKey("installed_variant_id")
        val INSTALLED_VERSION_NAME = stringPreferencesKey("installed_version_name")
        val INSTALLED_FILE_PATH = stringPreferencesKey("installed_file_path")
        val INSTALLED_SHA256 = stringPreferencesKey("installed_sha256")
        val ROLLBACK_VARIANT_ID = stringPreferencesKey("rollback_variant_id")
        val ROLLBACK_VERSION_NAME = stringPreferencesKey("rollback_version_name")
        val ROLLBACK_FILE_PATH = stringPreferencesKey("rollback_file_path")
        val ROLLBACK_SHA256 = stringPreferencesKey("rollback_sha256")
        val DOWNLOAD_CONSENT = booleanPreferencesKey("download_consent_accepted")
        val LAST_TEST_TS = longPreferencesKey("last_test_ts")
        val LAST_TEST_PASSED = booleanPreferencesKey("last_test_passed")
        val LAST_TEST_SUMMARY = stringPreferencesKey("last_test_summary")
    }

    val state: Flow<PersistedDeviceProfileState> = context.offlineProfileStore.data.map { p ->
        val backendName = p[Keys.SELECTED_BACKEND] ?: InferenceBackendType.UNAVAILABLE.name
        val backend = runCatching { InferenceBackendType.valueOf(backendName) }
            .getOrDefault(InferenceBackendType.UNAVAILABLE)
        PersistedDeviceProfileState(
            hardwareSummary = p[Keys.HARDWARE_SUMMARY].orEmpty(),
            capabilityTier = p[Keys.CAPABILITY_TIER] ?: DeviceCapabilityProfile.UNSUPPORTED.name,
            selectedVariantId = p[Keys.SELECTED_VARIANT_ID].orEmpty(),
            selectedBackend = backend,
            compatibilityStatus = p[Keys.COMPATIBILITY_STATUS] ?: "UNVERIFIED",
            compatibilityReason = p[Keys.COMPATIBILITY_REASON].orEmpty(),
            installedVariantId = p[Keys.INSTALLED_VARIANT_ID].orEmpty(),
            installedVersionName = p[Keys.INSTALLED_VERSION_NAME].orEmpty(),
            installedFilePath = p[Keys.INSTALLED_FILE_PATH].orEmpty(),
            installedSha256 = p[Keys.INSTALLED_SHA256].orEmpty(),
            rollbackVariantId = p[Keys.ROLLBACK_VARIANT_ID].orEmpty(),
            rollbackVersionName = p[Keys.ROLLBACK_VERSION_NAME].orEmpty(),
            rollbackFilePath = p[Keys.ROLLBACK_FILE_PATH].orEmpty(),
            rollbackSha256 = p[Keys.ROLLBACK_SHA256].orEmpty(),
            downloadConsentAccepted = p[Keys.DOWNLOAD_CONSENT] ?: false,
            lastTestTimestampMs = p[Keys.LAST_TEST_TS] ?: 0L,
            lastTestPassed = p[Keys.LAST_TEST_PASSED] ?: false,
            lastTestSummary = p[Keys.LAST_TEST_SUMMARY] ?: "Not tested"
        )
    }

    suspend fun saveHardwareAudit(
        profile: DeviceHardwareProfile,
        selection: ModelVariantSelectionResult
    ) {
        val summary = "${profile.manufacturer} ${profile.model} | API ${profile.apiLevel} | " +
            "${profile.cpuCores}c (${profile.abis.joinToString(",")}) | " +
            "${profile.totalRamMb}MB RAM (${profile.availableRamMb}MB free) | ${profile.availableStorageMb}MB disk"
        context.offlineProfileStore.edit { p ->
            p[Keys.HARDWARE_SUMMARY] = summary
            p[Keys.CAPABILITY_TIER] = profile.profile.name
            p[Keys.SELECTED_VARIANT_ID] = selection.tier?.id.orEmpty()
            p[Keys.SELECTED_BACKEND] = selection.selectedBackend.name
            p[Keys.COMPATIBILITY_STATUS] = if (selection.isSupported) "SUPPORTED" else "UNSUPPORTED"
            p[Keys.COMPATIBILITY_REASON] = selection.selectionReason
        }
    }

    suspend fun setSelectedVariant(variantId: String) {
        context.offlineProfileStore.edit { p ->
            p[Keys.SELECTED_VARIANT_ID] = variantId
        }
    }

    suspend fun setDownloadConsentAccepted(accepted: Boolean) {
        context.offlineProfileStore.edit { p ->
            p[Keys.DOWNLOAD_CONSENT] = accepted
        }
    }

    suspend fun recordInstalledModel(
        variantId: String,
        versionName: String,
        filePath: String,
        sha256: String
    ) {
        context.offlineProfileStore.edit { p ->
            val prevId = p[Keys.INSTALLED_VARIANT_ID].orEmpty()
            val prevPath = p[Keys.INSTALLED_FILE_PATH].orEmpty()
            if (prevId.isNotBlank() && prevPath.isNotBlank() && prevPath != filePath) {
                p[Keys.ROLLBACK_VARIANT_ID] = prevId
                p[Keys.ROLLBACK_VERSION_NAME] = p[Keys.INSTALLED_VERSION_NAME].orEmpty()
                p[Keys.ROLLBACK_FILE_PATH] = prevPath
                p[Keys.ROLLBACK_SHA256] = p[Keys.INSTALLED_SHA256].orEmpty()
            }
            p[Keys.INSTALLED_VARIANT_ID] = variantId
            p[Keys.INSTALLED_VERSION_NAME] = versionName
            p[Keys.INSTALLED_FILE_PATH] = filePath
            p[Keys.INSTALLED_SHA256] = sha256
        }
    }

    suspend fun clearInstalledModel() {
        context.offlineProfileStore.edit { p ->
            p[Keys.INSTALLED_VARIANT_ID] = ""
            p[Keys.INSTALLED_VERSION_NAME] = ""
            p[Keys.INSTALLED_FILE_PATH] = ""
            p[Keys.INSTALLED_SHA256] = ""
        }
    }

    suspend fun restoreRollbackSlot(): Boolean {
        var restored = false
        context.offlineProfileStore.edit { p ->
            val rbId = p[Keys.ROLLBACK_VARIANT_ID].orEmpty()
            val rbPath = p[Keys.ROLLBACK_FILE_PATH].orEmpty()
            if (rbId.isNotBlank() && rbPath.isNotBlank()) {
                p[Keys.INSTALLED_VARIANT_ID] = rbId
                p[Keys.INSTALLED_VERSION_NAME] = p[Keys.ROLLBACK_VERSION_NAME].orEmpty()
                p[Keys.INSTALLED_FILE_PATH] = rbPath
                p[Keys.INSTALLED_SHA256] = p[Keys.ROLLBACK_SHA256].orEmpty()
                p[Keys.ROLLBACK_VARIANT_ID] = ""
                p[Keys.ROLLBACK_VERSION_NAME] = ""
                p[Keys.ROLLBACK_FILE_PATH] = ""
                p[Keys.ROLLBACK_SHA256] = ""
                restored = true
            }
        }
        return restored
    }

    suspend fun recordInferenceTestResult(result: RuntimeDiagnosticResult) {
        context.offlineProfileStore.edit { p ->
            p[Keys.LAST_TEST_TS] = result.timestampMs
            p[Keys.LAST_TEST_PASSED] = result.operational
            p[Keys.LAST_TEST_SUMMARY] = result.summary.take(300)
            p[Keys.SELECTED_BACKEND] = result.backend.name
        }
    }
}
