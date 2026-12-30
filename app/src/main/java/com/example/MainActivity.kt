package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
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

        setContent {
            DoomApp()
        }
    }
}
