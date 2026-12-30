package com.example.voice

import com.example.engine.ArabicNormalizer

enum class WakeAction {
    WAKE,
    SLEEP,
    INTERRUPT,
    NONE
}

data class WakeMatchResult(
    val action: WakeAction,
    val trailingCommand: String = ""
)

/**
 * Pure Kotlin matcher for the wake word ("DOOM" / "دوم"), sleep phrase ("DOOM OFF" / "دوم اوف"),
 * and quick interrupt phrases ("stop" / "بس" / "اسكت").
 */
object WakeWordMatcher {

    private val WAKE_TOKENS = listOf(
        "يا دوم", "يا دكتور دوم", "دكتور دوم", "دوم",
        "doctor doom", "hey doom", "ok doom", "doom", "dum", "dom"
    )

    private val SLEEP_PHRASES = listOf(
        "doom off", "doom stop listening", "doom sleep", "turn off doom",
        "دوم اوف", "دوم اقفل", "دوم نام", "دوم استريح",
        "اقفل يا دوم", "خلاص يا دوم", "نام يا دوم", "اسكت يا دوم اوف",
        "stop listening doom", "go to standby"
    )

    private val INTERRUPT_EXACT = setOf(
        "stop", "quiet", "silence", "enough", "shut up", "cancel",
        "بس", "اسكت", "وقف", "كفايه", "خلاص", "استني", "الغاء", "الغي"
    )

    fun match(rawTranscript: String, customWakePhrase: String = "DOOM"): WakeMatchResult {
        val norm = ArabicNormalizer.normalize(rawTranscript)
        if (norm.isEmpty()) return WakeMatchResult(WakeAction.NONE)

        // Check SLEEP first so "DOOM OFF" is never misread as "DOOM" + trailing "off".
        for (phrase in SLEEP_PHRASES) {
            if (norm == phrase || norm.startsWith("$phrase ") || norm.endsWith(" $phrase") || norm.contains(" $phrase ")) {
                return WakeMatchResult(WakeAction.SLEEP)
            }
        }
        val normCustom = ArabicNormalizer.normalize(customWakePhrase)
        if (normCustom.isNotEmpty() && (norm == "$normCustom off" || norm == "$normCustom اوف" || norm == "$normCustom اقفل")) {
            return WakeMatchResult(WakeAction.SLEEP)
        }

        // Exact interrupt check.
        if (norm in INTERRUPT_EXACT) {
            return WakeMatchResult(WakeAction.INTERRUPT)
        }

        // Wake word check (handles custom phrase + built-in English/Arabic variants).
        val candidates = (listOf(normCustom) + WAKE_TOKENS)
            .filter { it.isNotBlank() }
            .distinct()
            .sortedByDescending { it.length }

        for (wake in candidates) {
            if (norm == wake) {
                return WakeMatchResult(WakeAction.WAKE, "")
            }
            if (norm.startsWith("$wake ")) {
                val remainder = norm.removePrefix("$wake ").trim()
                if (remainder == "off" || remainder == "اوف" || remainder == "اقفل" || remainder == "sleep" || remainder == "نام") {
                    return WakeMatchResult(WakeAction.SLEEP)
                }
                return WakeMatchResult(WakeAction.WAKE, remainder)
            }
        }
        return WakeMatchResult(WakeAction.NONE)
    }
}
