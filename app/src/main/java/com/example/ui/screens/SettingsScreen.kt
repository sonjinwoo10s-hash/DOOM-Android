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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DoomPreferences
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DoomAmbientBackdrop
import com.example.ui.components.DoomIdentityBadge
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.components.DoomSegmentedControl
import com.example.ui.components.DoomStaggeredEntrance
import com.example.ui.components.DoomStatusBadge
import com.example.ui.components.doomSliderColors
import com.example.ui.components.doomSwitchColors
import com.example.ui.components.doomTextFieldColors
import com.example.ui.theme.AccentPresets
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import com.example.update.DoomUpdatePanel
import com.example.update.UpdateUiState
import com.example.voice.WakeTelemetrySnapshot
import java.util.Locale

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
    onOpenAssistantSetup: () -> Unit = {},
    onOpenVoiceStudio: () -> Unit = {},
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

    val localeOptions = listOf("ar-EG", "en-US", "auto")
    val selectedLocaleIdx = localeOptions.indexOf(prefs.speechLocale).takeIf { it >= 0 } ?: 0

    val hudStyleOptions = listOf("face", "reactor")
    val selectedHudIdx = hudStyleOptions.indexOf(prefs.hudStyle).takeIf { it >= 0 } ?: 0

    val inputColors = doomTextFieldColors()

    DoomAmbientBackdrop(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                DoomStaggeredEntrance(index = 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(pal.panel.copy(alpha = 0.94f), pal.obsidianVoid.copy(alpha = 0.94f))
                                )
                            )
                            .border(1.dp, pal.borderB.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DoomIdentityBadge(size = 44.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = prefs.assistantName.uppercase(Locale.US),
                                style = MaterialTheme.typography.titleMedium,
                                color = pal.white,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "System Control Deck · Local & OTA Configuration",
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.textDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        DoomStatusBadge(
                            label = "v${updateState.installedVersionName}",
                            color = pal.acc2
                        )
                    }
                }
            }

            item {
                DoomStaggeredEntrance(index = 1) {
                    ChamferPanel(
                        title = "PERMISSIONS & READINESS",
                        code = "AUDIT",
                        headerIcon = Icons.Default.Security,
                        accent = pal.pri
                    ) {
                        Text(
                            text = "Inspect microphone, notifications, contacts, Accessibility, battery settings, and Device Admin policy status.",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.textMed
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        DoomSecondaryButton(
                            text = "OPEN PERMISSION CENTER",
                            icon = Icons.Default.Security,
                            onClick = onOpenPermissionCenter,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_permission_center_button")
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        DoomPrimaryButton(
                            text = "SYSTEM ASSISTANT SETUP",
                            icon = Icons.Default.RecordVoiceOver,
                            onClick = onOpenAssistantSetup,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_assistant_setup_button")
                        )
                    }
                }
            }

            item {
                DoomStaggeredEntrance(index = 2) {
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
            }

            item {
                ChamferPanel(
                    title = stringResource(R.string.panel_controls),
                    code = "MARK LVII",
                    headerIcon = Icons.Default.Tune,
                    accent = pal.pri
                ) {
                    OutlinedTextField(
                        value = assistantDraft,
                        onValueChange = { assistantDraft = it },
                        label = { Text("Assistant identity") },
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(9.dp))
                    OutlinedTextField(
                        value = userDraft,
                        onValueChange = { userDraft = it },
                        label = { Text("Your name (optional)") },
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(9.dp))
                    OutlinedTextField(
                        value = wakeDraft,
                        onValueChange = { wakeDraft = it },
                        label = { Text("Primary wake phrase (default DOOM)") },
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        DoomPrimaryButton(
                            text = stringResource(R.string.save).uppercase(Locale.US),
                            icon = Icons.Default.Save,
                            onClick = {
                                onAssistantName(assistantDraft)
                                onUserName(userDraft)
                                onWakePhrase(wakeDraft)
                            },
                            modifier = Modifier.testTag("save_identity_button")
                        )
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "SPEECH & ARABIC RECOGNITION",
                    code = prefs.speechLocale.uppercase(Locale.US),
                    headerIcon = Icons.Default.Translate,
                    accent = pal.acc
                ) {
                    Text(
                        text = "Recognition language priority",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textDim
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    DoomSegmentedControl(
                        items = listOf("AR (EG)" to "", "EN (US)" to "", "SYSTEM" to ""),
                        selectedIndex = selectedLocaleIdx,
                        onSelect = { idx -> onSpeechLocale(localeOptions[idx]) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Local deterministic core matches Egyptian Arabic, Modern Standard Arabic, English, and mixed commands with zero cloud dependency.",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textDim
                    )
                }
            }

            item {
                val inv = wakeTelemetry.modelInventory
                val engineColor = when {
                    wakeTelemetry.engineStatus.name.contains("READY", ignoreCase = true) ||
                        wakeTelemetry.engineStatus.name.contains("ACTIVE", ignoreCase = true) ||
                        wakeTelemetry.engineStatus.name.contains("LISTEN", ignoreCase = true) -> pal.green
                    wakeTelemetry.engineStatus.name.contains("ERROR", ignoreCase = true) ||
                        wakeTelemetry.engineStatus.name.contains("FAIL", ignoreCase = true) -> pal.red
                    else -> pal.acc2
                }
                ChamferPanel(
                    title = "ACOUSTIC WAKE ENGINE (LITERT)",
                    code = wakeTelemetry.engineStatus.name,
                    headerIcon = Icons.Default.GraphicEq,
                    accent = engineColor
                ) {
                    if (inv != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(inv.melSpectrogram, inv.embeddingModel, inv.englishDoom, inv.arabicYaDoom).forEach { m ->
                                val statusColor = if (m.usable) pal.green else pal.red
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.obsidianVoid.copy(alpha = 0.72f))
                                        .border(1.dp, statusColor.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(m.displayName, style = MaterialTheme.typography.bodySmall, color = pal.white, fontWeight = FontWeight.Medium)
                                        Text("${m.fileName} · ${m.detail}", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                                    }
                                    DoomStatusBadge(
                                        label = if (m.usable) "READY" else "MISSING",
                                        color = statusColor
                                    )
                                }
                            }
                        }
                    } else {
                        Text("Model inventory pending.", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Arabic wake phrase (\"يا دوم\")", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                            Text("Active only when ya_doom_ar.tflite is installed", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                        }
                        Switch(
                            checked = prefs.arabicWakeEnabled,
                            onCheckedChange = onArabicWakeEnabled,
                            colors = doomSwitchColors()
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    val threshold = (0.95f - prefs.wakeSensitivity * 0.65f).coerceIn(0.25f, 0.90f)
                    Text(
                        "Sensitivity (${String.format(Locale.US, "%.2f", prefs.wakeSensitivity)} · threshold ${String.format(Locale.US, "%.2f", threshold)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.textMed
                    )
                    Slider(
                        value = prefs.wakeSensitivity,
                        onValueChange = onWakeSensitivity,
                        valueRange = 0.10f..0.95f,
                        colors = doomSliderColors(pal.pri)
                    )
                    Text(
                        "Cooldown (${prefs.wakeCooldownMs} ms)",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.textMed
                    )
                    Slider(
                        value = prefs.wakeCooldownMs.toFloat(),
                        onValueChange = { onWakeCooldownMs(it.toLong()) },
                        valueRange = 1000f..8000f,
                        colors = doomSliderColors(pal.acc2)
                    )
                    Text(
                        "TTS tail guard (${prefs.ttsTailGuardMs} ms)",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.textMed
                    )
                    Slider(
                        value = prefs.ttsTailGuardMs.toFloat(),
                        onValueChange = { onTtsTailGuardMs(it.toLong()) },
                        valueRange = 250f..2000f,
                        colors = doomSliderColors(pal.acc2)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val latText = if (wakeTelemetry.lastDetectionLatencyMs >= 0L) "${wakeTelemetry.lastDetectionLatencyMs} ms" else "N/A"
                    val infText = if (wakeTelemetry.avgFrameCpuMs >= 0f) "${String.format(Locale.US, "%.1f", wakeTelemetry.avgFrameCpuMs)} ms/frame" else "N/A"
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.obsidianVoid.copy(alpha = 0.72f))
                            .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            "Frames: ${wakeTelemetry.framesProcessed} (scored ${wakeTelemetry.classifierScoringCalls} · VAD skipped ${wakeTelemetry.vadSkippedFrames} / events ${wakeTelemetry.vadSuppressionEvents}) · " +
                                "Wakes: ${wakeTelemetry.confirmedWakeCount} · Suppressed: ${wakeTelemetry.cooldownSuppressedCount} · " +
                                "Latency: $latText · Avg infer: $infText",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = pal.textDim
                        )
                        Text(
                            "Diag: ${wakeTelemetry.lastDiagnosticCode.name} · VAD: ${wakeTelemetry.vadModeLabel}" +
                                if (wakeTelemetry.classifierWarmupTargetFrames > 0) {
                                    " · Warmup: ${wakeTelemetry.classifierWarmupFrames}/${wakeTelemetry.classifierWarmupTargetFrames}"
                                } else "",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = pal.textDim
                        )
                        Text(
                            "False wakes: ${wakeTelemetry.falseActivationCount} · Missed wakes: ${wakeTelemetry.missedActivationCount}" +
                                if (wakeTelemetry.lastStopReason.isNotBlank()) " · Last stop: ${wakeTelemetry.lastStopReason}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = pal.textDim
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        DoomSecondaryButton(
                            text = "FALSE WAKE",
                            accent = pal.red,
                            onClick = onReportFalseWake,
                            modifier = Modifier.weight(1f).testTag("report_false_wake_button")
                        )
                        DoomSecondaryButton(
                            text = "MISSED",
                            accent = pal.acc2,
                            onClick = onReportMissedWake,
                            modifier = Modifier.weight(1f).testTag("report_missed_wake_button")
                        )
                        DoomSecondaryButton(
                            text = "SCAN",
                            accent = pal.pri,
                            onClick = onRefreshWakeModels,
                            modifier = Modifier.weight(1f).testTag("refresh_wake_models_button")
                        )
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "HUD APPEARANCE",
                    code = prefs.hudStyle.uppercase(Locale.US),
                    headerIcon = Icons.Default.Palette,
                    accent = pal.acc2
                ) {
                    Text("Centerpiece mode", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                    Spacer(modifier = Modifier.height(8.dp))
                    DoomSegmentedControl(
                        items = listOf("HOODED MASK" to "", "REACTOR CORE" to ""),
                        selectedIndex = selectedHudIdx,
                        onSelect = { idx -> onHudStyle(hudStyleOptions[idx]) }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Live HUD accent", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        AccentPresets.forEach { (name, hex) ->
                            val swatchColor = Color(AndroidColor.parseColor(hex))
                            val active = prefs.accentHex.equals(hex, ignoreCase = true)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onAccentHex(hex) }
                                    .padding(vertical = 4.dp, horizontal = 2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .shadow(
                                            elevation = if (active) 8.dp else 0.dp,
                                            shape = CircleShape,
                                            ambientColor = swatchColor,
                                            spotColor = swatchColor
                                        )
                                        .clip(CircleShape)
                                        .background(swatchColor)
                                        .border(
                                            width = if (active) 2.5.dp else 1.dp,
                                            color = if (active) pal.white else pal.edgeLight.copy(alpha = 0.35f),
                                            shape = CircleShape
                                        )
                                )
                                Spacer(modifier = Modifier.height(5.dp))
                                Text(
                                    text = name.split(" ").first(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = if (active) pal.white else pal.textDim
                                )
                            }
                        }
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "VOICE & AUDIO CUES",
                    headerIcon = Icons.Default.RecordVoiceOver,
                    accent = pal.pri
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Spoken replies (TTS)", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                            Text("Deep Doom vocal cadence · auto-switches AR/EN", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                        }
                        Switch(
                            checked = prefs.voiceOutputEnabled,
                            onCheckedChange = onVoiceOutput,
                            colors = doomSwitchColors()
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        "Voice pitch (${String.format(Locale.US, "%.2f", prefs.speechPitch)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.textMed
                    )
                    Slider(
                        value = prefs.speechPitch,
                        onValueChange = onSpeechPitch,
                        valueRange = 0.55f..1.25f,
                        colors = doomSliderColors(pal.pri)
                    )
                    Text(
                        "Speech rate (${String.format(Locale.US, "%.2f", prefs.speechRate)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.textMed
                    )
                    Slider(
                        value = prefs.speechRate,
                        onValueChange = onSpeechRate,
                        valueRange = 0.65f..1.25f,
                        colors = doomSliderColors(pal.pri)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "HUD cue volume (${prefs.cueVolume}%)",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = pal.textMed
                        )
                        DoomSecondaryButton(
                            text = stringResource(R.string.test_cue).uppercase(Locale.US),
                            icon = Icons.AutoMirrored.Filled.VolumeUp,
                            onClick = onTestCue
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Slider(
                        value = prefs.cueVolume.toFloat(),
                        onValueChange = { onCueVolume(it.toInt()) },
                        valueRange = 0f..100f,
                        colors = doomSliderColors(pal.acc2)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    DoomPrimaryButton(
                        text = "OPEN MR. DOOM VOICE STUDIO",
                        icon = Icons.Default.RecordVoiceOver,
                        onClick = onOpenVoiceStudio,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_voice_studio_button")
                    )
                }
            }

            item {
                ChamferPanel(
                    title = "OPENING BRIEFING & LOCAL MODEL",
                    headerIcon = Icons.Default.WbSunny,
                    accent = pal.acc2
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Deliver briefing on launch", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                        Switch(
                            checked = prefs.briefingEnabled,
                            onCheckedChange = onBriefingEnabled,
                            colors = doomSwitchColors(pal.acc2)
                        )
                    }
                    Spacer(modifier = Modifier.height(9.dp))
                    OutlinedTextField(
                        value = cityDraft,
                        onValueChange = { cityDraft = it },
                        label = { Text("Weather city (Open-Meteo)") },
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(9.dp))
                    OutlinedTextField(
                        value = quietDraft,
                        onValueChange = { quietDraft = it },
                        label = { Text("Quiet hours (e.g. 23:00-07:00)") },
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        DoomPrimaryButton(
                            text = stringResource(R.string.save).uppercase(Locale.US),
                            icon = Icons.Default.Save,
                            onClick = { onBriefingCity(cityDraft); onQuietHours(quietDraft) }
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.obsidianVoid.copy(alpha = 0.72f))
                            .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = pal.pri, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Deterministic local commands run 100% offline. For on-device generative weights or LAN Ollama/llama.cpp diagnostics, open the Adaptive Offline AI Center.",
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textDim
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    DoomSecondaryButton(
                        text = "OPEN ADAPTIVE OFFLINE AI CENTER",
                        icon = Icons.Default.Memory,
                        onClick = onOpenOfflineAi,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_offline_ai_button")
                    )
                }
            }

            item {
                ChamferPanel(
                    title = "SESSION LOG",
                    headerIcon = Icons.Default.DeleteSweep,
                    accent = pal.red
                ) {
                    DoomSecondaryButton(
                        text = stringResource(R.string.clear_chat).uppercase(Locale.US),
                        icon = Icons.Default.DeleteSweep,
                        accent = pal.red,
                        onClick = onClearChat,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_chat_button")
                    )
                }
            }
        }
    }
}
