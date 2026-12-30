package com.example.voice

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WakeMode {
    OFF,
    STANDBY,
    MODEL_MISSING,
    PAUSED_FOR_TTS,
    ACTIVE_LISTENING,
    PROCESSING
}

sealed interface VoiceServiceEvent {
    data class WakeActivated(val phrase: String = "DOOM", val score: Float = 1f, val latencyMs: Long = 0L) : VoiceServiceEvent
    data object SleepRequested : VoiceServiceEvent
    data object InterruptRequested : VoiceServiceEvent
    data class ActiveCommand(val transcript: String) : VoiceServiceEvent
    data class StatusNote(val message: String) : VoiceServiceEvent
    data object FalseActivationReported : VoiceServiceEvent
    data object MissedActivationReported : VoiceServiceEvent
}

/**
 * Process-local reactive bus linking DoomWakeService (LiteRT acoustic standby + active ASR),
 * DoomVoiceManager (TTS callbacks), DoomViewModel, HUD overlays, and future avatar bridges.
 */
object DoomSpeechState {

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _wakeMode = MutableStateFlow(WakeMode.OFF)
    val wakeMode: StateFlow<WakeMode> = _wakeMode.asStateFlow()

    private val _avatarPhase = MutableStateFlow(AvatarVisualPhase.INACTIVE)
    val avatarPhase: StateFlow<AvatarVisualPhase> = _avatarPhase.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _micAmplitude = MutableStateFlow(0f)
    val micAmplitude: StateFlow<Float> = _micAmplitude.asStateFlow()

    private val _micIndicatorActive = MutableStateFlow(false)
    val micIndicatorActive: StateFlow<Boolean> = _micIndicatorActive.asStateFlow()

    private val _statusLine = MutableStateFlow("Wake service offline")
    val statusLine: StateFlow<String> = _statusLine.asStateFlow()

    private val _wakeTelemetry = MutableStateFlow(WakeTelemetrySnapshot())
    val wakeTelemetry: StateFlow<WakeTelemetrySnapshot> = _wakeTelemetry.asStateFlow()

    private val _wakeConfig = MutableStateFlow(WakeWordConfig())
    val wakeConfig: StateFlow<WakeWordConfig> = _wakeConfig.asStateFlow()

    private val _ttsActive = MutableStateFlow(false)
    val ttsActive: StateFlow<Boolean> = _ttsActive.asStateFlow()

    private val _events = MutableSharedFlow<VoiceServiceEvent>(extraBufferCapacity = 24)
    val events: SharedFlow<VoiceServiceEvent> = _events.asSharedFlow()

    @Volatile
    var avatarBridge: AvatarVisualBridge? = null

    @Volatile
    var configuredLocale: String = "ar-EG"

    @Volatile
    var configuredWakePhrase: String = "DOOM"

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
        if (!running) {
            _wakeMode.value = WakeMode.OFF
            setAvatarPhase(AvatarVisualPhase.INACTIVE)
            _micIndicatorActive.value = false
            _micAmplitude.value = 0f
            _liveTranscript.value = ""
            _statusLine.value = "Wake service offline"
        }
    }

    fun setWakeMode(mode: WakeMode, status: String? = null) {
        _wakeMode.value = mode
        if (status != null) _statusLine.value = status
    }

    fun setAvatarPhase(phase: AvatarVisualPhase, phrase: String = "") {
        _avatarPhase.value = phase
        avatarBridge?.onPhaseChanged(phase, phrase)
    }

    fun setLiveTranscript(text: String) {
        _liveTranscript.value = text
    }

    fun setMicState(active: Boolean, amplitude: Float) {
        _micIndicatorActive.value = active
        _micAmplitude.value = amplitude.coerceIn(0f, 1f)
    }

    fun setStatus(text: String) {
        _statusLine.value = text
    }

    fun updateTelemetry(snapshot: WakeTelemetrySnapshot) {
        _wakeTelemetry.value = snapshot
    }

    fun updateWakeConfig(config: WakeWordConfig) {
        _wakeConfig.value = config.sanitized
    }

    fun setTtsActive(active: Boolean) {
        _ttsActive.value = active
    }

    fun recordStopReason(reason: String) {
        _wakeTelemetry.value = _wakeTelemetry.value.copy(lastStopReason = reason)
    }

    fun recordFalseActivation() {
        val cur = _wakeTelemetry.value
        _wakeTelemetry.value = cur.copy(falseActivationCount = cur.falseActivationCount + 1L)
        emitEvent(VoiceServiceEvent.FalseActivationReported)
    }

    fun recordMissedActivation() {
        val cur = _wakeTelemetry.value
        _wakeTelemetry.value = cur.copy(missedActivationCount = cur.missedActivationCount + 1L)
        emitEvent(VoiceServiceEvent.MissedActivationReported)
    }

    fun emitEvent(event: VoiceServiceEvent) {
        _events.tryEmit(event)
    }
}
