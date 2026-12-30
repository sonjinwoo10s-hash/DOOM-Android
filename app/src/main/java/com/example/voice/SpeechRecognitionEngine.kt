package com.example.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SpeechRecognitionMode {
    IDLE,
    SINGLE_UTTERANCE,
    CONTINUOUS_ACTIVE
}

interface SpeechRecognitionCallbacks {
    fun onPartial(text: String) = Unit
    fun onFinal(text: String) = Unit
    fun onError(errorCode: Int, message: String, fatalPermission: Boolean) = Unit
    fun onAmplitude(level: Float) = Unit
    fun onListeningChanged(listening: Boolean) = Unit
}

/**
 * Injectable backend abstraction around Android SpeechRecognizer so unit tests
 * can verify backoff recovery, TTS pausing, permission revocation, and resource cleanup.
 */
interface SpeechRecognizerBackend {
    fun isAvailable(): Boolean
    fun startListening(languageTag: String, listener: RecognitionListener): Result<Unit>
    fun cancel()
    fun stopListening()
    fun destroy()
}

private class AndroidSpeechRecognizerBackend(
    private val context: Context
) : SpeechRecognizerBackend {
    private var recognizer: SpeechRecognizer? = null

    override fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    override fun startListening(languageTag: String, listener: RecognitionListener): Result<Unit> {
        return runCatching {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            }
            recognizer?.setRecognitionListener(listener)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 2)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }
            recognizer?.startListening(intent)
        }
    }

    override fun cancel() {
        runCatching { recognizer?.cancel() }
    }

    override fun stopListening() {
        runCatching { recognizer?.stopListening() }
    }

    override fun destroy() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }
}

/**
 * Single shared SpeechRecognizer owner for the entire DOOM app.
 *
 * Strictly enforced rules:
 * - Used ONLY for active listening (after wake confirmation or manual WAKE) or manual single tap.
 * - NEVER used for standby wake-word detection.
 * - Supports Egyptian Arabic (`ar-EG`), English (`en-US`), and system default locale.
 * - Pauses cleanly during TTS playback (no feedback loop) and resumes after tail guard.
 * - Applies bounded exponential backoff on transient errors; halts immediately on permission loss.
 */
class SpeechRecognitionEngine(
    private val context: Context,
    private val backend: SpeechRecognizerBackend = AndroidSpeechRecognizerBackend(context.applicationContext),
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) {
    private val _mode = MutableStateFlow(SpeechRecognitionMode.IDLE)
    val mode: StateFlow<SpeechRecognitionMode> = _mode.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private var callbacks: SpeechRecognitionCallbacks? = null
    private var localeTag: String = "ar-EG"
    private var pausedForTts: Boolean = false
    private var sessionActive: Boolean = false
    private var consecutiveErrors: Int = 0
    private var pendingRestart: Runnable? = null
    private var pendingResume: Runnable? = null

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun resolveLanguage(tag: String): String = when (tag) {
        "ar-EG" -> "ar-EG"
        "en-US" -> "en-US"
        else -> Locale.getDefault().toLanguageTag()
    }

    fun startSingleUtterance(locale: String, cb: SpeechRecognitionCallbacks) {
        mainHandler.post {
            clearCallbacksOnly()
            localeTag = locale
            callbacks = cb
            _mode.value = SpeechRecognitionMode.SINGLE_UTTERANCE
            pausedForTts = false
            consecutiveErrors = 0
            beginListeningSession()
        }
    }

    fun startContinuousActive(locale: String, cb: SpeechRecognitionCallbacks, initialDelayMs: Long = 0L) {
        mainHandler.post {
            clearTimers()
            localeTag = locale
            callbacks = cb
            _mode.value = SpeechRecognitionMode.CONTINUOUS_ACTIVE
            pausedForTts = false
            consecutiveErrors = 0
            if (initialDelayMs > 0L) {
                scheduleRestart(initialDelayMs)
            } else {
                beginListeningSession()
            }
        }
    }

    fun pauseForTts() {
        mainHandler.post {
            pausedForTts = true
            clearTimers()
            sessionActive = false
            _isListening.value = false
            _amplitude.value = 0f
            callbacks?.onListeningChanged(false)
            callbacks?.onAmplitude(0f)
            backend.cancel()
        }
    }

    fun resumeAfterTts(tailGuardMs: Long) {
        mainHandler.post {
            clearPendingResume()
            if (_mode.value != SpeechRecognitionMode.CONTINUOUS_ACTIVE) {
                pausedForTts = false
                return@post
            }
            val resumeTask = Runnable {
                pendingResume = null
                pausedForTts = false
                if (_mode.value == SpeechRecognitionMode.CONTINUOUS_ACTIVE && !sessionActive) {
                    beginListeningSession()
                }
            }
            pendingResume = resumeTask
            mainHandler.postDelayed(resumeTask, tailGuardMs.coerceIn(0L, 5000L))
        }
    }

    fun stopAndRelease(destroyBackend: Boolean = false) {
        mainHandler.post {
            clearTimers()
            pausedForTts = false
            sessionActive = false
            consecutiveErrors = 0
            _mode.value = SpeechRecognitionMode.IDLE
            _isListening.value = false
            _amplitude.value = 0f
            callbacks?.onListeningChanged(false)
            callbacks?.onAmplitude(0f)
            if (destroyBackend) {
                backend.destroy()
                callbacks = null
            } else {
                backend.cancel()
            }
        }
    }

    /** Synchronous shutdown used in Service.onDestroy() / tests. */
    fun releaseImmediately() {
        clearTimers()
        pausedForTts = false
        sessionActive = false
        consecutiveErrors = 0
        _mode.value = SpeechRecognitionMode.IDLE
        _isListening.value = false
        _amplitude.value = 0f
        backend.destroy()
        callbacks = null
    }

    private fun beginListeningSession() {
        if (pausedForTts || sessionActive || _mode.value == SpeechRecognitionMode.IDLE) return
        if (!hasMicPermission()) {
            val cb = callbacks
            stopImmediatelyOnPermissionLoss(cb)
            return
        }
        if (!backend.isAvailable()) {
            val cb = callbacks
            _mode.value = SpeechRecognitionMode.IDLE
            _isListening.value = false
            cb?.onListeningChanged(false)
            cb?.onError(SpeechRecognizer.ERROR_SERVER, "Speech recognition service unavailable on this device.", false)
            return
        }

        sessionActive = true
        _isListening.value = true
        callbacks?.onListeningChanged(true)
        val lang = resolveLanguage(localeTag)
        backend.startListening(lang, recognitionListener).onFailure { err ->
            sessionActive = false
            _isListening.value = false
            callbacks?.onListeningChanged(false)
            if (_mode.value == SpeechRecognitionMode.CONTINUOUS_ACTIVE) {
                scheduleRestart(computeBackoffDelay(SpeechRecognizer.ERROR_AUDIO))
            } else {
                _mode.value = SpeechRecognitionMode.IDLE
                callbacks?.onError(
                    SpeechRecognizer.ERROR_AUDIO,
                    err.localizedMessage ?: "Failed to start active speech recognition.",
                    false
                )
            }
        }
    }

    private fun stopImmediatelyOnPermissionLoss(cb: SpeechRecognitionCallbacks?) {
        clearTimers()
        sessionActive = false
        _mode.value = SpeechRecognitionMode.IDLE
        _isListening.value = false
        _amplitude.value = 0f
        backend.cancel()
        cb?.onListeningChanged(false)
        cb?.onError(
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            "Microphone permission revoked. Active listening stopped.",
            true
        )
    }

    private fun scheduleRestart(delayMs: Long) {
        if (pausedForTts || _mode.value != SpeechRecognitionMode.CONTINUOUS_ACTIVE) return
        clearPendingRestart()
        val task = Runnable {
            pendingRestart = null
            if (!pausedForTts && _mode.value == SpeechRecognitionMode.CONTINUOUS_ACTIVE && !sessionActive) {
                beginListeningSession()
            }
        }
        pendingRestart = task
        mainHandler.postDelayed(task, delayMs.coerceAtLeast(150L))
    }

    private fun computeBackoffDelay(errorCode: Int): Long = when (errorCode) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
            consecutiveErrors = 0
            450L
        }
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(8)
            1500L
        }
        SpeechRecognizer.ERROR_AUDIO -> {
            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(8)
            1800L
        }
        else -> {
            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(8)
            (900L * (1 + consecutiveErrors)).coerceAtMost(6000L)
        }
    }

    private fun clearCallbacksOnly() {
        clearTimers()
        sessionActive = false
        backend.cancel()
    }

    private fun clearPendingRestart() {
        pendingRestart?.let { mainHandler.removeCallbacks(it) }
        pendingRestart = null
    }

    private fun clearPendingResume() {
        pendingResume?.let { mainHandler.removeCallbacks(it) }
        pendingResume = null
    }

    private fun clearTimers() {
        clearPendingRestart()
        clearPendingResume()
    }

    internal val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (pausedForTts || _mode.value == SpeechRecognitionMode.IDLE) return
            sessionActive = true
            _isListening.value = true
            callbacks?.onListeningChanged(true)
            callbacks?.onAmplitude(0.08f)
        }

        override fun onBeginningOfSpeech() {
            if (pausedForTts || _mode.value == SpeechRecognitionMode.IDLE) return
            sessionActive = true
            _isListening.value = true
            callbacks?.onAmplitude(0.18f)
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (pausedForTts || _mode.value == SpeechRecognitionMode.IDLE) return
            val level = (abs(rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
            _amplitude.value = level
            callbacks?.onAmplitude(level)
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            sessionActive = false
            _isListening.value = false
            _amplitude.value = 0f
            callbacks?.onListeningChanged(false)
            callbacks?.onAmplitude(0f)
        }

        override fun onError(error: Int) {
            sessionActive = false
            _isListening.value = false
            _amplitude.value = 0f
            callbacks?.onListeningChanged(false)
            callbacks?.onAmplitude(0f)
            if (pausedForTts || _mode.value == SpeechRecognitionMode.IDLE) return

            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                stopImmediatelyOnPermissionLoss(callbacks)
                return
            }

            if (_mode.value == SpeechRecognitionMode.CONTINUOUS_ACTIVE) {
                val delay = computeBackoffDelay(error)
                if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    callbacks?.onError(error, friendlyError(error), false)
                }
                scheduleRestart(delay)
            } else {
                _mode.value = SpeechRecognitionMode.IDLE
                if (error != SpeechRecognizer.ERROR_CLIENT) {
                    callbacks?.onError(error, friendlyError(error), false)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            sessionActive = false
            _isListening.value = false
            _amplitude.value = 0f
            callbacks?.onListeningChanged(false)
            callbacks?.onAmplitude(0f)
            if (pausedForTts || _mode.value == SpeechRecognitionMode.IDLE) return

            consecutiveErrors = 0
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()

            if (_mode.value == SpeechRecognitionMode.SINGLE_UTTERANCE) {
                _mode.value = SpeechRecognitionMode.IDLE
                if (text.isNotEmpty()) callbacks?.onFinal(text)
            } else if (_mode.value == SpeechRecognitionMode.CONTINUOUS_ACTIVE) {
                if (text.isNotEmpty()) callbacks?.onFinal(text)
                if (!pausedForTts && _mode.value == SpeechRecognitionMode.CONTINUOUS_ACTIVE) {
                    scheduleRestart(600L)
                }
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (pausedForTts || _mode.value == SpeechRecognitionMode.IDLE) return
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotEmpty()) callbacks?.onPartial(partial)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun friendlyError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error during speech recognition."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy; retrying."
        else -> "Voice input error ($error)."
    }

    companion object {
        @Volatile
        private var sharedInstance: SpeechRecognitionEngine? = null

        fun shared(context: Context): SpeechRecognitionEngine {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: SpeechRecognitionEngine(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }
}
