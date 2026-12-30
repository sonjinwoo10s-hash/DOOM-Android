package com.example.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Official Android VoiceInteractionSessionService creating [DoomVoiceInteractionSession]
 * whenever the user invokes DOOM via power/home gesture, assist key, or system assistant call.
 */
class DoomVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        DoomVoiceInteractionSession(this)
}
