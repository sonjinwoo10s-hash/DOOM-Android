package com.example.assistant

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AssistantRoleState(val label: String) {
    ACTIVE_DEFAULT("ACTIVE DEFAULT"),
    OTHER_ASSISTANT_SELECTED("OTHER ASSISTANT"),
    UNSET("NOT SET"),
    UNAVAILABLE("UNAVAILABLE")
}

enum class HotwordBackendMode(val label: String) {
    HARDWARE_HOTWORD_UNAVAILABLE("NO HARDWARE HOTWORD"),
    PRIVILEGED_SYSTEM_REQUIRED("SYSTEM APP ONLY"),
    FOREGROUND_LITERT_READY("FOREGROUND LITERT"),
    FOREGROUND_MODEL_MISSING("MODEL MISSING"),
    MANUAL_INVOCATION_ONLY("MANUAL ONLY")
}

data class HotwordCapabilitySnapshot(
    val sdkInt: Int = 0,
    val hasRecordAudio: Boolean = false,
    val isActiveVoiceInteractionService: Boolean = false,
    val isPrivilegedSystemApp: Boolean = false,
    val hasCaptureAudioHotwordPermission: Boolean = false,
    val hardwareHotwordAvailable: Boolean = false,
    val soundTriggerStatus: String = "Unavailable to non-privileged third-party apps on standard Android",
    val wakeModelReady: Boolean = false,
    val usableWakePhrases: List<String> = emptyList(),
    val missingModelSummary: String = "",
    val backendMode: HotwordBackendMode = HotwordBackendMode.MANUAL_INVOCATION_ONLY,
    val honestSummary: String = "Manual assistant invocation only."
)

data class AssistantStatusSnapshot(
    val sdkInt: Int = 0,
    val roleApiSupported: Boolean = false,
    val roleAvailable: Boolean = false,
    val isRoleHeld: Boolean = false,
    val isVoiceInteractionActive: Boolean = false,
    val defaultAssistantPackage: String = "",
    val defaultVoiceInteractionComponent: String = "",
    val roleState: AssistantRoleState = AssistantRoleState.UNSET,
    val hotwordCapability: HotwordCapabilitySnapshot = HotwordCapabilitySnapshot(),
    val hasMicrophonePermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val isBatteryExempt: Boolean = false,
    val wakeServiceRunning: Boolean = false,
    val voiceInteractionServiceBound: Boolean = false,
    val sessionVisible: Boolean = false,
    val lastServiceEvent: String = "Assistant idle",
    val lastInvocationSource: String = "",
    val lastAssistTimestampMs: Long = 0L
) {
    val isDoomDefaultAssistant: Boolean
        get() = roleState == AssistantRoleState.ACTIVE_DEFAULT
}

enum class AssistantInvocationSource(val label: String) {
    VOICE_INTERACTION_SESSION("System Assist Overlay"),
    ASSIST_INTENT("Assist Gesture / Hardware Key"),
    VOICE_COMMAND_INTENT("Voice Command Intent"),
    WAKE_SERVICE("Foreground Wake Service"),
    MANUAL_UI("In-App Control")
}

data class AssistantInvocationEvent(
    val source: AssistantInvocationSource,
    val transcript: String = "",
    val assistContextSummary: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Process-local reactive bridge connecting DoomVoiceInteractionService,
 * DoomVoiceInteractionSession, MainActivity assist intents, BootReceiver, and Compose UI.
 */
object AssistantServiceState {

    private val _status = MutableStateFlow(AssistantStatusSnapshot())
    val status: StateFlow<AssistantStatusSnapshot> = _status.asStateFlow()

    private val _voiceInteractionServiceBound = MutableStateFlow(false)
    val voiceInteractionServiceBound: StateFlow<Boolean> = _voiceInteractionServiceBound.asStateFlow()

    private val _sessionVisible = MutableStateFlow(false)
    val sessionVisible: StateFlow<Boolean> = _sessionVisible.asStateFlow()

    private val _lastServiceEvent = MutableStateFlow("Assistant idle")
    val lastServiceEvent: StateFlow<String> = _lastServiceEvent.asStateFlow()

    private val _invocations = MutableSharedFlow<AssistantInvocationEvent>(extraBufferCapacity = 16)
    val invocations: SharedFlow<AssistantInvocationEvent> = _invocations.asSharedFlow()

    fun updateStatus(snapshot: AssistantStatusSnapshot) {
        _status.value = snapshot.copy(
            voiceInteractionServiceBound = _voiceInteractionServiceBound.value,
            sessionVisible = _sessionVisible.value,
            lastServiceEvent = _lastServiceEvent.value
        )
    }

    fun setServiceBound(bound: Boolean, eventNote: String) {
        _voiceInteractionServiceBound.value = bound
        _lastServiceEvent.value = eventNote
        _status.value = _status.value.copy(
            voiceInteractionServiceBound = bound,
            lastServiceEvent = eventNote
        )
    }

    fun setSessionVisible(visible: Boolean, eventNote: String? = null) {
        _sessionVisible.value = visible
        val note = eventNote ?: _lastServiceEvent.value
        _lastServiceEvent.value = note
        _status.value = _status.value.copy(
            sessionVisible = visible,
            lastServiceEvent = note
        )
    }

    fun recordEvent(note: String) {
        _lastServiceEvent.value = note
        _status.value = _status.value.copy(lastServiceEvent = note)
    }

    fun emitInvocation(event: AssistantInvocationEvent) {
        _lastServiceEvent.value = "Invoked via ${event.source.label}"
        _status.value = _status.value.copy(
            lastInvocationSource = event.source.label,
            lastAssistTimestampMs = event.timestampMs,
            lastServiceEvent = _lastServiceEvent.value
        )
        _invocations.tryEmit(event)
    }

    fun resetForTest() {
        _voiceInteractionServiceBound.value = false
        _sessionVisible.value = false
        _lastServiceEvent.value = "Assistant idle"
        _status.value = AssistantStatusSnapshot()
    }
}
