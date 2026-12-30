package com.example.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.voice.DoomSpeechState

/**
 * Lightweight lifecycle receiver refreshing honest assistant role & hotword capability status
 * after device reboot or app update. Strictly obeys Android 12+ background foreground-service
 * restrictions: never starts a blocked microphone foreground service from the background.
 */
class DoomAssistantBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val appContext = context.applicationContext
        val roleManager = AssistantRoleManager(AndroidAssistantEnvironment(appContext))
        val status = roleManager.inspectStatus(DoomSpeechState.wakeConfig.value)
        val note = when (action) {
            Intent.ACTION_BOOT_COMPLETED ->
                "Boot completed · role=${status.roleState.label} · wake requires manual start on Android 12+"
            else ->
                "App updated · role=${status.roleState.label}"
        }
        AssistantServiceState.recordEvent(note)
    }
}
