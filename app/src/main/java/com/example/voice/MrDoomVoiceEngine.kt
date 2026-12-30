package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.engine.ArabicNormalizer
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TtsEngineDescriptor(
    val packageName: String,
    val label: String,
    val isDefault: Boolean = false
)

enum class VoiceDialectLabel(val displayName: String) {
    EGYPTIAN_ARABIC("Arabic (Egypt · ar-EG)"),
    OTHER_ARABIC("Non-Egyptian Arabic alternative"),
    ENGLISH("English"),
    OTHER("Other language")
}

data class VoiceDescriptor(
    val name: String,
    val localeTag: String,
    val language: String,
    val country: String,
    val quality: Int = Voice.QUALITY_NORMAL,
    val latency: Int = Voice.LATENCY_NORMAL,
    val isNetworkRequired: Boolean = false,
    val masculineHeuristicScore: Int = 0,
    val isLikelyMasculineHeuristic: Boolean = false
) {
    val isOfflineCapable: Boolean get() = !isNetworkRequired

    val dialectLabel: VoiceDialectLabel
        get() = VoiceSelectionPolicy.classifyDialect(language, country)

    val isEgyptianArabic: Boolean
        get() = dialectLabel == VoiceDialectLabel.EGYPTIAN_ARABIC

    val qualityLabel: String
        get() = when {
            quality >= Voice.QUALITY_VERY_HIGH -> "VERY HIGH"
            quality >= Voice.QUALITY_HIGH -> "HIGH"
            quality >= Voice.QUALITY_NORMAL -> "NORMAL"
            quality >= Voice.QUALITY_LOW -> "LOW"
            else -> "VERY LOW"
        }

    val offlineLabel: String
        get() = if (isOfflineCapable) "OFFLINE" else "NETWORK"
}

data class VoiceSelectionResult(
    val voice: VoiceDescriptor?,
    val fallbackUsed: Boolean,
    val fallbackReason: String
)

data class VoiceEngineSnapshot(
    val ready: Boolean = false,
    val initError: String = "",
    val activeEnginePackage: String = "",
    val defaultEnginePackage: String = "",
    val availableEngines: List<TtsEngineDescriptor> = emptyList(),
    val availableVoices: List<VoiceDescriptor> = emptyList(),
    val selectedArabicVoice: VoiceDescriptor? = null,
    val selectedEnglishVoice: VoiceDescriptor? = null,
    val activeVoice: VoiceDescriptor? = null,
    val fallbackNotice: String = "",
    val audioFocusHeld: Boolean = false,
    val isSpeaking: Boolean = false,
    val lastSpokenText: String = "",
    val pitch: Float = DEFAULT_PITCH,
    val rate: Float = DEFAULT_RATE
) {
    companion object {
        const val DEFAULT_PITCH = 0.78f
        const val DEFAULT_RATE = 0.90f
    }
}

/**
 * Pure Kotlin MR. DOOM voice ranking, dialect classification, and cadence formatting rules.
 *
 * Honesty rules:
 * - Android's standard `android.speech.tts.Voice` API exposes locale, quality, latency, and
 *   network requirement, NOT guaranteed speaker gender metadata. Masculine ranking is strictly
 *   a best-effort identifier heuristic and must be labeled honestly in the UI.
 * - Never labels a non-`ar-EG` Arabic voice as Egyptian Arabic.
 */
object VoiceSelectionPolicy {

    val PREVIEW_PHRASES: List<String> = listOf(
        "YES SIR.",
        "أوامرك، مستر دوم جاهز.",
        "تم تنفيذ المهمة بنجاح.",
        "Understood. Executing your command."
    )

    private val MASCULINE_TOKEN_HINTS = listOf(
        "male", "masculine", "man", "baritone", "bass", "deep",
        "omar", "tarek", "shakir", "hamed", "hamdan", "moaz", "hassan", "youssef",
        "christopher", "guy", "eric", "davis", "brian", "andrew", "george", "daniel",
        "james", "william", "ryan", "matthew", "michael", "david", "thomas", "mark",
        "en-us-x-iol", "en-us-x-iom", "en-us-x-tpd", "en-gb-x-gbd", "en-gb-x-rjs",
        "ar-eg-x-m", "ar-xa-x-ard", "ar-xa-x-arc", "ar-xa-x-are"
    )

    private val FEMININE_TOKEN_HINTS = listOf(
        "female", "woman", "feminine", "salma", "zariyah", "layla", "fatima", "amira",
        "jenny", "aria", "sara", "sarah", "samantha", "victoria", "emma", "olivia",
        "sophia", "ava", "mia", "emily", "jessica", "hannah", "claire", "kate",
        "en-us-x-sfg", "en-us-x-tpf", "en-us-x-iob", "en-us-x-iog", "en-gb-x-gba", "en-gb-x-gbc"
    )

    fun classifyDialect(language: String, country: String): VoiceDialectLabel {
        val lang = language.lowercase(Locale.ROOT)
        val ctry = country.uppercase(Locale.ROOT)
        return when {
            lang == "ar" && ctry == "EG" -> VoiceDialectLabel.EGYPTIAN_ARABIC
            lang == "ar" -> VoiceDialectLabel.OTHER_ARABIC
            lang == "en" -> VoiceDialectLabel.ENGLISH
            else -> VoiceDialectLabel.OTHER
        }
    }

    fun computeMasculineHeuristicScore(voiceName: String, localeTag: String): Int {
        val lower = "$voiceName $localeTag".lowercase(Locale.ROOT)
        var score = 0
        if (MASCULINE_TOKEN_HINTS.any { lower.contains(it) }) score += 35
        if (FEMININE_TOKEN_HINTS.any { lower.contains(it) }) score -= 45
        if (Regex("(^|[-_])(male|m[0-9]?)([-_]|$)").containsMatchIn(voiceName.lowercase(Locale.ROOT))) {
            score += 20
        }
        if (Regex("(^|[-_])(female|f[0-9]?)([-_]|$)").containsMatchIn(voiceName.lowercase(Locale.ROOT))) {
            score -= 25
        }
        return score
    }

    fun scoreVoice(voice: VoiceDescriptor, preferEgyptianArabic: Boolean): Int {
        var score = voice.masculineHeuristicScore
        // Prefer offline local voices so DOOM speaks reliably without internet.
        score += if (voice.isOfflineCapable) 30 else -15
        // Quality weighting.
        score += when {
            voice.quality >= Voice.QUALITY_VERY_HIGH -> 25
            voice.quality >= Voice.QUALITY_HIGH -> 18
            voice.quality >= Voice.QUALITY_NORMAL -> 10
            voice.quality >= Voice.QUALITY_LOW -> 2
            else -> 0
        }
        // Lower latency bonus.
        score += when {
            voice.latency <= Voice.LATENCY_VERY_LOW -> 8
            voice.latency <= Voice.LATENCY_LOW -> 5
            voice.latency <= Voice.LATENCY_NORMAL -> 2
            else -> 0
        }
        if (preferEgyptianArabic && voice.isEgyptianArabic) {
            score += 120
        } else if (!preferEgyptianArabic && voice.language.equals("en", ignoreCase = true)) {
            if (voice.country.equals("US", ignoreCase = true)) score += 10
            else if (voice.country.equals("GB", ignoreCase = true)) score += 12
        }
        return score
    }

    fun selectBestArabicVoice(
        voices: List<VoiceDescriptor>,
        preferredVoiceName: String = ""
    ): VoiceSelectionResult {
        val arabicVoices = voices.filter { it.language.equals("ar", ignoreCase = true) }
        if (arabicVoices.isEmpty()) {
            return VoiceSelectionResult(
                voice = null,
                fallbackUsed = true,
                fallbackReason = "No Arabic TTS voice is installed in the active engine. Install an Arabic (ar-EG) voice pack in Android TTS Settings."
            )
        }

        val explicit = preferredVoiceName.trim().takeIf { it.isNotEmpty() }?.let { pref ->
            arabicVoices.firstOrNull { it.name == pref }
        }
        if (explicit != null) {
            val isNonEg = !explicit.isEgyptianArabic
            return VoiceSelectionResult(
                voice = explicit,
                fallbackUsed = isNonEg,
                fallbackReason = if (isNonEg) {
                    "Selected voice '${explicit.name}' (${explicit.localeTag}) is a non-Egyptian Arabic alternative."
                } else ""
            )
        }

        val egyptian = arabicVoices.filter { it.isEgyptianArabic }
        if (egyptian.isNotEmpty()) {
            val bestEg = egyptian.maxByOrNull { scoreVoice(it, preferEgyptianArabic = true) }
            val prefMissing = preferredVoiceName.isNotBlank()
            return VoiceSelectionResult(
                voice = bestEg,
                fallbackUsed = prefMissing,
                fallbackReason = if (prefMissing) {
                    "Previously selected Arabic voice '$preferredVoiceName' is unavailable; switched to Egyptian Arabic voice '${bestEg?.name}'."
                } else ""
            )
        }

        val bestAlt = arabicVoices.maxByOrNull { scoreVoice(it, preferEgyptianArabic = false) }
        return VoiceSelectionResult(
            voice = bestAlt,
            fallbackUsed = true,
            fallbackReason = "Egyptian Arabic (ar-EG) voice not installed. Using non-Egyptian Arabic alternative: ${bestAlt?.localeTag} (${bestAlt?.name})."
        )
    }

    fun selectBestEnglishVoice(
        voices: List<VoiceDescriptor>,
        preferredVoiceName: String = ""
    ): VoiceSelectionResult {
        val englishVoices = voices.filter { it.language.equals("en", ignoreCase = true) }
        if (englishVoices.isEmpty()) {
            return VoiceSelectionResult(
                voice = null,
                fallbackUsed = true,
                fallbackReason = "No English TTS voice is installed in the active engine."
            )
        }

        val explicit = preferredVoiceName.trim().takeIf { it.isNotEmpty() }?.let { pref ->
            englishVoices.firstOrNull { it.name == pref }
        }
        if (explicit != null) {
            return VoiceSelectionResult(voice = explicit, fallbackUsed = false, fallbackReason = "")
        }

        val best = englishVoices.maxByOrNull { scoreVoice(it, preferEgyptianArabic = false) }
        val prefMissing = preferredVoiceName.isNotBlank()
        return VoiceSelectionResult(
            voice = best,
            fallbackUsed = prefMissing,
            fallbackReason = if (prefMissing) {
                "Previously selected English voice '$preferredVoiceName' is unavailable; switched to '${best?.name}'."
            } else ""
        )
    }

    fun formatForCadence(rawText: String): String {
        val cleaned = rawText
            .replace(Regex("```[\\s\\S]*?```"), "Code block displayed on screen.")
            .replace(Regex("[*_#`]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return ""
        return cleaned
            .replace(Regex("\\s+([.,!?;:،؛؟])"), "$1")
            .take(1200)
    }

    fun toDescriptor(voice: Voice): VoiceDescriptor {
        val locale = voice.locale
        val tag = locale.toLanguageTag()
        val score = computeMasculineHeuristicScore(voice.name, tag)
        return VoiceDescriptor(
            name = voice.name,
            localeTag = tag,
            language = locale.language,
            country = locale.country,
            quality = voice.quality,
            latency = voice.latency,
            isNetworkRequired = voice.isNetworkConnectionRequired,
            masculineHeuristicScore = score,
            isLikelyMasculineHeuristic = score >= 15
        )
    }
}

/**
 * Injectable audio focus abstraction for safe ducking/release and Robolectric verification.
 */
interface AudioFocusController {
    val isHeld: Boolean
    fun requestSpeechFocus(onFocusLost: () -> Unit): Boolean
    fun abandonSpeechFocus()
}

class AndroidAudioFocusController(context: Context) : AudioFocusController {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null
    private var legacyListener: AudioManager.OnAudioFocusChangeListener? = null
    override var isHeld: Boolean = false
        private set

    override fun requestSpeechFocus(onFocusLost: () -> Unit): Boolean {
        val mgr = audioManager ?: return false
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            ) {
                isHeld = false
                onFocusLost()
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(listener)
                .build()
            focusRequest = req
            val granted = mgr.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            isHeld = granted
            granted
        } else {
            legacyListener = listener
            @Suppress("DEPRECATION")
            val granted = mgr.requestAudioFocus(
                listener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            isHeld = granted
            granted
        }
    }

    override fun abandonSpeechFocus() {
        val mgr = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { mgr.abandonAudioFocusRequest(it) } }
            focusRequest = null
        } else {
            legacyListener?.let {
                @Suppress("DEPRECATION")
                runCatching { mgr.abandonAudioFocus(it) }
            }
            legacyListener = null
        }
        isHeld = false
    }
}

/**
 * Injectable TTS backend interface decoupling [MrDoomVoiceEngine] from Android IPC in unit tests.
 */
interface DoomTtsBackend {
    fun initialize(enginePackage: String?, listener: DoomTtsBackendListener)
    fun getEngines(): List<TtsEngineDescriptor>
    fun getDefaultEngine(): String
    fun getVoices(): List<VoiceDescriptor>
    fun isLanguageAvailable(localeTag: String): Int
    fun setLanguage(localeTag: String): Int
    fun setVoiceByName(voiceName: String): Boolean
    fun setPitch(pitch: Float)
    fun setSpeechRate(rate: Float)
    fun speak(text: String, utteranceId: String): Int
    fun stop()
    fun shutdown()
}

interface DoomTtsBackendListener {
    fun onInit(status: Int)
    fun onStart(utteranceId: String?)
    fun onDone(utteranceId: String?)
    fun onError(utteranceId: String?)
}

private class AndroidDoomTtsBackend(
    private val context: Context
) : DoomTtsBackend {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var activeListener: DoomTtsBackendListener? = null

    override fun initialize(enginePackage: String?, listener: DoomTtsBackendListener) {
        shutdown()
        activeListener = listener
        val initListener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        activeListener?.onStart(utteranceId)
                    }
                    override fun onDone(utteranceId: String?) {
                        activeListener?.onDone(utteranceId)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        activeListener?.onError(utteranceId)
                    }
                })
            }
            activeListener?.onInit(status)
        }
        tts = if (!enginePackage.isNullOrBlank()) {
            TextToSpeech(appContext, initListener, enginePackage)
        } else {
            TextToSpeech(appContext, initListener)
        }
    }

    override fun getEngines(): List<TtsEngineDescriptor> {
        val defaultPkg = getDefaultEngine()
        return runCatching {
            tts?.engines.orEmpty().map { info ->
                TtsEngineDescriptor(
                    packageName = info.name.orEmpty(),
                    label = info.label?.takeIf { it.isNotBlank() } ?: info.name.orEmpty(),
                    isDefault = info.name == defaultPkg
                )
            }.distinctBy { it.packageName }
        }.getOrDefault(emptyList())
    }

    override fun getDefaultEngine(): String =
        runCatching { tts?.defaultEngine.orEmpty() }.getOrDefault("")

    override fun getVoices(): List<VoiceDescriptor> =
        runCatching {
            tts?.voices.orEmpty().map { VoiceSelectionPolicy.toDescriptor(it) }
        }.getOrDefault(emptyList())

    override fun isLanguageAvailable(localeTag: String): Int =
        runCatching {
            tts?.isLanguageAvailable(Locale.forLanguageTag(localeTag)) ?: TextToSpeech.LANG_NOT_SUPPORTED
        }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)

    override fun setLanguage(localeTag: String): Int =
        runCatching {
            tts?.setLanguage(Locale.forLanguageTag(localeTag)) ?: TextToSpeech.LANG_NOT_SUPPORTED
        }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)

    override fun setVoiceByName(voiceName: String): Boolean {
        val target = runCatching { tts?.voices?.firstOrNull { it.name == voiceName } }.getOrNull()
            ?: return false
        return runCatching { tts?.setVoice(target) == TextToSpeech.SUCCESS }.getOrDefault(false)
    }

    override fun setPitch(pitch: Float) {
        runCatching { tts?.setPitch(pitch) }
    }

    override fun setSpeechRate(rate: Float) {
        runCatching { tts?.setSpeechRate(rate) }
    }

    override fun speak(text: String, utteranceId: String): Int =
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) ?: TextToSpeech.ERROR
        }.getOrDefault(TextToSpeech.ERROR)

    override fun stop() {
        runCatching { tts?.stop() }
    }

    override fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}

/**
 * MR. DOOM multi-engine voice system:
 * - Enumerates installed TTS engines & voices honestly.
 * - Prefers Egyptian Arabic (`ar-EG`) without mislabeling non-Egyptian alternatives.
 * - Prefers high-quality offline masculine-scored voices via transparent metadata heuristics.
 * - Handles audio focus (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`), clean interruption (`QUEUE_FLUSH`),
 *   and real UtteranceProgressListener synchronization with DoomWakeService.
 */
class MrDoomVoiceEngine(
    context: Context,
    private val backend: DoomTtsBackend = AndroidDoomTtsBackend(context.applicationContext),
    private val audioFocus: AudioFocusController = AndroidAudioFocusController(context.applicationContext),
    private val onSpeechStarted: () -> Unit = { DoomWakeService.notifyTtsStarted(context.applicationContext) },
    private val onSpeechFinished: () -> Unit = { DoomWakeService.notifyTtsFinished(context.applicationContext) },
    private val onFallbackNotice: (String) -> Unit = {},
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) {
    private val _snapshot = MutableStateFlow(VoiceEngineSnapshot())
    val snapshot: StateFlow<VoiceEngineSnapshot> = _snapshot.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private var ttsReady = false
    private var requestedEnginePkg: String = ""
    private var preferredLocale: String = "ar-EG"
    private var preferredArabicVoiceName: String = ""
    private var preferredEnglishVoiceName: String = ""
    private var manualVoiceOverrideName: String = ""
    private var pitch: Float = VoiceEngineSnapshot.DEFAULT_PITCH
    private var rate: Float = VoiceEngineSnapshot.DEFAULT_RATE

    private val backendListener = object : DoomTtsBackendListener {
        override fun onInit(status: Int) {
            mainHandler.post {
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    backend.setPitch(pitch)
                    backend.setSpeechRate(rate)
                    refreshCatalogAndSelections()
                } else {
                    ttsReady = false
                    _snapshot.value = _snapshot.value.copy(
                        ready = false,
                        initError = "TextToSpeech initialization failed (status=$status)"
                    )
                }
            }
        }

        override fun onStart(utteranceId: String?) {
            mainHandler.post {
                _isSpeaking.value = true
                _snapshot.value = _snapshot.value.copy(isSpeaking = true)
                onSpeechStarted()
            }
        }

        override fun onDone(utteranceId: String?) {
            mainHandler.post {
                finishPlayback()
            }
        }

        override fun onError(utteranceId: String?) {
            mainHandler.post {
                finishPlayback()
            }
        }
    }

    init {
        initializeEngine("")
    }

    fun initializeEngine(enginePackage: String) {
        val cleanPkg = enginePackage.trim()
        requestedEnginePkg = cleanPkg
        ttsReady = false
        _snapshot.value = _snapshot.value.copy(
            ready = false,
            initError = "",
            activeEnginePackage = cleanPkg
        )
        backend.initialize(cleanPkg.ifBlank { null }, backendListener)
    }

    fun refreshCatalogAndSelections() {
        val engines = backend.getEngines()
        val defaultPkg = backend.getDefaultEngine()
        val voices = backend.getVoices().sortedWith(
            compareByDescending<VoiceDescriptor> { it.isEgyptianArabic }
                .thenByDescending { it.isOfflineCapable }
                .thenByDescending { VoiceSelectionPolicy.scoreVoice(it, preferEgyptianArabic = it.isEgyptianArabic) }
                .thenBy { it.name }
        )
        val arSel = VoiceSelectionPolicy.selectBestArabicVoice(
            voices = voices,
            preferredVoiceName = preferredArabicVoiceName.ifBlank {
                manualVoiceOverrideName.takeIf { name -> voices.any { it.name == name && it.language == "ar" } }.orEmpty()
            }
        )
        val enSel = VoiceSelectionPolicy.selectBestEnglishVoice(
            voices = voices,
            preferredVoiceName = preferredEnglishVoiceName.ifBlank {
                manualVoiceOverrideName.takeIf { name -> voices.any { it.name == name && it.language == "en" } }.orEmpty()
            }
        )
        val activeEngine = requestedEnginePkg.ifBlank { defaultPkg }
        val notice = when {
            preferredLocale == "ar-EG" && arSel.fallbackReason.isNotBlank() -> arSel.fallbackReason
            preferredLocale == "en-US" && enSel.fallbackReason.isNotBlank() -> enSel.fallbackReason
            arSel.fallbackReason.isNotBlank() -> arSel.fallbackReason
            enSel.fallbackReason.isNotBlank() -> enSel.fallbackReason
            else -> ""
        }
        _snapshot.value = _snapshot.value.copy(
            ready = ttsReady,
            initError = if (ttsReady) "" else _snapshot.value.initError,
            activeEnginePackage = activeEngine,
            defaultEnginePackage = defaultPkg,
            availableEngines = engines,
            availableVoices = voices,
            selectedArabicVoice = arSel.voice,
            selectedEnglishVoice = enSel.voice,
            activeVoice = if (preferredLocale == "en-US") enSel.voice else (arSel.voice ?: enSel.voice),
            fallbackNotice = notice,
            pitch = pitch,
            rate = rate
        )
        if (notice.isNotBlank()) onFallbackNotice(notice)
    }

    fun applyConfig(
        pitch: Float,
        rate: Float,
        localeTag: String,
        enginePackage: String = requestedEnginePkg,
        arabicVoiceName: String = preferredArabicVoiceName,
        englishVoiceName: String = preferredEnglishVoiceName,
        manualVoiceName: String = manualVoiceOverrideName
    ) {
        this.pitch = pitch.coerceIn(0.5f, 1.5f)
        this.rate = rate.coerceIn(0.6f, 1.4f)
        this.preferredLocale = localeTag
        this.preferredArabicVoiceName = arabicVoiceName.trim()
        this.preferredEnglishVoiceName = englishVoiceName.trim()
        this.manualVoiceOverrideName = manualVoiceName.trim()

        val engineChanged = enginePackage.trim() != requestedEnginePkg
        if (engineChanged) {
            initializeEngine(enginePackage.trim())
            return
        }
        if (ttsReady) {
            backend.setPitch(this.pitch)
            backend.setSpeechRate(this.rate)
            refreshCatalogAndSelections()
        } else {
            _snapshot.value = _snapshot.value.copy(pitch = this.pitch, rate = this.rate)
        }
    }

    fun speak(rawText: String, overrideLocaleTag: String? = null, overrideVoiceName: String? = null): Boolean {
        val cleaned = VoiceSelectionPolicy.formatForCadence(rawText)
        if (cleaned.isEmpty() || !ttsReady) return false

        // Prevent overlapping utterances cleanly.
        stop()

        val isArabicText = when {
            !overrideLocaleTag.isNullOrBlank() -> overrideLocaleTag.startsWith("ar", ignoreCase = true)
            else -> ArabicNormalizer.containsArabic(cleaned)
        }
        val voices = backend.getVoices()

        var notice = ""
        var chosenVoice: VoiceDescriptor? = null

        val explicitOverride = overrideVoiceName?.trim().orEmpty()
        if (explicitOverride.isNotEmpty() && voices.any { it.name == explicitOverride }) {
            if (backend.setVoiceByName(explicitOverride)) {
                chosenVoice = voices.firstOrNull { it.name == explicitOverride }
            }
        }

        if (chosenVoice == null) {
            val selection = if (isArabicText) {
                VoiceSelectionPolicy.selectBestArabicVoice(voices, preferredArabicVoiceName)
            } else {
                VoiceSelectionPolicy.selectBestEnglishVoice(voices, preferredEnglishVoiceName)
            }
            notice = selection.fallbackReason
            if (selection.voice != null && backend.setVoiceByName(selection.voice.name)) {
                chosenVoice = selection.voice
            } else if (isArabicText) {
                // Language fallback when voices set is empty or setVoice rejected.
                val egAvail = backend.isLanguageAvailable("ar-EG")
                if (egAvail >= TextToSpeech.LANG_AVAILABLE) {
                    backend.setLanguage("ar-EG")
                } else {
                    val arAvail = backend.isLanguageAvailable("ar")
                    if (arAvail >= TextToSpeech.LANG_AVAILABLE) {
                        backend.setLanguage("ar")
                        notice = "Egyptian Arabic (ar-EG) unavailable; using generic non-Egyptian Arabic language fallback."
                    } else {
                        notice = "No Arabic voice pack installed on this device."
                    }
                }
            } else {
                backend.setLanguage("en-US")
            }
        }

        backend.setPitch(pitch)
        backend.setSpeechRate(rate)

        val focusGranted = audioFocus.requestSpeechFocus {
            mainHandler.post { stop() }
        }
        val utteranceId = UUID.randomUUID().toString()
        val result = backend.speak(cleaned, utteranceId)
        if (result == TextToSpeech.SUCCESS) {
            _isSpeaking.value = true
            _snapshot.value = _snapshot.value.copy(
                activeVoice = chosenVoice ?: _snapshot.value.activeVoice,
                fallbackNotice = notice,
                audioFocusHeld = focusGranted,
                isSpeaking = true,
                lastSpokenText = cleaned
            )
            if (notice.isNotBlank()) onFallbackNotice(notice)
            onSpeechStarted()
            return true
        }
        audioFocus.abandonSpeechFocus()
        _snapshot.value = _snapshot.value.copy(
            audioFocusHeld = false,
            fallbackNotice = notice.ifBlank { "TTS engine rejected playback request." }
        )
        return false
    }

    fun previewVoice(voice: VoiceDescriptor, samplePhrase: String): Boolean {
        val overrideLocale = if (voice.language.equals("ar", ignoreCase = true)) voice.localeTag else "en-US"
        return speak(samplePhrase, overrideLocaleTag = overrideLocale, overrideVoiceName = voice.name)
    }

    fun stop() {
        val wasActive = _isSpeaking.value || audioFocus.isHeld
        if (ttsReady) {
            backend.stop()
        }
        audioFocus.abandonSpeechFocus()
        _isSpeaking.value = false
        _snapshot.value = _snapshot.value.copy(isSpeaking = false, audioFocusHeld = false)
        if (wasActive) {
            onSpeechFinished()
        }
    }

    fun release() {
        stop()
        backend.shutdown()
        ttsReady = false
        _snapshot.value = _snapshot.value.copy(ready = false, isSpeaking = false, audioFocusHeld = false)
    }

    private fun finishPlayback() {
        audioFocus.abandonSpeechFocus()
        _isSpeaking.value = false
        _snapshot.value = _snapshot.value.copy(isSpeaking = false, audioFocusHeld = false)
        onSpeechFinished()
    }
}
