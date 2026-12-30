package com.example.voice

/**
 * Pure-Kotlin state machine coordinating DOOM's wake-word modes and future holographic
 * avatar phases:
 *   STANDBY -> WAKE_DETECTED -> HOLOGRAM_APPEARS -> SPEAKING_YES_SIR -> ACTIVE_LISTENING
 *   ACTIVE_LISTENING -> DISMISSING -> STANDBY
 *
 * Also models honest non-active states (MODEL_MISSING, PAUSED_FOR_TTS, OFF).
 */
data class WakeMachineSnapshot(
    val mode: WakeMode = WakeMode.OFF,
    val avatarPhase: AvatarVisualPhase = AvatarVisualPhase.INACTIVE,
    val shouldRunStandbyKws: Boolean = false,
    val shouldRunActiveAsr: Boolean = false,
    val lastDetectedPhrase: String = ""
)

class WakeStateMachine(
    initial: WakeMachineSnapshot = WakeMachineSnapshot()
) {
    var current: WakeMachineSnapshot = initial
        private set

    fun startService(modelsReady: Boolean): WakeMachineSnapshot {
        current = if (modelsReady) {
            WakeMachineSnapshot(
                mode = WakeMode.STANDBY,
                avatarPhase = AvatarVisualPhase.STANDBY,
                shouldRunStandbyKws = true,
                shouldRunActiveAsr = false
            )
        } else {
            WakeMachineSnapshot(
                mode = WakeMode.MODEL_MISSING,
                avatarPhase = AvatarVisualPhase.INACTIVE,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = false
            )
        }
        return current
    }

    fun onWakeDetected(phrase: String, speakYesSir: Boolean): List<WakeMachineSnapshot> {
        val steps = mutableListOf<WakeMachineSnapshot>()
        val detected = WakeMachineSnapshot(
            mode = WakeMode.ACTIVE_LISTENING,
            avatarPhase = AvatarVisualPhase.WAKE_DETECTED,
            shouldRunStandbyKws = false,
            shouldRunActiveAsr = false,
            lastDetectedPhrase = phrase
        )
        val hologram = detected.copy(avatarPhase = AvatarVisualPhase.HOLOGRAM_APPEARS)
        steps.add(detected)
        steps.add(hologram)
        if (speakYesSir) {
            val speaking = hologram.copy(
                mode = WakeMode.PAUSED_FOR_TTS,
                avatarPhase = AvatarVisualPhase.SPEAKING_YES_SIR,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = false
            )
            steps.add(speaking)
            current = speaking
        } else {
            val active = hologram.copy(
                mode = WakeMode.ACTIVE_LISTENING,
                avatarPhase = AvatarVisualPhase.ACTIVE_LISTENING,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = true
            )
            steps.add(active)
            current = active
        }
        return steps
    }

    fun onTtsStarted(): WakeMachineSnapshot {
        current = when (current.mode) {
            WakeMode.ACTIVE_LISTENING, WakeMode.PAUSED_FOR_TTS -> current.copy(
                mode = WakeMode.PAUSED_FOR_TTS,
                avatarPhase = if (current.avatarPhase == AvatarVisualPhase.SPEAKING_YES_SIR) {
                    AvatarVisualPhase.SPEAKING_YES_SIR
                } else {
                    current.avatarPhase
                },
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = false
            )
            WakeMode.STANDBY -> current.copy(
                mode = WakeMode.PAUSED_FOR_TTS,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = false
            )
            else -> current
        }
        return current
    }

    fun onTtsFinished(resumeToActive: Boolean, modelsReady: Boolean): WakeMachineSnapshot {
        current = when {
            current.mode == WakeMode.OFF -> current
            resumeToActive -> WakeMachineSnapshot(
                mode = WakeMode.ACTIVE_LISTENING,
                avatarPhase = AvatarVisualPhase.ACTIVE_LISTENING,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = true,
                lastDetectedPhrase = current.lastDetectedPhrase
            )
            modelsReady -> WakeMachineSnapshot(
                mode = WakeMode.STANDBY,
                avatarPhase = AvatarVisualPhase.STANDBY,
                shouldRunStandbyKws = true,
                shouldRunActiveAsr = false
            )
            else -> WakeMachineSnapshot(
                mode = WakeMode.MODEL_MISSING,
                avatarPhase = AvatarVisualPhase.INACTIVE,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = false
            )
        }
        return current
    }

    fun onSleepRequested(modelsReady: Boolean): List<WakeMachineSnapshot> {
        val dismissing = WakeMachineSnapshot(
            mode = if (modelsReady) WakeMode.STANDBY else WakeMode.MODEL_MISSING,
            avatarPhase = AvatarVisualPhase.DISMISSING,
            shouldRunStandbyKws = false,
            shouldRunActiveAsr = false
        )
        val settled = startService(modelsReady)
        return listOf(dismissing, settled)
    }

    fun onProcessing(active: Boolean): WakeMachineSnapshot {
        current = if (active) {
            current.copy(
                mode = WakeMode.PROCESSING,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = false
            )
        } else {
            current.copy(
                mode = WakeMode.ACTIVE_LISTENING,
                avatarPhase = AvatarVisualPhase.ACTIVE_LISTENING,
                shouldRunStandbyKws = false,
                shouldRunActiveAsr = true
            )
        }
        return current
    }

    fun stop(): WakeMachineSnapshot {
        current = WakeMachineSnapshot(
            mode = WakeMode.OFF,
            avatarPhase = AvatarVisualPhase.INACTIVE,
            shouldRunStandbyKws = false,
            shouldRunActiveAsr = false
        )
        return current
    }
}
