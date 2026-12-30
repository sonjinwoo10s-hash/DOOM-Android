package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.ActivePanelContent
import com.example.R
import com.example.core.TelemetrySnapshot
import com.example.data.ChatMessageEntity
import com.example.data.DoomPreferences
import com.example.engine.ActivePlanState
import com.example.engine.DisambiguationOption
import com.example.engine.StepStatus
import com.example.ui.components.ArcLogo
import com.example.ui.components.AssistantMode
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DoomAvatarCanvas
import com.example.ui.components.StateChip
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import com.example.voice.WakeMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun HudHomeScreen(
    prefs: DoomPreferences,
    mode: AssistantMode,
    audioLevel: Float,
    muted: Boolean,
    telemetry: TelemetrySnapshot,
    wakeServiceRunning: Boolean,
    wakeMode: WakeMode,
    wakeStatusLine: String,
    wakeLiveTranscript: String,
    micIndicatorActive: Boolean,
    messages: List<ChatMessageEntity>,
    streamingReply: String,
    draftPartial: String,
    statusBanner: String?,
    activePanel: ActivePanelContent?,
    activePlan: ActivePlanState?,
    onSend: (String) -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onToggleWakeService: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onCancelPlan: () -> Unit,
    onDismissPlan: () -> Unit,
    onSelectRecipient: (DisambiguationOption) -> Unit,
    onCancelDisambiguation: () -> Unit,
    onToggleHudStyle: () -> Unit,
    onRunBriefing: () -> Unit,
    onDismissBanner: () -> Unit,
    onDismissPanel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf("") }
    var clock by remember { mutableStateOf(formatClock()) }
    var dateStr by remember { mutableStateOf(formatDate()) }
    var pendingWakeStart by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            if (pendingWakeStart) {
                pendingWakeStart = false
                onToggleWakeService()
            } else {
                onStartVoice()
            }
        } else {
            pendingWakeStart = false
        }
    }

    val requestMicAndRun: (Boolean) -> Unit = { forWake ->
        val needsMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        val needsNotif = forWake && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (!needsMic && !needsNotif) {
            if (forWake) onToggleWakeService() else onStartVoice()
        } else {
            pendingWakeStart = forWake
            val perms = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (forWake && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            micLauncher.launch(perms)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            clock = formatClock()
            dateStr = formatDate()
            delay(1000L)
        }
    }

    LaunchedEffect(messages.size, streamingReply) {
        if (messages.isNotEmpty() || streamingReply.isNotEmpty()) {
            val target = (messages.size + if (streamingReply.isNotEmpty()) 1 else 0) - 1
            if (target >= 0) runCatching { listState.animateScrollToItem(target) }
        }
    }

    val quickPrompts = remember {
        listOf(
            "حالة الجهاز",
            "افتح يوتيوب",
            "الجو النهارده",
            "اقرا الشاشة",
            "System status",
            "Morning briefing"
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(pal.bg)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.panel)
                .border(width = 1.dp, color = pal.border)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                ArcLogo(size = 28.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = prefs.assistantName.uppercase(Locale.getDefault()),
                        style = MaterialTheme.typography.titleMedium,
                        color = pal.white,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "RAM ${telemetry.appRamPssMb}/${telemetry.appRamBudgetMb}MB · PK ${telemetry.appRamPeakMb}MB",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        color = if (telemetry.appRamPssMb > 850L) pal.red else pal.priDim,
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            StateChip(mode = mode, modifier = Modifier.testTag("hud_state_chip"))
            Spacer(modifier = Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = clock,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = pal.white
                )
                Text(text = dateStr, style = MaterialTheme.typography.labelSmall, color = pal.priDim)
            }
        }

        // Error / notice banner
        AnimatedVisibility(visible = statusBanner != null) {
            statusBanner?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(pal.red.copy(alpha = 0.14f))
                        .border(1.dp, pal.red.copy(alpha = 0.6f))
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.white,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = onDismissBanner, modifier = Modifier.testTag("dismiss_banner_button")) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss notice", tint = pal.red, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Hero HUD Avatar Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.42f)
        ) {
            DoomAvatarCanvas(
                hudStyle = prefs.hudStyle,
                mode = mode,
                amplitude = audioLevel,
                modifier = Modifier.fillMaxSize()
            )

            // Top corner controls: HUD Style, Wake Word Toggle, Brief/Stop
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onToggleHudStyle,
                    color = pal.panel.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(3.dp),
                    modifier = Modifier
                        .border(1.dp, pal.borderB, RoundedCornerShape(3.dp))
                        .testTag("hud_style_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.GraphicEq, contentDescription = "Switch HUD style", tint = pal.pri, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (prefs.hudStyle == "face") "MASK" else "CORE",
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.white
                        )
                    }
                }

                // Wake-word foreground service toggle
                val wakeColor = when (wakeMode) {
                    WakeMode.ACTIVE_LISTENING -> pal.green
                    WakeMode.STANDBY -> pal.acc2
                    WakeMode.MODEL_MISSING -> pal.red
                    WakeMode.PAUSED_FOR_TTS -> pal.pri
                    else -> pal.textDim
                }
                Surface(
                    onClick = {
                        if (wakeServiceRunning) onToggleWakeService() else requestMicAndRun(true)
                    },
                    color = pal.panel.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(3.dp),
                    modifier = Modifier
                        .border(1.dp, wakeColor.copy(alpha = 0.8f), RoundedCornerShape(3.dp))
                        .testTag("wake_service_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (micIndicatorActive) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(wakeColor)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                        } else {
                            Icon(Icons.Default.Hearing, contentDescription = "Toggle wake word service", tint = wakeColor, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                        }
                        Text(
                            text = when (wakeMode) {
                                WakeMode.ACTIVE_LISTENING -> "ACTIVE"
                                WakeMode.STANDBY -> "STANDBY"
                                WakeMode.MODEL_MISSING -> "NO MODEL"
                                WakeMode.PAUSED_FOR_TTS -> "TTS PAUSE"
                                WakeMode.PROCESSING -> "EXEC"
                                WakeMode.OFF -> "WAKE OFF"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = wakeColor
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (mode == AssistantMode.SPEAKING || mode == AssistantMode.THINKING || activePlan?.overallStatus == "RUNNING") {
                        Surface(
                            onClick = onInterrupt,
                            color = pal.red.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(3.dp),
                            modifier = Modifier
                                .border(1.dp, pal.red, RoundedCornerShape(3.dp))
                                .testTag("interrupt_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop", tint = pal.red, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("STOP", style = MaterialTheme.typography.labelSmall, color = pal.white)
                            }
                        }
                    } else {
                        Surface(
                            onClick = onRunBriefing,
                            color = pal.panel.copy(alpha = 0.85f),
                            shape = RoundedCornerShape(3.dp),
                            modifier = Modifier
                                .border(1.dp, pal.acc2.copy(alpha = 0.7f), RoundedCornerShape(3.dp))
                                .testTag("briefing_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.WbSunny, contentDescription = "Briefing", tint = pal.acc2, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("BRIEF", style = MaterialTheme.typography.labelSmall, color = pal.acc2)
                            }
                        }
                    }
                }
            }

            // Live partial transcript badge when listening or wake active
            val liveText = draftPartial.ifBlank { wakeLiveTranscript }
            if (mode == AssistantMode.LISTENING || wakeMode == WakeMode.ACTIVE_LISTENING) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp, start = 18.dp, end = 18.dp)
                        .background(pal.panel.copy(alpha = 0.92f), RoundedCornerShape(4.dp))
                        .border(1.dp, pal.green, RoundedCornerShape(4.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = liveText.ifBlank { wakeStatusLine },
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.green,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Live Multi-Step Execution Plan Card
        AnimatedVisibility(visible = activePlan != null) {
            activePlan?.let { planState ->
                ActivePlanCard(
                    state = planState,
                    onCancel = onCancelPlan,
                    onDismiss = onDismissPlan,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        // Inline Content / Briefing / Weather / Telemetry Panel
        AnimatedVisibility(visible = activePanel != null) {
            activePanel?.let { panel ->
                ChamferPanel(
                    title = panel.title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .heightIn(max = 150.dp),
                    headerAction = {
                        TextButton(onClick = onDismissPanel) {
                            Text("CLOSE", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                        }
                    }
                ) {
                    Text(
                        text = panel.body,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.text,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Activity & Conversation Log
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.58f)
                .padding(horizontal = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("ACTIVITY LOG", style = MaterialTheme.typography.labelSmall, color = pal.priDim)
                Text(
                    text = if (muted) "VOICE · MUTED" else "${prefs.speechLocale.uppercase()} · READY",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (muted) pal.muted else pal.green
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 6.dp)
            ) {
                if (messages.isEmpty() && streamingReply.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(pal.panel, RoundedCornerShape(4.dp))
                                .border(1.dp, pal.border, RoundedCornerShape(4.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = "Doctor Doom local core is active. Speak Arabic (Egyptian), English, or mixed commands. Toggle WAKE for \"DOOM\" / \"DOOM OFF\" hands-free mode.",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.textMed
                            )
                        }
                    }
                }
                items(messages, key = { it.id }) { msg -> ChatEntryCard(msg) }
                if (streamingReply.isNotEmpty() || mode == AssistantMode.THINKING) {
                    item(key = "streaming") {
                        ChatEntryCard(
                            ChatMessageEntity(
                                id = "streaming",
                                role = "model",
                                text = streamingReply.ifEmpty { "Planning structured execution…" },
                                timestamp = System.currentTimeMillis(),
                                toolSummary = "PLANNER"
                            )
                        )
                    }
                }
            }

            // Mixed Arabic + English quick chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickPrompts.forEach { prompt ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(pal.panel2)
                            .border(1.dp, pal.border, RoundedCornerShape(3.dp))
                            .clickable { onSend(prompt) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(prompt, style = MaterialTheme.typography.labelSmall, color = pal.textMed, maxLines = 1)
                    }
                }
            }

            // Command Input Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .background(if (muted) pal.muted.copy(alpha = 0.2f) else pal.panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, if (muted) pal.muted else pal.border, RoundedCornerShape(4.dp))
                        .testTag("mute_button")
                ) {
                    Icon(
                        imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = stringResource(R.string.mute_toggle),
                        tint = if (muted) pal.muted else pal.pri,
                        modifier = Modifier.size(20.dp)
                    )
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f).testTag("command_input"),
                    placeholder = {
                        Text(
                            text = "اكتب أمرك أو تكلّم...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = pal.textDim
                        )
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = pal.white),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (input.isNotBlank()) {
                            onSend(input)
                            input = ""
                        }
                    }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = pal.pri,
                        unfocusedBorderColor = pal.borderB,
                        focusedContainerColor = pal.panel,
                        unfocusedContainerColor = pal.panel,
                        cursorColor = pal.pri
                    )
                )

                IconButton(
                    onClick = {
                        if (mode == AssistantMode.LISTENING && !wakeServiceRunning) {
                            onStopVoice()
                        } else {
                            requestMicAndRun(false)
                        }
                    },
                    modifier = Modifier
                        .background(if (mode == AssistantMode.LISTENING) pal.green.copy(alpha = 0.25f) else pal.panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, if (mode == AssistantMode.LISTENING) pal.green else pal.borderB, RoundedCornerShape(4.dp))
                        .testTag("voice_button")
                ) {
                    Icon(
                        imageVector = if (mode == AssistantMode.LISTENING) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = stringResource(R.string.voice_input),
                        tint = if (mode == AssistantMode.LISTENING) pal.green else pal.pri,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = {
                        if (input.isNotBlank()) {
                            onSend(input)
                            input = ""
                        }
                    },
                    modifier = Modifier
                        .background(pal.priGhost, RoundedCornerShape(4.dp))
                        .border(1.dp, pal.pri, RoundedCornerShape(4.dp))
                        .testTag("send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.send_command),
                        tint = pal.pri,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    // Recipient Disambiguation Dialog for ambiguous WhatsApp matches
    activePlan?.disambiguation?.let { req ->
        AlertDialog(
            onDismissRequest = onCancelDisambiguation,
            containerColor = pal.panel,
            title = { Text("CHOOSE RECIPIENT", style = MaterialTheme.typography.titleMedium, color = pal.white) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Multiple contacts match \"${req.query}\". Select who should receive:\n\"${req.message}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textMed
                    )
                    req.options.forEach { option ->
                        Surface(
                            onClick = { onSelectRecipient(option) },
                            color = pal.panel2,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, pal.borderB, RoundedCornerShape(4.dp))
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = pal.white,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onCancelDisambiguation) {
                    Text("CANCEL", color = pal.red)
                }
            }
        )
    }
}

@Composable
private fun ActivePlanCard(
    state: ActivePlanState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val statusColor = when (state.overallStatus) {
        "SUCCEEDED" -> pal.green
        "RUNNING" -> pal.pri
        "COMPOSER_READY_USER_ACTION_REQUIRED", "UNCERTAIN", "NEEDS_CLARIFICATION" -> pal.acc2
        else -> pal.red
    }
    val completed = state.results.count {
        it.status == StepStatus.SUCCEEDED ||
            it.status == StepStatus.COMPOSER_READY_USER_ACTION_REQUIRED ||
            it.status == StepStatus.FAILED ||
            it.status == StepStatus.UNCERTAIN
    }
    val progress = (completed.toFloat() / state.plan.steps.size.coerceAtLeast(1)).coerceIn(0f, 1f)

    ChamferPanel(
        title = "PLAN · ${state.overallStatus}",
        code = "${state.plan.source.uppercase()}",
        modifier = modifier.fillMaxWidth(),
        headerAction = {
            if (state.overallStatus == "RUNNING") {
                TextButton(onClick = onCancel) {
                    Icon(Icons.Default.Cancel, contentDescription = "Cancel plan", tint = pal.red, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("CANCEL", style = MaterialTheme.typography.labelSmall, color = pal.red)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("CLOSE", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                }
            }
        }
    ) {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(4.dp),
            color = statusColor,
            trackColor = pal.panel2
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = state.summary,
            style = MaterialTheme.typography.bodySmall,
            color = statusColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ChatEntryCard(message: ChatMessageEntity) {
    val pal = LocalDoomPalette.current
    val isUser = message.role == "user"
    val borderColor = if (isUser) pal.borderB else pal.pri.copy(alpha = 0.45f)
    val label = if (isUser) "YOU" else "DOOM"
    val labelColor = if (isUser) pal.acc2 else pal.pri

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isUser) pal.panel2 else pal.panel, RoundedCornerShape(4.dp))
            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = labelColor, fontWeight = FontWeight.Bold)
            if (message.toolSummary.isNotBlank()) {
                Text(
                    text = message.toolSummary.uppercase(Locale.getDefault()),
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.acc2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(message.text, style = MaterialTheme.typography.bodyMedium, color = if (isUser) pal.white else pal.text)
    }
}

private fun formatClock(): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
private fun formatDate(): String = SimpleDateFormat("EEE dd MMM", Locale.getDefault()).format(Date()).uppercase(Locale.getDefault())
