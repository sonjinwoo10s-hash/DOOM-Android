package com.example.permissions

import com.example.voice.WakeModelInventory

/**
 * Exact system permission / special access state reported by the Permission Center.
 */
enum class PermissionStatus(val label: String) {
    GRANTED("GRANTED"),
    NOT_GRANTED("NOT GRANTED"),
    SYSTEM_SETTINGS_REQUIRED("SETTINGS REQUIRED"),
    RESTRICTED_BY_SYSTEM("RESTRICTED"),
    NOT_APPLICABLE("N/A"),
    OPTIONAL_DISABLED("OPTIONAL OFF")
}

enum class PermissionCategory(val label: String) {
    CORE_REQUIRED("CORE REQUIRED"),
    INSTALL_TIME("INSTALL-TIME"),
    OPTIONAL_RUNTIME("OPTIONAL"),
    OPTIONAL_SYSTEM_ACCESS("OPTIONAL ACCESS"),
    NOT_REQUESTED("NOT REQUESTED")
}

enum class PermissionActionType {
    NONE,
    RUNTIME_PROMPT,
    APP_SETTINGS,
    NOTIFICATION_SETTINGS,
    ACCESSIBILITY_SETTINGS,
    BATTERY_SETTINGS
}

enum class PermissionId(
    val manifestPermission: String?,
    val title: String,
    val category: PermissionCategory
) {
    RECORD_AUDIO(
        manifestPermission = android.Manifest.permission.RECORD_AUDIO,
        title = "Microphone",
        category = PermissionCategory.CORE_REQUIRED
    ),
    INTERNET(
        manifestPermission = android.Manifest.permission.INTERNET,
        title = "Network Access",
        category = PermissionCategory.INSTALL_TIME
    ),
    FOREGROUND_SERVICE(
        manifestPermission = android.Manifest.permission.FOREGROUND_SERVICE,
        title = "Foreground Service",
        category = PermissionCategory.INSTALL_TIME
    ),
    FOREGROUND_SERVICE_MICROPHONE(
        manifestPermission = "android.permission.FOREGROUND_SERVICE_MICROPHONE",
        title = "Microphone FGS Type",
        category = PermissionCategory.INSTALL_TIME
    ),
    POST_NOTIFICATIONS(
        manifestPermission = "android.permission.POST_NOTIFICATIONS",
        title = "Notifications",
        category = PermissionCategory.OPTIONAL_RUNTIME
    ),
    READ_CONTACTS(
        manifestPermission = android.Manifest.permission.READ_CONTACTS,
        title = "Contacts Lookup",
        category = PermissionCategory.OPTIONAL_RUNTIME
    ),
    ACCESSIBILITY_SERVICE(
        manifestPermission = null,
        title = "Accessibility Control",
        category = PermissionCategory.OPTIONAL_SYSTEM_ACCESS
    ),
    BATTERY_OPTIMIZATION(
        manifestPermission = null,
        title = "Battery Reliability",
        category = PermissionCategory.OPTIONAL_SYSTEM_ACCESS
    ),
    DEVICE_ADMIN(
        manifestPermission = null,
        title = "Device Administrator",
        category = PermissionCategory.NOT_REQUESTED
    )
}

data class RequestedPermissionFlags(
    val requestedMicOnce: Boolean = false,
    val requestedNotificationsOnce: Boolean = false,
    val requestedContactsOnce: Boolean = false
)

data class PermissionItemState(
    val id: PermissionId,
    val status: PermissionStatus,
    val whyNeeded: String,
    val impactIfDenied: String,
    val apiNote: String,
    val actionLabel: String,
    val actionType: PermissionActionType,
    val isCoreRequired: Boolean,
    val permanentlyDeniedHint: Boolean = false
)

data class ComponentCheck(
    val id: String,
    val name: String,
    val available: Boolean,
    val detail: String,
    val critical: Boolean
)

data class DeviceCompatibilityReport(
    val sdkInt: Int,
    val androidVersionLabel: String,
    val deviceModel: String,
    val supportedAbis: List<String>,
    val isArm64: Boolean,
    val totalRamMb: Long,
    val components: List<ComponentCheck>,
    val apiNotes: List<String>,
    val coreCompatible: Boolean
)

data class ReadinessSnapshot(
    val coreAssistantReady: Boolean,
    val voiceInputReady: Boolean,
    val foregroundMicServiceReady: Boolean,
    val wakeWordReady: Boolean,
    val accessibilityReady: Boolean,
    val optionalIntegrationsReady: Boolean,
    val modelsAvailable: Boolean,
    val textOnlyModeAcknowledged: Boolean,
    val canEnterMainApp: Boolean,
    val wakeWordStatusMessage: String,
    val blockingReasons: List<String>,
    val optionalWarnings: List<String>,
    val modelInventory: WakeModelInventory? = null
)

enum class OnboardingStep(val index: Int, val code: String, val title: String) {
    SPLASH(0, "STEP 01/05", "INITIALIZING DOOM"),
    COMPATIBILITY(1, "STEP 02/05", "DEVICE DIAGNOSTICS"),
    PERMISSIONS(2, "STEP 03/05", "PERMISSION CENTER"),
    INTEGRATIONS(3, "STEP 04/05", "SYSTEM INTEGRATIONS"),
    READINESS(4, "STEP 05/05", "READINESS VERIFICATION");

    companion object {
        fun fromIndex(index: Int): OnboardingStep =
            entries.firstOrNull { it.index == index } ?: SPLASH
    }
}
