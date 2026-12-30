package com.example.ui.screens

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DoomPreferences
import com.example.ui.components.ChamferPanel
import com.example.ui.theme.AccentPresets
import com.example.ui.theme.LocalDoomPalette
import com.example.update.DoomUpdatePanel
import com.example.update.UpdateUiState
import com.example.voice.WakeTelemetrySnapshot

@Composable
fun SettingsScreen(
    prefs: DoomPreferences,
    onAssistantName: (String) -> Unit,
    onUserName: (String) -> Unit,
    onAccentHex: (String) -> Unit,
    onHudStyle: (String) -> Unit,
    onCueVolume: (Int) -> Unit,
    onTestCue: () -> Unit,
    onVoiceOutput: (Boolean) -> Unit,
    onSpeechPitch: (Float) -> Unit,
    onSpeechRate: (Float) -> Unit,
    onSpeechLocale: (String) -> Unit,
    onWakePhrase: (String) -> Unit,
    wakeTelemetry: WakeTelemetrySnapshot,
    onArabicWakeEnabled: (Boolean) -> Unit,
    onWakeSensitivity: (Float) -> Unit,
    onWakeCooldownMs: (Long) -> Unit,
    onTtsTailGuardMs: (Long) -> Unit,
    onReportFalseWake: () -> Unit,
    onReportMissedWake: () -> Unit,
    onRefreshWakeModels: () -> Unit,
    onBriefingCity: (String) -> Unit,
    onBriefingEnabled: (Boolean) -> Unit,
    onQuietHours: (String) -> Unit,
    onClearChat: () -> Unit,
    onOpenPermissionCenter: () -> Unit = {},
    onOpenOfflineAi: () -> Unit = {},
    updateState: UpdateUiState = UpdateUiState(),
    onCheckForUpdates: () -> Unit = {},
    onDownloadAndInstall: () -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onInstallVerified: () -> Unit = {},
    onDismissUpdate: () -> Unit = {},
    onUpdateIntervalHoursChanged: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    var assistantDraft by remember(prefs.assistantName) { mutableStateOf(prefs.assistantName) }
    var userDraft by remember(prefs.userName) { mutableStateOf(prefs.userName) }
    var wakeDraft by remember(prefs.wakePhrase) { mutableStateOf(prefs.wakePhrase) }
    var cityDraft by remember(prefs.briefingCity) { mutableStateOf(prefs.briefingCity) }
    var quietDraft by remember(prefs.quietHours) { mutableStateOf(prefs.quietHours) }

    LazyColumn(
        modifier = modifier.fillMaxSize().background(pal.bg),
        contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ChamferPanel(title = "PERMISSIONS & READINESS", code = "AUDIT") {
                Text(
                    text = "Inspect microphone, notifications, contacts, Accessibility, battery settings, and Device Admin policy status.",
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textDim
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenPermissionCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_permission_center_button")
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = pal.pri, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("OPEN PERMISSION CENTER", style = MaterialTheme.typography.labelSmall, color = pal.pri)
                }
            }
        }

        item {
            DoomUpdatePanel(
                state = updateState,
                onCheckForUpdates = onCheckForUpdates,
                onDownloadAndInstall = onDownloadAndInstall,
                onCancelDownload = onCancelDownload,
                onInstallVerified = onInstallVerified,
                onDismissUpdate = onDismissUpdate,
                onIntervalHoursChanged = onUpdateIntervalHoursChanged
            )
        }

        item {
            ChamferPanel(title = stringResource(R.string.panel_controls), code = "MARK LVII") {
                OutlinedTextField(
                    value = assistantDraft,
                    onValueChange = { assistantDraft = it },
                    label = { Text("Assistant identity") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = userDraft,
                    onValueChange = { userDraft = it },
                    label = { Text("Your name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = wakeDraft,
                    onValueChange = { wakeDraft = it },
                    label = { Text("Primary wake phrase (default DOOM)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        onAssistantName(assistantDraft)
                        onUserName(userDraft)
                        onWakePhrase(wakeDraft)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark),
                    modifier = Modifier.align(Alignment.End).testTag("save_identity_button")
                ) { Text(stringResource(R.string.save)) }
            }
        }

        item {
            ChamferPanel(title = "SPEECH & ARABIC RECOGNITION", code = prefs.speechLocale.uppercase()) {
                Text("Recognition language priority", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("ar-EG" to "AR (EG)", "en-US" to "EN (US)", "auto" to "SYSTEM").forEach { (id, label) ->
                        val active = prefs.speechLocale == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (active) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(3.dp))
                                .clickable { onSpeechLocale(id) }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) pal.pri else pal.textDim)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Local deterministic core matches Egyptian Arabic, Modern Standard Arabic, English, and mixed commands with zero cloud dependency.",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
            }
        }

        item {
            val inv = wakeTelemetry.modelInventory
            ChamferPanel(title = "ACOUSTIC WAKE ENGINE (LITERT)", code = wakeTelemetry.engineStatus.name) {
                if (inv != null) {
                    listOf(inv.melSpectrogram, inv.embeddingModel, inv.englishDoom, inv.arabicYaDoom).forEach { m ->
                        val color = if (m.usable) pal.green else pal.red
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(m.displayName, style = MaterialTheme.typography.bodySmall, color = pal.white)
                                Text("${m.fileName} · ${m.detail}", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                            }
                            Text(if (m.usable) "READY" else "MISSING", style = MaterialTheme.typography.labelSmall, color = color)
                        }
                    }
                } else {
                    Text("Model inventory pending.", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Arabic wake phrase (\"يا دوم\")", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                        Text("Active only when ya_doom_ar.tflite is installed", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                    }
                    Switch(
                        checked = prefs.arabicWakeEnabled,
                        onCheckedChange = onArabicWakeEnabled,
                        colors = SwitchDefaults.colors(checkedThumbColor = pal.dark, checkedTrackColor = pal.pri)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                val threshold = (0.95f - prefs.wakeSensitivity * 0.65f).coerceIn(0.25f, 0.90f)
                Text(
                    "Sensitivity (${String.format("%.2f", prefs.wakeSensitivity)} · threshold ${String.format("%.2f", threshold)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
                Slider(
                    value = prefs.wakeSensitivity,
                    onValueChange = onWakeSensitivity,
                    valueRange = 0.10f..0.95f,
                    colors = SliderDefaults.colors(thumbColor = pal.pri, activeTrackColor = pal.pri)
                )
                Text("Cooldown (${prefs.wakeCooldownMs} ms)", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                Slider(
                    value = prefs.wakeCooldownMs.toFloat(),
                    onValueChange = { onWakeCooldownMs(it.toLong()) },
                    valueRange = 1000f..8000f,
                    colors = SliderDefaults.colors(thumbColor = pal.acc2, activeTrackColor = pal.acc2)
                )
                Text("TTS tail guard (${prefs.ttsTailGuardMs} ms)", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                Slider(
                    value = prefs.ttsTailGuardMs.toFloat(),
                    onValueChange = { onTtsTailGuardMs(it.toLong()) },
                    valueRange = 250f..2000f,
                    colors = SliderDefaults.colors(thumbColor = pal.acc2, activeTrackColor = pal.acc2)
                )
                Spacer(modifier = Modifier.height(6.dp))
                val latText = if (wakeTelemetry.lastDetectionLatencyMs >= 0L) "${wakeTelemetry.lastDetectionLatencyMs} ms" else "N/A"
                val infText = if (wakeTelemetry.avgFrameCpuMs >= 0f) "${String.format("%.1f", wakeTelemetry.avgFrameCpuMs)} ms/frame" else "N/A"
                Text(
                    "Frames: ${wakeTelemetry.framesProcessed} (scored ${wakeTelemetry.classifierScoringCalls} · VAD skipped ${wakeTelemetry.vadSkippedFrames} / events ${wakeTelemetry.vadSuppressionEvents}) · " +
                        "Wakes: ${wakeTelemetry.confirmedWakeCount} · Suppressed: ${wakeTelemetry.cooldownSuppressedCount} · " +
                        "Latency: $latText · Avg infer: $infText",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
                Text(
                    "Diag: ${wakeTelemetry.lastDiagnosticCode.name} · VAD: ${wakeTelemetry.vadModeLabel}" +
                        if (wakeTelemetry.classifierWarmupTargetFrames > 0) {
                            " · Warmup: ${wakeTelemetry.classifierWarmupFrames}/${wakeTelemetry.classifierWarmupTargetFrames}"
                        } else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
                Text(
                    "False wakes: ${wakeTelemetry.falseActivationCount} · Missed wakes: ${wakeTelemetry.missedActivationCount}" +
                        if (wakeTelemetry.lastStopReason.isNotBlank()) " · Last stop: ${wakeTelemetry.lastStopReason}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onReportFalseWake, modifier = Modifier.weight(1f).testTag("report_false_wake_button")) {
                        Text("FALSE WAKE", style = MaterialTheme.typography.labelSmall, color = pal.red)
                    }
                    OutlinedButton(onClick = onReportMissedWake, modifier = Modifier.weight(1f).testTag("report_missed_wake_button")) {
                        Text("MISSED", style = MaterialTheme.typography.labelSmall, color = pal.acc2)
                    }
                    OutlinedButton(onClick = onRefreshWakeModels, modifier = Modifier.weight(1f).testTag("refresh_wake_models_button")) {
                        Text("SCAN", style = MaterialTheme.typography.labelSmall, color = pal.pri)
                    }
                }
            }
        }

        item {
            ChamferPanel(title = "HUD APPEARANCE", code = prefs.hudStyle.uppercase()) {
                Text("Centerpiece mode", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("face" to "HOODED MASK", "reactor" to "REACTOR CORE").forEach { (id, label) ->
                        val active = prefs.hudStyle == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (active) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(3.dp))
                                .clickable { onHudStyle(id) }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) pal.pri else pal.textDim)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text("Live HUD accent", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AccentPresets.forEach { (name, hex) ->
                        val swatchColor = Color(AndroidColor.parseColor(hex))
                        val active = prefs.accentHex.equals(hex, ignoreCase = true)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { onAccentHex(hex) }.padding(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(width = if (active) 2.5.dp else 1.dp, color = if (active) pal.white else pal.border, shape = CircleShape)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(name.split(" ").first(), style = MaterialTheme.typography.labelSmall, color = if (active) pal.white else pal.textDim)
                        }
                    }
                }
            }
        }

        item {
            ChamferPanel(title = "VOICE & AUDIO CUES") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Spoken replies (TTS)", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                        Text("Deep Doom vocal cadence · auto-switches AR/EN", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                    }
                    Switch(
                        checked = prefs.voiceOutputEnabled,
                        onCheckedChange = onVoiceOutput,
                        colors = SwitchDefaults.colors(checkedThumbColor = pal.dark, checkedTrackColor = pal.pri)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Voice pitch (${String.format("%.2f", prefs.speechPitch)})", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                Slider(value = prefs.speechPitch, onValueChange = onSpeechPitch, valueRange = 0.55f..1.25f, colors = SliderDefaults.colors(thumbColor = pal.pri, activeTrackColor = pal.pri))
                Text("Speech rate (${String.format("%.2f", prefs.speechRate)})", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                Slider(value = prefs.speechRate, onValueChange = onSpeechRate, valueRange = 0.65f..1.25f, colors = SliderDefaults.colors(thumbColor = pal.pri, activeTrackColor = pal.pri))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("HUD cue volume (${prefs.cueVolume}%)", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                    OutlinedButton(onClick = onTestCue) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = pal.pri, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.test_cue).uppercase(), style = MaterialTheme.typography.labelSmall, color = pal.pri)
                    }
                }
                Slider(value = prefs.cueVolume.toFloat(), onValueChange = { onCueVolume(it.toInt()) }, valueRange = 0f..100f, colors = SliderDefaults.colors(thumbColor = pal.acc2, activeTrackColor = pal.acc2))
            }
        }

        item {
            ChamferPanel(title = "OPENING BRIEFING & LOCAL MODEL STATUS") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Deliver briefing on launch", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                    Switch(checked = prefs.briefingEnabled, onCheckedChange = onBriefingEnabled, colors = SwitchDefaults.colors(checkedThumbColor = pal.dark, checkedTrackColor = pal.pri))
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(value = cityDraft, onValueChange = { cityDraft = it }, label = { Text("Weather city (Open-Meteo)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(value = quietDraft, onValueChange = { quietDraft = it }, label = { Text("Quiet hours (e.g. 23:00-07:00)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onBriefingCity(cityDraft); onQuietHours(quietDraft) },
                    colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark),
                    modifier = Modifier.align(Alignment.End)
                ) { Text(stringResource(R.string.save)) }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Local LLM status: Deterministic local commands run 100% offline. For on-device generative weights or LAN Ollama/llama.cpp diagnostics, inspect the Adaptive Offline AI Center.",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenOfflineAi,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_offline_ai_button")
                ) {
                    Text("OPEN ADAPTIVE OFFLINE AI CENTER", style = MaterialTheme.typography.labelSmall, color = pal.pri)
                }
            }
        }

        item {
            ChamferPanel(title = "SESSION LOG") {
                OutlinedButton(onClick = onClearChat, modifier = Modifier.fillMaxWidth().testTag("clear_chat_button")) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = pal.red, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.clear_chat).uppercase(), style = MaterialTheme.typography.labelSmall, color = pal.red)
                }
            }
        }
    }
}
