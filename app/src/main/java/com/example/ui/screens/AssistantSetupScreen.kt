package com.example.ui.screens

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.assistant.AssistantRoleState
import com.example.assistant.AssistantStatusSnapshot
import com.example.assistant.HotwordBackendMode
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DoomAmbientBackdrop
import com.example.ui.components.DoomIdentityBadge
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.components.DoomStatusBadge
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import java.util.Locale

@Composable
fun AssistantSetupScreen(
    status: AssistantStatusSnapshot,
    onCreateRoleIntent: () -> android.content.Intent?,
    onOpenAssistantSettings: () -> Unit,
    onRefreshStatus: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val pal = LocalDoomPalette.current
    var roleFeedback by remember { mutableStateOf<String?>(null) }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        roleFeedback = if (result.resultCode == Activity.RESULT_OK) {
            "System assistant role granted to DOOM."
        } else {
            "Default assistant request cancelled or not granted. You can change it anytime in Assistant Settings."
        }
        onRefreshStatus()
    }

    val roleBadgeColor = when (status.roleState) {
        AssistantRoleState.ACTIVE_DEFAULT -> pal.green
        AssistantRoleState.OTHER_ASSISTANT_SELECTED -> pal.acc2
        AssistantRoleState.UNSET -> pal.pri
        AssistantRoleState.UNAVAILABLE -> pal.red
    }

    DoomAmbientBackdrop(modifier = modifier) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(pal.panel.copy(alpha = 0.96f), pal.obsidianVoid.copy(alpha = 0.96f))
                            )
                        )
                        .border(1.dp, pal.borderB.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("assistant_setup_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = pal.white
                        )
                    }
                    DoomIdentityBadge(size = 40.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.assistant_setup_title).uppercase(Locale.US),
                            style = MaterialTheme.typography.titleSmall,
                            color = pal.white,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "VoiceInteractionService · API ${status.sdkInt}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = pal.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DoomStatusBadge(
                        label = status.roleState.label,
                        color = roleBadgeColor,
                        pulse = status.isDoomDefaultAssistant
                    )
                }
            }

            item {
                ChamferPanel(
                    title = "NATIVE SYSTEM ASSISTANT",
                    code = if (status.roleApiSupported) "ROLE_ASSISTANT" else "LEGACY SETTINGS",
                    headerIcon = Icons.Default.SmartToy,
                    accent = roleBadgeColor
                ) {
                    Text(
                        text = "DOOM integrates with Android's official VoiceInteractionService and VoiceInteractionSession APIs. Accessibility is never used as a substitute for system assistant registration.",
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textMed
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    val currentSummary = when (status.roleState) {
                        AssistantRoleState.ACTIVE_DEFAULT ->
                            "DOOM is registered as your active system assistant."
                        AssistantRoleState.OTHER_ASSISTANT_SELECTED ->
                            "Another assistant is currently selected: ${status.defaultAssistantPackage.ifBlank { "unknown package" }}."
                        AssistantRoleState.UNSET ->
                            "No default digital assistant is currently assigned."
                        AssistantRoleState.UNAVAILABLE ->
                            "Android RoleManager reported ROLE_ASSISTANT is unavailable on this device."
                    }

                    AssistantReadoutRow(
                        label = "Current Default Assistant",
                        value = currentSummary,
                        accent = roleBadgeColor
                    )

                    if (roleFeedback != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        AssistantReadoutRow(
                            label = "Last Request Result",
                            value = roleFeedback.orEmpty(),
                            accent = pal.pri
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    DoomPrimaryButton(
                        text = stringResource(R.string.assistant_set_default).uppercase(Locale.US),
                        icon = Icons.Default.SmartToy,
                        onClick = {
                            val roleIntent = onCreateRoleIntent()
                            if (roleIntent != null) {
                                runCatching { roleLauncher.launch(roleIntent) }
                                    .onFailure {
                                        roleFeedback = "Could not launch system role dialog; opening Assistant Settings."
                                        onOpenAssistantSettings()
                                    }
                            } else {
                                roleFeedback = "Direct role prompt unavailable on this Android version/device. Opening Assistant Settings."
                                onOpenAssistantSettings()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("set_default_assistant_button")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DoomSecondaryButton(
                            text = stringResource(R.string.assistant_open_settings).uppercase(Locale.US),
                            icon = Icons.Default.Settings,
                            onClick = onOpenAssistantSettings,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("open_assistant_settings_button")
                        )
                        DoomSecondaryButton(
                            text = "REFRESH",
                            icon = Icons.Default.Refresh,
                            onClick = onRefreshStatus,
                            modifier = Modifier.testTag("refresh_assistant_status_button")
                        )
                    }
                }
            }

            item {
                val hw = status.hotwordCapability
                val hwColor = when (hw.backendMode) {
                    HotwordBackendMode.FOREGROUND_LITERT_READY -> pal.green
                    HotwordBackendMode.FOREGROUND_MODEL_MISSING -> pal.acc2
                    HotwordBackendMode.MANUAL_INVOCATION_ONLY -> pal.red
                    else -> pal.acc2
                }
                ChamferPanel(
                    title = "WAKE-WORD & HOTWORD STATUS",
                    code = hw.backendMode.label,
                    headerIcon = Icons.Default.GraphicEq,
                    accent = hwColor
                ) {
                    Text(
                        text = hw.honestSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.text
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    AssistantReadoutRow(
                        label = "Hardware DSP / SoundTrigger",
                        value = hw.soundTriggerStatus,
                        accent = pal.acc2
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    AssistantReadoutRow(
                        label = "LiteRT Acoustic Models",
                        value = if (hw.wakeModelReady) {
                            "Verified: ${hw.usableWakePhrases.joinToString(" / ")}"
                        } else {
                            "Not ready (${hw.missingModelSummary.ifBlank { "missing .tflite files" }})"
                        },
                        accent = if (hw.wakeModelReady) pal.green else pal.acc2
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Android 12+ policy: DOOM never silently starts continuous background microphone capture without explicit user activation and a visible foreground notification.",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textDim
                    )
                }
            }

            item {
                ChamferPanel(
                    title = "BACKGROUND & PERMISSION READINESS",
                    code = if (status.voiceInteractionServiceBound) "BOUND" else "IDLE",
                    headerIcon = Icons.Default.Security,
                    accent = pal.pri
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistantStatusChipRow(
                            icon = Icons.Default.Mic,
                            title = "Microphone (RECORD_AUDIO)",
                            subtitle = if (status.hasMicrophonePermission) "Granted for voice input & foreground wake" else "Required for voice commands",
                            badge = if (status.hasMicrophonePermission) "GRANTED" else "MISSING",
                            badgeColor = if (status.hasMicrophonePermission) pal.green else pal.red
                        )
                        AssistantStatusChipRow(
                            icon = Icons.Default.Notifications,
                            title = "Notifications (POST_NOTIFICATIONS)",
                            subtitle = if (status.hasNotificationPermission) "Allowed for foreground service controls" else "Recommended for Android 13+ wake controls",
                            badge = if (status.hasNotificationPermission) "GRANTED" else "LIMITED",
                            badgeColor = if (status.hasNotificationPermission) pal.green else pal.acc2
                        )
                        AssistantStatusChipRow(
                            icon = Icons.Default.SmartToy,
                            title = "VoiceInteractionService",
                            subtitle = status.lastServiceEvent,
                            badge = if (status.voiceInteractionServiceBound) "BOUND" else "STANDBY",
                            badgeColor = if (status.voiceInteractionServiceBound) pal.green else pal.textDim
                        )
                        AssistantStatusChipRow(
                            icon = Icons.Default.GraphicEq,
                            title = "Foreground Wake Service",
                            subtitle = if (status.wakeServiceRunning) "Active foreground notification running" else "Stopped (manual start only)",
                            badge = if (status.wakeServiceRunning) "RUNNING" else "OFF",
                            badgeColor = if (status.wakeServiceRunning) pal.green else pal.textDim
                        )
                        AssistantStatusChipRow(
                            icon = Icons.Default.Settings,
                            title = "Battery Optimization Exemption",
                            subtitle = if (status.isBatteryExempt) "Exempt from aggressive Doze kills" else "Standard Doze rules apply",
                            badge = if (status.isBatteryExempt) "EXEMPT" else "OPTIMIZED",
                            badgeColor = if (status.isBatteryExempt) pal.green else pal.acc2
                        )
                    }
                    if (status.lastInvocationSource.isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Last invocation: ${status.lastInvocationSource}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = pal.pri
                        )
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "SUPPORTED INVOCATION PATHS",
                    code = "API 24+",
                    headerIcon = Icons.Default.TouchApp,
                    accent = pal.acc
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("• Assist gesture / power-button hold (once DOOM is set as default assistant)", style = MaterialTheme.typography.bodySmall, color = pal.text)
                        Text("• System ACTION_ASSIST & ACTION_VOICE_COMMAND intents", style = MaterialTheme.typography.bodySmall, color = pal.text)
                        Text("• Foreground wake-word service (requires verified .tflite models & user tap)", style = MaterialTheme.typography.bodySmall, color = pal.text)
                        Text("• In-app Voice button & active command console", style = MaterialTheme.typography.bodySmall, color = pal.text)
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantReadoutRow(
    label: String,
    value: String,
    accent: Color
) {
    val pal = LocalDoomPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(pal.obsidianVoid.copy(alpha = 0.78f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = label.uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMonoFontFamily,
            color = accent
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = pal.white
        )
    }
}

@Composable
private fun AssistantStatusChipRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String,
    badgeColor: Color
) {
    val pal = LocalDoomPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(pal.obsidianVoid.copy(alpha = 0.72f))
            .border(1.dp, badgeColor.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = badgeColor,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = pal.white, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = pal.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(modifier = Modifier.width(4.dp))
        DoomStatusBadge(label = badge, color = badgeColor)
    }
}
