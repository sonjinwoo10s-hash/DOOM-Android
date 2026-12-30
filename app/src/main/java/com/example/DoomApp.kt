package com.example

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.offline.OfflineAiSetupScreen
import com.example.ui.components.DoomAmbientBackdrop
import com.example.ui.screens.AssistantSetupScreen
import com.example.ui.screens.HudHomeScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.ProvidersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SystemsScreen
import com.example.ui.screens.VoiceStudioScreen
import com.example.ui.screens.onboarding.DoomSplashEmblem
import com.example.ui.screens.onboarding.OnboardingFlowScreen
import com.example.ui.theme.DoctorDoomTheme
import com.example.ui.theme.LocalDoomPalette

enum class DoomRoute(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    HUD("hud", R.string.nav_hud, Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "nav_hud"),
    SYSTEMS("systems", R.string.nav_systems, Icons.Filled.Memory, Icons.Outlined.Memory, "nav_systems"),
    PROVIDERS("providers", R.string.nav_providers, Icons.Filled.CloudQueue, Icons.Outlined.CloudQueue, "nav_providers"),
    MEMORY("memory", R.string.nav_memory, Icons.Filled.Psychology, Icons.Outlined.Psychology, "nav_memory"),
    CONTROLS("controls", R.string.nav_controls, Icons.Filled.Tune, Icons.Outlined.Tune, "nav_controls")
}

@Composable
fun DoomApp(vm: DoomViewModel = viewModel()) {
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val audioLevel by vm.audioLevel.collectAsStateWithLifecycle()
    val muted by vm.muted.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val memories by vm.memories.collectAsStateWithLifecycle()
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    val providers by vm.providers.collectAsStateWithLifecycle()
    val providerTestBusyId by vm.providerTestBusyId.collectAsStateWithLifecycle()
    val executionPlans by vm.executionPlans.collectAsStateWithLifecycle()
    val routines by vm.routines.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val streamingReply by vm.streamingReply.collectAsStateWithLifecycle()
    val draftPartial by vm.draftPartial.collectAsStateWithLifecycle()
    val statusBanner by vm.statusBanner.collectAsStateWithLifecycle()
    val activePanel by vm.activePanel.collectAsStateWithLifecycle()
    val activePlan by vm.activePlan.collectAsStateWithLifecycle()
    val wakeServiceRunning by vm.wakeServiceRunning.collectAsStateWithLifecycle()
    val wakeMode by vm.wakeMode.collectAsStateWithLifecycle()
    val wakeStatusLine by vm.wakeStatusLine.collectAsStateWithLifecycle()
    val wakeLiveTranscript by vm.wakeLiveTranscript.collectAsStateWithLifecycle()
    val wakeTelemetry by vm.wakeTelemetry.collectAsStateWithLifecycle()
    val micIndicatorActive by vm.micIndicatorActive.collectAsStateWithLifecycle()
    val accessibilityConnected by vm.accessibilityConnected.collectAsStateWithLifecycle()
    val prefsLoaded by vm.prefsLoaded.collectAsStateWithLifecycle()
    val onboardingStep by vm.onboardingStep.collectAsStateWithLifecycle()
    val permissionCenterOpen by vm.permissionCenterOpen.collectAsStateWithLifecycle()
    val deviceCompatibility by vm.deviceCompatibility.collectAsStateWithLifecycle()
    val permissionItems by vm.permissionItems.collectAsStateWithLifecycle()
    val readiness by vm.readiness.collectAsStateWithLifecycle()
    val offlineAiOpen by vm.offlineAiOpen.collectAsStateWithLifecycle()
    val assistantSetupOpen by vm.assistantSetupOpen.collectAsStateWithLifecycle()
    val voiceStudioOpen by vm.voiceStudioOpen.collectAsStateWithLifecycle()
    val assistantStatus by vm.assistantStatus.collectAsStateWithLifecycle()
    val voiceEngineSnapshot by vm.voiceEngineSnapshot.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshSystemAudit()
                vm.refreshAssistantStatus()
                vm.onAppForegroundResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DoctorDoomTheme(accentHex = prefs.accentHex) {
        val pal = LocalDoomPalette.current

        if (!prefsLoaded) {
            DoomAmbientBackdrop {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    DoomSplashEmblem()
                }
            }
            return@DoctorDoomTheme
        }

        if (!prefs.onboardingCompleted || permissionCenterOpen) {
            OnboardingFlowScreen(
                step = onboardingStep,
                isReopenedCenter = prefs.onboardingCompleted && permissionCenterOpen,
                compatibility = deviceCompatibility,
                permissions = permissionItems,
                readiness = readiness,
                onStepChanged = { vm.setOnboardingStep(it) },
                onPermissionRequested = { vm.markPermissionRequested(it) },
                onOpenSettings = { vm.openSystemSettings(it) },
                onRefreshAudit = { vm.refreshSystemAudit() },
                onMarkIntegrationsReviewed = { vm.setOptionalIntegrationsReviewed(true) },
                onAcknowledgeTextOnly = { vm.setTextOnlyModeAcknowledged(true) },
                onCompleteOnboarding = { vm.completeOnboarding() },
                onCloseReopenedCenter = { vm.closePermissionCenter() }
            )
            return@DoctorDoomTheme
        }

        if (offlineAiOpen) {
            OfflineAiSetupScreen(
                modelManager = vm.offlineModelManager,
                onBack = { vm.closeOfflineAiScreen() }
            )
            return@DoctorDoomTheme
        }

        if (assistantSetupOpen) {
            AssistantSetupScreen(
                status = assistantStatus,
                onCreateRoleIntent = { vm.createRequestRoleIntent() },
                onOpenAssistantSettings = { vm.openAssistantSettings() },
                onRefreshStatus = { vm.refreshAssistantStatus() },
                onBack = { vm.closeAssistantSetupScreen() }
            )
            return@DoctorDoomTheme
        }

        if (voiceStudioOpen) {
            VoiceStudioScreen(
                prefs = prefs,
                snapshot = voiceEngineSnapshot,
                onSelectEngine = { vm.setTtsEnginePackage(it) },
                onSelectArabicVoice = { vm.selectArabicVoice(it) },
                onSelectEnglishVoice = { vm.selectEnglishVoice(it) },
                onSpeechPitch = { vm.setSpeechPitch(it) },
                onSpeechRate = { vm.setSpeechRate(it) },
                onPreviewPhrase = { phrase, voice -> vm.previewVoicePhrase(phrase, voice) },
                onStopPreview = { vm.stopVoicePreview() },
                onRestoreDefaults = { vm.restoreDefaultVoice() },
                onRefreshCatalog = { vm.refreshVoiceCatalog() },
                onOpenTtsSettings = { vm.openTtsSettings() },
                onBack = { vm.closeVoiceStudioScreen() }
            )
            return@DoctorDoomTheme
        }

        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route ?: DoomRoute.HUD.route

        val navigateTo: (DoomRoute) -> Unit = { dest ->
            navController.navigate(dest.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }

        DoomAmbientBackdrop {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 840.dp

                val contentHost: @Composable (Modifier) -> Unit = { mod ->
                    NavHost(
                        navController = navController,
                        startDestination = DoomRoute.HUD.route,
                        modifier = mod,
                        enterTransition = {
                            fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 28 }
                        },
                        exitTransition = {
                            fadeOut(tween(150))
                        },
                        popEnterTransition = {
                            fadeIn(tween(220)) + slideInVertically(tween(220)) { -it / 28 }
                        },
                        popExitTransition = {
                            fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 32 }
                        }
                    ) {
                        composable(DoomRoute.HUD.route) {
                            HudHomeScreen(
                                prefs = prefs,
                                mode = mode,
                                audioLevel = audioLevel,
                                muted = muted,
                                telemetry = telemetry,
                                wakeServiceRunning = wakeServiceRunning,
                                wakeMode = wakeMode,
                                wakeStatusLine = wakeStatusLine,
                                wakeLiveTranscript = wakeLiveTranscript,
                                micIndicatorActive = micIndicatorActive,
                                messages = messages,
                                streamingReply = streamingReply,
                                draftPartial = draftPartial,
                                statusBanner = statusBanner,
                                activePanel = activePanel,
                                activePlan = activePlan,
                                onSend = { vm.sendCommand(it) },
                                onStartVoice = { vm.startVoiceListening() },
                                onStopVoice = { vm.stopVoiceListening() },
                                onToggleWakeService = { vm.toggleWakeService() },
                                onToggleMute = { vm.toggleMute() },
                                onInterrupt = { vm.interrupt() },
                                onCancelPlan = { vm.cancelActivePlan() },
                                onDismissPlan = { vm.dismissCompletedPlan() },
                                onSelectRecipient = { vm.resolveDisambiguation(it) },
                                onCancelDisambiguation = { vm.cancelDisambiguation() },
                                onToggleHudStyle = { vm.setHudStyle(if (prefs.hudStyle == "face") "reactor" else "face") },
                                onRunBriefing = { vm.deliverOpeningBriefing(speakAloud = true) },
                                onDismissBanner = { vm.dismissBanner() },
                                onDismissPanel = { vm.dismissActivePanel() }
                            )
                        }
                        composable(DoomRoute.SYSTEMS.route) {
                            SystemsScreen(
                                telemetry = telemetry,
                                prefs = prefs,
                                accessibilityConnected = accessibilityConnected,
                                wakeServiceRunning = wakeServiceRunning,
                                wakeMode = wakeMode,
                                executionPlans = executionPlans,
                                tasks = tasks,
                                routines = routines,
                                onToggleRoutine = { r, on -> vm.toggleRoutine(r, on) },
                                onRunRoutineNow = { vm.runRoutineNow(it); navigateTo(DoomRoute.HUD) },
                                onAddRoutine = { n, k, s, t -> vm.addRoutine(n, k, s, t) },
                                onDeleteRoutine = { vm.deleteRoutine(it) },
                                onLaunchTask = { title, agent, prompt -> vm.launchBackgroundTask(title, agent, prompt) },
                                onCancelTask = { vm.cancelTask(it) },
                                onDeleteTask = { vm.deleteTask(it) },
                                onDeletePlan = { vm.deleteExecutionPlan(it) },
                                onToggleWakeService = { vm.toggleWakeService() },
                                onInspectContent = { title, body -> vm.showPanel(title, body); navigateTo(DoomRoute.HUD) }
                            )
                        }
                        composable(DoomRoute.PROVIDERS.route) {
                            ProvidersScreen(
                                providers = providers,
                                prefs = prefs,
                                busyTestId = providerTestBusyId,
                                onSaveProvider = { id, name, url, model, modeStr, key, allowHttp, enabled, isDef ->
                                    vm.saveProvider(id, name, url, model, modeStr, key, allowHttp, enabled, isDef)
                                },
                                onSetDefault = { vm.setDefaultProvider(it) },
                                onToggleEnabled = { p, en -> vm.toggleProviderEnabled(p, en) },
                                onTestProvider = { vm.testProvider(it) },
                                onDeleteProvider = { vm.deleteProvider(it) },
                                onSetUseCloudComplex = { vm.setUseCloudForComplex(it) },
                                onSetAllowGeminiFallback = { vm.setAllowGeminiFallback(it) },
                                onOpenOfflineAi = { vm.openOfflineAiScreen() }
                            )
                        }
                        composable(DoomRoute.MEMORY.route) {
                            MemoryScreen(
                                memories = memories,
                                contacts = contacts,
                                onAddMemory = { c, k, v -> vm.saveMemory(c, k, v) },
                                onDeleteMemory = { vm.deleteMemory(it) },
                                onSaveContact = { id, name, aliases, phone, isGroup, notes ->
                                    vm.saveContact(id, name, aliases, phone, isGroup, notes)
                                },
                                onDeleteContact = { vm.deleteContact(it) }
                            )
                        }
                        composable(DoomRoute.CONTROLS.route) {
                            SettingsScreen(
                                prefs = prefs,
                                onAssistantName = { vm.setAssistantName(it) },
                                onUserName = { vm.setUserName(it) },
                                onAccentHex = { vm.setAccentHex(it) },
                                onHudStyle = { vm.setHudStyle(it) },
                                onCueVolume = { vm.setCueVolume(it) },
                                onTestCue = { vm.playTestCue() },
                                onVoiceOutput = { vm.setVoiceOutputEnabled(it) },
                                onSpeechPitch = { vm.setSpeechPitch(it) },
                                onSpeechRate = { vm.setSpeechRate(it) },
                                onSpeechLocale = { vm.setSpeechLocale(it) },
                                onWakePhrase = { vm.setWakePhrase(it) },
                                wakeTelemetry = wakeTelemetry,
                                onArabicWakeEnabled = { vm.setArabicWakeEnabled(it) },
                                onWakeSensitivity = { vm.setWakeSensitivity(it) },
                                onWakeCooldownMs = { vm.setWakeCooldownMs(it) },
                                onTtsTailGuardMs = { vm.setTtsTailGuardMs(it) },
                                onReportFalseWake = { vm.reportFalseWake() },
                                onReportMissedWake = { vm.reportMissedWake() },
                                onRefreshWakeModels = { vm.refreshWakeModels() },
                                onBriefingCity = { vm.setBriefingCity(it) },
                                onBriefingEnabled = { vm.setBriefingEnabled(it) },
                                onQuietHours = { vm.setQuietHours(it) },
                                onClearChat = { vm.clearChat() },
                                onOpenPermissionCenter = { vm.openPermissionCenter() },
                                onOpenOfflineAi = { vm.openOfflineAiScreen() },
                                onOpenAssistantSetup = { vm.openAssistantSetupScreen() },
                                onOpenVoiceStudio = { vm.openVoiceStudioScreen() },
                                updateState = updateState,
                                onCheckForUpdates = { vm.checkForUpdatesManual() },
                                onDownloadAndInstall = { vm.downloadVerifiedUpdate() },
                                onCancelDownload = { vm.cancelUpdateDownload() },
                                onInstallVerified = { vm.installVerifiedUpdate() },
                                onDismissUpdate = { vm.dismissAvailableUpdate() },
                                onUpdateIntervalHoursChanged = { vm.setUpdateCheckIntervalHours(it) }
                            )
                        }
                    }
                }

                if (useRail) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                    ) {
                        NavigationRail(
                            containerColor = pal.obsidianVoid.copy(alpha = 0.94f),
                            modifier = Modifier.drawBehind {
                                drawLine(
                                    brush = Brush.verticalGradient(
                                        listOf(pal.pri.copy(alpha = 0.35f), pal.border, Color.Transparent)
                                    ),
                                    start = Offset(size.width - 1f, 0f),
                                    end = Offset(size.width - 1f, size.height),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }
                        ) {
                            DoomRoute.entries.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(dest) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(dest.labelRes),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = pal.pri,
                                        selectedTextColor = pal.white,
                                        indicatorColor = pal.priGhost,
                                        unselectedIconColor = pal.textDim,
                                        unselectedTextColor = pal.textDim
                                    ),
                                    modifier = Modifier.testTag(dest.tag)
                                )
                            }
                        }
                        contentHost(Modifier.weight(1f).fillMaxSize())
                    }
                } else {
                    Scaffold(
                        containerColor = Color.Transparent,
                        contentWindowInsets = WindowInsets.safeDrawing,
                        bottomBar = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(pal.panel.copy(alpha = 0.96f), pal.obsidianVoid)
                                        )
                                    )
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    pal.pri.copy(alpha = 0.55f),
                                                    pal.edgeLight.copy(alpha = 0.35f),
                                                    pal.pri.copy(alpha = 0.32f),
                                                    Color.Transparent
                                                )
                                            )
                                        )
                                )
                                NavigationBar(
                                    containerColor = Color.Transparent,
                                    tonalElevation = 0.dp,
                                    windowInsets = WindowInsets.navigationBars
                                ) {
                                    DoomRoute.entries.forEach { dest ->
                                        val selected = currentRoute == dest.route
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { navigateTo(dest) },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                    contentDescription = stringResource(dest.labelRes)
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = stringResource(dest.labelRes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = pal.pri,
                                                selectedTextColor = pal.white,
                                                indicatorColor = pal.pri.copy(alpha = 0.16f),
                                                unselectedIconColor = pal.textDim,
                                                unselectedTextColor = pal.textDim
                                            ),
                                            modifier = Modifier.testTag(dest.tag)
                                        )
                                    }
                                }
                            }
                        }
                    ) { padding ->
                        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                            contentHost(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}
