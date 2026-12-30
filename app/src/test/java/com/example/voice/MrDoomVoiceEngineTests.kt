package com.example.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MrDoomVoiceEngineTests {

    private class FakeTtsBackend(
        var enginesList: List<TtsEngineDescriptor> = emptyList(),
        var defaultEnginePkg: String = "com.google.android.tts",
        var voicesList: List<VoiceDescriptor> = emptyList(),
        var speakResult: Int = TextToSpeech.SUCCESS
    ) : DoomTtsBackend {
        var listener: DoomTtsBackendListener? = null
        var initializedEnginePkg: String? = null
        var selectedVoiceName: String? = null
        var selectedLanguageTag: String? = null
        var lastPitch: Float = -1f
        var lastRate: Float = -1f
        var spokenHistory = mutableListOf<Pair<String, String>>()
        var stopCount = 0
        var shutdownCount = 0

        override fun initialize(enginePackage: String?, listener: DoomTtsBackendListener) {
            this.initializedEnginePkg = enginePackage
            this.listener = listener
        }

        override fun getEngines(): List<TtsEngineDescriptor> = enginesList
        override fun getDefaultEngine(): String = defaultEnginePkg
        override fun getVoices(): List<VoiceDescriptor> = voicesList

        override fun isLanguageAvailable(localeTag: String): Int {
            return if (voicesList.any { it.localeTag.equals(localeTag, ignoreCase = true) }) {
                TextToSpeech.LANG_COUNTRY_AVAILABLE
            } else if (voicesList.any { it.language.equals(localeTag.substringBefore('-'), ignoreCase = true) }) {
                TextToSpeech.LANG_AVAILABLE
            } else {
                TextToSpeech.LANG_MISSING_DATA
            }
        }

        override fun setLanguage(localeTag: String): Int {
            selectedLanguageTag = localeTag
            return TextToSpeech.LANG_AVAILABLE
        }

        override fun setVoiceByName(voiceName: String): Boolean {
            if (voicesList.none { it.name == voiceName }) return false
            selectedVoiceName = voiceName
            return true
        }

        override fun setPitch(pitch: Float) {
            lastPitch = pitch
        }

        override fun setSpeechRate(rate: Float) {
            lastRate = rate
        }

        override fun speak(text: String, utteranceId: String): Int {
            spokenHistory += text to utteranceId
            return speakResult
        }

        override fun stop() {
            stopCount++
        }

        override fun shutdown() {
            shutdownCount++
        }
    }

    private class FakeAudioFocus : AudioFocusController {
        override var isHeld: Boolean = false
        var requestCount = 0
        var abandonCount = 0
        var lastLostCallback: (() -> Unit)? = null

        override fun requestSpeechFocus(onFocusLost: () -> Unit): Boolean {
            requestCount++
            isHeld = true
            lastLostCallback = onFocusLost
            return true
        }

        override fun abandonSpeechFocus() {
            abandonCount++
            isHeld = false
        }
    }

    private fun drainMain() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun buildSampleVoices(): List<VoiceDescriptor> = listOf(
        VoiceDescriptor(
            name = "ar-eg-x-salma-female",
            localeTag = "ar-EG",
            language = "ar",
            country = "EG",
            quality = Voice.QUALITY_HIGH,
            latency = Voice.LATENCY_LOW,
            isNetworkRequired = false,
            masculineHeuristicScore = VoiceSelectionPolicy.computeMasculineHeuristicScore("ar-eg-x-salma-female", "ar-EG"),
            isLikelyMasculineHeuristic = false
        ),
        VoiceDescriptor(
            name = "ar-eg-x-omar-male-local",
            localeTag = "ar-EG",
            language = "ar",
            country = "EG",
            quality = Voice.QUALITY_VERY_HIGH,
            latency = Voice.LATENCY_LOW,
            isNetworkRequired = false,
            masculineHeuristicScore = VoiceSelectionPolicy.computeMasculineHeuristicScore("ar-eg-x-omar-male-local", "ar-EG"),
            isLikelyMasculineHeuristic = true
        ),
        VoiceDescriptor(
            name = "ar-sa-x-hamed-male-net",
            localeTag = "ar-SA",
            language = "ar",
            country = "SA",
            quality = Voice.QUALITY_VERY_HIGH,
            latency = Voice.LATENCY_HIGH,
            isNetworkRequired = true,
            masculineHeuristicScore = VoiceSelectionPolicy.computeMasculineHeuristicScore("ar-sa-x-hamed-male-net", "ar-SA"),
            isLikelyMasculineHeuristic = true
        ),
        VoiceDescriptor(
            name = "en-us-x-sfg-female-local",
            localeTag = "en-US",
            language = "en",
            country = "US",
            quality = Voice.QUALITY_HIGH,
            latency = Voice.LATENCY_LOW,
            isNetworkRequired = false,
            masculineHeuristicScore = VoiceSelectionPolicy.computeMasculineHeuristicScore("en-us-x-sfg-female-local", "en-US"),
            isLikelyMasculineHeuristic = false
        ),
        VoiceDescriptor(
            name = "en-gb-x-rjs-male-local",
            localeTag = "en-GB",
            language = "en",
            country = "GB",
            quality = Voice.QUALITY_VERY_HIGH,
            latency = Voice.LATENCY_VERY_LOW,
            isNetworkRequired = false,
            masculineHeuristicScore = VoiceSelectionPolicy.computeMasculineHeuristicScore("en-gb-x-rjs-male-local", "en-GB"),
            isLikelyMasculineHeuristic = true
        )
    )

    @Test
    fun engineDiscoveryAndVoiceEnumerationAndRanking() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = FakeTtsBackend(
            enginesList = listOf(
                TtsEngineDescriptor("com.google.android.tts", "Google Speech", isDefault = true),
                TtsEngineDescriptor("com.samsung.SMT", "Samsung TTS", isDefault = false)
            ),
            voicesList = buildSampleVoices()
        )
        val focus = FakeAudioFocus()
        val engine = MrDoomVoiceEngine(
            context = ctx,
            backend = backend,
            audioFocus = focus,
            onSpeechStarted = {},
            onSpeechFinished = {},
            mainHandler = Handler(Looper.getMainLooper())
        )
        backend.listener?.onInit(TextToSpeech.SUCCESS)
        drainMain()

        val snap = engine.snapshot.value
        assertTrue(snap.ready)
        assertEquals(2, snap.availableEngines.size)
        assertEquals(5, snap.availableVoices.size)
        assertEquals("ar-eg-x-omar-male-local", snap.selectedArabicVoice?.name)
        assertTrue(snap.selectedArabicVoice?.isEgyptianArabic == true)
        assertEquals("en-gb-x-rjs-male-local", snap.selectedEnglishVoice?.name)
        assertEquals("", snap.fallbackNotice)
    }

    @Test
    fun nonEgyptianArabicIsNeverMislabeledAsEgyptian() {
        val saudiOnly = listOf(
            VoiceDescriptor(
                name = "ar-sa-x-hamed-male",
                localeTag = "ar-SA",
                language = "ar",
                country = "SA",
                quality = Voice.QUALITY_HIGH,
                latency = Voice.LATENCY_LOW,
                isNetworkRequired = false,
                masculineHeuristicScore = 35,
                isLikelyMasculineHeuristic = true
            )
        )
        val res = VoiceSelectionPolicy.selectBestArabicVoice(saudiOnly)
        assertNotNull(res.voice)
        assertFalse(res.voice!!.isEgyptianArabic)
        assertEquals(VoiceDialectLabel.OTHER_ARABIC, res.voice!!.dialectLabel)
        assertTrue(res.fallbackUsed)
        assertTrue(res.fallbackReason.contains("non-Egyptian Arabic alternative"))
    }

    @Test
    fun missingArabicVoiceReportsHonestFallbackNotice() {
        val englishOnly = buildSampleVoices().filter { it.language == "en" }
        val res = VoiceSelectionPolicy.selectBestArabicVoice(englishOnly)
        assertNull(res.voice)
        assertTrue(res.fallbackUsed)
        assertTrue(res.fallbackReason.contains("No Arabic TTS voice"))
    }

    @Test
    fun audioFocusAcquiredOnSpeakAndReleasedOnDoneAndInterrupt() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = FakeTtsBackend(voicesList = buildSampleVoices())
        val focus = FakeAudioFocus()
        var startCount = 0
        var finishCount = 0

        val engine = MrDoomVoiceEngine(
            context = ctx,
            backend = backend,
            audioFocus = focus,
            onSpeechStarted = { startCount++ },
            onSpeechFinished = { finishCount++ },
            mainHandler = Handler(Looper.getMainLooper())
        )
        backend.listener?.onInit(TextToSpeech.SUCCESS)
        drainMain()

        assertTrue(engine.speak("YES SIR."))
        assertTrue(focus.isHeld)
        assertEquals(1, focus.requestCount)
        assertEquals("en-gb-x-rjs-male-local", backend.selectedVoiceName)

        // Interruption stops playback and releases focus cleanly before speaking next phrase.
        assertTrue(engine.speak("أوامرك، مستر دوم جاهز."))
        assertTrue(backend.stopCount >= 1)
        assertEquals("ar-eg-x-omar-male-local", backend.selectedVoiceName)

        backend.listener?.onDone(backend.spokenHistory.last().second)
        drainMain()
        assertFalse(focus.isHeld)
        assertFalse(engine.isSpeaking.value)
        assertTrue(startCount >= 1)
        assertTrue(finishCount >= 1)

        engine.release()
        assertEquals(1, backend.shutdownCount)
    }

    @Test
    fun speechParametersAndVoiceSelectionsPersistAndRestoreDefaults() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = PreferencesRepository(ctx)
        val initial = repo.preferences.first()
        try {
            repo.setSpeechPitch(0.72f)
            repo.setSpeechRate(0.86f)
            repo.setTtsEnginePackage("com.google.android.tts")
            repo.setArabicVoiceName("ar-eg-x-omar-male-local")
            repo.setEnglishVoiceName("en-gb-x-rjs-male-local")
            repo.setVoiceFallbackNotice("Sample fallback notice")

            val loaded = repo.preferences.first()
            assertEquals(0.72f, loaded.speechPitch, 0.001f)
            assertEquals(0.86f, loaded.speechRate, 0.001f)
            assertEquals("com.google.android.tts", loaded.ttsEnginePackage)
            assertEquals("ar-eg-x-omar-male-local", loaded.arabicVoiceName)
            assertEquals("en-gb-x-rjs-male-local", loaded.englishVoiceName)
            assertEquals("Sample fallback notice", loaded.voiceFallbackNotice)

            repo.restoreDefaultVoiceSettings()
            val restored = repo.preferences.first()
            assertEquals(PreferencesRepository.DEFAULT_MR_DOOM_PITCH, restored.speechPitch, 0.001f)
            assertEquals(PreferencesRepository.DEFAULT_MR_DOOM_RATE, restored.speechRate, 0.001f)
            assertEquals("", restored.ttsEnginePackage)
            assertEquals("", restored.arabicVoiceName)
            assertEquals("", restored.englishVoiceName)
            assertEquals("", restored.voiceFallbackNotice)
        } finally {
            repo.setSpeechPitch(initial.speechPitch)
            repo.setSpeechRate(initial.speechRate)
            repo.setTtsEnginePackage(initial.ttsEnginePackage)
            repo.setArabicVoiceName(initial.arabicVoiceName)
            repo.setEnglishVoiceName(initial.englishVoiceName)
            repo.setVoiceFallbackNotice(initial.voiceFallbackNotice)
        }
    }

    @Test
    fun cadenceFormatterStripsMarkdownAndCodeBlocks() {
        val raw = "**Status:** OK `ready` ```val x = 1``` Done ."
        val formatted = VoiceSelectionPolicy.formatForCadence(raw)
        assertFalse(formatted.contains("```"))
        assertFalse(formatted.contains("**"))
        assertTrue(formatted.contains("Code block displayed on screen."))
        assertTrue(formatted.endsWith("Done."))
    }
}
