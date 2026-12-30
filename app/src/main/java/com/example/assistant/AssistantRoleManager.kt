package com.example.assistant

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import androidx.core.content.ContextCompat
import com.example.voice.DoomSpeechState
import com.example.voice.WakeWordConfig

/**
 * Injectable environment interface around RoleManager, Settings.Secure, and
 * VoiceInteractionService.isActiveService for full unit-testability across API 24–36.
 */
interface AssistantEnvironment {
    val sdkInt: Int
    val packageName: String
    fun isRoleAssistantAvailable(): Boolean
    fun isRoleAssistantHeld(): Boolean
    fun createRequestRoleIntent(): Intent?
    fun isVoiceInteractionServiceActive(): Boolean
    fun getSecureSetting(key: String): String?
    fun hasRecordAudioPermission(): Boolean
    fun hasPostNotificationsPermission(): Boolean
    fun isIgnoringBatteryOptimizations(): Boolean
    fun isWakeServiceRunning(): Boolean
    fun detectHotword(config: WakeWordConfig): HotwordCapabilitySnapshot
    fun canResolveIntent(intent: Intent): Boolean
}

class AndroidAssistantEnvironment(
    private val context: Context,
    private val wakeConfigProvider: () -> WakeWordConfig = { DoomSpeechState.wakeConfig.value }
) : AssistantEnvironment {

    private val appContext = context.applicationContext
    private val hotwordDetector = HotwordCapabilityDetector(
        AndroidHotwordEnvironment(appContext, wakeConfigProvider)
    )

    override val sdkInt: Int
        get() = Build.VERSION.SDK_INT

    override val packageName: String
        get() = appContext.packageName

    private fun roleManager(): RoleManager? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appContext.getSystemService(RoleManager::class.java)
        } else {
            null
        }

    override fun isRoleAssistantAvailable(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching {
            roleManager()?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true
        }.getOrDefault(false)
    }

    override fun isRoleAssistantHeld(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching {
            roleManager()?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        }.getOrDefault(false)
    }

    override fun createRequestRoleIntent(): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val rm = roleManager() ?: return null
        return runCatching {
            if (rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
            } else {
                null
            }
        }.getOrNull()
    }

    override fun isVoiceInteractionServiceActive(): Boolean {
        val component = ComponentName(appContext, DoomVoiceInteractionService::class.java)
        return runCatching {
            VoiceInteractionService.isActiveService(appContext, component)
        }.getOrDefault(false)
    }

    override fun getSecureSetting(key: String): String? =
        runCatching { Settings.Secure.getString(appContext.contentResolver, key) }.getOrNull()

    override fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    override fun hasPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    override fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = appContext.getSystemService(PowerManager::class.java) ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(appContext.packageName) }.getOrDefault(false)
    }

    override fun isWakeServiceRunning(): Boolean = DoomSpeechState.serviceRunning.value

    override fun detectHotword(config: WakeWordConfig): HotwordCapabilitySnapshot =
        hotwordDetector.detect(config)

    override fun canResolveIntent(intent: Intent): Boolean =
        runCatching { intent.resolveActivity(appContext.packageManager) != null }.getOrDefault(false)
}

/**
 * Manages official Android default-assistant registration, role requests (API 29+),
 * legacy voice-input settings fallback (API 24–28), and honest status detection.
 *
 * Never silently modifies system roles and never uses Accessibility as a substitute.
 */
class AssistantRoleManager(
    private val env: AssistantEnvironment
) {
    fun inspectStatus(config: WakeWordConfig = WakeWordConfig()): AssistantStatusSnapshot {
        val roleApiSupported = env.sdkInt >= Build.VERSION_CODES.Q
        val roleAvailable = if (roleApiSupported) env.isRoleAssistantAvailable() else false
        val roleHeld = if (roleApiSupported) env.isRoleAssistantHeld() else false
        val visActive = env.isVoiceInteractionServiceActive()

        val rawVis = env.getSecureSetting(SETTING_VOICE_INTERACTION_SERVICE).orEmpty().trim()
        val rawAssistant = env.getSecureSetting(SETTING_ASSISTANT).orEmpty().trim()
        val configuredComponent = rawVis.ifBlank { rawAssistant }
        val configuredPkg = extractPackageName(configuredComponent)

        val doomSelectedBySetting = configuredPkg.equals(env.packageName, ignoreCase = true)
        val roleState = when {
            visActive || roleHeld || doomSelectedBySetting -> AssistantRoleState.ACTIVE_DEFAULT
            configuredPkg.isNotBlank() && !configuredPkg.equals(env.packageName, ignoreCase = true) ->
                AssistantRoleState.OTHER_ASSISTANT_SELECTED
            roleApiSupported && !roleAvailable -> AssistantRoleState.UNAVAILABLE
            else -> AssistantRoleState.UNSET
        }

        val hotword = env.detectHotword(config)
        val snapshot = AssistantStatusSnapshot(
            sdkInt = env.sdkInt,
            roleApiSupported = roleApiSupported,
            roleAvailable = roleAvailable,
            isRoleHeld = roleHeld,
            isVoiceInteractionActive = visActive,
            defaultAssistantPackage = configuredPkg,
            defaultVoiceInteractionComponent = configuredComponent,
            roleState = roleState,
            hotwordCapability = hotword,
            hasMicrophonePermission = env.hasRecordAudioPermission(),
            hasNotificationPermission = env.hasPostNotificationsPermission(),
            isBatteryExempt = env.isIgnoringBatteryOptimizations(),
            wakeServiceRunning = env.isWakeServiceRunning(),
            voiceInteractionServiceBound = AssistantServiceState.voiceInteractionServiceBound.value,
            sessionVisible = AssistantServiceState.sessionVisible.value,
            lastServiceEvent = AssistantServiceState.lastServiceEvent.value
        )
        AssistantServiceState.updateStatus(snapshot)
        return snapshot
    }

    /**
     * Returns the official system `RoleManager.ROLE_ASSISTANT` consent dialog intent on API 29+,
     * or `null` when unavailable (caller should fall back to [createAssistantSettingsIntent]).
     */
    fun createRequestRoleIntent(): Intent? =
        if (env.sdkInt >= Build.VERSION_CODES.Q && env.isRoleAssistantAvailable()) {
            env.createRequestRoleIntent()
        } else {
            null
        }

    /**
     * Returns the official system Assistant / Voice Input settings screen intent.
     */
    fun createAssistantSettingsIntent(): Intent {
        val voiceInput = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (env.canResolveIntent(voiceInput)) return voiceInput
        val manageDefault = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (env.canResolveIntent(manageDefault)) return manageDefault
        return Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    companion object {
        const val SETTING_VOICE_INTERACTION_SERVICE = "voice_interaction_service"
        const val SETTING_ASSISTANT = "assistant"

        internal fun extractPackageName(componentOrPackage: String): String {
            val clean = componentOrPackage.trim()
            if (clean.isEmpty()) return ""
            return clean.substringBefore('/').trim()
        }
    }
}
