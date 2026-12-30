package com.example.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.voice.DoomSpeechState
import com.example.voice.DoomWakeService
import com.example.voice.MrDoomVoiceEngine
import com.example.voice.SpeechRecognitionCallbacks
import com.example.voice.SpeechRecognitionEngine
import com.example.voice.VoiceDescriptor
import com.example.voice.VoiceEngineSnapshot
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates spoken output via the single shared [MrDoomVoiceEngine] (multi-engine discovery,
 * Egyptian Arabic priority, offline masculine ranking, audio focus, interruption) and delegates
 * manual single-utterance microphone input to the shared [SpeechRecognitionEngine].
 */
class DoomVoiceManager(
    context: Context,
    private val onTranscriptReady: (String) -> Unit,
    private val onPartialTranscript: (String) -> Unit,
    private val onError: (String) -> Unit,
    onFallbackNotice: (String) -> Unit = {}
) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val speechEngine = SpeechRecognitionEngine.shared(appContext)

    val voiceEngine = MrDoomVoiceEngine(
        context = appContext,
        onSpeechStarted = {
            mainHandler.post {
                _isSpeaking.value = true
                DoomWakeService.notifyTtsStarted(appContext)
                mainHandler.removeCallbacks(speakingPulseRunnable)
                mainHandler.post(speakingPulseRunnable)
            }
        },
        onSpeechFinished = {
            mainHandler.post {
                _isSpeaking.value = false
                if (!_isListening.value) _amplitude.value = 0f
                mainHandler.removeCallbacks(speakingPulseRunnable)
                DoomWakeService.notifyTtsFinished(appContext)
            }
        },
        onFallbackNotice = onFallbackNotice
    )

    val voiceSnapshot: StateFlow<VoiceEngineSnapshot> = voiceEngine.snapshot

    private var preferredLocale = "ar-EG"

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val speakingPulseRunnable = object : Runnable {
        override fun run() {
            if (_isSpeaking.value) {
                val target = 0.25f + Random.nextFloat() * 0.72f
                _amplitude.value = target
                mainHandler.postDelayed(this, 85L)
            } else if (!_isListening.value) {
                _amplitude.value = 0f
            }
        }
    }

    fun updateVoiceParams(
        newPitch: Float,
        newRate: Float,
        localeTag: String = preferredLocale,
        enginePackage: String = voiceEngine.snapshot.value.activeEnginePackage,
        arabicVoiceName: String = "",
        englishVoiceName: String = "",
        manualVoiceName: String = ""
    ) {
        preferredLocale = localeTag
        voiceEngine.applyConfig(
            pitch = newPitch,
            rate = newRate,
            localeTag = localeTag,
            enginePackage = enginePackage,
            arabicVoiceName = arabicVoiceName,
            englishVoiceName = englishVoiceName,
            manualVoiceName = manualVoiceName
        )
    }

    fun speak(text: String): Boolean {
        return voiceEngine.speak(text)
    }

    fun previewPhrase(phrase: String, voice: VoiceDescriptor? = null): Boolean {
        return if (voice != null) {
            voiceEngine.previewVoice(voice, phrase)
        } else {
            voiceEngine.speak(phrase)
        }
    }

    fun refreshVoiceCatalog() = voiceEngine.refreshCatalogAndSelections()

    fun stopSpeaking() {
        mainHandler.removeCallbacks(speakingPulseRunnable)
        val wasSpeaking = _isSpeaking.value || DoomSpeechState.ttsActive.value
        voiceEngine.stop()
        _isSpeaking.value = false
        if (!_isListening.value) _amplitude.value = 0f
        if (wasSpeaking) {
            DoomWakeService.notifyTtsFinished(appContext)
        }
    }

    fun startListening() {
        stopSpeaking()
        speechEngine.startSingleUtterance(
            locale = preferredLocale,
            cb = object : SpeechRecognitionCallbacks {
                override fun onPartial(text: String) {
                    onPartialTranscript(text)
                }

                override fun onFinal(text: String) {
                    _isListening.value = false
                    _amplitude.value = 0f
                    onTranscriptReady(text)
                }

                override fun onError(errorCode: Int, message: String, fatalPermission: Boolean) {
                    _isListening.value = false
                    _amplitude.value = 0f
                    onError(message)
                }

                override fun onAmplitude(level: Float) {
                    _amplitude.value = level
                }

                override fun onListeningChanged(listening: Boolean) {
                    _isListening.value = listening
                    if (!listening && !_isSpeaking.value) _amplitude.value = 0f
                }
            }
        )
    }

    fun stopListening() {
        speechEngine.stopAndRelease(destroyBackend = false)
        _isListening.value = false
        if (!_isSpeaking.value) _amplitude.value = 0f
    }

    fun release() {
        mainHandler.removeCallbacks(speakingPulseRunnable)
        speechEngine.releaseImmediately()
        voiceEngine.release()
    }
}
