package com.example.permissions

import com.example.voice.WakeModelInventory

/**
 * Pure centralized readiness evaluator separating core assistant operability, voice input,
 * foreground mic service, acoustic wake-word availability, and optional system integrations.
 *
 * Strictly honest: missing wake-word .tflite models ALWAYS report wakeWordReady = false,
 * without blocking the core assistant or unrelated features.
 */
object ReadinessEvaluator {

    fun evaluate(
        compatibility: DeviceCompatibilityReport,
        permissions: List<PermissionItemState>,
        modelInventory: WakeModelInventory?,
        textOnlyModeAcknowledged: Boolean = false
    ): ReadinessSnapshot {
        val byId = permissions.associateBy { it.id }
        val micReady = byId[PermissionId.RECORD_AUDIO]?.status == PermissionStatus.GRANTED
        val fgsStatus = byId[PermissionId.FOREGROUND_SERVICE]?.status
        val fgsMicStatus = byId[PermissionId.FOREGROUND_SERVICE_MICROPHONE]?.status
        val notifStatus = byId[PermissionId.POST_NOTIFICATIONS]?.status
        val contactsStatus = byId[PermissionId.READ_CONTACTS]?.status
        val a11yReady = byId[PermissionId.ACCESSIBILITY_SERVICE]?.status == PermissionStatus.GRANTED

        val speechCheckOk = compatibility.components
            .firstOrNull { it.id == "speech_rec" }?.available ?: true
        val voiceInputReady = micReady && speechCheckOk

        val fgsOk = fgsStatus == PermissionStatus.GRANTED || fgsStatus == PermissionStatus.NOT_APPLICABLE
        val fgsMicOk = fgsMicStatus == PermissionStatus.GRANTED || fgsMicStatus == PermissionStatus.NOT_APPLICABLE
        val foregroundMicServiceReady = micReady && fgsOk && fgsMicOk

        val enChainReady = modelInventory != null &&
            modelInventory.backbonesReady && modelInventory.englishDoom.usable
        val arChainReady = modelInventory != null &&
            modelInventory.backbonesReady && modelInventory.arabicYaDoom.usable
        val modelsAvailable = enChainReady || arChainReady
        val wakeWordReady = foregroundMicServiceReady && modelsAvailable

        val notifOk = notifStatus == PermissionStatus.GRANTED || notifStatus == PermissionStatus.NOT_APPLICABLE
        val contactsOk = contactsStatus == PermissionStatus.GRANTED
        val optionalIntegrationsReady = notifOk && contactsOk && a11yReady

        val blockingReasons = buildList {
            if (!compatibility.coreCompatible) {
                add("Core device compatibility check failed (requires Android API 24+ and healthy local database).")
            }
            if (!micReady && !textOnlyModeAcknowledged) {
                add("Microphone permission is not granted. Allow Microphone for voice control, or explicitly continue in limited text-only mode.")
            }
        }

        val optionalWarnings = buildList {
            if (!micReady) {
                add("Voice commands and wake service are disabled until Microphone is granted.")
            } else if (!speechCheckOk) {
                add("SpeechRecognizer service not detected — voice dictation may require Google Speech Services.")
            }
            if (!modelsAvailable) {
                add("Acoustic wake-word models are not installed (MODEL_MISSING). Standby wake detection is disabled honestly; manual Activate remains available.")
            }
            if (!a11yReady) {
                add("Accessibility Service is disabled. UI automation and verified WhatsApp Send remain off (composer-only fallback).")
            }
            if (!notifOk) {
                add("Notifications are disabled. Foreground service controls will not appear in the shade on Android 13+.")
            }
            if (!contactsOk) {
                add("Contacts permission is skipped. Manual contact aliases still work inside Memory.")
            }
            if (!compatibility.isArm64) {
                add("Device is not ARM64. LiteRT native acceleration targets arm64-v8a builds.")
            }
        }

        val wakeStatusMsg = when {
            !micReady -> "UNAVAILABLE (MICROPHONE NOT GRANTED)"
            !foregroundMicServiceReady -> "UNAVAILABLE (FGS MICROPHONE BLOCKED)"
            !modelsAvailable -> "MODEL_MISSING (0 VERIFIED WAKE CHAINS)"
            enChainReady && arChainReady ->
                "READY (ENGLISH + ARABIC)"
            enChainReady ->
                "READY (ENGLISH ONLY · ARABIC MISSING)"
            else ->
                "READY (ARABIC ONLY · ENGLISH MISSING)"
        }

        val coreAssistantReady = compatibility.coreCompatible
        val canEnterMainApp = coreAssistantReady && (micReady || textOnlyModeAcknowledged)

        return ReadinessSnapshot(
            coreAssistantReady = coreAssistantReady,
            voiceInputReady = voiceInputReady,
            foregroundMicServiceReady = foregroundMicServiceReady,
            wakeWordReady = wakeWordReady,
            accessibilityReady = a11yReady,
            optionalIntegrationsReady = optionalIntegrationsReady,
            modelsAvailable = modelsAvailable,
            textOnlyModeAcknowledged = textOnlyModeAcknowledged,
            canEnterMainApp = canEnterMainApp,
            wakeWordStatusMessage = wakeStatusMsg,
            blockingReasons = blockingReasons,
            optionalWarnings = optionalWarnings,
            modelInventory = modelInventory
        )
    }
}
