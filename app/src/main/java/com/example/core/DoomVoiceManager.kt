package com.example.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.engine.ArabicNormalizer
import com.example.voice.DoomSpeechState
import com.example.voice.DoomWakeService
import com.example.voice.SpeechRecognitionCallbacks
import com.example.voice.SpeechRecognitionEngine
import java.util.Locale
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "DoomVoice"

/**
 * Manages spoken output (TextToSpeech) with Arabic (Egyptian) + English auto-switching
 * and real UtteranceProgressListener synchronization with DoomWakeService (no guessed timers),
 * while delegating manual single-utterance microphone input to the single shared
 * [SpeechRecognitionEngine] (eliminating duplicate SpeechRecognizer instances).
 */
class DoomVoiceManager(
    context: Context,
    private val onTranscriptReady: (String) -> Unit,
    private val onPartialTranscript: (String) -> Unit,
    private val onError: (String) -> Unit
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val speechEngine = SpeechRecognitionEngine.shared(appContext)
    private var tts: TextToSpeech? = TextToSpeech(appContext, this)
    private var ttsReady = false

    private var pitch = 0.78f
    private var rate = 0.90f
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

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.language = Locale.US
            tts?.setPitch(pitch)
            tts?.setSpeechRate(rate)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post {
                        _isSpeaking.value = true
                        DoomWakeService.notifyTtsStarted(appContext)
                        mainHandler.removeCallbacks(speakingPulseRunnable)
                        mainHandler.post(speakingPulseRunnable)
                    }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        _isSpeaking.value = false
                        _amplitude.value = 0f
                        mainHandler.removeCallbacks(speakingPulseRunnable)
                        DoomWakeService.notifyTtsFinished(appContext)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        _isSpeaking.value = false
                        _amplitude.value = 0f
                        mainHandler.removeCallbacks(speakingPulseRunnable)
                        DoomWakeService.notifyTtsFinished(appContext)
                    }
                }
            })
        } else {
            Log.w(TAG, "TextToSpeech init failed with status=$status")
        }
    }

    fun updateVoiceParams(newPitch: Float, newRate: Float, localeTag: String = preferredLocale) {
        pitch = newPitch.coerceIn(0.5f, 1.5f)
        rate = newRate.coerceIn(0.6f, 1.4f)
        preferredLocale = localeTag
        if (ttsReady) {
            tts?.setPitch(pitch)
            tts?.setSpeechRate(rate)
        }
    }

    fun speak(text: String): Boolean {
        val cleaned = text
            .replace(Regex("```[\\s\\S]*?```"), "Code block displayed on screen.")
            .replace(Regex("[*_#`]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty() || !ttsReady) return false
        stopSpeaking()

        val desiredLocale = if (ArabicNormalizer.containsArabic(cleaned)) {
            Locale.forLanguageTag("ar-EG")
        } else {
            Locale.US
        }
        val res = tts?.isLanguageAvailable(desiredLocale) ?: TextToSpeech.LANG_NOT_SUPPORTED
        if (res >= TextToSpeech.LANG_AVAILABLE) {
            tts?.language = desiredLocale
        } else if (desiredLocale.language == "ar") {
            val genericAr = Locale.forLanguageTag("ar")
            if ((tts?.isLanguageAvailable(genericAr) ?: -1) >= TextToSpeech.LANG_AVAILABLE) {
                tts?.language = genericAr
            }
        } else {
            tts?.language = Locale.US
        }
        tts?.setPitch(pitch)
        tts?.setSpeechRate(rate)
        val id = UUID.randomUUID().toString()
        val result = tts?.speak(cleaned.take(1200), TextToSpeech.QUEUE_FLUSH, null, id) ?: TextToSpeech.ERROR
        if (result == TextToSpeech.SUCCESS) {
            // Proactively signal start immediately so KWS/ASR suppress even before first audio frame.
            DoomWakeService.notifyTtsStarted(appContext)
            return true
        }
        return false
    }

    fun stopSpeaking() {
        mainHandler.removeCallbacks(speakingPulseRunnable)
        val wasSpeaking = _isSpeaking.value || DoomSpeechState.ttsActive.value
        if (ttsReady) {
            runCatching { tts?.stop() }
        }
        _isSpeaking.value = false
        if (!_isListening.value) _amplitude.value = 0f
        if (wasSpeaking) {
            DoomWakeService.notifyTtsFinished(appContext)
        }
    }

    fun startListening() {
        stopSpeaking()
        // If wake service is running in standby, yield to explicit active listening transition.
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
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
    }
}
