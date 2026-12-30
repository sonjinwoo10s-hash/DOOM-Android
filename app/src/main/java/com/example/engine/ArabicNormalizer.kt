package com.example.engine

/**
 * Normalizes Arabic, Egyptian colloquial Arabic, Arabic-Indic numerals, and English
 * commands so deterministic wake-word matching, contact resolution, and intent
 * classification stay accurate across different spellings and voice transcriptions.
 */
object ArabicNormalizer {

    private val DIACRITICS_REGEX = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
    private val PUNCT_REGEX = Regex("[،؛؟!.,:;\"'()\\[\\]{}«»_\\-/\\\\]+")
    private val MULTI_SPACE = Regex("\\s+")
    private val ARABIC_SCRIPT = Regex("[\\u0600-\\u06FF]")

    fun normalize(input: String): String {
        if (input.isBlank()) return ""
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ى' -> sb.append('ي')
                'ة' -> sb.append('ه')
                'ؤ' -> sb.append('و')
                'ئ' -> sb.append('ي')
                '٠' -> sb.append('0')
                '١' -> sb.append('1')
                '٢' -> sb.append('2')
                '٣' -> sb.append('3')
                '٤' -> sb.append('4')
                '٥' -> sb.append('5')
                '٦' -> sb.append('6')
                '٧' -> sb.append('7')
                '٨' -> sb.append('8')
                '٩' -> sb.append('9')
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
            .replace(DIACRITICS_REGEX, "")
            .replace(PUNCT_REGEX, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
    }

    fun containsArabic(text: String): Boolean = ARABIC_SCRIPT.containsMatchIn(text)

    fun digitsOnly(input: String): String {
        val norm = normalize(input)
        return norm.filter { it.isDigit() || it == '+' }
    }
}
