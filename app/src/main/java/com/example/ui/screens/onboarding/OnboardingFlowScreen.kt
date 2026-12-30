package com.example.ui.screens.onboarding

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import com.example.permissions.DeviceCompatibilityReport
import com.example.permissions.OnboardingStep
import com.example.permissions.PermissionActionType
import com.example.permissions.PermissionId
import com.example.permissions.PermissionItemState
import com.example.permissions.ReadinessSnapshot
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DataRow
import com.example.ui.components.DoomAmbientBackdrop
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import kotlinx.coroutines.delay

@Composable
fun OnboardingFlowScreen(
    step: OnboardingStep,
    isReopenedCenter: Boolean,
    compatibility: DeviceCompatibilityReport?,
    permissions: List<PermissionItemState>,
    readiness: ReadinessSnapshot?,
    onStepChanged: (OnboardingStep) -> Unit,
    onPermissionRequested: (PermissionId) -> Unit,
    onOpenSettings: (PermissionActionType) -> Unit,
    onRefreshAudit: () -> Unit,
    onMarkIntegrationsReviewed: () -> Unit,
    onAcknowledgeTextOnly: () -> Unit,
    onCompleteOnboarding: () -> Unit,
    onCloseReopenedCenter: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingRuntimeId by remember { mutableStateOf<PermissionId?>(null) }

    val runtimeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val requested = pendingRuntimeId
        pendingRuntimeId = null
        if (requested != null) {
            onPermissionRequested(requested)
        } else {
            onRefreshAudit()
        }
    }

    val handlePermissionAction: (PermissionItemState) -> Unit = { item ->
        when (item.actionType) {
            PermissionActionType.RUNTIME_PROMPT -> {
                val manifestPerm = item.id.manifestPermission
                if (manifestPerm != null) {
                    pendingRuntimeId = item.id
                    runtimeLauncher.launch(manifestPerm)
                }
            }
            PermissionActionType.APP_SETTINGS,
            PermissionActionType.NOTIFICATION_SETTINGS,
            PermissionActionType.ACCESSIBILITY_SETTINGS,
            PermissionActionType.BATTERY_SETTINGS -> onOpenSettings(item.actionType)
            PermissionActionType.NONE -> Unit
        }
    }

    BackHandler(enabled = isReopenedCenter || step.index > 0) {
        if (isReopenedCenter) {
            onCloseReopenedCenter()
        } else if (step.index > 0) {
            onStepChanged(OnboardingStep.fromIndex(step.index - 1))
        }
    }

    DoomAmbientBackdrop(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                if (isReopenedCenter) {
                    StepProgressHeader(
                        step = OnboardingStep.PERMISSIONS,
                        titleOverride = "PERMISSION CENTER",
                        codeOverride = "LIVE AUDIT",
                        onClose = onCloseReopenedCenter
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    UnifiedPermissionCenterBody(
                        compatibility = compatibility,
                        permissions = permissions,
                        readiness = readiness,
                        onAction = handlePermissionAction,
                        onRefreshAudit = onRefreshAudit,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    when (step) {
                        OnboardingStep.SPLASH -> {
                            SplashOnboardingStep(
                                onAutoAdvance = { onStepChanged(OnboardingStep.COMPATIBILITY) },
                                onContinue = { onStepChanged(OnboardingStep.COMPATIBILITY) }
                            )
                        }
                        else -> {
                            StepProgressHeader(step = step)
                            Spacer(modifier = Modifier.height(12.dp))
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                when (step) {
                                    OnboardingStep.COMPATIBILITY -> CompatibilityStep(
                                        compatibility = compatibility,
                                        onRefresh = onRefreshAudit
                                    )
                                    OnboardingStep.PERMISSIONS -> CorePermissionsStep(
                                        permissions = permissions.filter {
                                            it.id in setOf(
                                                PermissionId.RECORD_AUDIO,
                                                PermissionId.INTERNET,
                                                PermissionId.FOREGROUND_SERVICE,
                                                PermissionId.FOREGROUND_SERVICE_MICROPHONE
                                            )
                                        },
                                        onAction = handlePermissionAction
                                    )
                                    OnboardingStep.INTEGRATIONS -> OptionalIntegrationsStep(
                                        permissions = permissions.filter {
                                            it.id in setOf(
                                                PermissionId.POST_NOTIFICATIONS,
                                                PermissionId.READ_CONTACTS,
                                                PermissionId.ACCESSIBILITY_SERVICE,
                                                PermissionId.BATTERY_OPTIMIZATION,
                                                PermissionId.DEVICE_ADMIN
                                            )
                                        },
                                        onAction = handlePermissionAction
                                    )
                                    OnboardingStep.READINESS -> ReadinessStep(
                                        readiness = readiness,
                                        onRefresh = onRefreshAudit,
                                        onGrantMic = {
                                            val micItem = permissions.firstOrNull { it.id == PermissionId.RECORD_AUDIO }
                                            if (micItem != null) {
                                                handlePermissionAction(micItem)
                                            } else {
                                                pendingRuntimeId = PermissionId.RECORD_AUDIO
                                                runtimeLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        onAcknowledgeTextOnly = onAcknowledgeTextOnly
                                    )
                                    OnboardingStep.SPLASH -> Unit
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            OnboardingFooterBar(
                                step = step,
                                readiness = readiness,
                                onBack = { onStepChanged(OnboardingStep.fromIndex(step.index - 1)) },
                                onNext = {
                                    if (step == OnboardingStep.INTEGRATIONS) onMarkIntegrationsReviewed()
                                    onStepChanged(OnboardingStep.fromIndex(step.index + 1))
                                },
                                onFinish = onCompleteOnboarding
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SplashOnboardingStep(
    onAutoAdvance: () -> Unit,
    onContinue: () -> Unit
) {
    val pal = LocalDoomPalette.current
    LaunchedEffect(Unit) {
        delay(1250L)
        onAutoAdvance()
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        DoomSplashEmblem()
        Spacer(modifier = Modifier.height(22.dp))
        Text(
            text = "DOCTOR DOOM",
            style = MaterialTheme.typography.headlineMedium,
            color = pal.white,
            fontWeight = FontWeight.Bold,
            letterSpacing = TextUnit(4f, TextUnitType.Sp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "NATIVE ANDROID ASSISTANT · INITIALIZATION",
            style = MaterialTheme.typography.labelSmall,
            color = pal.pri,
            fontFamily = JetBrainsMonoFontFamily,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(28.dp))
        LinearProgressIndicator(
            modifier = Modifier
                .widthIn(max = 260.dp)
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(50)),
            color = pal.pri,
            trackColor = pal.barBg,
            strokeCap = StrokeCap.Round
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Inspecting Android runtime, architecture, permissions, and local engines…",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textDim,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(34.dp))
        DoomSecondaryButton(
            text = "BEGIN AUDIT",
            icon = Icons.AutoMirrored.Filled.ArrowForward,
            onClick = onContinue,
            modifier = Modifier.testTag("onboarding_splash_continue")
        )
    }
}

@Composable
private fun CompatibilityStep(
    compatibility: DeviceCompatibilityReport?,
    onRefresh: () -> Unit
) {
    val pal = LocalDoomPalette.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ChamferPanel(
                title = "DEVICE PROFILE",
                code = compatibility?.androidVersionLabel?.uppercase() ?: "SCANNING",
                headerIcon = Icons.Default.DeveloperBoard,
                accent = if (compatibility?.coreCompatible == false) pal.red else pal.pri,
                headerAction = {
                    DoomSecondaryButton(
                        text = "SCAN",
                        icon = Icons.Default.Refresh,
                        onClick = onRefresh,
                        modifier = Modifier.testTag("compat_refresh_button")
                    )
                }
            ) {
                if (compatibility == null) {
                    Text("Running device inspection…", style = MaterialTheme.typography.bodySmall, color = pal.textDim)
                } else {
                    DataRow("MODEL", compatibility.deviceModel, showDivider = true)
                    DataRow("PLATFORM", "${compatibility.androidVersionLabel} (API ${compatibility.sdkInt})", showDivider = true)
                    DataRow("ABIs", compatibility.supportedAbis.joinToString(", ").ifBlank { "unknown" }, showDivider = true)
                    DataRow("MEMORY", if (compatibility.totalRamMb > 0) "${compatibility.totalRamMb} MB" else "Unavailable", showDivider = true)
                    DataRow(
                        "CORE STATUS",
                        if (compatibility.coreCompatible) "COMPATIBLE" else "INCOMPATIBLE",
                        valueColor = if (compatibility.coreCompatible) pal.green else pal.red
                    )
                }
            }
        }
        if (compatibility != null) {
            item {
                ChamferPanel(
                    title = "COMPONENT INITIALIZATION",
                    code = "${compatibility.components.count { it.available }}/${compatibility.components.size}",
                    headerIcon = Icons.Default.Build,
                    accent = pal.pri
                ) {
                    compatibility.components.forEach { check ->
                        ComponentCheckRow(check = check)
                    }
                }
            }
            item {
                ChamferPanel(
                    title = "ANDROID API POLICY NOTES",
                    code = "API ${compatibility.sdkInt}",
                    headerIcon = Icons.Default.Policy,
                    accent = pal.acc2
                ) {
                    compatibility.apiNotes.forEach { note ->
                        Text(
                            text = "• $note",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.textMed,
                            modifier = Modifier.padding(vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CorePermissionsStep(
    permissions: List<PermissionItemState>,
    onAction: (PermissionItemState) -> Unit
) {
    val pal = LocalDoomPalette.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "DOOM requests only the permissions it actually uses. Microphone is required for voice commands; Android install-time permissions are listed for transparency.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMed,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.obsidianVoid.copy(alpha = 0.7f))
                    .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                    .padding(12.dp)
            )
        }
        items(permissions, key = { it.id.name }) { item ->
            PermissionItemCard(item = item, onAction = { onAction(item) })
        }
    }
}

@Composable
private fun OptionalIntegrationsStep(
    permissions: List<PermissionItemState>,
    onAction: (PermissionItemState) -> Unit
) {
    val pal = LocalDoomPalette.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "All integrations below are optional. You can skip any of them and configure them later inside Controls → Permission Center.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMed,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.obsidianVoid.copy(alpha = 0.7f))
                    .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                    .padding(12.dp)
            )
        }
        items(permissions, key = { it.id.name }) { item ->
            PermissionItemCard(item = item, onAction = { onAction(item) })
        }
    }
}

@Composable
private fun ReadinessStep(
    readiness: ReadinessSnapshot?,
    onRefresh: () -> Unit,
    onGrantMic: () -> Unit,
    onAcknowledgeTextOnly: () -> Unit
) {
    val pal = LocalDoomPalette.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            val isReady = readiness?.canEnterMainApp == true
            ChamferPanel(
                title = "SYSTEM READINESS MATRIX",
                code = if (isReady) "READY" else "ACTION REQUIRED",
                headerIcon = Icons.Default.VerifiedUser,
                accent = if (isReady) pal.green else pal.acc2,
                headerAction = {
                    DoomSecondaryButton(
                        text = "CHECK",
                        icon = Icons.Default.Refresh,
                        onClick = onRefresh,
                        modifier = Modifier.testTag("readiness_refresh_button")
                    )
                }
            ) {
                if (readiness == null) {
                    Text("Evaluating system readiness…", style = MaterialTheme.typography.bodySmall, color = pal.textDim)
                } else {
                    ReadinessGateRow(
                        label = "Core Assistant (Local HUD)",
                        ready = readiness.coreAssistantReady,
                        statusText = if (readiness.coreAssistantReady) "Android runtime & Room v2 ready" else "Compatibility issue"
                    )
                    ReadinessGateRow(
                        label = "Voice Input (AR / EN)",
                        ready = readiness.voiceInputReady,
                        statusText = if (readiness.voiceInputReady) "Microphone & SpeechRecognizer ready" else "Requires Microphone permission"
                    )
                    ReadinessGateRow(
                        label = "Foreground Mic Service",
                        ready = readiness.foregroundMicServiceReady,
                        statusText = if (readiness.foregroundMicServiceReady) "Eligible to start from visible UI" else "Blocked until Microphone granted"
                    )
                    ReadinessGateRow(
                        label = "Acoustic Wake-Word Engine",
                        ready = readiness.wakeWordReady,
                        statusText = readiness.wakeWordStatusMessage
                    )
                    ReadinessGateRow(
                        label = "Accessibility Automation",
                        ready = readiness.accessibilityReady,
                        statusText = if (readiness.accessibilityReady) "Enabled — verified UI actions active" else "Disabled — WhatsApp uses composer-only fallback"
                    )
                }
            }
        }

        if (readiness != null && readiness.blockingReasons.isNotEmpty()) {
            item {
                ChamferPanel(
                    title = "REQUIRED PREREQUISITES",
                    code = "PENDING",
                    headerIcon = Icons.Default.Warning,
                    accent = pal.red
                ) {
                    readiness.blockingReasons.forEach { reason ->
                        Text(
                            text = "• $reason",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.red,
                            modifier = Modifier.padding(vertical = 3.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    DoomPrimaryButton(
                        text = "ALLOW MICROPHONE",
                        icon = Icons.Default.Mic,
                        onClick = onGrantMic,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("readiness_grant_mic_button")
                    )
                    if (readiness.coreAssistantReady) {
                        Spacer(modifier = Modifier.height(8.dp))
                        DoomSecondaryButton(
                            text = "CONTINUE IN TEXT-ONLY MODE",
                            accent = pal.acc2,
                            onClick = onAcknowledgeTextOnly,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("continue_text_only_button")
                        )
                    }
                }
            }
        }

        if (readiness != null && readiness.optionalWarnings.isNotEmpty()) {
            item {
                ChamferPanel(
                    title = "CAPABILITY NOTES & WARNINGS",
                    code = "${readiness.optionalWarnings.size}",
                    headerIcon = Icons.Default.Policy,
                    accent = pal.acc2
                ) {
                    readiness.optionalWarnings.forEach { warn ->
                        Text(
                            text = "• $warn",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.textDim,
                            modifier = Modifier.padding(vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedPermissionCenterBody(
    compatibility: DeviceCompatibilityReport?,
    permissions: List<PermissionItemState>,
    readiness: ReadinessSnapshot?,
    onAction: (PermissionItemState) -> Unit,
    onRefreshAudit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ChamferPanel(
                title = "LIVE READINESS",
                code = compatibility?.let { "API ${it.sdkInt}" } ?: "CHECK",
                headerIcon = Icons.Default.VerifiedUser,
                accent = pal.pri,
                headerAction = {
                    DoomSecondaryButton(
                        text = "RE-VERIFY",
                        icon = Icons.Default.Refresh,
                        onClick = onRefreshAudit,
                        modifier = Modifier.testTag("center_refresh_button")
                    )
                }
            ) {
                if (readiness != null) {
                    ReadinessGateRow("Core Assistant", readiness.coreAssistantReady, if (readiness.coreAssistantReady) "Operational" else "Issue detected")
                    ReadinessGateRow("Voice Input", readiness.voiceInputReady, if (readiness.voiceInputReady) "Ready" else "Needs Microphone")
                    ReadinessGateRow("Wake-Word Engine", readiness.wakeWordReady, readiness.wakeWordStatusMessage)
                    ReadinessGateRow("Accessibility", readiness.accessibilityReady, if (readiness.accessibilityReady) "Enabled" else "Optional — disabled")
                }
            }
        }
        items(permissions, key = { it.id.name }) { item ->
            PermissionItemCard(item = item, onAction = { onAction(item) })
        }
    }
}

@Composable
private fun OnboardingFooterBar(
    step: OnboardingStep,
    readiness: ReadinessSnapshot?,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit
) {
    val pal = LocalDoomPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(pal.border.copy(alpha = 0.7f))
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DoomSecondaryButton(
                text = "BACK",
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                accent = pal.textMed,
                onClick = onBack,
                modifier = Modifier
                    .weight(0.4f)
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_back_button")
            )
            if (step == OnboardingStep.READINESS) {
                val canEnter = readiness?.canEnterMainApp == true
                DoomPrimaryButton(
                    text = "ENTER DOOM",
                    enabled = canEnter,
                    onClick = onFinish,
                    modifier = Modifier
                        .weight(0.6f)
                        .testTag("enter_doom_button")
                )
            } else {
                DoomPrimaryButton(
                    text = if (step == OnboardingStep.INTEGRATIONS) "VERIFY" else "CONTINUE",
                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                    onClick = onNext,
                    modifier = Modifier
                        .weight(0.6f)
                        .testTag("onboarding_next_button")
                )
            }
        }
    }
}
