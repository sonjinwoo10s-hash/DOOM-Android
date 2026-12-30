package com.example.voice

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Explicit user-activated foreground service separating:
 * - STANDBY: local acoustic LiteRT/openWakeWord engine ([OpenWakeWordLiteRtEngine] + [AudioRecordFrameSource]).
 *   If acoustic models are absent, reports [WakeMode.MODEL_MISSING] honestly and does NOT run
 *   continuous Android SpeechRecognizer or cloud fallback in standby.
 * - ACTIVE LISTENING: single shared [SpeechRecognitionEngine] supporting Egyptian Arabic (`ar-EG`)
 *   and English (`en-US`), running only after confirmed wake activation or manual Activate.
 *
 * Guarantees strict microphone ownership (AudioRecord released synchronously before SpeechRecognizer
 * starts), real TTS callback synchronization (no guessed sleep durations), AudioRecordingCallback
 * preemption detection (API 29+), and honest Android 12+ lifecycle/stop-reason reporting.
 */
class DoomWakeService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var modelStore: WakeWordModelStore
    private lateinit var wakeEngine: OpenWakeWordLiteRtEngine
    private lateinit var speechEngine: SpeechRecognitionEngine
    private val stateMachine = WakeStateMachine()

    private var isStopped = false
    private var isForegroundStarted = false
    private var resumeToActiveAfterTts = false
    private var awaitingYesSirTtsStart = false
    private var yesSirWatchdogRunnable: Runnable? = null

    private var audioManager: AudioManager? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        modelStore = WakeWordModelStore(applicationContext)
        wakeEngine = OpenWakeWordLiteRtEngine(
            modelStore = modelStore,
            frameSource = AudioRecordFrameSource(applicationContext)
        )
        speechEngine = SpeechRecognitionEngine.shared(applicationContext)
        audioManager = getSystemService(AudioManager::class.java)
        registerRecordingCallback()
        observeWakeEngine()
    }

    private fun observeWakeEngine() {
        serviceScope.launch {
            wakeEngine.telemetry.collect { snap ->
                DoomSpeechState.updateTelemetry(snap)
            }
        }
        serviceScope.launch {
            wakeEngine.events.collect { event ->
                if (isStopped) return@collect
                handleAcousticWakeEvent(event)
            }
        }
        serviceScope.launch {
            DoomSpeechState.wakeConfig.collect { cfg ->
                wakeEngine.updateConfig(cfg)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START

        if (action == ACTION_STOP) {
            recordStop("Stopped by user")
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        if (!hasMicrophonePermission()) {
            recordStop("Microphone permission (RECORD_AUDIO) missing or revoked")
            DoomSpeechState.emitEvent(
                VoiceServiceEvent.StatusNote("Microphone permission required to run wake-word service.")
            )
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        // Guard internal actions arriving when service is not in a valid foreground state.
        if (action != ACTION_START && !isForegroundStarted) {
            recordStop("Rejected cold internal action '$action'")
            DoomSpeechState.emitEvent(
                VoiceServiceEvent.StatusNote("Ignoring wake action '$action': service is not foregrounded.")
            )
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_START -> {
                val cfg = DoomSpeechState.wakeConfig.value
                val inventory = wakeEngine.inspectModels(cfg)
                val modelsReady = inventory.backbonesReady && inventory.usableHeads(cfg).isNotEmpty()
                val initialMode = if (modelsReady) WakeMode.STANDBY else WakeMode.MODEL_MISSING
                if (!ensureForeground(initialMode)) {
                    stopSelfCleanly()
                    return START_NOT_STICKY
                }
                isStopped = false
                DoomSpeechState.setServiceRunning(true)
                enterStandbyOrModelMissing()
                return START_STICKY
            }
            ACTION_ENTER_STANDBY -> {
                cancelYesSirWatchdog()
                resumeToActiveAfterTts = false
                speechEngine.stopAndRelease(destroyBackend = false)
                val cfg = DoomSpeechState.wakeConfig.value
                val inv = wakeEngine.inspectModels(cfg)
                val ready = inv.backbonesReady && inv.usableHeads(cfg).isNotEmpty()
                val transitions = stateMachine.onSleepRequested(ready)
                transitions.forEach { DoomSpeechState.setAvatarPhase(it.avatarPhase) }
                enterStandbyOrModelMissing()
                return START_STICKY
            }
            ACTION_ENTER_ACTIVE -> {
                cancelYesSirWatchdog()
                val phrase = intent?.getStringExtra(EXTRA_WAKE_PHRASE) ?: DoomSpeechState.configuredWakePhrase
                val expectTts = intent?.getBooleanExtra(EXTRA_EXPECT_TTS, true) ?: true
                activateAfterWake(phrase = phrase, score = 1f, latencyMs = 0L, expectTts = expectTts, emitWakeEvent = true)
                return START_STICKY
            }
            ACTION_TTS_STARTED -> {
                cancelYesSirWatchdog()
                awaitingYesSirTtsStart = false
                DoomSpeechState.setTtsActive(true)
                val snap = stateMachine.onTtsStarted()
                // Strictly pause whichever engine currently owns/monitors audio.
                wakeEngine.pauseForTts()
                speechEngine.pauseForTts()
                DoomSpeechState.setMicState(false, 0f)
                DoomSpeechState.setWakeMode(snap.mode, "Paused during speech playback")
                DoomSpeechState.setAvatarPhase(snap.avatarPhase)
                updateNotification()
                return START_STICKY
            }
            ACTION_TTS_FINISHED -> {
                cancelYesSirWatchdog()
                awaitingYesSirTtsStart = false
                DoomSpeechState.setTtsActive(false)
                val tailGuard = DoomSpeechState.wakeConfig.value.ttsTailGuardMs
                val cfg = DoomSpeechState.wakeConfig.value
                val inv = wakeEngine.inspectModels(cfg)
                val ready = inv.backbonesReady && inv.usableHeads(cfg).isNotEmpty()
                val snap = stateMachine.onTtsFinished(resumeToActive = resumeToActiveAfterTts, modelsReady = ready)
                DoomSpeechState.setAvatarPhase(snap.avatarPhase)
                if (snap.shouldRunActiveAsr) {
                    DoomSpeechState.setWakeMode(WakeMode.ACTIVE_LISTENING, "Active listening · say \"DOOM OFF\" to sleep")
                    updateNotification()
                    startActiveSpeechRecognition(initialDelayMs = tailGuard)
                } else if (snap.shouldRunStandbyKws) {
                    DoomSpeechState.setWakeMode(WakeMode.STANDBY, standbyStatusLine(inv, cfg))
                    updateNotification()
                    wakeEngine.resumeAfterTts(tailGuard)
                } else {
                    DoomSpeechState.setWakeMode(WakeMode.MODEL_MISSING, "MODEL_MISSING · ${inv.missingFilesSummary}")
                    updateNotification()
                }
                return START_STICKY
            }
            ACTION_REPORT_FALSE_WAKE -> {
                wakeEngine.recordFalseActivation()
                DoomSpeechState.recordFalseActivation()
                return START_STICKY
            }
            ACTION_REPORT_MISSED_WAKE -> {
                wakeEngine.recordMissedActivation()
                DoomSpeechState.recordMissedActivation()
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    private fun enterStandbyOrModelMissing() {
        val cfg = DoomSpeechState.wakeConfig.value
        speechEngine.stopAndRelease(destroyBackend = false)
        val status = wakeEngine.start(cfg)
        val inv = wakeEngine.telemetry.value.modelInventory ?: wakeEngine.inspectModels(cfg)

        when (status) {
            WakeEngineStatus.LISTENING -> {
                val snap = stateMachine.startService(modelsReady = true)
                DoomSpeechState.setWakeMode(WakeMode.STANDBY, standbyStatusLine(inv, cfg))
                DoomSpeechState.setAvatarPhase(snap.avatarPhase)
                DoomSpeechState.setMicState(true, 0.03f)
            }
            WakeEngineStatus.MODEL_MISSING -> {
                val snap = stateMachine.startService(modelsReady = false)
                DoomSpeechState.setWakeMode(WakeMode.MODEL_MISSING, "MODEL_MISSING · ${inv.missingFilesSummary}")
                DoomSpeechState.setAvatarPhase(snap.avatarPhase)
                DoomSpeechState.setMicState(false, 0f)
                DoomSpeechState.emitEvent(
                    VoiceServiceEvent.StatusNote(
                        "Wake model missing (${inv.missingFilesSummary}). Standby acoustic detection is inactive; use Activate button manually."
                    )
                )
            }
            WakeEngineStatus.PERMISSION_DENIED -> {
                recordStop("Microphone permission denied")
                stopSelfCleanly()
                return
            }
            else -> {
                val snap = stateMachine.startService(modelsReady = false)
                DoomSpeechState.setWakeMode(WakeMode.MODEL_MISSING, "Acoustic engine error: ${wakeEngine.telemetry.value.lastStopReason}")
                DoomSpeechState.setAvatarPhase(snap.avatarPhase)
                DoomSpeechState.setMicState(false, 0f)
            }
        }
        updateNotification()
    }

    private fun standbyStatusLine(inv: WakeModelInventory, cfg: WakeWordConfig): String {
        val phrases = inv.usableHeads(cfg).joinToString(" / ") { "\"${it.displayPhrase}\"" }
        return "Standby · Acoustic KWS ($phrases)"
    }

    private fun handleAcousticWakeEvent(event: WakeDetectionEvent) {
        if (stateMachine.current.mode != WakeMode.STANDBY) return
        activateAfterWake(
            phrase = event.phrase,
            score = event.score,
            latencyMs = event.latencyMs,
            expectTts = DoomSpeechState.wakeConfig.value.let { !DoomSpeechState.ttsActive.value },
            emitWakeEvent = true
        )
    }

    private fun activateAfterWake(
        phrase: String,
        score: Float,
        latencyMs: Long,
        expectTts: Boolean,
        emitWakeEvent: Boolean
    ) {
        // 1. Release AudioRecord synchronously BEFORE SpeechRecognizer can ever touch the mic.
        wakeEngine.stop(reason = "wake_activated")
        DoomSpeechState.setMicState(false, 0f)
        resumeToActiveAfterTts = true

        // 2. Emit future holographic avatar transitions cleanly (no renderer coupled here).
        val transitions = stateMachine.onWakeDetected(phrase = phrase, speakYesSir = expectTts)
        transitions.forEach { step ->
            DoomSpeechState.setAvatarPhase(step.avatarPhase, phrase)
        }
        val finalStep = transitions.last()
        DoomSpeechState.setWakeMode(
            finalStep.mode,
            if (expectTts) "Wake detected · awaiting YES SIR" else "Active listening · say \"DOOM OFF\" to sleep"
        )
        updateNotification()

        if (emitWakeEvent) {
            DoomSpeechState.emitEvent(VoiceServiceEvent.WakeActivated(phrase, score, latencyMs))
        }

        if (expectTts) {
            // Watchdog prevents getting stuck in PAUSED_FOR_TTS if TTS is muted/disabled or fails to fire onStart.
            awaitingYesSirTtsStart = true
            scheduleYesSirWatchdog(timeoutMs = 1500L)
        } else {
            awaitingYesSirTtsStart = false
            startActiveSpeechRecognition(initialDelayMs = 200L)
        }
    }

    private fun scheduleYesSirWatchdog(timeoutMs: Long) {
        cancelYesSirWatchdog()
        val r = Runnable {
            yesSirWatchdogRunnable = null
            if (awaitingYesSirTtsStart && !isStopped && !DoomSpeechState.ttsActive.value) {
                awaitingYesSirTtsStart = false
                val active = stateMachine.onTtsFinished(resumeToActive = true, modelsReady = false)
                DoomSpeechState.setAvatarPhase(active.avatarPhase)
                DoomSpeechState.setWakeMode(WakeMode.ACTIVE_LISTENING, "Active listening · say \"DOOM OFF\" to sleep")
                updateNotification()
                startActiveSpeechRecognition(initialDelayMs = 100L)
            }
        }
        yesSirWatchdogRunnable = r
        mainHandler.postDelayed(r, timeoutMs)
    }

    private fun cancelYesSirWatchdog() {
        yesSirWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        yesSirWatchdogRunnable = null
    }

    private fun startActiveSpeechRecognition(initialDelayMs: Long) {
        if (isStopped) return
        if (!hasMicrophonePermission()) {
            recordStop("Microphone permission revoked before active listening")
            stopSelfCleanly()
            return
        }
        speechEngine.startContinuousActive(
            locale = DoomSpeechState.configuredLocale,
            cb = activeSpeechCallbacks,
            initialDelayMs = initialDelayMs
        )
    }

    private val activeSpeechCallbacks = object : SpeechRecognitionCallbacks {
        override fun onPartial(text: String) {
            DoomSpeechState.setLiveTranscript(text)
        }

        override fun onFinal(text: String) {
            DoomSpeechState.setLiveTranscript("")
            handleActiveUtterance(text)
        }

        override fun onError(errorCode: Int, message: String, fatalPermission: Boolean) {
            if (fatalPermission || errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                recordStop("Microphone permission revoked during active listening")
                DoomSpeechState.emitEvent(VoiceServiceEvent.StatusNote(message))
                stopSelfCleanly()
            } else {
                DoomSpeechState.setStatus(message)
            }
        }

        override fun onAmplitude(level: Float) {
            DoomSpeechState.setMicState(level > 0f, level)
        }

        override fun onListeningChanged(listening: Boolean) {
            if (stateMachine.current.mode == WakeMode.ACTIVE_LISTENING) {
                DoomSpeechState.setMicState(listening, if (listening) 0.05f else 0f)
            }
        }
    }

    private fun handleActiveUtterance(transcript: String) {
        val match = WakeWordMatcher.match(transcript, DoomSpeechState.configuredWakePhrase)
        when (match.action) {
            WakeAction.SLEEP -> {
                cancelYesSirWatchdog()
                resumeToActiveAfterTts = false
                speechEngine.stopAndRelease(destroyBackend = false)
                val cfg = DoomSpeechState.wakeConfig.value
                val inv = wakeEngine.inspectModels(cfg)
                val ready = inv.backbonesReady && inv.usableHeads(cfg).isNotEmpty()
                stateMachine.onSleepRequested(ready).forEach {
                    DoomSpeechState.setAvatarPhase(it.avatarPhase)
                }
                DoomSpeechState.emitEvent(VoiceServiceEvent.SleepRequested)
                enterStandbyOrModelMissing()
            }
            WakeAction.INTERRUPT -> {
                DoomSpeechState.emitEvent(VoiceServiceEvent.InterruptRequested)
            }
            WakeAction.WAKE -> {
                if (match.trailingCommand.isNotBlank()) {
                    DoomSpeechState.emitEvent(VoiceServiceEvent.ActiveCommand(match.trailingCommand))
                }
            }
            WakeAction.NONE -> {
                DoomSpeechState.emitEvent(VoiceServiceEvent.ActiveCommand(transcript))
            }
        }
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureForeground(mode: WakeMode): Boolean {
        if (isForegroundStarted) return true
        val notification = buildNotification(mode)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundStarted = true
            true
        } catch (e: SecurityException) {
            val msg = "Foreground microphone service denied by system permission policy."
            recordStop(msg)
            DoomSpeechState.emitEvent(VoiceServiceEvent.StatusNote(msg))
            false
        } catch (e: Exception) {
            val isNotAllowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            val msg = if (isNotAllowed) {
                "Android 12+ blocked starting microphone service from background. Open Doctor Doom and tap WAKE."
            } else {
                "Microphone foreground service could not start: ${e.localizedMessage}"
            }
            recordStop(msg)
            DoomSpeechState.emitEvent(VoiceServiceEvent.StatusNote(msg))
            false
        }
    }

    private fun registerRecordingCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val mgr = audioManager ?: return
        val cb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                val ownSilenced = configs.any {
                    it.clientAudioSessionId != 0 && it.isClientSilenced
                }
                if (stateMachine.current.mode == WakeMode.STANDBY) {
                    wakeEngine.setMicPreempted(ownSilenced)
                    if (ownSilenced) {
                        DoomSpeechState.setStatus("Standby mic silenced by another app or system assistant")
                        updateNotification()
                    }
                }
            }
        }
        recordingCallback = cb
        runCatching { mgr.registerAudioRecordingCallback(cb, mainHandler) }
    }

    private fun unregisterRecordingCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val cb = recordingCallback ?: return
        recordingCallback = null
        runCatching { audioManager?.unregisterAudioRecordingCallback(cb) }
    }

    private fun recordStop(reason: String) {
        DoomSpeechState.recordStopReason(reason)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.wake_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.wake_notif_title_standby)
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun updateNotification() {
        if (!isForegroundStarted) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIFICATION_ID, buildNotification(DoomSpeechState.wakeMode.value))
    }

    private fun buildNotification(mode: WakeMode): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleActionIntent = PendingIntent.getService(
            this, 1,
            Intent(this, DoomWakeService::class.java).apply {
                action = if (mode == WakeMode.ACTIVE_LISTENING) ACTION_ENTER_STANDBY else ACTION_ENTER_ACTIVE
                putExtra(EXTRA_EXPECT_TTS, true)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, DoomWakeService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when (mode) {
            WakeMode.ACTIVE_LISTENING -> getString(R.string.wake_notif_title_active)
            WakeMode.MODEL_MISSING -> getString(R.string.wake_notif_title_model_missing)
            WakeMode.PAUSED_FOR_TTS -> getString(R.string.wake_notif_title_paused_tts)
            WakeMode.PROCESSING -> "DOOM · Processing"
            else -> getString(R.string.wake_notif_title_standby)
        }
        val body = when (mode) {
            WakeMode.ACTIVE_LISTENING -> "Active ASR running. Say \"DOOM OFF\" to return to standby."
            WakeMode.MODEL_MISSING -> "No .tflite wake model installed. Standby mic is OFF; tap Activate manually."
            WakeMode.PAUSED_FOR_TTS -> "Microphone suppressed to prevent speaker feedback."
            WakeMode.PROCESSING -> "Executing your request locally."
            else -> "Local LiteRT KWS monitoring active (no cloud audio in standby)."
        }
        val toggleLabel = if (mode == WakeMode.ACTIVE_LISTENING) {
            getString(R.string.wake_notif_action_sleep)
        } else {
            getString(R.string.wake_notif_action_wake)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, toggleLabel, toggleActionIntent)
            .addAction(0, getString(R.string.wake_notif_action_stop), stopIntent)
            .build()
    }

    private fun releaseResources() {
        isStopped = true
        cancelYesSirWatchdog()
        resumeToActiveAfterTts = false
        awaitingYesSirTtsStart = false
        unregisterRecordingCallback()
        wakeEngine.stop(reason = "service_destroyed")
        speechEngine.stopAndRelease(destroyBackend = false)
        stateMachine.stop()
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        DoomSpeechState.setServiceRunning(false)
    }

    private fun stopSelfCleanly() {
        releaseResources()
        if (isForegroundStarted) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isForegroundStarted = false
        }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        recordStop("Task removed by user or system launcher")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseResources()
        isForegroundStarted = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "doom_wake_service"
        const val NOTIFICATION_ID = 4107

        const val ACTION_START = "com.example.action.WAKE_START"
        const val ACTION_STOP = "com.example.action.WAKE_STOP"
        const val ACTION_ENTER_STANDBY = "com.example.action.WAKE_STANDBY"
        const val ACTION_ENTER_ACTIVE = "com.example.action.WAKE_ACTIVE"
        const val ACTION_TTS_STARTED = "com.example.action.WAKE_TTS_STARTED"
        const val ACTION_TTS_FINISHED = "com.example.action.WAKE_TTS_FINISHED"
        const val ACTION_REPORT_FALSE_WAKE = "com.example.action.WAKE_FALSE_REPORT"
        const val ACTION_REPORT_MISSED_WAKE = "com.example.action.WAKE_MISSED_REPORT"

        const val EXTRA_WAKE_PHRASE = "wake_phrase"
        const val EXTRA_EXPECT_TTS = "expect_tts"

        fun start(context: Context): Result<Unit> {
            val micGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!micGranted) {
                return Result.failure(SecurityException("Microphone permission (RECORD_AUDIO) is required."))
            }
            return runCatching {
                val intent = Intent(context, DoomWakeService::class.java).apply { action = ACTION_START }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            if (!DoomSpeechState.serviceRunning.value) return
            runCatching {
                val intent = Intent(context, DoomWakeService::class.java).apply { action = ACTION_STOP }
                context.startService(intent)
            }
        }

        fun setActive(context: Context, expectTts: Boolean = false) {
            if (!DoomSpeechState.serviceRunning.value) return
            runCatching {
                val intent = Intent(context, DoomWakeService::class.java).apply {
                    action = ACTION_ENTER_ACTIVE
                    putExtra(EXTRA_EXPECT_TTS, expectTts)
                }
                context.startService(intent)
            }
        }

        fun setStandby(context: Context) {
            if (!DoomSpeechState.serviceRunning.value) return
            runCatching {
                val intent = Intent(context, DoomWakeService::class.java).apply { action = ACTION_ENTER_STANDBY }
                context.startService(intent)
            }
        }

        fun notifyTtsStarted(context: Context) {
            DoomSpeechState.setTtsActive(true)
            if (!DoomSpeechState.serviceRunning.value) return
            runCatching {
                val intent = Intent(context, DoomWakeService::class.java).apply { action = ACTION_TTS_STARTED }
                context.startService(intent)
            }
        }

        fun notifyTtsFinished(context: Context) {
            DoomSpeechState.setTtsActive(false)
            if (!DoomSpeechState.serviceRunning.value) return
            runCatching {
                val intent = Intent(context, DoomWakeService::class.java).apply { action = ACTION_TTS_FINISHED }
                context.startService(intent)
            }
        }

        fun reportFalseWake(context: Context) {
            if (DoomSpeechState.serviceRunning.value) {
                runCatching {
                    val intent = Intent(context, DoomWakeService::class.java).apply { action = ACTION_REPORT_FALSE_WAKE }
                    context.startService(intent)
                }
            } else {
                DoomSpeechState.recordFalseActivation()
            }
        }

        fun reportMissedWake(context: Context) {
            if (DoomSpeechState.serviceRunning.value) {
                runCatching {
                    val intent = Intent(context, DoomWakeService::class.java).apply { action = ACTION_REPORT_MISSED_WAKE }
                    context.startService(intent)
                }
            } else {
                DoomSpeechState.recordMissedActivation()
            }
        }
    }
}
