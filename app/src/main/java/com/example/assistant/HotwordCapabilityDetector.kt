package com.example.assistant

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.service.voice.VoiceInteractionService
import androidx.core.content.ContextCompat
import com.example.voice.WakeModelInventory
import com.example.voice.WakeWordConfig
import com.example.voice.WakeWordModelStore

/**
 * Injectable environment interface so hotword capability checks can be verified
 * deterministically in Robolectric tests without fabricating DSP hardware support.
 */
interface HotwordEnvironment {
    val sdkInt: Int
    fun hasRecordAudioPermission(): Boolean
    fun isVoiceInteractionServiceActive(): Boolean
    fun isPrivilegedSystemApp(): Boolean
    fun hasCaptureAudioHotwordPermission(): Boolean
    fun inspectWakeModels(): WakeModelInventory
}

class AndroidHotwordEnvironment(
    private val context: Context,
    private val wakeConfigProvider: () -> WakeWordConfig = { WakeWordConfig() }
) : HotwordEnvironment {

    private val appContext = context.applicationContext

    override val sdkInt: Int
        get() = Build.VERSION.SDK_INT

    override fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    override fun isVoiceInteractionServiceActive(): Boolean {
        val component = ComponentName(appContext, DoomVoiceInteractionService::class.java)
        return runCatching {
            VoiceInteractionService.isActiveService(appContext, component)
        }.getOrDefault(false)
    }

    override fun isPrivilegedSystemApp(): Boolean {
        val flags = appContext.applicationInfo.flags
        return (flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    }

    override fun hasCaptureAudioHotwordPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            PERMISSION_CAPTURE_AUDIO_HOTWORD
        ) == PackageManager.PERMISSION_GRANTED

    override fun inspectWakeModels(): WakeModelInventory =
        WakeWordModelStore(appContext).inspect(wakeConfigProvider())

    companion object {
        const val PERMISSION_CAPTURE_AUDIO_HOTWORD = "android.permission.CAPTURE_AUDIO_HOTWORD"
    }
}

/**
 * Honestly evaluates what wake-word / hotword backends are genuinely available on the device.
 *
 * Strictly enforces:
 * - Standard third-party apps on Android do NOT hold privileged CAPTURE_AUDIO_HOTWORD or
 *   AlwaysOnHotwordDetector / SoundTrigger DSP enrollment access.
 * - Never claims hardware DSP hotword is active unless the app truly is privileged and permitted.
 * - Reports local LiteRT foreground wake-word readiness only when verified .tflite files exist.
 */
class HotwordCapabilityDetector(
    private val env: HotwordEnvironment
) {
    fun detect(config: WakeWordConfig = WakeWordConfig()): HotwordCapabilitySnapshot {
        val hasMic = env.hasRecordAudioPermission()
        val visActive = env.isVoiceInteractionServiceActive()
        val privileged = env.isPrivilegedSystemApp()
        val hasHotwordPerm = env.hasCaptureAudioHotwordPermission()
        val inventory = env.inspectWakeModels()
        val usableHeads = if (inventory.backbonesReady) inventory.usableHeads(config) else emptyList()
        val modelReady = inventory.backbonesReady && usableHeads.isNotEmpty()
        val usablePhrases = usableHeads.map { it.displayPhrase }

        // Even if privileged, standard app builds do not ship a verified isolated HotwordDetectionService model.
        val hardwareHotwordAvailable = false

        val soundTriggerStatus = when {
            privileged && hasHotwordPerm ->
                "Privileged hotword permission present, but no OEM DSP SoundModel / HotwordDetectionService binary is bundled."
            env.sdkInt >= Build.VERSION_CODES.S ->
                "SoundTrigger / HotwordDetectionService DSP access requires privileged OEM/system permissions (CAPTURE_AUDIO_HOTWORD). Unavailable to standard APK installs."
            else ->
                "Always-on DSP SoundTrigger hotword requires privileged system permissions unavailable to standard third-party apps."
        }

        val backendMode = when {
            !hasMic -> HotwordBackendMode.MANUAL_INVOCATION_ONLY
            modelReady -> HotwordBackendMode.FOREGROUND_LITERT_READY
            privileged && !hasHotwordPerm -> HotwordBackendMode.PRIVILEGED_SYSTEM_REQUIRED
            else -> HotwordBackendMode.FOREGROUND_MODEL_MISSING
        }

        val honestSummary = when (backendMode) {
            HotwordBackendMode.FOREGROUND_LITERT_READY ->
                "Hardware DSP hotword unavailable. Verified foreground LiteRT wake engine ready (${usablePhrases.joinToString(" / ")}) via active microphone notification service."
            HotwordBackendMode.FOREGROUND_MODEL_MISSING ->
                "Hardware DSP hotword unavailable to third-party apps, and local LiteRT .tflite wake models are missing (${inventory.missingFilesSummary}). Use manual Activate or system Assist gesture."
            HotwordBackendMode.MANUAL_INVOCATION_ONLY ->
                "Microphone permission not granted. Wake-word monitoring is disabled; use text input or grant RECORD_AUDIO to enable voice invocation."
            HotwordBackendMode.PRIVILEGED_SYSTEM_REQUIRED ->
                "System CAPTURE_AUDIO_HOTWORD privilege required for hardware DSP hotword. Use foreground service or manual Assist invocation."
            HotwordBackendMode.HARDWARE_HOTWORD_UNAVAILABLE ->
                "Hardware hotword unavailable. Use foreground wake service or manual Assist gesture."
        }

        return HotwordCapabilitySnapshot(
            sdkInt = env.sdkInt,
            hasRecordAudio = hasMic,
            isActiveVoiceInteractionService = visActive,
            isPrivilegedSystemApp = privileged,
            hasCaptureAudioHotwordPermission = hasHotwordPerm,
            hardwareHotwordAvailable = hardwareHotwordAvailable,
            soundTriggerStatus = soundTriggerStatus,
            wakeModelReady = modelReady,
            usableWakePhrases = usablePhrases,
            missingModelSummary = inventory.missingFilesSummary,
            backendMode = backendMode,
            honestSummary = honestSummary
        )
    }
}
