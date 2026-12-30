package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.DEFAULT_ACCENT_HEX
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.doomDataStore by preferencesDataStore(name = "doom_settings")

data class DoomPreferences(
    val assistantName: String = "Doctor Doom",
    val userName: String = "",
    val accentHex: String = DEFAULT_ACCENT_HEX,
    val hudStyle: String = "face",        // "face" or "reactor"
    val cueVolume: Int = 20,              // 0..100
    val voiceOutputEnabled: Boolean = true,
    val speechPitch: Float = 0.78f,       // deep Doom register
    val speechRate: Float = 0.90f,        // measured cadence
    val speechLocale: String = "ar-EG",   // "ar-EG", "en-US", "auto"
    val ttsEnginePackage: String = "",    // empty = system default TTS engine
    val selectedVoiceName: String = "",   // manual voice override (optional)
    val arabicVoiceName: String = "",     // preferred Arabic voice name
    val englishVoiceName: String = "",    // preferred English voice name
    val voiceFallbackNotice: String = "", // last honest fallback explanation
    val wakeWordEnabled: Boolean = false,
    val wakePhrase: String = "DOOM",
    val arabicWakeEnabled: Boolean = true,
    val wakeSensitivity: Float = 0.55f,
    val wakeCooldownMs: Long = 2500L,
    val ttsTailGuardMs: Long = 600L,
    val wakeLastStopReason: String = "",
    val useCloudForComplex: Boolean = true,
    val defaultProviderId: String = "",   // empty = optional Firebase Gemini fallback if enabled
    val allowGeminiFallback: Boolean = false,
    val briefingCity: String = "Cairo",
    val briefingEnabled: Boolean = true,
    val quietHours: String = "",
    val onboardingCompleted: Boolean = false,
    val onboardingLastStep: Int = 0,
    val optionalIntegrationsReviewed: Boolean = false,
    val textOnlyModeAcknowledged: Boolean = false,
    val requestedMicOnce: Boolean = false,
    val requestedNotificationsOnce: Boolean = false,
    val requestedContactsOnce: Boolean = false
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val ASSISTANT_NAME = stringPreferencesKey("assistant_name")
        val USER_NAME = stringPreferencesKey("user_name")
        val ACCENT_HEX = stringPreferencesKey("accent_hex")
        val HUD_STYLE = stringPreferencesKey("hud_style")
        val CUE_VOLUME = intPreferencesKey("cue_volume")
        val VOICE_OUTPUT = booleanPreferencesKey("voice_output_enabled")
        val SPEECH_PITCH = floatPreferencesKey("speech_pitch")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val SPEECH_LOCALE = stringPreferencesKey("speech_locale")
        val TTS_ENGINE_PACKAGE = stringPreferencesKey("tts_engine_package")
        val SELECTED_VOICE_NAME = stringPreferencesKey("selected_voice_name")
        val ARABIC_VOICE_NAME = stringPreferencesKey("arabic_voice_name")
        val ENGLISH_VOICE_NAME = stringPreferencesKey("english_voice_name")
        val VOICE_FALLBACK_NOTICE = stringPreferencesKey("voice_fallback_notice")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val WAKE_PHRASE = stringPreferencesKey("wake_phrase")
        val ARABIC_WAKE_ENABLED = booleanPreferencesKey("arabic_wake_enabled")
        val WAKE_SENSITIVITY = floatPreferencesKey("wake_sensitivity")
        val WAKE_COOLDOWN_MS = longPreferencesKey("wake_cooldown_ms")
        val TTS_TAIL_GUARD_MS = longPreferencesKey("tts_tail_guard_ms")
        val WAKE_LAST_STOP_REASON = stringPreferencesKey("wake_last_stop_reason")
        val USE_CLOUD_COMPLEX = booleanPreferencesKey("use_cloud_for_complex")
        val DEFAULT_PROVIDER_ID = stringPreferencesKey("default_provider_id")
        val ALLOW_GEMINI_FALLBACK = booleanPreferencesKey("allow_gemini_fallback")
        val BRIEFING_CITY = stringPreferencesKey("briefing_city")
        val BRIEFING_ENABLED = booleanPreferencesKey("briefing_enabled")
        val QUIET_HOURS = stringPreferencesKey("quiet_hours")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ONBOARDING_LAST_STEP = intPreferencesKey("onboarding_last_step")
        val OPTIONAL_INTEGRATIONS_REVIEWED = booleanPreferencesKey("optional_integrations_reviewed")
        val TEXT_ONLY_ACK = booleanPreferencesKey("text_only_mode_acknowledged")
        val REQUESTED_MIC_ONCE = booleanPreferencesKey("requested_mic_once")
        val REQUESTED_NOTIF_ONCE = booleanPreferencesKey("requested_notifications_once")
        val REQUESTED_CONTACTS_ONCE = booleanPreferencesKey("requested_contacts_once")
    }

    val preferences: Flow<DoomPreferences> = context.doomDataStore.data.map { p ->
        DoomPreferences(
            assistantName = p[Keys.ASSISTANT_NAME]?.takeIf { it.isNotBlank() } ?: "Doctor Doom",
            userName = p[Keys.USER_NAME].orEmpty(),
            accentHex = p[Keys.ACCENT_HEX]?.takeIf { it.isNotBlank() } ?: DEFAULT_ACCENT_HEX,
            hudStyle = p[Keys.HUD_STYLE]?.takeIf { it == "reactor" } ?: "face",
            cueVolume = (p[Keys.CUE_VOLUME] ?: 20).coerceIn(0, 100),
            voiceOutputEnabled = p[Keys.VOICE_OUTPUT] ?: true,
            speechPitch = (p[Keys.SPEECH_PITCH] ?: 0.78f).coerceIn(0.5f, 1.5f),
            speechRate = (p[Keys.SPEECH_RATE] ?: 0.90f).coerceIn(0.6f, 1.4f),
            speechLocale = p[Keys.SPEECH_LOCALE]?.takeIf { it in setOf("ar-EG", "en-US", "auto") } ?: "ar-EG",
            ttsEnginePackage = p[Keys.TTS_ENGINE_PACKAGE].orEmpty(),
            selectedVoiceName = p[Keys.SELECTED_VOICE_NAME].orEmpty(),
            arabicVoiceName = p[Keys.ARABIC_VOICE_NAME].orEmpty(),
            englishVoiceName = p[Keys.ENGLISH_VOICE_NAME].orEmpty(),
            voiceFallbackNotice = p[Keys.VOICE_FALLBACK_NOTICE].orEmpty(),
            wakeWordEnabled = p[Keys.WAKE_WORD_ENABLED] ?: false,
            wakePhrase = p[Keys.WAKE_PHRASE]?.takeIf { it.isNotBlank() } ?: "DOOM",
            arabicWakeEnabled = p[Keys.ARABIC_WAKE_ENABLED] ?: true,
            wakeSensitivity = (p[Keys.WAKE_SENSITIVITY] ?: 0.55f).coerceIn(0.10f, 0.95f),
            wakeCooldownMs = (p[Keys.WAKE_COOLDOWN_MS] ?: 2500L).coerceIn(1000L, 10_000L),
            ttsTailGuardMs = (p[Keys.TTS_TAIL_GUARD_MS] ?: 600L).coerceIn(250L, 2500L),
            wakeLastStopReason = p[Keys.WAKE_LAST_STOP_REASON].orEmpty(),
            useCloudForComplex = p[Keys.USE_CLOUD_COMPLEX] ?: true,
            defaultProviderId = p[Keys.DEFAULT_PROVIDER_ID].orEmpty(),
            allowGeminiFallback = p[Keys.ALLOW_GEMINI_FALLBACK] ?: false,
            briefingCity = p[Keys.BRIEFING_CITY] ?: "Cairo",
            briefingEnabled = p[Keys.BRIEFING_ENABLED] ?: true,
            quietHours = p[Keys.QUIET_HOURS].orEmpty(),
            onboardingCompleted = p[Keys.ONBOARDING_COMPLETED] ?: false,
            onboardingLastStep = (p[Keys.ONBOARDING_LAST_STEP] ?: 0).coerceIn(0, 4),
            optionalIntegrationsReviewed = p[Keys.OPTIONAL_INTEGRATIONS_REVIEWED] ?: false,
            textOnlyModeAcknowledged = p[Keys.TEXT_ONLY_ACK] ?: false,
            requestedMicOnce = p[Keys.REQUESTED_MIC_ONCE] ?: false,
            requestedNotificationsOnce = p[Keys.REQUESTED_NOTIF_ONCE] ?: false,
            requestedContactsOnce = p[Keys.REQUESTED_CONTACTS_ONCE] ?: false
        )
    }

    suspend fun setAssistantName(name: String) {
        context.doomDataStore.edit { it[Keys.ASSISTANT_NAME] = name.trim().ifEmpty { "Doctor Doom" } }
    }

    suspend fun setUserName(name: String) {
        context.doomDataStore.edit { it[Keys.USER_NAME] = name.trim() }
    }

    suspend fun setAccentHex(hex: String) {
        context.doomDataStore.edit { it[Keys.ACCENT_HEX] = hex.trim() }
    }

    suspend fun setHudStyle(style: String) {
        context.doomDataStore.edit { it[Keys.HUD_STYLE] = if (style == "reactor") "reactor" else "face" }
    }

    suspend fun setCueVolume(volume: Int) {
        context.doomDataStore.edit { it[Keys.CUE_VOLUME] = volume.coerceIn(0, 100) }
    }

    suspend fun setVoiceOutputEnabled(enabled: Boolean) {
        context.doomDataStore.edit { it[Keys.VOICE_OUTPUT] = enabled }
    }

    suspend fun setSpeechPitch(pitch: Float) {
        context.doomDataStore.edit { it[Keys.SPEECH_PITCH] = pitch.coerceIn(0.5f, 1.5f) }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.doomDataStore.edit { it[Keys.SPEECH_RATE] = rate.coerceIn(0.6f, 1.4f) }
    }

    suspend fun setSpeechLocale(locale: String) {
        val safe = if (locale in setOf("ar-EG", "en-US", "auto")) locale else "ar-EG"
        context.doomDataStore.edit { it[Keys.SPEECH_LOCALE] = safe }
    }

    suspend fun setTtsEnginePackage(pkg: String) {
        context.doomDataStore.edit { it[Keys.TTS_ENGINE_PACKAGE] = pkg.trim() }
    }

    suspend fun setSelectedVoiceName(voiceName: String) {
        context.doomDataStore.edit { it[Keys.SELECTED_VOICE_NAME] = voiceName.trim() }
    }

    suspend fun setArabicVoiceName(voiceName: String) {
        context.doomDataStore.edit { it[Keys.ARABIC_VOICE_NAME] = voiceName.trim() }
    }

    suspend fun setEnglishVoiceName(voiceName: String) {
        context.doomDataStore.edit { it[Keys.ENGLISH_VOICE_NAME] = voiceName.trim() }
    }

    suspend fun setVoiceFallbackNotice(notice: String) {
        context.doomDataStore.edit { it[Keys.VOICE_FALLBACK_NOTICE] = notice.trim().take(280) }
    }

    suspend fun restoreDefaultVoiceSettings() {
        context.doomDataStore.edit {
            it[Keys.SPEECH_PITCH] = DEFAULT_MR_DOOM_PITCH
            it[Keys.SPEECH_RATE] = DEFAULT_MR_DOOM_RATE
            it[Keys.SPEECH_LOCALE] = "ar-EG"
            it[Keys.TTS_ENGINE_PACKAGE] = ""
            it[Keys.SELECTED_VOICE_NAME] = ""
            it[Keys.ARABIC_VOICE_NAME] = ""
            it[Keys.ENGLISH_VOICE_NAME] = ""
            it[Keys.VOICE_FALLBACK_NOTICE] = ""
        }
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        context.doomDataStore.edit { it[Keys.WAKE_WORD_ENABLED] = enabled }
    }

    suspend fun setWakePhrase(phrase: String) {
        context.doomDataStore.edit { it[Keys.WAKE_PHRASE] = phrase.trim().ifEmpty { "DOOM" } }
    }

    suspend fun setArabicWakeEnabled(enabled: Boolean) {
        context.doomDataStore.edit { it[Keys.ARABIC_WAKE_ENABLED] = enabled }
    }

    suspend fun setWakeSensitivity(value: Float) {
        context.doomDataStore.edit { it[Keys.WAKE_SENSITIVITY] = value.coerceIn(0.10f, 0.95f) }
    }

    suspend fun setWakeCooldownMs(value: Long) {
        context.doomDataStore.edit { it[Keys.WAKE_COOLDOWN_MS] = value.coerceIn(1000L, 10_000L) }
    }

    suspend fun setTtsTailGuardMs(value: Long) {
        context.doomDataStore.edit { it[Keys.TTS_TAIL_GUARD_MS] = value.coerceIn(250L, 2500L) }
    }

    suspend fun setWakeLastStopReason(reason: String) {
        context.doomDataStore.edit { it[Keys.WAKE_LAST_STOP_REASON] = reason.take(240) }
    }

    suspend fun setUseCloudForComplex(enabled: Boolean) {
        context.doomDataStore.edit { it[Keys.USE_CLOUD_COMPLEX] = enabled }
    }

    suspend fun setDefaultProviderId(id: String) {
        context.doomDataStore.edit { it[Keys.DEFAULT_PROVIDER_ID] = id.trim() }
    }

    suspend fun setAllowGeminiFallback(enabled: Boolean) {
        context.doomDataStore.edit { it[Keys.ALLOW_GEMINI_FALLBACK] = enabled }
    }

    suspend fun setBriefingCity(city: String) {
        context.doomDataStore.edit { it[Keys.BRIEFING_CITY] = city.trim() }
    }

    suspend fun setBriefingEnabled(enabled: Boolean) {
        context.doomDataStore.edit { it[Keys.BRIEFING_ENABLED] = enabled }
    }

    suspend fun setQuietHours(value: String) {
        context.doomDataStore.edit { it[Keys.QUIET_HOURS] = value.trim() }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.doomDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setOnboardingLastStep(stepIndex: Int) {
        context.doomDataStore.edit { it[Keys.ONBOARDING_LAST_STEP] = stepIndex.coerceIn(0, 4) }
    }

    suspend fun setOptionalIntegrationsReviewed(reviewed: Boolean) {
        context.doomDataStore.edit { it[Keys.OPTIONAL_INTEGRATIONS_REVIEWED] = reviewed }
    }

    suspend fun setTextOnlyModeAcknowledged(acknowledged: Boolean) {
        context.doomDataStore.edit { it[Keys.TEXT_ONLY_ACK] = acknowledged }
    }

    suspend fun setRequestedMicOnce(requested: Boolean) {
        context.doomDataStore.edit { it[Keys.REQUESTED_MIC_ONCE] = requested }
    }

    suspend fun setRequestedNotificationsOnce(requested: Boolean) {
        context.doomDataStore.edit { it[Keys.REQUESTED_NOTIF_ONCE] = requested }
    }

    suspend fun setRequestedContactsOnce(requested: Boolean) {
        context.doomDataStore.edit { it[Keys.REQUESTED_CONTACTS_ONCE] = requested }
    }

    companion object {
        const val DEFAULT_MR_DOOM_PITCH = 0.78f
        const val DEFAULT_MR_DOOM_RATE = 0.90f
    }
}
