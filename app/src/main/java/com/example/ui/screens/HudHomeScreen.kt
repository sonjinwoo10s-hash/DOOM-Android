package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.example.ui.components.AssistantMode
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DoomAvatarCanvas
import com.example.ui.components.DoomIdentityBadge
import com.example.ui.components.DoomProgressBar
import com.example.ui.components.DoomStatusBadge
import com.example.ui.components.StateChip
import com.example.ui.components.doomGlassSurface
import com.example.ui.components.doomTextFieldColors
import com.example.ui.components.stateAccentColor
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

    val modeAccent by animateColorAsState(stateAccentColor(mode), tween(260), label = "homeModeAccent")
    val wakeColor = when (wakeMode) {
        WakeMode.ACTIVE_LISTENING -> pal.green
        WakeMode.STANDBY -> pal.acc2
        WakeMode.MODEL_MISSING -> pal.red
        WakeMode.PAUSED_FOR_TTS -> pal.pri
        WakeMode.PROCESSING -> pal.acc
        WakeMode.OFF -> pal.textDim
    }
    val wakeLabel = when (wakeMode) {
        WakeMode.ACTIVE_LISTENING -> "ACTIVE"
        WakeMode.STANDBY -> "STANDBY"
        WakeMode.MODEL_MISSING -> "NO MODEL"
        WakeMode.PAUSED_FOR_TTS -> "TTS PAUSE"
        WakeMode.PROCESSING -> "EXEC"
        WakeMode.OFF -> "WAKE OFF"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        // Luxury Obsidian Identity Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(pal.obsidianVoid, pal.panel.copy(alpha = 0.94f))
                    )
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                DoomIdentityBadge(size = 38.dp, accent = modeAccent)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = prefs.assistantName.uppercase(Locale.getDefault()),
                        style = MaterialTheme.typography.titleMedium,
                        color = pal.white,
                        fontWeight = FontWeight.Bold,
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
            Spacer(modifier = Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = clock,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = pal.white
                )
                Text(text = dateStr, style = MaterialTheme.typography.labelSmall, color = pal.textDim)
            }
        }
        // Subtle header metallic hairline
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, modeAccent.copy(alpha = 0.55f), pal.edgeLight.copy(alpha = 0.28f), Color.Transparent)
                    )
                )
        )

        // Error / notice banner
        AnimatedVisibility(
            visible = statusBanner != null,
            enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { -it / 2 },
            exit = fadeOut(tween(150))
        ) {
            statusBanner?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(pal.red.copy(alpha = 0.14f))
                        .border(1.dp, pal.red.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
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

        // Hero Cinematic Avatar Command Zone
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.41f)
        ) {
            DoomAvatarCanvas(
                hudStyle = prefs.hudStyle,
                mode = mode,
                amplitude = audioLevel,
                modifier = Modifier.fillMaxSize()
            )

            // Floating Glass Top Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onToggleHudStyle,
                    color = pal.glassFill,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .border(1.dp, pal.borderB.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
                        .testTag("hud_style_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.GraphicEq, contentDescription = "Switch HUD style", tint = pal.pri, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (prefs.hudStyle == "face") "MASK" else "CORE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = pal.white
                        )
                    }
                }

                // Wake-word foreground service toggle
                Surface(
                    onClick = {
                        if (wakeServiceRunning) onToggleWakeService() else requestMicAndRun(true)
                    },
                    color = pal.glassFill,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .border(1.dp, wakeColor.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                        .testTag("wake_service_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (micIndicatorActive) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(wakeColor)
                            )
                        } else {
                            Icon(Icons.Default.Hearing, contentDescription = "Toggle wake word service", tint = wakeColor, modifier = Modifier.size(15.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = wakeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = wakeColor
                        )
                    }
                }

                if (mode == AssistantMode.SPEAKING || mode == AssistantMode.THINKING || activePlan?.overallStatus == "RUNNING") {
                    Surface(
                        onClick = onInterrupt,
                        color = pal.red.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .border(1.dp, pal.red, RoundedCornerShape(10.dp))
                            .testTag("interrupt_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop", tint = pal.red, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("STOP", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = pal.white)
                        }
                    }
                } else {
                    Surface(
                        onClick = onRunBriefing,
                        color = pal.glassFill,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .border(1.dp, pal.acc2.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                            .testTag("briefing_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.WbSunny, contentDescription = "Briefing", tint = pal.acc2, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("BRIEF", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = pal.acc2)
                        }
                    }
                }
            }

            // Live partial transcript glass pill when listening or wake active
            val liveText = draftPartial.ifBlank { wakeLiveTranscript }
            if (mode == AssistantMode.LISTENING || wakeMode == WakeMode.ACTIVE_LISTENING) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp, start = 18.dp, end = 18.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pal.obsidianVoid.copy(alpha = 0.92f))
                        .border(1.dp, pal.green.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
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

        // Contextual Readiness Ribbon (live engine / online-offline / wake status)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.obsidianVoid.copy(alpha = 0.85f))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            DoomStatusBadge(
                label = if (prefs.useCloudForComplex) "HYBRID AI" else "LOCAL CORE",
                color = if (prefs.useCloudForComplex) pal.pri else pal.green,
                pulse = mode == AssistantMode.THINKING
            )
            DoomStatusBadge(
                label = if (muted) "VOICE MUTED" else prefs.speechLocale.uppercase(Locale.getDefault()),
                color = if (muted) pal.muted else pal.acc
            )
            DoomStatusBadge(
                label = if (wakeServiceRunning) "KWS ON" else "MANUAL",
                color = if (wakeServiceRunning) wakeColor else pal.textDim,
                pulse = wakeMode == WakeMode.ACTIVE_LISTENING
            )
        }

        // Live Multi-Step Execution Plan Card
        AnimatedVisibility(visible = activePlan != null) {
            activePlan?.let { planState ->
                ActivePlanCard(
                    state = planState,
                    onCancel = onCancelPlan,
                    onDismiss = onDismissPlan,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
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
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                        .heightIn(max = 156.dp),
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

        // Activity & Conversation Log + Command Deck
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.59f)
                .padding(horizontal = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("COMMAND LOG", style = MaterialTheme.typography.labelSmall, color = pal.priDim)
                Text(
                    text = if (messages.isEmpty()) "READY FOR INPUT" else "${messages.size} ENTRIES",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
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
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .doomGlassSurface(cornerRadius = 14.dp, accent = pal.pri.copy(alpha = 0.45f))
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DoomIdentityBadge(size = 46.dp, accent = pal.pri)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "DOOM LOCAL CORE ONLINE",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = pal.white
                                )
                                Text(
                                    text = "Speak Egyptian Arabic, English, or mixed commands. Toggle WAKE for hands-free activation or tap a quick command below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = pal.textMed
                                )
                            }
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

            // Mixed Arabic + English Quick Command Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickPrompts.forEach { prompt ->
                    Surface(
                        onClick = { onSend(prompt) },
                        shape = RoundedCornerShape(50),
                        color = pal.panel2.copy(alpha = 0.88f),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .border(1.dp, pal.borderB.copy(alpha = 0.65f), RoundedCornerShape(50))
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.text,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Frosted Command Input Deck with Luminous Voice Orb
            val micListening = mode == AssistantMode.LISTENING
            val micPulse = if (micListening) {
                val t = rememberInfiniteTransition(label = "micOrbPulse")
                val v by t.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 0.8f,
                    animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "glow"
                )
                v
            } else 0f

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 10.dp)
                    .doomGlassSurface(cornerRadius = 16.dp, accent = if (micListening) pal.green else pal.borderB, elevated = true)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (muted) pal.muted.copy(alpha = 0.16f) else Color.Transparent)
                        .testTag("mute_button")
                ) {
                    Icon(
                        imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = stringResource(R.string.mute_toggle),
                        tint = if (muted) pal.muted else pal.textMed,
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
                    shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = pal.white),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (input.isNotBlank()) {
                            onSend(input)
                            input = ""
                        }
                    }),
                    colors = doomTextFieldColors()
                )

                // Prominent Luminous Voice Activation Orb
                IconButton(
                    onClick = {
                        if (micListening && !wakeServiceRunning) {
                            onStopVoice()
                        } else {
                            requestMicAndRun(false)
                        }
                    },
                    modifier = Modifier
                        .drawBehind {
                            val glow = if (micListening) pal.green else pal.pri
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(glow.copy(alpha = if (micListening) micPulse else 0.25f), Color.Transparent),
                                    radius = size.minDimension * 0.72f
                                )
                            )
                        }
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = if (micListening) {
                                    listOf(pal.green, pal.greenDim)
                                } else {
                                    listOf(pal.priGhost, pal.obsidianVoid)
                                }
                            )
                        )
                        .border(1.2.dp, if (micListening) pal.white else pal.pri, CircleShape)
                        .testTag("voice_button")
                ) {
                    Icon(
                        imageVector = if (micListening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = stringResource(R.string.voice_input),
                        tint = if (micListening) pal.dark else pal.pri,
                        modifier = Modifier.size(21.dp)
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
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(listOf(pal.pri, pal.priDim))
                        )
                        .testTag("send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.send_command),
                        tint = pal.dark,
                        modifier = Modifier.size(19.dp)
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
            shape = RoundedCornerShape(18.dp),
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
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .border(1.dp, pal.borderB, RoundedCornerShape(10.dp))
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
                    Text("CANCEL", color = pal.red, style = MaterialTheme.typography.labelLarge)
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
        code = state.plan.source.uppercase(Locale.getDefault()),
        accent = statusColor,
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
        DoomProgressBar(progress = progress, color = statusColor, height = 5.dp)
        Spacer(modifier = Modifier.height(7.dp))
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
    val edge = if (isUser) pal.acc2.copy(alpha = 0.55f) else pal.pri.copy(alpha = 0.55f)
    val label = if (isUser) "YOU" else "DOOM"
    val labelColor = if (isUser) pal.acc2 else pal.pri

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (isUser) 24.dp else 0.dp, end = if (isUser) 0.dp else 16.dp)
            .clip(
                RoundedCornerShape(
                    topStart = if (isUser) 14.dp else 4.dp,
                    topEnd = if (isUser) 4.dp else 14.dp,
                    bottomStart = 14.dp,
                    bottomEnd = 14.dp
                )
            )
            .background(
                Brush.verticalGradient(
                    colors = if (isUser) {
                        listOf(pal.panel2.copy(alpha = 0.96f), pal.obsidianVoid.copy(alpha = 0.92f))
                    } else {
                        listOf(pal.priGhost.copy(alpha = 0.72f), pal.panel.copy(alpha = 0.95f))
                    }
                )
            )
            .border(
                width = 1.dp,
                color = edge,
                shape = RoundedCornerShape(
                    topStart = if (isUser) 14.dp else 4.dp,
                    topEnd = if (isUser) 4.dp else 14.dp,
                    bottomStart = 14.dp,
                    bottomEnd = 14.dp
                )
            )
            .padding(horizontal = 13.dp, vertical = 10.dp)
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
        Text(
            text = message.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isUser) pal.white else pal.text
        )
    }
}

private fun formatClock(): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
private fun formatDate(): String = SimpleDateFormat("EEE dd MMM", Locale.getDefault()).format(Date()).uppercase(Locale.getDefault())
