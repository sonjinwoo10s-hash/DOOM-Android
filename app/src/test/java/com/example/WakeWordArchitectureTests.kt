package com.example

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.voice.AudioFrameSource
import com.example.voice.AvatarVisualBridge
import com.example.voice.AvatarVisualPhase
import com.example.voice.DoomSpeechState
import com.example.voice.DoomWakeService
import com.example.voice.GateDecision
import com.example.voice.OpenWakeWordLiteRtEngine
import com.example.voice.SlidingWindow2D
import com.example.voice.SpeechRecognitionCallbacks
import com.example.voice.SpeechRecognitionEngine
import com.example.voice.SpeechRecognitionMode
import com.example.voice.SpeechRecognizerBackend
import com.example.voice.WakeAction
import com.example.voice.WakeDetectionEvent
import com.example.voice.WakeEngineStatus
import com.example.voice.WakeInferenceRunner
import com.example.voice.WakeMode
import com.example.voice.WakeModelId
import com.example.voice.WakeStateMachine
import com.example.voice.WakeTriggerGate
import com.example.voice.WakeWordAudioConstants
import com.example.voice.WakeWordConfig
import com.example.voice.WakeWordMatcher
import com.example.voice.WakeWordModelStore
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WakeWordArchitectureTests {

    private lateinit var app: Application
    private lateinit var modelDir: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        modelDir = File(app.filesDir, WakeWordModelStore.MODEL_DIR_NAME)
        modelDir.deleteRecursively()
        DoomSpeechState.setServiceRunning(false)
        DoomSpeechState.avatarBridge = null
        DoomSpeechState.setTtsActive(false)
        DoomSpeechState.updateWakeConfig(WakeWordConfig())
    }

    @After
    fun tearDown() {
        modelDir.deleteRecursively()
        DoomSpeechState.setServiceRunning(false)
        DoomSpeechState.avatarBridge = null
        DoomSpeechState.setTtsActive(false)
    }

    private fun writeValidStubModel(fileName: String) {
        modelDir.mkdirs()
        val isHead = fileName == WakeModelId.ENGLISH_DOOM.fileName || fileName == WakeModelId.ARABIC_YA_DOOM.fileName
        if (!isHead) {
            val bytes = ByteArray(64)
            bytes[4] = 'T'.code.toByte()
            bytes[5] = 'F'.code.toByte()
            bytes[6] = 'L'.code.toByte()
            bytes[7] = '3'.code.toByte()
            File(modelDir, fileName).writeBytes(bytes)
            return
        }
        val melFile = File(modelDir, WakeWordModelStore.MEL_MODEL_FILE)
        val embFile = File(modelDir, WakeWordModelStore.EMBEDDING_MODEL_FILE)
        val melSha = if (melFile.exists()) com.example.voice.WakeCryptoHash.sha256Hex(melFile.readBytes()) else "0".repeat(64)
        val embSha = if (embFile.exists()) com.example.voice.WakeCryptoHash.sha256Hex(embFile.readBytes()) else "0".repeat(64)
        val fb = com.example.voice.TfliteFlatBufferInspector.buildTestFlatBuffer(
            inputShape = intArrayOf(1, 16, 96),
            outputShape = intArrayOf(1, 1),
            terminalOpCodes = intArrayOf(com.example.voice.TfliteFlatBufferInspector.OP_LOGISTIC)
        )
        val bytes = ByteArray(fb.remaining())
        fb.get(bytes)
        File(modelDir, fileName).writeBytes(bytes)
        val modelSha = com.example.voice.WakeCryptoHash.sha256Hex(bytes)
        val id = if (fileName == WakeModelId.ENGLISH_DOOM.fileName) WakeModelId.ENGLISH_DOOM else WakeModelId.ARABIC_YA_DOOM
        val manifest = """
            {
              "schema_version": 1,
              "model_id": "${id.fileName}",
              "phrase": "${id.displayPhrase}",
              "locale": "${id.localeTag}",
              "model_sha256": "$modelSha",
              "mel_backbone_sha256": "$melSha",
              "embedding_backbone_sha256": "$embSha",
              "input_shape": [1, 16, 96],
              "output_shape": [1, 1],
              "input_dtype": "FLOAT32",
              "output_dtype": "FLOAT32",
              "output_activation": "SIGMOID"
            }
        """.trimIndent()
        File(modelDir, com.example.voice.WakeManifestParser.manifestFileNameFor(fileName)).writeText(manifest)
    }

    // --- 1. MODEL_MISSING Honesty ---
    @Test
    fun missingModels_reportModelMissingHonestly_neverStartCaptureOrFallback() {
        val store = WakeWordModelStore(app)
        val fakeSource = FakeAudioFrameSource()
        val fakeRunner = FakeWakeInferenceRunner(emptyMap())
        val engine = OpenWakeWordLiteRtEngine(store, fakeSource, fakeRunner)

        val status = engine.start(WakeWordConfig(englishEnabled = true, arabicEnabled = true))

        assertEquals(WakeEngineStatus.MODEL_MISSING, status)
        assertEquals(WakeEngineStatus.MODEL_MISSING, engine.status.value)
        assertEquals(0, fakeSource.startCount.get())
        assertFalse(fakeSource.isCapturing)
        assertFalse(fakeRunner.isInitialized)
        val inv = engine.telemetry.value.modelInventory!!
        assertFalse(inv.backbonesReady)
        assertFalse(inv.englishDoom.usable)
        assertFalse(inv.arabicYaDoom.usable)
        assertTrue(inv.missingFilesSummary.contains("melspectrogram.tflite"))
    }

    // --- 2. Wake Phrase Detection (English DOOM + Egyptian Arabic يا دوم) ---
    @Test
    fun triggerGate_confirmsEnglishDoomAndArabicYaDoomAfterConsecutiveHits() {
        val cfg = WakeWordConfig(sensitivity = 0.60f, consecutiveHitsRequired = 2, cooldownMs = 2500L)
        val gate = WakeTriggerGate(cfg)

        // First positive frame does not fire yet (anti-spike).
        assertEquals(GateDecision.Idle, gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.85f), 1000L))
        // Second consecutive positive frame confirms "DOOM".
        val enHit = gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.88f), 1080L)
        assertTrue(enHit is GateDecision.Confirmed)
        assertEquals(WakeModelId.ENGLISH_DOOM, (enHit as GateDecision.Confirmed).modelId)
        assertEquals("DOOM", enHit.phrase)
        assertEquals(80L, enHit.latencyMs)

        // After cooldown, Arabic "يا دوم" head independently triggers.
        assertEquals(GateDecision.Idle, gate.evaluate(mapOf(WakeModelId.ARABIC_YA_DOOM to 0.82f), 4000L))
        val arHit = gate.evaluate(mapOf(WakeModelId.ARABIC_YA_DOOM to 0.90f), 4080L)
        assertTrue(arHit is GateDecision.Confirmed)
        assertEquals(WakeModelId.ARABIC_YA_DOOM, (arHit as GateDecision.Confirmed).modelId)
        assertEquals("يا دوم", arHit.phrase)
    }

    // --- 3. False Activation Filtering ---
    @Test
    fun triggerGate_rejectsSingleFrameSpikesAndSubThresholdSimilarWords() {
        val cfg = WakeWordConfig(sensitivity = 0.50f, consecutiveHitsRequired = 2, cooldownMs = 2500L)
        val gate = WakeTriggerGate(cfg)
        // threshold = 0.95 - 0.50*0.65 = 0.625

        // Sub-threshold similar word ("room" / "tomb" scores ~0.55)
        assertEquals(GateDecision.Idle, gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.55f), 100L))
        assertEquals(GateDecision.Idle, gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.58f), 180L))

        // Single-frame spike followed by drop
        assertEquals(GateDecision.Idle, gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.92f), 300L))
        assertEquals(GateDecision.Idle, gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.20f), 380L))
        assertEquals(GateDecision.Idle, gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.91f), 460L))
    }

    // --- 4. Cooldown Enforcement ---
    @Test
    fun triggerGate_suppressesRepeatedWakeWithinCooldown() {
        val gate = WakeTriggerGate(WakeWordConfig(sensitivity = 0.70f, consecutiveHitsRequired = 1, cooldownMs = 3000L))
        val first = gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.90f), 1000L)
        assertTrue(first is GateDecision.Confirmed)

        val suppressed = gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.95f), 2500L)
        assertTrue(suppressed is GateDecision.SuppressedCooldown)

        val afterCooldown = gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.95f), 4100L)
        assertTrue(afterCooldown is GateDecision.Confirmed)
    }

    // --- 5. TTS Self-Trigger Suppression & Tail Guard ---
    @Test
    fun triggerGate_suppressesTtsAndTailGuardWindow() {
        val gate = WakeTriggerGate(WakeWordConfig(sensitivity = 0.80f, consecutiveHitsRequired = 1, ttsTailGuardMs = 600L))
        gate.onTtsStarted()
        assertTrue(gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.99f), 1000L) is GateDecision.SuppressedTts)

        gate.onTtsFinished(nowMs = 2000L, tailGuardMs = 600L)
        assertTrue(gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.99f), 2400L) is GateDecision.SuppressedTts)
        assertTrue(gate.evaluate(mapOf(WakeModelId.ENGLISH_DOOM to 0.99f), 2650L) is GateDecision.Confirmed)
    }

    // --- 6. End-to-End Engine Pipeline: VAD Skip, Detection, Cooldown Telemetry & Cleanup ---
    @Test
    fun engine_skipsSilenceViaVad_detectsWake_recordsLatency_andReleasesAudioCleanly() = runBlocking {
        writeValidStubModel(WakeWordModelStore.MEL_MODEL_FILE)
        writeValidStubModel(WakeWordModelStore.EMBEDDING_MODEL_FILE)
        writeValidStubModel(WakeModelId.ENGLISH_DOOM.fileName)

        val store = WakeWordModelStore(app)
        val loudFrame = ShortArray(WakeWordAudioConstants.CHUNK_SAMPLES) { 4000 }
        val silentFrame = ShortArray(WakeWordAudioConstants.CHUNK_SAMPLES) { 0 }

        val frames = ArrayDeque<ShortArray>().apply {
            addLast(silentFrame) // VAD should skip this
            addLast(loudFrame)   // hit 1
            addLast(loudFrame)   // hit 2 -> CONFIRMED
            addLast(loudFrame)   // cooldown suppressed
            addLast(loudFrame)   // cooldown suppressed
        }
        val fakeSource = FakeAudioFrameSource(frames)
        val fakeRunner = FakeWakeInferenceRunner(
            scoresByCall = mapOf(
                1 to mapOf(WakeModelId.ENGLISH_DOOM to 0.91f),
                2 to mapOf(WakeModelId.ENGLISH_DOOM to 0.93f),
                3 to mapOf(WakeModelId.ENGLISH_DOOM to 0.92f),
                4 to mapOf(WakeModelId.ENGLISH_DOOM to 0.94f)
            )
        )
        var now = 1000L
        val engine = OpenWakeWordLiteRtEngine(
            modelStore = store,
            frameSource = fakeSource,
            inferenceRunner = fakeRunner,
            clockMs = { now += 80L; now },
            cpuClockMs = { 50L }
        )

        val latch = CountDownLatch(1)
        val events = CopyOnWriteArrayList<WakeDetectionEvent>()
        val collector = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            engine.events.collect {
                events.add(it)
                latch.countDown()
            }
        }

        val status = engine.start(
            WakeWordConfig(
                englishEnabled = true,
                arabicEnabled = false,
                sensitivity = 0.6f,
                consecutiveHitsRequired = 2,
                cooldownMs = 5000L,
                vadRmsThreshold = 0.008f,
                vadHangoverFrames = 0
            )
        )
        assertEquals(WakeEngineStatus.LISTENING, status)
        assertTrue("Expected wake event", latch.await(2, TimeUnit.SECONDS))
        // Allow remaining frames to process.
        Thread.sleep(120L)

        engine.stop("test_done")
        collector.cancel()

        assertEquals(1, events.size)
        assertEquals(WakeModelId.ENGLISH_DOOM, events[0].modelId)
        assertEquals("DOOM", events[0].phrase)
        assertTrue(events[0].latencyMs >= 0L)
        assertTrue("Audio source must be released on stop", fakeSource.released.get())
        assertTrue("Inference runner must be closed on stop", fakeRunner.closed.get())
        assertFalse(fakeSource.isCapturing)

        val snap = engine.telemetry.value
        assertEquals(1L, snap.vadSkippedFrames)
        assertEquals(1L, snap.confirmedWakeCount)
        assertTrue(snap.cooldownSuppressedCount >= 1L)
        assertTrue(snap.lastDetectionLatencyMs >= 0L)
        assertTrue("Silent frame must still advance streaming buffers", fakeRunner.silentAdvanceCalls.get() == 1)
    }

    // --- 7. SlidingWindow2D Shape Integrity ---
    @Test
    fun slidingWindow2D_shiftsRowsInOrder() {
        val win = SlidingWindow2D(maxRows = 3, rowWidth = 2)
        win.pushRow(floatArrayOf(1f, 2f))
        win.pushRow(floatArrayOf(3f, 4f))
        assertFalse(win.isFull)
        win.pushRow(floatArrayOf(5f, 6f))
        assertTrue(win.isFull)
        win.pushRow(floatArrayOf(7f, 8f))
        val out = FloatArray(6)
        win.copyInto(out)
        assertEquals(listOf(3f, 4f, 5f, 6f, 7f, 8f), out.toList())
    }

    // --- 8. Full State Transitions Including Future Holographic Avatar Phases & DOOM OFF ---
    @Test
    fun wakeStateMachine_transitionsStandbyToAvatarToActiveToDoomOffToStandby() {
        val recordedPhases = mutableListOf<AvatarVisualPhase>()
        DoomSpeechState.avatarBridge = object : AvatarVisualBridge {
            override fun onPhaseChanged(phase: AvatarVisualPhase, phrase: String) {
                recordedPhases.add(phase)
            }
        }
        val machine = WakeStateMachine()

        // Start with missing model -> stays inactive.
        val missing = machine.startService(modelsReady = false)
        assertEquals(WakeMode.MODEL_MISSING, missing.mode)
        assertEquals(AvatarVisualPhase.INACTIVE, missing.avatarPhase)
        assertFalse(missing.shouldRunStandbyKws)
        assertFalse(missing.shouldRunActiveAsr)

        // Start with ready model -> STANDBY acoustic KWS only.
        val standby = machine.startService(modelsReady = true)
        assertEquals(WakeMode.STANDBY, standby.mode)
        assertEquals(AvatarVisualPhase.STANDBY, standby.avatarPhase)
        assertTrue(standby.shouldRunStandbyKws)
        assertFalse(standby.shouldRunActiveAsr)

        // Wake detected -> HOLOGRAM_APPEARS -> SPEAKING_YES_SIR (no mic active yet).
        val wakeSteps = machine.onWakeDetected("DOOM", speakYesSir = true)
        assertEquals(
            listOf(
                AvatarVisualPhase.WAKE_DETECTED,
                AvatarVisualPhase.HOLOGRAM_APPEARS,
                AvatarVisualPhase.SPEAKING_YES_SIR
            ),
            wakeSteps.map { it.avatarPhase }
        )
        assertTrue(wakeSteps.none { it.shouldRunStandbyKws })
        assertTrue(wakeSteps.none { it.shouldRunActiveAsr })

        // TTS done -> ACTIVE_LISTENING with ASR enabled.
        val active = machine.onTtsFinished(resumeToActive = true, modelsReady = true)
        assertEquals(WakeMode.ACTIVE_LISTENING, active.mode)
        assertEquals(AvatarVisualPhase.ACTIVE_LISTENING, active.avatarPhase)
        assertTrue(active.shouldRunActiveAsr)
        assertFalse(active.shouldRunStandbyKws)

        // Verify DOOM OFF matcher for English & Egyptian Arabic.
        assertEquals(WakeAction.SLEEP, WakeWordMatcher.match("DOOM OFF").action)
        assertEquals(WakeAction.SLEEP, WakeWordMatcher.match("دوم اوف").action)
        assertEquals(WakeAction.SLEEP, WakeWordMatcher.match("خلاص يا دوم").action)

        // Sleep -> DISMISSING -> STANDBY acoustic KWS.
        val sleepSteps = machine.onSleepRequested(modelsReady = true)
        assertEquals(AvatarVisualPhase.DISMISSING, sleepSteps[0].avatarPhase)
        assertEquals(AvatarVisualPhase.STANDBY, sleepSteps[1].avatarPhase)
        assertTrue(sleepSteps[1].shouldRunStandbyKws)
        assertFalse(sleepSteps[1].shouldRunActiveAsr)
    }

    // --- 9. SpeechRecognitionEngine: TTS Pause/Resume, Error Recovery, Permission Revocation ---
    @Test
    fun speechRecognitionEngine_handlesTtsPauseResume_recovery_andPermissionLoss() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val backend = FakeSpeechRecognizerBackend()
        val engine = SpeechRecognitionEngine(app, backend, Handler(Looper.getMainLooper()))

        val finals = mutableListOf<String>()
        val errors = mutableListOf<Triple<Int, String, Boolean>>()
        val cb = object : SpeechRecognitionCallbacks {
            override fun onFinal(text: String) { finals.add(text) }
            override fun onError(errorCode: Int, message: String, fatalPermission: Boolean) {
                errors.add(Triple(errorCode, message, fatalPermission))
            }
        }

        engine.startContinuousActive("ar-EG", cb)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(SpeechRecognitionMode.CONTINUOUS_ACTIVE, engine.mode.value)
        assertEquals(1, backend.startCount)
        assertEquals("ar-EG", backend.lastLanguage)

        // TTS starts -> cancels immediately, does NOT emit error.
        engine.pauseForTts()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, backend.cancelCount)
        assertFalse(engine.isListening.value)

        // TTS finishes -> waits tailGuardMs then restarts exactly once.
        engine.resumeAfterTts(tailGuardMs = 500L)
        shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        assertEquals(1, backend.startCount) // still waiting inside tail guard
        shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        assertEquals(2, backend.startCount)

        // Final Arabic result delivered & continuous mode schedules restart.
        val bundle = Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("افتح يوتيوب"))
        }
        engine.recognitionListener.onResults(bundle)
        assertEquals(listOf("افتح يوتيوب"), finals)

        // Transient error recovers with backoff restart.
        engine.recognitionListener.onError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        shadowOf(Looper.getMainLooper()).idleFor(1600, TimeUnit.MILLISECONDS)
        assertTrue(backend.startCount >= 3)

        // Fatal permission error stops cleanly and sets fatalPermission = true.
        engine.recognitionListener.onError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        assertEquals(SpeechRecognitionMode.IDLE, engine.mode.value)
        assertTrue(errors.any { it.third })

        engine.releaseImmediately()
        assertTrue(backend.destroyed)
    }

    // --- 10. DoomWakeService with Permission Granted & Missing Models -> MODEL_MISSING (Zero ASR Loop) ---
    @Test
    fun wakeService_withMicPermissionAndNoModels_reportsModelMissingAndCleansUpOnStop() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val controller = Robolectric.buildService(DoomWakeService::class.java).create()
        val svc = controller.get()

        val startRet = svc.onStartCommand(
            Intent(app, DoomWakeService::class.java).apply { action = DoomWakeService.ACTION_START },
            0,
            1
        )
        assertEquals(android.app.Service.START_STICKY, startRet)
        assertTrue(DoomSpeechState.serviceRunning.value)
        assertEquals(WakeMode.MODEL_MISSING, DoomSpeechState.wakeMode.value)
        assertFalse(DoomSpeechState.micIndicatorActive.value)
        assertEquals(AvatarVisualPhase.INACTIVE, DoomSpeechState.avatarPhase.value)

        // Stop releases service cleanly.
        val stopRet = svc.onStartCommand(
            Intent(app, DoomWakeService::class.java).apply { action = DoomWakeService.ACTION_STOP },
            0,
            2
        )
        assertEquals(android.app.Service.START_NOT_STICKY, stopRet)
        assertFalse(DoomSpeechState.serviceRunning.value)
        assertEquals(WakeMode.OFF, DoomSpeechState.wakeMode.value)
        controller.destroy()
    }

    // --- 11. Duplicate Start Prevention & Model Header Validation ---
    @Test
    fun modelStore_rejectsCorruptedNonTfliteFile_andEnginePreventsDuplicateStart() {
        modelDir.mkdirs()
        File(modelDir, WakeWordModelStore.MEL_MODEL_FILE).writeText("NOT_A_TFLITE_MODEL")
        val inv = WakeWordModelStore(app).inspect(WakeWordConfig())
        assertTrue(inv.melSpectrogram.present)
        assertFalse(inv.melSpectrogram.valid)
        assertFalse(inv.backbonesReady)

        // Valid stub models -> double start must only open AudioFrameSource once.
        writeValidStubModel(WakeWordModelStore.MEL_MODEL_FILE)
        writeValidStubModel(WakeWordModelStore.EMBEDDING_MODEL_FILE)
        writeValidStubModel(WakeModelId.ENGLISH_DOOM.fileName)
        val fakeSource = FakeAudioFrameSource()
        val fakeRunner = FakeWakeInferenceRunner(emptyMap())
        val engine = OpenWakeWordLiteRtEngine(WakeWordModelStore(app), fakeSource, fakeRunner)
        assertEquals(WakeEngineStatus.LISTENING, engine.start(WakeWordConfig()))
        assertEquals(WakeEngineStatus.LISTENING, engine.start(WakeWordConfig()))
        assertEquals(1, fakeSource.startCount.get())
        engine.stop("done")
        assertTrue(fakeSource.released.get())
    }

    // --- 12. Preferences Persistence for Wake Configuration ---
    @Test
    fun preferencesRepository_persistsWakeSettingsAndStopReason() = runBlocking {
        val repo = PreferencesRepository(app)
        repo.setArabicWakeEnabled(false)
        repo.setWakeSensitivity(0.75f)
        repo.setWakeCooldownMs(4000L)
        repo.setTtsTailGuardMs(900L)
        repo.setWakeLastStopReason("OEM battery saver stopped service")

        val prefs = repo.preferences.first()
        assertFalse(prefs.arabicWakeEnabled)
        assertEquals(0.75f, prefs.wakeSensitivity, 0.001f)
        assertEquals(4000L, prefs.wakeCooldownMs)
        assertEquals(900L, prefs.ttsTailGuardMs)
        assertEquals("OEM battery saver stopped service", prefs.wakeLastStopReason)
    }

    // --- Fakes ---
    private class FakeAudioFrameSource(
        private val queue: ArrayDeque<ShortArray> = ArrayDeque()
    ) : AudioFrameSource {
        val startCount = AtomicInteger(0)
        val released = AtomicBoolean(false)
        private val capturing = AtomicBoolean(false)

        override val isCapturing: Boolean get() = capturing.get()

        override fun start(onPermissionDenied: () -> Unit): Result<Unit> {
            startCount.incrementAndGet()
            capturing.set(true)
            released.set(false)
            return Result.success(Unit)
        }

        override fun readFrame(outBuffer: ShortArray): Int {
            if (!capturing.get()) return -1
            val next = synchronized(queue) { if (queue.isEmpty()) null else queue.removeFirst() }
            return if (next != null) {
                System.arraycopy(next, 0, outBuffer, 0, minOf(next.size, outBuffer.size))
                minOf(next.size, outBuffer.size)
            } else {
                Thread.sleep(20L)
                0
            }
        }

        override fun stopAndRelease() {
            capturing.set(false)
            released.set(true)
        }
    }

    private class FakeWakeInferenceRunner(
        private val scoresByCall: Map<Int, Map<WakeModelId, Float>>
    ) : WakeInferenceRunner {
        private var calls = 0
        val silentAdvanceCalls = AtomicInteger(0)
        val closed = AtomicBoolean(false)
        override var activeModels: List<WakeModelId> = emptyList()
        override var isInitialized: Boolean = false

        override fun initialize(config: WakeWordConfig): Result<List<WakeModelId>> {
            activeModels = buildList {
                if (config.englishEnabled) add(WakeModelId.ENGLISH_DOOM)
                if (config.arabicEnabled) add(WakeModelId.ARABIC_YA_DOOM)
            }
            isInitialized = true
            closed.set(false)
            return Result.success(activeModels)
        }

        override fun processFrame(pcm16Frame: ShortArray): Map<WakeModelId, Float> =
            processFrame(pcm16Frame, scoreHeads = true)

        override fun processFrame(pcm16Frame: ShortArray, scoreHeads: Boolean): Map<WakeModelId, Float> {
            if (!scoreHeads) {
                silentAdvanceCalls.incrementAndGet()
                return emptyMap()
            }
            calls++
            return scoresByCall[calls].orEmpty()
        }

        override fun resetBuffers() = Unit

        override fun close() {
            isInitialized = false
            activeModels = emptyList()
            closed.set(true)
        }
    }

    private class FakeSpeechRecognizerBackend : SpeechRecognizerBackend {
        var startCount = 0
        var cancelCount = 0
        var destroyed = false
        var lastLanguage = ""

        override fun isAvailable(): Boolean = true

        override fun startListening(languageTag: String, listener: RecognitionListener): Result<Unit> {
            startCount++
            lastLanguage = languageTag
            return Result.success(Unit)
        }

        override fun cancel() {
            cancelCount++
        }

        override fun stopListening() = Unit

        override fun destroy() {
            destroyed = true
        }
    }
}
