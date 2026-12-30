package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.offline.OfflineModelManager
import com.example.assistant.AndroidAssistantEnvironment
import com.example.assistant.AssistantRoleManager
import com.example.assistant.AssistantServiceState
import com.example.assistant.AssistantStatusSnapshot
import com.example.automation.DeviceController
import com.example.automation.DoomAccessibilityService
import com.example.automation.WhatsAppAutomator
import com.example.core.DeviceTelemetry
import com.example.core.DoomAudioPlayer
import com.example.core.DoomBriefing
import com.example.core.DoomCue
import com.example.core.DoomVoiceManager
import com.example.core.TelemetrySnapshot
import com.example.data.ChatMessageEntity
import com.example.data.ContactAliasEntity
import com.example.data.CustomProviderClient
import com.example.data.DoomDatabase
import com.example.data.DoomPreferences
import com.example.data.ExecutionPlanEntity
import com.example.data.GeminiDoomClient
import com.example.data.MemoryEntity
import com.example.data.PreferencesRepository
import com.example.data.ProviderEntity
import com.example.data.RoutineEntity
import com.example.data.TaskEntity
import com.example.data.defaultBuiltinRoutines
import com.example.engine.ActivePlanState
import com.example.engine.ArabicNormalizer
import com.example.engine.DisambiguationOption
import com.example.engine.ExecutionPlan
import com.example.engine.LocalIntent
import com.example.engine.LocalIntentClassifier
import com.example.engine.PlanExecutor
import com.example.engine.PlanJsonCodec
import com.example.engine.PlanStep
import com.example.engine.PlanValidator
import com.example.engine.StepExecutionOutcome
import com.example.permissions.AndroidSystemPermissionEnvironment
import com.example.permissions.DeviceCompatibilityReport
import com.example.permissions.OnboardingStep
import com.example.permissions.PermissionActionType
import com.example.permissions.PermissionId
import com.example.permissions.PermissionItemState
import com.example.permissions.ReadinessEvaluator
import com.example.permissions.ReadinessSnapshot
import com.example.permissions.RequestedPermissionFlags
import com.example.permissions.SystemPermissionManager
import com.example.security.KeystoreVault
import com.example.ui.components.AssistantMode
import com.example.update.UpdateCheckStatus
import com.example.update.UpdateCheckTrigger
import com.example.update.UpdateRepository
import com.example.update.UpdateUiState
import com.example.update.UpdateWorker
import com.example.voice.AvatarVisualPhase
import com.example.voice.DoomSpeechState
import com.example.voice.DoomWakeService
import com.example.voice.VoiceDescriptor
import com.example.voice.VoiceEngineSnapshot
import com.example.voice.VoiceServiceEvent
import com.example.voice.WakeMode
import com.example.voice.WakeTelemetrySnapshot
import com.example.voice.WakeWordConfig
import com.example.voice.WakeWordModelStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "DoomViewModel"

data class ActivePanelContent(
    val title: String,
    val body: String
)

class DoomViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val dao = DoomDatabase.getInstance(application).doomDao()
    private val prefsRepo = PreferencesRepository(application)
    private val telemetryReader = DeviceTelemetry(application)
    private val vault = KeystoreVault()
    private val customProviderClient = CustomProviderClient(vault)
    private val gemini = GeminiDoomClient()
    private val deviceController = DeviceController(application)
    private val whatsAppAutomator = WhatsAppAutomator(application)
    private val audioPlayer = DoomAudioPlayer(application)
    private val permissionManager = SystemPermissionManager(AndroidSystemPermissionEnvironment(application))
    val offlineModelManager = OfflineModelManager(application)
    val updateRepository = UpdateRepository(application)
    val updateState: StateFlow<UpdateUiState> = updateRepository.state

    private val componentCallbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            offlineModelManager.runtime.onTrimMemory(level)
        }
        override fun onConfigurationChanged(newConfig: Configuration) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onLowMemory() {
            offlineModelManager.runtime.unload("System onLowMemory signal received")
        }
    }

    private val voiceManager = DoomVoiceManager(
        context = application,
        onTranscriptReady = { spoken -> sendCommand(spoken, fromVoice = true) },
        onPartialTranscript = { partial -> _draftPartial.value = partial },
        onError = { err ->
            _statusBanner.value = err
            _mode.value = AssistantMode.READY
        },
        onFallbackNotice = { notice ->
            viewModelScope.launch { prefsRepo.setVoiceFallbackNotice(notice) }
        }
    )

    val assistantRoleManager = AssistantRoleManager(
        AndroidAssistantEnvironment(application) { DoomSpeechState.wakeConfig.value }
    )
    val assistantStatus: StateFlow<AssistantStatusSnapshot> = AssistantServiceState.status
    val voiceEngineSnapshot: StateFlow<VoiceEngineSnapshot> = voiceManager.voiceSnapshot

    val preferences: StateFlow<DoomPreferences> = prefsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DoomPreferences())

    val telemetry: StateFlow<TelemetrySnapshot> = telemetryReader.stream(2000L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TelemetrySnapshot())

    val memories: StateFlow<List<MemoryEntity>> = dao.observeMemories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val contacts: StateFlow<List<ContactAliasEntity>> = dao.observeContacts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val providers: StateFlow<List<ProviderEntity>> = dao.observeProviders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val executionPlans: StateFlow<List<ExecutionPlanEntity>> = dao.observeExecutionPlans()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val routines: StateFlow<List<RoutineEntity>> = dao.observeRoutines()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tasks: StateFlow<List<TaskEntity>> = dao.observeTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val messages: StateFlow<List<ChatMessageEntity>> = dao.observeMessages()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val wakeServiceRunning: StateFlow<Boolean> = DoomSpeechState.serviceRunning
    val wakeMode: StateFlow<WakeMode> = DoomSpeechState.wakeMode
    val wakeStatusLine: StateFlow<String> = DoomSpeechState.statusLine
    val wakeLiveTranscript: StateFlow<String> = DoomSpeechState.liveTranscript
    val wakeTelemetry: StateFlow<WakeTelemetrySnapshot> = DoomSpeechState.wakeTelemetry
    val avatarPhase: StateFlow<AvatarVisualPhase> = DoomSpeechState.avatarPhase
    val micIndicatorActive: StateFlow<Boolean> = DoomSpeechState.micIndicatorActive
    val accessibilityConnected: StateFlow<Boolean> = DoomAccessibilityService.connected

    private val _prefsLoaded = MutableStateFlow(false)
    val prefsLoaded: StateFlow<Boolean> = _prefsLoaded.asStateFlow()

    private val _onboardingStep = MutableStateFlow(OnboardingStep.SPLASH)
    val onboardingStep: StateFlow<OnboardingStep> = _onboardingStep.asStateFlow()

    private val _permissionCenterOpen = MutableStateFlow(false)
    val permissionCenterOpen: StateFlow<Boolean> = _permissionCenterOpen.asStateFlow()

    private val _offlineAiOpen = MutableStateFlow(false)
    val offlineAiOpen: StateFlow<Boolean> = _offlineAiOpen.asStateFlow()

    private val _assistantSetupOpen = MutableStateFlow(false)
    val assistantSetupOpen: StateFlow<Boolean> = _assistantSetupOpen.asStateFlow()

    private val _voiceStudioOpen = MutableStateFlow(false)
    val voiceStudioOpen: StateFlow<Boolean> = _voiceStudioOpen.asStateFlow()

    private val _deviceCompatibility = MutableStateFlow<DeviceCompatibilityReport?>(null)
    val deviceCompatibility: StateFlow<DeviceCompatibilityReport?> = _deviceCompatibility.asStateFlow()

    private val _permissionItems = MutableStateFlow<List<PermissionItemState>>(emptyList())
    val permissionItems: StateFlow<List<PermissionItemState>> = _permissionItems.asStateFlow()

    private val _readiness = MutableStateFlow<ReadinessSnapshot?>(null)
    val readiness: StateFlow<ReadinessSnapshot?> = _readiness.asStateFlow()

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    private val _isThinking = MutableStateFlow(false)
    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply.asStateFlow()

    private val _draftPartial = MutableStateFlow("")
    val draftPartial: StateFlow<String> = _draftPartial.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _providerTestBusyId = MutableStateFlow<String?>(null)
    val providerTestBusyId: StateFlow<String?> = _providerTestBusyId.asStateFlow()

    private val _activePanel = MutableStateFlow<ActivePanelContent?>(null)
    val activePanel: StateFlow<ActivePanelContent?> = _activePanel.asStateFlow()

    private val _activePlan = MutableStateFlow<ActivePlanState?>(null)
    val activePlan: StateFlow<ActivePlanState?> = _activePlan.asStateFlow()

    private val _mode = MutableStateFlow(AssistantMode.READY)
    val mode: StateFlow<AssistantMode> = combine(
        combine(_muted, voiceManager.isListening, _isThinking) { m, l, t -> Triple(m, l, t) },
        combine(voiceManager.isSpeaking, DoomSpeechState.wakeMode, _mode) { s, w, e -> Triple(s, w, e) }
    ) { (isMuted, isListening, thinking), (speaking, wMode, explicit) ->
        when {
            explicit == AssistantMode.FAULT -> AssistantMode.FAULT
            isListening || wMode == WakeMode.ACTIVE_LISTENING -> AssistantMode.LISTENING
            thinking || wMode == WakeMode.PROCESSING -> AssistantMode.THINKING
            speaking -> AssistantMode.SPEAKING
            isMuted -> AssistantMode.MUTED
            else -> AssistantMode.READY
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AssistantMode.READY)

    val audioLevel: StateFlow<Float> = combine(
        voiceManager.amplitude,
        DoomSpeechState.micAmplitude
    ) { a, b -> maxOf(a, b) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0f)

    private var activeCommandJob: Job? = null
    private var activePlanExecutor: PlanExecutor? = null
    private val activeTaskJobs = mutableMapOf<String, Job>()
    private var pendingPreselectedTarget: Pair<String, String>? = null // planId to target
    private var initializedBrief = false

    init {
        app.registerComponentCallbacks(componentCallbacks)
        viewModelScope.launch {
            offlineModelManager.refreshProfile()
            if (dao.countRoutines() == 0) {
                dao.insertRoutines(defaultBuiltinRoutines())
            }
            val initialPrefs = prefsRepo.preferences.first()
            audioPlayer.setVolume(initialPrefs.cueVolume)
            voiceManager.updateVoiceParams(
                newPitch = initialPrefs.speechPitch,
                newRate = initialPrefs.speechRate,
                localeTag = initialPrefs.speechLocale,
                enginePackage = initialPrefs.ttsEnginePackage,
                arabicVoiceName = initialPrefs.arabicVoiceName,
                englishVoiceName = initialPrefs.englishVoiceName,
                manualVoiceName = initialPrefs.selectedVoiceName
            )
            DoomSpeechState.configuredLocale = initialPrefs.speechLocale
            DoomSpeechState.configuredWakePhrase = initialPrefs.wakePhrase
            assistantRoleManager.inspectStatus(DoomSpeechState.wakeConfig.value)
            val initCfg = WakeWordConfig(
                englishEnabled = true,
                arabicEnabled = initialPrefs.arabicWakeEnabled,
                sensitivity = initialPrefs.wakeSensitivity,
                cooldownMs = initialPrefs.wakeCooldownMs,
                ttsTailGuardMs = initialPrefs.ttsTailGuardMs
            )
            DoomSpeechState.updateWakeConfig(initCfg)
            // Populate initial real model availability inventory honestly at startup.
            val inventory = WakeWordModelStore(app).inspect(initCfg)
            DoomSpeechState.updateTelemetry(
                DoomSpeechState.wakeTelemetry.value.copy(
                    modelInventory = inventory,
                    lastStopReason = initialPrefs.wakeLastStopReason
                )
            )
            _onboardingStep.value = OnboardingStep.fromIndex(initialPrefs.onboardingLastStep)
            refreshSystemAuditInternal(initialPrefs, initCfg)
            _prefsLoaded.value = true
            if (initialPrefs.onboardingCompleted) {
                audioPlayer.play(DoomCue.POWER)
                if (initialPrefs.briefingEnabled && !initializedBrief) {
                    initializedBrief = true
                    deliverOpeningBriefing(speakAloud = false)
                }
            }
            updateRepository.hydrateFromCache()
            UpdateWorker.schedule(app, updateRepository.state.value.checkIntervalHours)
            val launchUpdate = updateRepository.checkForUpdates(UpdateCheckTrigger.LAUNCH)
            if (!launchUpdate.isVersionSuppressed &&
                (launchUpdate.status == UpdateCheckStatus.NEW_UPDATE_AVAILABLE ||
                    launchUpdate.status == UpdateCheckStatus.READY_TO_INSTALL)
            ) {
                val tag = launchUpdate.availableRelease?.tagName.orEmpty()
                _statusBanner.value = "DOOM update $tag is ready in Controls -> DOOM Software Updates."
            }
        }
        viewModelScope.launch {
            prefsRepo.preferences.collect { p ->
                audioPlayer.setVolume(p.cueVolume)
                voiceManager.updateVoiceParams(
                    newPitch = p.speechPitch,
                    newRate = p.speechRate,
                    localeTag = p.speechLocale,
                    enginePackage = p.ttsEnginePackage,
                    arabicVoiceName = p.arabicVoiceName,
                    englishVoiceName = p.englishVoiceName,
                    manualVoiceName = p.selectedVoiceName
                )
                DoomSpeechState.configuredLocale = p.speechLocale
                DoomSpeechState.configuredWakePhrase = p.wakePhrase
                DoomSpeechState.updateWakeConfig(
                    WakeWordConfig(
                        englishEnabled = true,
                        arabicEnabled = p.arabicWakeEnabled,
                        sensitivity = p.wakeSensitivity,
                        cooldownMs = p.wakeCooldownMs,
                        ttsTailGuardMs = p.ttsTailGuardMs
                    )
                )
            }
        }
        viewModelScope.launch {
            DoomSpeechState.wakeTelemetry.collect { snap ->
                if (snap.lastStopReason.isNotBlank() && snap.lastStopReason != preferences.value.wakeLastStopReason) {
                    prefsRepo.setWakeLastStopReason(snap.lastStopReason)
                }
            }
        }
        // Observe foreground wake-word service events.
        viewModelScope.launch {
            DoomSpeechState.events.collect { event ->
                when (event) {
                    is VoiceServiceEvent.WakeActivated -> {
                        audioPlayer.play(DoomCue.POWER)
                        val meta = if (event.latencyMs > 0L) {
                            "WAKE \"${event.phrase}\" · ${(event.score * 100).toInt()}% · ${event.latencyMs}ms"
                        } else {
                            "WAKE \"${event.phrase}\" · ACTIVE LISTENING"
                        }
                        appendModelMessage("YES SIR", meta)
                        if (preferences.value.voiceOutputEnabled && !_muted.value) {
                            val started = voiceManager.speak("YES SIR")
                            if (!started) {
                                DoomWakeService.notifyTtsFinished(app)
                            }
                        } else {
                            DoomWakeService.notifyTtsFinished(app)
                        }
                    }
                    VoiceServiceEvent.SleepRequested -> {
                        audioPlayer.play(DoomCue.INTERRUPT)
                        appendModelMessage("Entering standby. Say \"${preferences.value.wakePhrase}\" to resume.", "DOOM OFF · STANDBY")
                    }
                    VoiceServiceEvent.InterruptRequested -> interrupt()
                    is VoiceServiceEvent.ActiveCommand -> sendCommand(event.transcript, fromVoice = true)
                    is VoiceServiceEvent.StatusNote -> _statusBanner.value = event.message
                    VoiceServiceEvent.FalseActivationReported -> _statusBanner.value = "False wake logged for tuning."
                    VoiceServiceEvent.MissedActivationReported -> _statusBanner.value = "Missed wake logged for tuning."
                }
            }
        }
        // Observe native Android Assistant invocations (ACTION_ASSIST, VOICE_COMMAND, VoiceInteractionSession).
        viewModelScope.launch {
            AssistantServiceState.invocations.collect { inv ->
                if (inv.transcript.isNotBlank()) {
                    sendCommand(inv.transcript, fromVoice = true)
                } else if (prefsLoaded.value) {
                    startVoiceListening()
                }
            }
        }
    }

    // --- Wake Word Foreground Service Controls ---
    fun toggleWakeService() {
        if (DoomSpeechState.serviceRunning.value) {
            DoomWakeService.stop(app)
            viewModelScope.launch { prefsRepo.setWakeWordEnabled(false) }
        } else {
            DoomWakeService.start(app)
                .onSuccess { viewModelScope.launch { prefsRepo.setWakeWordEnabled(true) } }
                .onFailure { _statusBanner.value = "Could not start wake service: ${it.localizedMessage}" }
        }
    }

    fun setWakeActiveManually(active: Boolean) {
        if (!DoomSpeechState.serviceRunning.value) return
        if (active) DoomWakeService.setActive(app) else DoomWakeService.setStandby(app)
    }

    fun dismissBanner() {
        _statusBanner.value = null
        if (_mode.value == AssistantMode.FAULT) _mode.value = AssistantMode.READY
    }

    fun dismissActivePanel() {
        _activePanel.value = null
    }

    fun dismissCompletedPlan() {
        if (_activePlan.value?.overallStatus != "RUNNING") {
            _activePlan.value = null
        }
    }

    fun showPanel(title: String, body: String) {
        _activePanel.value = ActivePanelContent(title, body)
    }

    fun toggleMute() {
        val next = !_muted.value
        _muted.value = next
        if (next) {
            voiceManager.stopListening()
            voiceManager.stopSpeaking()
        }
    }

    fun startVoiceListening() {
        if (_muted.value) _muted.value = false
        _draftPartial.value = ""
        _statusBanner.value = null
        audioPlayer.play(DoomCue.POWER)
        if (DoomSpeechState.serviceRunning.value && DoomSpeechState.wakeMode.value != WakeMode.OFF) {
            // Hand microphone cleanly through the wake service so AudioRecord releases first.
            DoomWakeService.setActive(app, expectTts = false)
        } else {
            voiceManager.startListening()
        }
    }

    fun stopVoiceListening() = voiceManager.stopListening()

    fun interrupt() {
        activePlanExecutor?.cancel()
        activeCommandJob?.cancel()
        activeCommandJob = null
        _isThinking.value = false
        _streamingReply.value = ""
        voiceManager.stopSpeaking()
        voiceManager.stopListening()
        audioPlayer.play(DoomCue.INTERRUPT)
        _mode.value = AssistantMode.READY
    }

    fun cancelActivePlan() {
        activePlanExecutor?.cancel()
    }

    fun playTestCue() = audioPlayer.play(DoomCue.POWER)

    // --- Two-Layer Command Pipeline (Local Core FIRST -> Optional Cloud Planner ONLY for complex commands) ---
    fun sendCommand(rawText: String, fromVoice: Boolean = false) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        _draftPartial.value = ""
        _statusBanner.value = null
        _mode.value = AssistantMode.READY

        activeCommandJob?.cancel()
        activeCommandJob = viewModelScope.launch {
            dao.upsertMessage(
                ChatMessageEntity(
                    id = UUID.randomUUID().toString(),
                    role = "user",
                    text = text,
                    timestamp = System.currentTimeMillis()
                )
            )
            val prefs = preferences.value
            val preferArabic = prefs.speechLocale == "ar-EG" || ArabicNormalizer.containsArabic(text)

            // Layer 1: Deterministic Local Core classification (ZERO cloud calls for simple commands!)
            when (val intent = LocalIntentClassifier.classify(text, isArabicPreferred = preferArabic)) {
                is LocalIntent.QuickReply -> {
                    appendModelMessage(intent.text, "LOCAL CORE")
                    speakIfEnabled(intent.text)
                }
                is LocalIntent.DeterministicPlan -> {
                    executeValidatedPlan(intent.plan)
                }
                is LocalIntent.ComplexInstruction -> {
                    handleComplexInstruction(text, prefs, preferArabic)
                }
            }
        }
    }

    private suspend fun handleComplexInstruction(
        text: String,
        prefs: DoomPreferences,
        preferArabic: Boolean
    ) {
        if (!prefs.useCloudForComplex) {
            if (!offlineModelManager.runtime.isOperational()) {
                offlineModelManager.loadInstalledModel()
            }
            if (offlineModelManager.runtime.isOperational()) {
                _isThinking.value = true
                _streamingReply.value = "Running verified offline model…"
                val localPlan = withContext(Dispatchers.IO) {
                    offlineModelManager.runtime.generateStructuredPlan(
                        command = text,
                        contactHints = contacts.value.map { it.displayName },
                        onToken = { partial -> _streamingReply.value = partial }
                    )
                }
                _isThinking.value = false
                _streamingReply.value = ""
                localPlan.fold(
                    onSuccess = { plan ->
                        executeValidatedPlan(plan)
                        return
                    },
                    onFailure = { err ->
                        val errMsg = err.localizedMessage ?: "Offline model failed to produce a valid plan."
                        _statusBanner.value = errMsg
                        appendModelMessage(errMsg, "OFFLINE PLAN REJECTED")
                        return
                    }
                )
            }
            val msg = if (preferArabic) {
                "الأمر ده مركب ومحتاج مزود ذكاء اصطناعي للتخطيط فقط (${offlineModelManager.runtime.lastError.value ?: "MODEL_ARTIFACT_MISSING"}). فعّل مزود سحابي من تبويب Providers أو قسم الأمر لخطوات بسيطة."
            } else {
                "This complex command requires an optional cloud planner or verified offline model (${offlineModelManager.runtime.lastError.value ?: "MODEL_ARTIFACT_MISSING"}). Enable a provider in Providers, or issue simple local steps."
            }
            appendModelMessage(msg, "LOCAL ONLY · CLOUD DISABLED")
            speakIfEnabled(msg)
            return
        }

        _isThinking.value = true
        _streamingReply.value = "Interpreting complex instruction into structured execution plan…"
        try {
            val contactHints = contacts.value.map { it.displayName }
            val chosenProvider = dao.getDefaultProvider()
                ?: providers.value.firstOrNull { it.enabled }

            val validatedPlan: Result<ExecutionPlan> = when {
                chosenProvider != null -> {
                    val raw = customProviderClient.requestStructuredPlan(chosenProvider, text, contactHints)
                    raw.fold(
                        onSuccess = { resp ->
                            PlanValidator.parseAndValidate(
                                rawModelOutput = resp.rawJson,
                                originalCommand = text,
                                source = "cloud_custom",
                                providerName = "${resp.providerName} (${resp.latencyMs}ms)"
                            )
                        },
                        onFailure = { Result.failure(it) }
                    )
                }
                prefs.allowGeminiFallback -> {
                    val raw = gemini.requestStructuredPlan(text, contactHints)
                    raw.fold(
                        onSuccess = { json ->
                            PlanValidator.parseAndValidate(
                                rawModelOutput = json,
                                originalCommand = text,
                                source = "cloud_gemini",
                                providerName = "Firebase Gemini (Fallback)"
                            )
                        },
                        onFailure = { Result.failure(it) }
                    )
                }
                offlineModelManager.runtime.isOperational() || offlineModelManager.loadInstalledModel().isSuccess -> {
                    withContext(Dispatchers.IO) {
                        offlineModelManager.runtime.generateStructuredPlan(
                            command = text,
                            contactHints = contactHints,
                            onToken = { partial -> _streamingReply.value = partial }
                        )
                    }
                }
                else -> {
                    Result.failure(
                        IllegalStateException(
                            if (preferArabic) {
                                "لا يوجد مزود AI مفعّل أو نموذج محلي مُحمل. أضف مزوداً في Providers أو فعّل Gemini الاحتياطي في الإعدادات. الأوامر المحلية لا تزال تعمل بالكامل."
                            } else {
                                "No cloud planner configured and no verified offline model is loaded. Add a provider in Providers or enable optional Gemini fallback. Local commands remain active."
                            }
                        )
                    )
                }
            }

            _isThinking.value = false
            _streamingReply.value = ""

            validatedPlan.fold(
                onSuccess = { plan -> executeValidatedPlan(plan) },
                onFailure = { err ->
                    val errMsg = err.localizedMessage ?: "Failed to parse a safe execution plan."
                    _statusBanner.value = errMsg
                    appendModelMessage(errMsg, "PLAN REJECTED / UNAVAILABLE")
                }
            )
        } catch (e: CancellationException) {
            _isThinking.value = false
            _streamingReply.value = ""
            throw e
        } catch (e: Exception) {
            _isThinking.value = false
            _streamingReply.value = ""
            _mode.value = AssistantMode.FAULT
            val msg = e.localizedMessage ?: "Cloud planner error."
            _statusBanner.value = msg
            appendModelMessage(msg, "PLANNER ERROR")
        }
    }

    private suspend fun executeValidatedPlan(
        plan: ExecutionPlan,
        startIndex: Int = 0,
        priorResults: List<com.example.engine.StepResult> = emptyList()
    ) {
        if (plan.reply.isNotBlank() && startIndex == 0) {
            speakIfEnabled(plan.reply)
        }
        val executor = PlanExecutor(
            stepRunner = { p, step -> runPlanStep(p, step) },
            onStateChanged = { state ->
                _activePlan.value = state
                dao.upsertExecutionPlan(
                    ExecutionPlanEntity(
                        id = state.plan.id,
                        originalCommand = state.plan.originalCommand,
                        source = state.plan.source,
                        providerName = state.plan.providerName,
                        status = state.overallStatus,
                        summary = state.summary,
                        stepsJson = PlanJsonCodec.encodeSteps(state.plan.steps),
                        stepResultsJson = PlanJsonCodec.encodeResults(state.results),
                        createdAt = state.plan.createdAt,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        )
        activePlanExecutor = executor
        val finalState = executor.run(plan, startIndex, priorResults)
        activePlanExecutor = null

        val badge = "${plan.source.uppercase(Locale.getDefault())} · ${finalState.overallStatus}"
        val spokenSummary = when (finalState.overallStatus) {
            "NEEDS_CLARIFICATION" -> "Multiple matching contacts found. Please select the exact recipient on screen."
            "COMPOSER_READY_USER_ACTION_REQUIRED" -> "Message drafted in WhatsApp. Tap Send manually — it has not been sent."
            "UNCERTAIN" -> finalState.summary
            else -> if (plan.reply.isNotBlank() && finalState.overallStatus == "SUCCEEDED") {
                "${plan.reply}\n${finalState.summary}"
            } else {
                finalState.summary
            }
        }
        appendModelMessage(spokenSummary, badge)
        if (finalState.overallStatus != "SUCCEEDED") {
            speakIfEnabled(finalState.summary)
        }
    }

    fun resolveDisambiguation(option: DisambiguationOption) {
        val state = _activePlan.value ?: return
        val req = state.disambiguation ?: return
        pendingPreselectedTarget = state.plan.id to option.target
        val prior = state.results.filter { it.stepIndex < req.stepIndex }
        activeCommandJob = viewModelScope.launch {
            if (!option.id.startsWith("sys_") && !option.id.startsWith("phone_")) {
                dao.incrementContactUsage(option.id, System.currentTimeMillis())
            }
            executeValidatedPlan(state.plan, startIndex = req.stepIndex, priorResults = prior)
        }
    }

    fun cancelDisambiguation() {
        _activePlan.value = null
        pendingPreselectedTarget = null
    }

    private suspend fun runPlanStep(plan: ExecutionPlan, step: PlanStep): StepExecutionOutcome {
        return when (step.action) {
            "open_app" -> deviceController.openApp(step.params["app"].orEmpty())
            "open_url" -> deviceController.openUrl(step.params["url"].orEmpty())
            "youtube_search" -> deviceController.youtubeSearch(step.params["query"].orEmpty())
            "open_settings" -> deviceController.openSettings(step.params["section"].orEmpty())
            "read_screen" -> deviceController.readScreen()
            "click_text" -> deviceController.clickText(step.params["text"].orEmpty())
            "type_text" -> deviceController.typeText(step.params["text"].orEmpty())
            "scroll" -> deviceController.scroll(step.params["direction"] != "up")
            "navigate" -> deviceController.navigate(step.params["target"].orEmpty())
            "wait" -> {
                val secs = (step.params["seconds"]?.toIntOrNull() ?: 1).coerceIn(1, 10)
                delay(secs * 1000L)
                StepExecutionOutcome.Succeeded("Waited ${secs}s.")
            }
            "device_status" -> {
                val snap = telemetryReader.sample()
                val line = snap.toSummaryLine()
                showPanel("SYSTEM TELEMETRY", line)
                StepExecutionOutcome.Succeeded(line)
            }
            "weather_briefing" -> {
                val city = step.params["city"]?.takeIf { it.isNotBlank() } ?: preferences.value.briefingCity
                val weather = DoomBriefing.fetchCityWeather(city)
                if (weather.isNotBlank()) {
                    showPanel("WEATHER · ${city.uppercase(Locale.getDefault())}", weather)
                    StepExecutionOutcome.Succeeded(weather)
                } else {
                    StepExecutionOutcome.Failed("Could not retrieve weather for $city.")
                }
            }
            "save_memory" -> {
                val cat = step.params["category"].orEmpty().ifBlank { "notes" }
                val key = step.params["key"].orEmpty().ifBlank { "note" }
                val value = step.params["value"].orEmpty()
                if (value.isBlank()) {
                    StepExecutionOutcome.Failed("Memory value is empty.")
                } else {
                    saveMemory(cat, key, value)
                    StepExecutionOutcome.Succeeded("Saved memory '$key'.")
                }
            }
            "speak" -> {
                val txt = step.params["text"].orEmpty()
                speakIfEnabled(txt)
                StepExecutionOutcome.Succeeded(txt)
            }
            "send_message", "send_group_message" -> {
                val isGroup = step.action == "send_group_message"
                val recipient = if (isGroup) step.params["group"].orEmpty() else step.params["recipient"].orEmpty()
                val msg = step.params["message"].orEmpty()
                val preselected = pendingPreselectedTarget?.takeIf { it.first == plan.id }?.second
                if (preselected != null) pendingPreselectedTarget = null
                whatsAppAutomator.sendDirectOrGroup(
                    planId = plan.id,
                    stepIndex = step.index,
                    recipientQuery = recipient,
                    message = msg,
                    isGroup = isGroup,
                    savedContacts = contacts.value,
                    preselectedTarget = preselected
                )
            }
            else -> StepExecutionOutcome.Failed("Unsupported action: ${step.action}")
        }
    }

    private suspend fun appendModelMessage(text: String, badge: String) {
        dao.upsertMessage(
            ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                role = "model",
                text = text,
                timestamp = System.currentTimeMillis(),
                toolSummary = badge
            )
        )
    }

    private fun speakIfEnabled(text: String) {
        if (preferences.value.voiceOutputEnabled && !_muted.value && text.isNotBlank()) {
            voiceManager.speak(text)
        }
    }

    // --- Custom AI Provider CRUD + Keystore Encryption + Connection Test ---
    fun saveProvider(
        existingId: String?,
        name: String,
        baseUrl: String,
        modelId: String,
        compatibilityMode: String,
        rawApiKey: String,
        allowLocalHttp: Boolean,
        enabled: Boolean,
        setAsDefault: Boolean
    ) {
        viewModelScope.launch {
            val cleanUrl = withContext(Dispatchers.IO) {
                customProviderClient.validateBaseUrl(baseUrl, allowLocalHttp, resolveDns = true)
            }.getOrElse {
                _statusBanner.value = it.localizedMessage ?: "Invalid provider URL."
                return@launch
            }
            val previous = existingId?.let { dao.getProviderById(it) }
            val encKey: String
            val last4: String
            if (rawApiKey.isNotBlank()) {
                val encResult = runCatching { vault.encrypt(rawApiKey.trim()) }
                if (encResult.isFailure) {
                    _statusBanner.value = "Keystore encryption failed: ${encResult.exceptionOrNull()?.localizedMessage}"
                    return@launch
                }
                encKey = encResult.getOrThrow()
                last4 = rawApiKey.trim().takeLast(4)
            } else {
                encKey = previous?.encryptedApiKey.orEmpty()
                last4 = previous?.keyLast4.orEmpty()
            }

            val id = previous?.id ?: "prov_${UUID.randomUUID().toString().take(8)}"
            val entity = ProviderEntity(
                id = id,
                name = name.trim().ifEmpty { "Custom Provider" },
                baseUrl = cleanUrl,
                modelId = modelId.trim(),
                compatibilityMode = compatibilityMode,
                encryptedApiKey = encKey,
                keyLast4 = last4,
                allowLocalHttp = allowLocalHttp,
                enabled = enabled,
                isDefault = setAsDefault || (previous?.isDefault == true),
                lastTestStatus = previous?.lastTestStatus.orEmpty(),
                lastTestLatencyMs = previous?.lastTestLatencyMs ?: -1L,
                lastTestAt = previous?.lastTestAt ?: 0L
            )
            dao.upsertProvider(entity)
            if (setAsDefault) {
                dao.setDefaultProvider(id)
                prefsRepo.setDefaultProviderId(id)
            }
            _statusBanner.value = "Saved provider '${entity.name}' (key encrypted via Android Keystore)."
        }
    }

    fun setDefaultProvider(id: String) {
        viewModelScope.launch {
            dao.setDefaultProvider(id)
            prefsRepo.setDefaultProviderId(id)
        }
    }

    fun toggleProviderEnabled(provider: ProviderEntity, enabled: Boolean) {
        viewModelScope.launch {
            dao.upsertProvider(provider.copy(enabled = enabled, isDefault = if (!enabled) false else provider.isDefault))
        }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch { dao.deleteProviderById(id) }
    }

    fun testProvider(provider: ProviderEntity) {
        viewModelScope.launch {
            _providerTestBusyId.value = provider.id
            val result = customProviderClient.testConnection(provider)
            dao.recordProviderTest(provider.id, result.message, result.latencyMs, System.currentTimeMillis())
            _providerTestBusyId.value = null
            _statusBanner.value = "${provider.name}: ${result.message}"
        }
    }

    // --- Contacts & Aliases CRUD ---
    fun saveContact(
        existingId: String?,
        displayName: String,
        aliasesCsv: String,
        phoneNumber: String,
        isGroup: Boolean,
        notes: String
    ) {
        val cleanName = displayName.trim()
        if (cleanName.isEmpty()) return
        viewModelScope.launch {
            dao.upsertContact(
                ContactAliasEntity(
                    id = existingId ?: "c_${UUID.randomUUID().toString().take(8)}",
                    displayName = cleanName,
                    aliasesCsv = aliasesCsv.trim(),
                    phoneNumber = if (isGroup) "" else phoneNumber.trim(),
                    isWhatsAppGroup = isGroup,
                    notes = notes.trim(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteContact(id: String) {
        viewModelScope.launch { dao.deleteContactById(id) }
    }

    fun deleteExecutionPlan(id: String) {
        viewModelScope.launch { dao.deleteExecutionPlanById(id) }
    }

    // --- Opening Briefing ---
    fun deliverOpeningBriefing(speakAloud: Boolean = true) {
        viewModelScope.launch {
            val p = preferences.value
            val greeting = DoomBriefing.greeting(p.userName)
            val snap = telemetryReader.sample()
            val weather = if (p.briefingCity.isNotBlank()) DoomBriefing.fetchCityWeather(p.briefingCity) else ""
            val body = buildString {
                appendLine(greeting)
                appendLine()
                if (weather.isNotBlank()) {
                    appendLine("WEATHER")
                    appendLine(weather)
                    appendLine()
                }
                appendLine("SYSTEMS")
                appendLine(snap.toSummaryLine())
            }.trim()

            showPanel("OPENING BRIEFING", body)
            dao.recordRoutineRun("r7e5649", System.currentTimeMillis(), "ran")
            appendModelMessage(if (weather.isNotBlank()) "$greeting $weather" else greeting, "OPENING BRIEFING")
            if (speakAloud) speakIfEnabled(if (weather.isNotBlank()) "$greeting $weather" else greeting)
        }
    }

    // --- Background Tasks ---
    fun launchBackgroundTask(title: String, agent: String, prompt: String, budgetMinutes: Int = 5) {
        val now = System.currentTimeMillis()
        val id = "t${UUID.randomUUID().toString().take(6)}"
        val initial = TaskEntity(
            id = id,
            title = title.trim().ifEmpty { "Background Task" },
            prompt = prompt.trim(),
            agent = agent,
            status = "running",
            budgetMinutes = budgetMinutes,
            eventsLog = "Dispatched to $agent agent.",
            createdAt = now,
            updatedAt = now
        )
        val job = viewModelScope.launch {
            dao.upsertTask(initial)
            try {
                if (!preferences.value.allowGeminiFallback) {
                    throw IllegalStateException("Background AI research uses optional Gemini fallback. Enable it in Providers/Settings or run a multi-step plan.")
                }
                val result = gemini.streamTaskExecution(
                    title = initial.title,
                    agent = initial.agent,
                    prompt = initial.prompt,
                    onPartial = { partial ->
                        viewModelScope.launch {
                            dao.upsertTask(
                                initial.copy(
                                    status = "running",
                                    result = partial,
                                    eventsLog = "Streaming analysis (${partial.length} chars)…",
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                )
                val finished = initial.copy(
                    status = "done",
                    result = result.trim(),
                    eventsLog = "Completed successfully.",
                    updatedAt = System.currentTimeMillis()
                )
                dao.upsertTask(finished)
                showPanel("TASK COMPLETE · ${finished.title.uppercase(Locale.getDefault())}", finished.result.take(2400))
                audioPlayer.play(DoomCue.POWER)
            } catch (e: CancellationException) {
                dao.upsertTask(initial.copy(status = "cancelled", eventsLog = "Cancelled by user.", updatedAt = System.currentTimeMillis()))
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Task $id failed", e)
                dao.upsertTask(
                    initial.copy(
                        status = "failed",
                        error = e.localizedMessage ?: "Task execution failed.",
                        eventsLog = "Failed.",
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } finally {
                activeTaskJobs.remove(id)
            }
        }
        activeTaskJobs[id] = job
    }

    fun cancelTask(id: String) {
        activeTaskJobs[id]?.cancel()
    }

    fun deleteTask(id: String) {
        activeTaskJobs[id]?.cancel()
        viewModelScope.launch { dao.deleteTaskById(id) }
    }

    // --- Routines ---
    fun toggleRoutine(routine: RoutineEntity, enabled: Boolean) {
        viewModelScope.launch {
            dao.setRoutineEnabled(routine.id, enabled)
            if (routine.builtinType == "briefing") prefsRepo.setBriefingEnabled(enabled)
        }
    }

    fun addRoutine(name: String, kind: String, scheduleLabel: String, text: String) {
        viewModelScope.launch {
            dao.upsertRoutine(
                RoutineEntity(
                    id = "r${UUID.randomUUID().toString().take(6)}",
                    name = name.trim().ifEmpty { "Scheduled Routine" },
                    kind = kind,
                    builtinType = "",
                    text = text.trim(),
                    triggerType = "time",
                    scheduleLabel = scheduleLabel.trim().ifEmpty { "Daily 08:30" },
                    enabled = true,
                    quiet = false,
                    isSystem = false
                )
            )
        }
    }

    fun runRoutineNow(routine: RoutineEntity) {
        viewModelScope.launch {
            dao.recordRoutineRun(routine.id, System.currentTimeMillis(), "ran")
            when (routine.builtinType) {
                "briefing" -> deliverOpeningBriefing(speakAloud = true)
                "news_watch" -> sendCommand("Give me a concise briefing of key global technology and science developments today.")
                "checkin" -> sendCommand("system status")
                else -> when (routine.kind) {
                    "task" -> launchBackgroundTask(routine.name, "researcher", routine.text)
                    "prompt" -> sendCommand(routine.text)
                    else -> {
                        val sayText = routine.text.ifBlank { routine.name }
                        showPanel("ROUTINE · ${routine.name.uppercase(Locale.getDefault())}", sayText)
                        speakIfEnabled(sayText)
                    }
                }
            }
        }
    }

    fun deleteRoutine(id: String) {
        viewModelScope.launch { dao.deleteRoutineById(id) }
    }

    // --- Memories ---
    fun saveMemory(category: String, key: String, value: String) {
        val cleanKey = key.trim()
        val cleanVal = value.trim()
        if (cleanKey.isEmpty() || cleanVal.isEmpty()) return
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val id = "${category.lowercase()}_${cleanKey.lowercase().replace(Regex("[^a-z0-9\\u0600-\\u06FF]+"), "_")}"
        viewModelScope.launch {
            dao.upsertMemory(MemoryEntity(id, category.lowercase(), cleanKey, cleanVal, today))
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch { dao.deleteMemoryById(id) }
    }

    // --- Preferences ---
    fun setAssistantName(name: String) = viewModelScope.launch { prefsRepo.setAssistantName(name) }
    fun setUserName(name: String) = viewModelScope.launch { prefsRepo.setUserName(name) }
    fun setAccentHex(hex: String) = viewModelScope.launch { prefsRepo.setAccentHex(hex) }
    fun setHudStyle(style: String) = viewModelScope.launch { prefsRepo.setHudStyle(style) }
    fun setCueVolume(volume: Int) = viewModelScope.launch { prefsRepo.setCueVolume(volume) }
    fun setVoiceOutputEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setVoiceOutputEnabled(enabled)
        if (!enabled) voiceManager.stopSpeaking()
    }
    fun setSpeechPitch(pitch: Float) = viewModelScope.launch { prefsRepo.setSpeechPitch(pitch) }
    fun setSpeechRate(rate: Float) = viewModelScope.launch { prefsRepo.setSpeechRate(rate) }
    fun setSpeechLocale(locale: String) = viewModelScope.launch { prefsRepo.setSpeechLocale(locale) }
    fun setWakePhrase(phrase: String) = viewModelScope.launch { prefsRepo.setWakePhrase(phrase) }
    fun setArabicWakeEnabled(enabled: Boolean) = viewModelScope.launch { prefsRepo.setArabicWakeEnabled(enabled) }
    fun setWakeSensitivity(value: Float) = viewModelScope.launch { prefsRepo.setWakeSensitivity(value) }
    fun setWakeCooldownMs(value: Long) = viewModelScope.launch { prefsRepo.setWakeCooldownMs(value) }
    fun setTtsTailGuardMs(value: Long) = viewModelScope.launch { prefsRepo.setTtsTailGuardMs(value) }
    fun reportFalseWake() = DoomWakeService.reportFalseWake(app)
    fun reportMissedWake() = DoomWakeService.reportMissedWake(app)
    fun refreshWakeModels() {
        val inv = WakeWordModelStore(app).inspect(DoomSpeechState.wakeConfig.value)
        DoomSpeechState.updateTelemetry(DoomSpeechState.wakeTelemetry.value.copy(modelInventory = inv))
    }
    fun setUseCloudForComplex(enabled: Boolean) = viewModelScope.launch { prefsRepo.setUseCloudForComplex(enabled) }
    fun setAllowGeminiFallback(enabled: Boolean) = viewModelScope.launch { prefsRepo.setAllowGeminiFallback(enabled) }
    fun setBriefingCity(city: String) = viewModelScope.launch { prefsRepo.setBriefingCity(city) }
    fun setBriefingEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setBriefingEnabled(enabled)
        dao.setRoutineEnabled("r7e5649", enabled)
    }
    fun setQuietHours(hours: String) = viewModelScope.launch { prefsRepo.setQuietHours(hours) }
    fun clearChat() = viewModelScope.launch { dao.clearMessages() }

    // --- First-Launch Onboarding & Permission Center ---
    fun refreshSystemAudit() {
        viewModelScope.launch {
            val prefs = prefsRepo.preferences.first()
            refreshSystemAuditInternal(prefs, DoomSpeechState.wakeConfig.value)
        }
    }

    private suspend fun refreshSystemAuditInternal(
        prefs: DoomPreferences,
        wakeCfg: WakeWordConfig
    ) {
        val (compat, perms, inv) = withContext(Dispatchers.IO) {
            val inventory = WakeWordModelStore(app).inspect(wakeCfg)
            val compatibility = permissionManager.inspectCompatibility()
            val flags = RequestedPermissionFlags(
                requestedMicOnce = prefs.requestedMicOnce,
                requestedNotificationsOnce = prefs.requestedNotificationsOnce,
                requestedContactsOnce = prefs.requestedContactsOnce
            )
            val permissionList = permissionManager.inspectPermissions(flags)
            Triple(compatibility, permissionList, inventory)
        }
        DoomSpeechState.updateTelemetry(
            DoomSpeechState.wakeTelemetry.value.copy(modelInventory = inv)
        )
        _deviceCompatibility.value = compat
        _permissionItems.value = perms
        _readiness.value = ReadinessEvaluator.evaluate(
            compatibility = compat,
            permissions = perms,
            modelInventory = inv,
            textOnlyModeAcknowledged = prefs.textOnlyModeAcknowledged
        )
    }

    fun setOnboardingStep(step: OnboardingStep) {
        _onboardingStep.value = step
        viewModelScope.launch {
            prefsRepo.setOnboardingLastStep(step.index)
            if (step == OnboardingStep.READINESS || step == OnboardingStep.PERMISSIONS || step == OnboardingStep.INTEGRATIONS) {
                val p = prefsRepo.preferences.first()
                refreshSystemAuditInternal(p, DoomSpeechState.wakeConfig.value)
            }
        }
    }

    fun markPermissionRequested(id: PermissionId) {
        viewModelScope.launch {
            when (id) {
                PermissionId.RECORD_AUDIO -> prefsRepo.setRequestedMicOnce(true)
                PermissionId.POST_NOTIFICATIONS -> prefsRepo.setRequestedNotificationsOnce(true)
                PermissionId.READ_CONTACTS -> prefsRepo.setRequestedContactsOnce(true)
                else -> Unit
            }
            val p = prefsRepo.preferences.first()
            refreshSystemAuditInternal(p, DoomSpeechState.wakeConfig.value)
        }
    }

    fun setOptionalIntegrationsReviewed(reviewed: Boolean) {
        viewModelScope.launch { prefsRepo.setOptionalIntegrationsReviewed(reviewed) }
    }

    fun setTextOnlyModeAcknowledged(acknowledged: Boolean) {
        viewModelScope.launch {
            prefsRepo.setTextOnlyModeAcknowledged(acknowledged)
            val p = prefsRepo.preferences.first()
            refreshSystemAuditInternal(p, DoomSpeechState.wakeConfig.value)
        }
    }

    fun openSystemSettings(actionType: PermissionActionType) {
        val launched = SystemPermissionManager.openSettingsSafely(app, actionType)
        if (!launched) {
            _statusBanner.value = "Could not open Android system settings screen."
        }
    }

    fun openPermissionCenter() {
        _permissionCenterOpen.value = true
        refreshSystemAudit()
    }

    fun closePermissionCenter() {
        _permissionCenterOpen.value = false
    }

    fun openOfflineAiScreen() {
        _offlineAiOpen.value = true
        viewModelScope.launch(Dispatchers.IO) { offlineModelManager.refreshProfile() }
    }

    fun closeOfflineAiScreen() {
        _offlineAiOpen.value = false
    }

    // --- Native Android Assistant Setup & MR. DOOM Voice Studio ---
    fun openAssistantSetupScreen() {
        _assistantSetupOpen.value = true
        refreshAssistantStatus()
    }

    fun closeAssistantSetupScreen() {
        _assistantSetupOpen.value = false
    }

    fun refreshAssistantStatus() {
        assistantRoleManager.inspectStatus(DoomSpeechState.wakeConfig.value)
    }

    fun createRequestRoleIntent(): android.content.Intent? =
        assistantRoleManager.createRequestRoleIntent()

    fun openAssistantSettings() {
        val intent = assistantRoleManager.createAssistantSettingsIntent()
        runCatching { app.startActivity(intent) }
            .onFailure { _statusBanner.value = "Could not open Android Assistant Settings." }
    }

    fun openVoiceStudioScreen() {
        _voiceStudioOpen.value = true
        voiceManager.refreshVoiceCatalog()
    }

    fun closeVoiceStudioScreen() {
        _voiceStudioOpen.value = false
    }

    fun setTtsEnginePackage(pkg: String) = viewModelScope.launch {
        prefsRepo.setTtsEnginePackage(pkg)
    }

    fun selectArabicVoice(voice: VoiceDescriptor) = viewModelScope.launch {
        prefsRepo.setArabicVoiceName(voice.name)
        prefsRepo.setSelectedVoiceName(voice.name)
    }

    fun selectEnglishVoice(voice: VoiceDescriptor) = viewModelScope.launch {
        prefsRepo.setEnglishVoiceName(voice.name)
        prefsRepo.setSelectedVoiceName(voice.name)
    }

    fun previewVoicePhrase(phrase: String, voice: VoiceDescriptor? = null) {
        val started = voiceManager.previewPhrase(phrase, voice)
        if (!started) {
            _statusBanner.value = "TTS engine is still initializing or unavailable for this phrase."
        }
    }

    fun stopVoicePreview() {
        voiceManager.stopSpeaking()
    }

    fun restoreDefaultVoice() = viewModelScope.launch {
        prefsRepo.restoreDefaultVoiceSettings()
        voiceManager.refreshVoiceCatalog()
        _statusBanner.value = "MR. DOOM default voice settings restored."
    }

    fun refreshVoiceCatalog() {
        voiceManager.refreshVoiceCatalog()
    }

    fun openTtsSettings() {
        val intent = android.content.Intent("com.android.settings.TTS_SETTINGS")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
            .onFailure { openAssistantSettings() }
    }

    // --- GitHub Releases In-App OTA Updates ---
    fun checkForUpdatesManual() {
        viewModelScope.launch {
            updateRepository.checkForUpdates(UpdateCheckTrigger.MANUAL)
        }
    }

    fun onAppForegroundResume() {
        viewModelScope.launch {
            updateRepository.refreshPermissionAndInstallState()
            val outcome = updateRepository.checkForUpdates(UpdateCheckTrigger.FOREGROUND)
            if (!outcome.isVersionSuppressed &&
                (outcome.status == UpdateCheckStatus.NEW_UPDATE_AVAILABLE ||
                    outcome.status == UpdateCheckStatus.READY_TO_INSTALL) &&
                _statusBanner.value.isNullOrBlank()
            ) {
                val tag = outcome.availableRelease?.tagName.orEmpty()
                _statusBanner.value = "DOOM update $tag available in Controls -> DOOM Software Updates."
            }
        }
    }

    fun downloadVerifiedUpdate() {
        updateRepository.startDownloadAndVerify()
    }

    fun cancelUpdateDownload() {
        updateRepository.cancelDownload()
    }

    fun installVerifiedUpdate() {
        viewModelScope.launch {
            updateRepository.requestInstallOrPermission()
        }
    }

    fun dismissAvailableUpdate() {
        viewModelScope.launch {
            updateRepository.dismissAvailableUpdate()
        }
    }

    fun setUpdateCheckIntervalHours(hours: Long) {
        viewModelScope.launch {
            updateRepository.setCheckIntervalHours(hours)
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch {
            prefsRepo.setOnboardingCompleted(true)
            prefsRepo.setOnboardingLastStep(OnboardingStep.READINESS.index)
            _permissionCenterOpen.value = false
            val p = prefsRepo.preferences.first()
            refreshSystemAuditInternal(p, DoomSpeechState.wakeConfig.value)
            audioPlayer.play(DoomCue.POWER)
            if (p.briefingEnabled && !initializedBrief) {
                initializedBrief = true
                deliverOpeningBriefing(speakAloud = false)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { app.unregisterComponentCallbacks(componentCallbacks) }
        offlineModelManager.release()
        activePlanExecutor?.cancel()
        activeCommandJob?.cancel()
        activeTaskJobs.values.forEach { it.cancel() }
        voiceManager.release()
        audioPlayer.release()
    }
}
