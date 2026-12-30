package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
import com.example.assistant.AssistantInvocationEvent
import com.example.assistant.AssistantInvocationSource
import com.example.assistant.AssistantServiceState
import com.example.assistant.DoomVoiceInteractionSession
import com.example.core.configureAppCheck
import com.example.ui.theme.DoomPalette

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI, ViewModels, or AI calls
        configureAppCheck(this, intent)

        // STEP 2: Edge-to-edge dark system bars matching Doom Special background
        val darkBg = DoomPalette().bg.toArgb()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(darkBg),
            navigationBarStyle = SystemBarStyle.dark(darkBg)
        )

        handleAssistantIntent(intent)

        setContent {
            DoomApp()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAssistantIntent(intent)
    }

    private fun handleAssistantIntent(intent: Intent?) {
        val action = intent?.action ?: return
        val command = intent.getStringExtra(DoomVoiceInteractionSession.EXTRA_ASSIST_COMMAND).orEmpty().trim()
        when (action) {
            Intent.ACTION_ASSIST -> {
                AssistantServiceState.emitInvocation(
                    AssistantInvocationEvent(
                        source = AssistantInvocationSource.ASSIST_INTENT,
                        transcript = command
                    )
                )
            }
            Intent.ACTION_VOICE_COMMAND -> {
                AssistantServiceState.emitInvocation(
                    AssistantInvocationEvent(
                        source = AssistantInvocationSource.VOICE_COMMAND_INTENT,
                        transcript = command
                    )
                )
            }
        }
    }
}
