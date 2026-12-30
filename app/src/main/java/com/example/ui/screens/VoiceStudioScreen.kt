package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import com.example.ui.components.DoomStatusBadge
import com.example.ui.components.doomSliderColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import com.example.voice.VoiceDescriptor
import com.example.voice.VoiceDialectLabel
import com.example.voice.VoiceEngineSnapshot
import com.example.voice.VoiceSelectionPolicy
import java.util.Locale

@Composable
fun VoiceStudioScreen(
    prefs: DoomPreferences,
    snapshot: VoiceEngineSnapshot,
    onSelectEngine: (String) -> Unit,
    onSelectArabicVoice: (VoiceDescriptor) -> Unit,
    onSelectEnglishVoice: (VoiceDescriptor) -> Unit,
    onSpeechPitch: (Float) -> Unit,
    onSpeechRate: (Float) -> Unit,
    onPreviewPhrase: (String, VoiceDescriptor?) -> Unit,
    onStopPreview: () -> Unit,
    onRestoreDefaults: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onOpenTtsSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val pal = LocalDoomPalette.current
    var filterIdx by remember { mutableIntStateOf(0) } // 0=ALL, 1=ARABIC, 2=ENGLISH

    val filteredVoices = remember(snapshot.availableVoices, filterIdx) {
        when (filterIdx) {
            1 -> snapshot.availableVoices.filter { it.language.equals("ar", ignoreCase = true) }
            2 -> snapshot.availableVoices.filter { it.language.equals("en", ignoreCase = true) }
            else -> snapshot.availableVoices
        }
    }

    val statusColor = when {
        snapshot.isSpeaking -> pal.acc
        snapshot.ready && snapshot.fallbackNotice.isBlank() -> pal.green
        snapshot.ready -> pal.acc2
        else -> pal.red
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
                        modifier = Modifier.testTag("voice_studio_back_button")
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
                            text = stringResource(R.string.voice_studio_title).uppercase(Locale.US),
                            style = MaterialTheme.typography.titleSmall,
                            color = pal.white,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = snapshot.activeEnginePackage.ifBlank { "System default TTS engine" },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = pal.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DoomStatusBadge(
                        label = when {
                            snapshot.isSpeaking -> "SPEAKING"
                            snapshot.ready -> "READY"
                            else -> "INIT"
                        },
                        color = statusColor,
                        pulse = snapshot.isSpeaking
                    )
                }
            }

            item {
                ChamferPanel(
                    title = "ACTIVE VOICE PROFILE",
                    code = if (snapshot.availableVoices.isNotEmpty()) "${snapshot.availableVoices.size} VOICES" else "NO VOICES",
                    headerIcon = Icons.Default.RecordVoiceOver,
                    accent = pal.pri
                ) {
                    VoiceSummaryBlock(
                        label = "Arabic Voice (prefers ar-EG)",
                        voice = snapshot.selectedArabicVoice,
                        emptyText = "No Arabic voice detected in current TTS engine."
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    VoiceSummaryBlock(
                        label = "English Voice (prefers offline deep register)",
                        voice = snapshot.selectedEnglishVoice,
                        emptyText = "No English voice detected in current TTS engine."
                    )
                    if (snapshot.fallbackNotice.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.acc2.copy(alpha = 0.12f))
                                .border(1.dp, pal.acc2.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "AVAILABILITY / FALLBACK NOTICE",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = pal.acc2
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = snapshot.fallbackNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.white
                            )
                        }
                    }
                    if (snapshot.initError.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = snapshot.initError,
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.red
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Android's standard TextToSpeech API does not expose guaranteed speaker gender metadata. Masculine badges reflect best-effort voice identifier heuristics only.",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textDim
                    )
                }
            }

            item {
                ChamferPanel(
                    title = "CADENCE & LIVE PREVIEWS",
                    code = "${String.format(Locale.US, "%.2f", prefs.speechPitch)}P · ${String.format(Locale.US, "%.2f", prefs.speechRate)}R",
                    headerIcon = Icons.Default.GraphicEq,
                    accent = pal.acc
                ) {
                    Text(
                        text = "Voice pitch (${String.format(Locale.US, "%.2f", prefs.speechPitch)})",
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
                        text = "Speech rate (${String.format(Locale.US, "%.2f", prefs.speechRate)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.textMed
                    )
                    Slider(
                        value = prefs.speechRate,
                        onValueChange = onSpeechRate,
                        valueRange = 0.65f..1.25f,
                        colors = doomSliderColors(pal.acc2)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        VoiceSelectionPolicy.PREVIEW_PHRASES.forEachIndexed { idx, phrase ->
                            DoomSecondaryButton(
                                text = phrase,
                                icon = Icons.AutoMirrored.Filled.VolumeUp,
                                accent = if (idx == 0 || idx == 3) pal.pri else pal.acc2,
                                onClick = { onPreviewPhrase(phrase, null) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("preview_phrase_$idx")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DoomSecondaryButton(
                            text = "STOP",
                            icon = Icons.Default.Stop,
                            accent = pal.red,
                            onClick = onStopPreview,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_studio_stop_button")
                        )
                        DoomPrimaryButton(
                            text = stringResource(R.string.voice_studio_restore).uppercase(Locale.US),
                            icon = Icons.Default.Restore,
                            onClick = onRestoreDefaults,
                            modifier = Modifier
                                .weight(1.6f)
                                .testTag("restore_default_voice_button")
                        )
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "INSTALLED TTS ENGINES",
                    code = "${snapshot.availableEngines.size} FOUND",
                    headerIcon = Icons.Default.Settings,
                    accent = pal.acc2
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val usingSystemDefault = prefs.ttsEnginePackage.isBlank()
                        EngineRow(
                            label = "System Default Engine",
                            packageName = snapshot.defaultEnginePackage.ifBlank { "auto" },
                            selected = usingSystemDefault,
                            onClick = { onSelectEngine("") }
                        )
                        snapshot.availableEngines.forEach { engine ->
                            EngineRow(
                                label = engine.label,
                                packageName = engine.packageName,
                                selected = prefs.ttsEnginePackage == engine.packageName,
                                onClick = { onSelectEngine(engine.packageName) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DoomSecondaryButton(
                            text = "REFRESH",
                            icon = Icons.Default.Refresh,
                            onClick = onRefreshCatalog,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("refresh_voice_catalog_button")
                        )
                        DoomSecondaryButton(
                            text = "TTS SETTINGS",
                            icon = Icons.Default.Settings,
                            onClick = onOpenTtsSettings,
                            modifier = Modifier
                                .weight(1.2f)
                                .testTag("open_tts_settings_button")
                        )
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "AVAILABLE VOICES",
                    code = "${filteredVoices.size} SHOWN",
                    headerIcon = Icons.Default.RecordVoiceOver,
                    accent = pal.pri
                ) {
                    DoomSegmentedControl(
                        items = listOf("ALL" to "voice_filter_all", "ARABIC" to "voice_filter_ar", "ENGLISH" to "voice_filter_en"),
                        selectedIndex = filterIdx,
                        onSelect = { filterIdx = it }
                    )
                    if (filteredVoices.isEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "No voices reported for this filter by the active TTS engine. Install voice packs in Android TTS Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.textDim
                        )
                    }
                }
            }

            items(filteredVoices, key = { "${it.name}_${it.localeTag}" }) { voice ->
                val isSelected = if (voice.language.equals("ar", ignoreCase = true)) {
                    snapshot.selectedArabicVoice?.name == voice.name
                } else {
                    snapshot.selectedEnglishVoice?.name == voice.name
                }
                val dialectColor = when (voice.dialectLabel) {
                    VoiceDialectLabel.EGYPTIAN_ARABIC -> pal.green
                    VoiceDialectLabel.OTHER_ARABIC -> pal.acc2
                    VoiceDialectLabel.ENGLISH -> pal.pri
                    VoiceDialectLabel.OTHER -> pal.textDim
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) pal.priGhost else pal.panel.copy(alpha = 0.92f))
                        .border(
                            width = 1.dp,
                            color = if (isSelected) pal.pri else pal.border,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = voice.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.white,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${voice.localeTag} · ${voice.dialectLabel.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = dialectColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DoomStatusBadge(
                                label = voice.offlineLabel,
                                color = if (voice.isOfflineCapable) pal.green else pal.acc2
                            )
                            DoomStatusBadge(
                                label = voice.qualityLabel,
                                color = pal.pri
                            )
                            if (voice.isLikelyMasculineHeuristic) {
                                DoomStatusBadge(
                                    label = "M-HINT",
                                    color = pal.acc
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            val sample = if (voice.language.equals("ar", ignoreCase = true)) {
                                "أوامرك، مستر دوم جاهز."
                            } else {
                                "YES SIR."
                            }
                            onPreviewPhrase(sample, voice)
                        },
                        modifier = Modifier.testTag("preview_voice_${voice.name}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Preview ${voice.name}",
                            tint = pal.pri
                        )
                    }
                    DoomSecondaryButton(
                        text = if (isSelected) "ACTIVE" else "USE",
                        accent = if (isSelected) pal.green else pal.pri,
                        onClick = {
                            if (voice.language.equals("ar", ignoreCase = true)) {
                                onSelectArabicVoice(voice)
                            } else {
                                onSelectEnglishVoice(voice)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceSummaryBlock(
    label: String,
    voice: VoiceDescriptor?,
    emptyText: String
) {
    val pal = LocalDoomPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(pal.obsidianVoid.copy(alpha = 0.78f))
            .border(1.dp, pal.borderB.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Text(
            text = label.uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMonoFontFamily,
            color = pal.pri
        )
        Spacer(modifier = Modifier.height(3.dp))
        if (voice != null) {
            Text(
                text = "${voice.name} (${voice.localeTag})",
                style = MaterialTheme.typography.bodySmall,
                color = pal.white,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "${voice.dialectLabel.displayName} · ${voice.offlineLabel} · ${voice.qualityLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = if (voice.dialectLabel == VoiceDialectLabel.OTHER_ARABIC) pal.acc2 else pal.textDim
            )
        } else {
            Text(text = emptyText, style = MaterialTheme.typography.bodySmall, color = pal.acc2)
        }
    }
}

@Composable
private fun EngineRow(
    label: String,
    packageName: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val pal = LocalDoomPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) pal.priGhost else pal.obsidianVoid.copy(alpha = 0.72f))
            .border(1.dp, if (selected) pal.pri else pal.border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = pal.white, fontWeight = FontWeight.Medium)
            Text(packageName, style = MaterialTheme.typography.labelSmall, fontFamily = JetBrainsMonoFontFamily, color = pal.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DoomStatusBadge(
            label = if (selected) "SELECTED" else "USE",
            color = if (selected) pal.green else pal.textDim
        )
    }
}
