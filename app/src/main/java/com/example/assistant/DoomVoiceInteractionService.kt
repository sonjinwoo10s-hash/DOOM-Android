package com.example.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import com.example.voice.DoomSpeechState

/**
 * Official Android system assistant entry point registered via
 * `android.permission.BIND_VOICE_INTERACTION` and `@xml/doom_voice_interaction_service`.
 *
 * Lifecycle guarantees:
 * - Never runs unrestricted background microphone loops.
 * - Never claims hardware DSP hotword support for non-privileged installs.
 * - Refreshes honest capability & role status on ready/shutdown and exposes state reactively.
 */
class DoomVoiceInteractionService : VoiceInteractionService() {

    private var ready = false

    override fun onCreate() {
        super.onCreate()
        ready = false
        AssistantServiceState.setServiceBound(true, "VoiceInteractionService created")
    }

    override fun onReady() {
        super.onReady()
        ready = true
        val detector = HotwordCapabilityDetector(
            AndroidHotwordEnvironment(applicationContext) { DoomSpeechState.wakeConfig.value }
        )
        val cap = detector.detect(DoomSpeechState.wakeConfig.value)
        AssistantServiceState.setServiceBound(
            true,
            "VoiceInteractionService ready · ${cap.backendMode.label}"
        )
        AssistantRoleManager(AndroidAssistantEnvironment(applicationContext))
            .inspectStatus(DoomSpeechState.wakeConfig.value)
    }

    override fun onShutdown() {
        ready = false
        AssistantServiceState.setServiceBound(false, "VoiceInteractionService shut down")
        super.onShutdown()
    }

    override fun onDestroy() {
        ready = false
        AssistantServiceState.setServiceBound(false, "VoiceInteractionService destroyed")
        super.onDestroy()
    }

    fun isAssistantReady(): Boolean = ready

    /**
     * Explicitly shows the official assistant overlay session (only when the system has bound and
     * marked this service ready).
     */
    fun openOverlaySession(args: Bundle = Bundle()): Boolean {
        if (!ready) return false
        return runCatching {
            showSession(args, VoiceInteractionSession.SHOW_WITH_ASSIST)
            true
        }.getOrDefault(false)
    }
}
