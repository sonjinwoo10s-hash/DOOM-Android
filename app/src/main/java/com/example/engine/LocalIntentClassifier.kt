package com.example.engine

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed interface LocalIntent {
    data class DeterministicPlan(val plan: ExecutionPlan) : LocalIntent
    data class ComplexInstruction(val reason: String, val rawCommand: String) : LocalIntent
    data class QuickReply(val text: String) : LocalIntent
}

/**
 * Deterministic Arabic, Egyptian colloquial Arabic, English, and mixed-language
 * intent classifier. Simple device commands execute 100% locally with ZERO cloud calls.
 * Only genuinely multi-step or open-ended natural instructions escalate to the optional
 * cloud understanding engine.
 */
object LocalIntentClassifier {

    private val MULTI_STEP_MARKERS = listOf(
        " وبعدين ", " وبعد كده ", " وبعدها ", " ثم ", " وكمان ",
        " and then ", " then ", " after that ", " afterwards "
    )

    private val SETTINGS_KEYWORDS: List<Pair<String, List<String>>> = listOf(
        "wifi" to listOf("wifi", "wi-fi", "واي فاي", "الواي فاي", "انترنت", "نت"),
        "bluetooth" to listOf("bluetooth", "بلوتوث", "البلوتوث"),
        "sound" to listOf("sound", "volume", "audio", "صوت", "الصوت"),
        "display" to listOf("display", "brightness", "screen", "شاشه", "السطوع", "اضاءه"),
        "battery" to listOf("battery", "بطاريه", "البطاريه"),
        "apps" to listOf("apps", "applications", "تطبيقات", "التطبيقات"),
        "accessibility" to listOf("accessibility", "امكانيه الوصول", "سهوله الوصول", "الوصول")
    )

    private val APP_OPEN_PREFIXES = listOf(
        "افتحلي ", "افتح لي ", "افتح ", "شغلي ", "شغل لي ", "شغل ",
        "open ", "launch ", "start "
    )

    private val YOUTUBE_PREFIXES = listOf(
        "ابحث في يوتيوب عن ", "ابحث علي يوتيوب عن ", "ابحث في اليوتيوب عن ",
        "دور علي يوتيوب علي ", "دور في يوتيوب علي ", "شغل علي يوتيوب ", "يوتيوب ",
        "search youtube for ", "youtube search ", "play on youtube ", "search on youtube "
    )

    private val STATUS_TRIGGERS = listOf(
        "حاله الجهاز", "حاله النظام", "الرامات", "الذاكره", "البطاريه كام", "كام في الميه",
        "system status", "device status", "ram usage", "memory usage", "battery level", "cpu status", "telemetry"
    )

    private val WEATHER_TRIGGERS = listOf(
        "الجو", "الطقس", "درجه الحراره", "بريفينج", "صباح الخير", "ملخص اليوم",
        "weather", "forecast", "temperature", "briefing", "daily briefing"
    )

    private val TIME_TRIGGERS = listOf(
        "الساعه كام", "الساعة كام", "الوقت كام", "كام الساعه", "النهارده ايه", "التاريخ كام",
        "what time", "current time", "what day", "today's date", "date today"
    )

    private val MEMORY_PREFIXES = listOf(
        "افتكر ان ", "تذكر ان ", "احفظ ان ", "سجل ان ",
        "remember that ", "remember ", "save memory ", "note that "
    )

    private val SCREEN_READ_TRIGGERS = listOf(
        "اقرا الشاشه", "اقرا اللي علي الشاشه", "ايه اللي علي الشاشه",
        "read screen", "what's on screen", "whats on screen", "read the screen"
    )

    fun classify(rawCommand: String, isArabicPreferred: Boolean = true): LocalIntent {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return LocalIntent.QuickReply("Yes sir.")

        val norm = ArabicNormalizer.normalize(trimmed)
        val padded = " $norm "
        val useArabic = ArabicNormalizer.containsArabic(trimmed) || isArabicPreferred

        // 1. Check multi-step connectors first -> route to cloud understanding planner.
        val hasMultiStep = MULTI_STEP_MARKERS.any { padded.contains(it) } ||
            countDistinctVerbs(norm) >= 2
        if (hasMultiStep) {
            return LocalIntent.ComplexInstruction("multi_step_command", trimmed)
        }

        // 2. Single WhatsApp message extraction (Arabic/Egyptian + English).
        extractWhatsAppMessage(trimmed, norm)?.let { (recipient, message, isGroup) ->
            val action = if (isGroup) "send_group_message" else "send_message"
            val params = if (isGroup) {
                mapOf("group" to recipient, "message" to message, "channel" to "whatsapp")
            } else {
                mapOf("recipient" to recipient, "message" to message, "channel" to "whatsapp")
            }
            val reply = if (useArabic) {
                "حاضر يا فندم، هجهز رسالة واتساب إلى $recipient."
            } else {
                "Yes sir. Preparing WhatsApp message to $recipient."
            }
            return LocalIntent.DeterministicPlan(
                singlePlan(
                    raw = trimmed,
                    summary = "WhatsApp → $recipient",
                    reply = reply,
                    step = PlanStep(0, action, "Send WhatsApp message to $recipient", params)
                )
            )
        }

        // 3. YouTube search.
        for (prefix in YOUTUBE_PREFIXES) {
            val normPrefix = ArabicNormalizer.normalize(prefix)
            if (norm.startsWith("$normPrefix ") || norm.startsWith(normPrefix) && norm.length > normPrefix.length + 1) {
                val query = norm.removePrefix(normPrefix).trim()
                if (query.isNotEmpty() && !query.contains(" و ") && query.length <= 80) {
                    val reply = if (useArabic) "حاضر، ببحث في يوتيوب عن $query." else "Searching YouTube for $query."
                    return LocalIntent.DeterministicPlan(
                        singlePlan(
                            raw = trimmed,
                            summary = "YouTube: $query",
                            reply = reply,
                            step = PlanStep(0, "youtube_search", "Search YouTube for $query", mapOf("query" to query))
                        )
                    )
                }
            }
        }

        // 4. Settings shortcuts.
        if (norm.contains("اعدادات") || norm.contains("settings") || norm.contains("ظبط ")) {
            val section = SETTINGS_KEYWORDS.firstOrNull { (_, keys) ->
                keys.any { k -> norm.contains(ArabicNormalizer.normalize(k)) }
            }?.first ?: "general"
            val reply = if (useArabic) "بفتح إعدادات $section." else "Opening $section settings."
            return LocalIntent.DeterministicPlan(
                singlePlan(
                    raw = trimmed,
                    summary = "Settings ($section)",
                    reply = reply,
                    step = PlanStep(0, "open_settings", "Open $section settings", mapOf("section" to section))
                )
            )
        }

        // 5. Open app (single deterministic app launch).
        if (!padded.contains(" و ") && !padded.contains(" and ")) {
            for (prefix in APP_OPEN_PREFIXES) {
                val normPrefix = ArabicNormalizer.normalize(prefix)
                if (norm.startsWith("$normPrefix ")) {
                    val appName = norm.removePrefix("$normPrefix ").trim()
                    if (appName.isNotEmpty() && appName.split(" ").size <= 3) {
                        val reply = if (useArabic) "بفتح $appName." else "Opening $appName."
                        return LocalIntent.DeterministicPlan(
                            singlePlan(
                                raw = trimmed,
                                summary = "Open $appName",
                                reply = reply,
                                step = PlanStep(0, "open_app", "Open $appName", mapOf("app" to appName))
                            )
                        )
                    }
                }
            }
        }

        // 6. Read screen.
        if (SCREEN_READ_TRIGGERS.any { norm.contains(ArabicNormalizer.normalize(it)) }) {
            return LocalIntent.DeterministicPlan(
                singlePlan(
                    raw = trimmed,
                    summary = "Read screen",
                    reply = if (useArabic) "بقرأ محتوى الشاشة." else "Reading the current screen.",
                    step = PlanStep(0, "read_screen", "Read visible UI text", emptyMap())
                )
            )
        }

        // 7. System / RAM / battery telemetry.
        if (STATUS_TRIGGERS.any { norm.contains(ArabicNormalizer.normalize(it)) }) {
            return LocalIntent.DeterministicPlan(
                singlePlan(
                    raw = trimmed,
                    summary = "Device status",
                    reply = if (useArabic) "دي حالة الجهاز الحالية." else "Checking device telemetry.",
                    step = PlanStep(0, "device_status", "Sample live device & app RAM status", emptyMap())
                )
            )
        }

        // 8. Time & date (instant local reply).
        if (TIME_TRIGGERS.any { norm.contains(ArabicNormalizer.normalize(it)) }) {
            val locale = if (useArabic) Locale.forLanguageTag("ar-EG") else Locale.US
            val timeStr = SimpleDateFormat("hh:mm a", locale).format(Date())
            val dateStr = SimpleDateFormat("EEEE, d MMM yyyy", locale).format(Date())
            val msg = if (useArabic) "الساعة $timeStr · $dateStr." else "It is $timeStr on $dateStr."
            return LocalIntent.QuickReply(msg)
        }

        // 9. Weather / briefing.
        if (WEATHER_TRIGGERS.any { norm.contains(ArabicNormalizer.normalize(it)) }) {
            return LocalIntent.DeterministicPlan(
                singlePlan(
                    raw = trimmed,
                    summary = "Weather briefing",
                    reply = if (useArabic) "بجيب لك حالة الطقس والملخص." else "Retrieving your weather briefing.",
                    step = PlanStep(0, "weather_briefing", "Fetch weather briefing", emptyMap())
                )
            )
        }

        // 10. Save memory.
        for (prefix in MEMORY_PREFIXES) {
            val normPrefix = ArabicNormalizer.normalize(prefix)
            if (norm.startsWith("$normPrefix ")) {
                val content = trimmed.substringAfter(" ").substringAfter(" ").trim()
                    .ifBlank { norm.removePrefix("$normPrefix ").trim() }
                val key = content.split(" ").take(3).joinToString(" ").take(32)
                return LocalIntent.DeterministicPlan(
                    singlePlan(
                        raw = trimmed,
                        summary = "Save memory",
                        reply = if (useArabic) "تم الحفظ في الذاكرة المحلية." else "Saved to local memory.",
                        step = PlanStep(
                            0,
                            "save_memory",
                            "Save note to Room memory",
                            mapOf("category" to "notes", "key" to key, "value" to content)
                        )
                    )
                )
            }
        }

        // 11. Simple greetings.
        if (norm in setOf("hi", "hello", "hey", "ازيك", "اهلا", "سلام", "السلام عليكم", "good morning", "good evening")) {
            val reply = if (useArabic) {
                "أهلاً يا فندم، دكتور دوم جاهز بأوامرك."
            } else {
                "Yes sir. Doctor Doom is standing by."
            }
            return LocalIntent.QuickReply(reply)
        }

        // 12. Simple screen scroll / nav.
        if (norm in setOf("scroll down", "انزل تحت", "نزل الشاشه", "نزل تحت")) {
            return LocalIntent.DeterministicPlan(
                singlePlan(trimmed, "Scroll down", "Scrolling down.", PlanStep(0, "scroll", "Scroll down", mapOf("direction" to "down")))
            )
        }
        if (norm in setOf("scroll up", "اطلع فوق", "طلع الشاشه", "اطلع لفوق")) {
            return LocalIntent.DeterministicPlan(
                singlePlan(trimmed, "Scroll up", "Scrolling up.", PlanStep(0, "scroll", "Scroll up", mapOf("direction" to "up")))
            )
        }
        if (norm in setOf("go back", "ارجع", "رجعني", "باك")) {
            return LocalIntent.DeterministicPlan(
                singlePlan(trimmed, "Go back", "Going back.", PlanStep(0, "navigate", "Navigate back", mapOf("target" to "back")))
            )
        }
        if (norm in setOf("go home", "الهوم", "الرئيسيه", "الشاشه الرئيسيه")) {
            return LocalIntent.DeterministicPlan(
                singlePlan(trimmed, "Go home", "Returning home.", PlanStep(0, "navigate", "Navigate home", mapOf("target" to "home")))
            )
        }

        // Otherwise escalate to optional cloud understanding planner.
        return LocalIntent.ComplexInstruction("natural_language_request", trimmed)
    }

    private fun countDistinctVerbs(norm: String): Int {
        val rawTokens = norm.split(" ").filter { it.isNotBlank() }
        val expandedTokens = buildSet {
            for (tok in rawTokens) {
                add(tok)
                if (tok.startsWith("و") && tok.length >= 4) {
                    add(tok.removePrefix("و"))
                }
            }
        }
        val verbGroups = listOf(
            listOf("افتح", "افتحلي", "open", "launch"),
            listOf("ابعت", "ابعتلي", "ارسل", "send", "message"),
            listOf("ابحث", "دور", "search"),
            listOf("شغل", "play"),
            listOf("اقرا", "read"),
            listOf("احفظ", "remember", "save"),
            listOf("دوس", "اضغط", "اعمل", "اكتب", "تابع", "click", "tap", "like", "follow")
        )
        return verbGroups.count { group -> group.any { expandedTokens.contains(it) } }
    }

    private fun extractWhatsAppMessage(raw: String, norm: String): Triple<String, String, Boolean>? {
        val isGroup = norm.contains("جروب") || norm.contains("مجموعه") || norm.contains("group")

        // English pattern: "send whatsapp to Ahmed saying I will be late" / "message Ahmed on whatsapp: ..."
        val enRegex = Regex(
            "(?:send\\s+(?:a\\s+)?(?:whatsapp\\s+)?(?:message\\s+)?to|whatsapp|message)\\s+(?:the\\s+group\\s+|group\\s+)?([^:,]+?)\\s+(?:on\\s+whatsapp\\s+)?(?:saying|that|:|-)\\s*(.+)",
            RegexOption.IGNORE_CASE
        )
        enRegex.find(raw.trim())?.let { match ->
            val target = match.groupValues[1].trim()
                .removePrefix("group ").removePrefix("the group ").trim()
            val body = match.groupValues[2].trim()
            if (target.isNotEmpty() && body.isNotEmpty()) {
                return Triple(target, body, isGroup)
            }
        }

        // Arabic / Egyptian pattern:
        // "ابعت رسالة ل أحمد على واتساب قوله إني هتأخر"
        // "ابعت لـ محمد في الجروب الفلاني: سلام"
        val arPatterns = listOf(
            Regex("(?:ابعت|ابعتلي|ارسل)(?:\\s+رساله)?(?:\\s+علي\\s+واتساب|\\s+في\\s+واتساب|\\s+واتساب)?\\s+(?:ل|الي|الى|لجروب|الي جروب)\\s*(.+?)\\s+(?:علي\\s+واتساب\\s+)?(?:قوله|قولها|قولهم|وقوله|ان|بـ|:|تقول)\\s*(.+)"),
            Regex("(?:ابعت|ابعتلي|ارسل)(?:\\s+واتساب)?\\s+(?:ل|الي|الى)\\s*(.+?)\\s*[:\\-]\\s*(.+)")
        )
        for (rx in arPatterns) {
            rx.find(norm)?.let { match ->
                val target = match.groupValues[1]
                    .replace("جروب ", "")
                    .replace("مجموعه ", "")
                    .replace("علي واتساب", "")
                    .replace("واتساب", "")
                    .trim()
                val body = match.groupValues[2].trim()
                if (target.isNotEmpty() && body.isNotEmpty()) {
                    return Triple(target, body, isGroup)
                }
            }
        }
        return null
    }

    private fun singlePlan(
        raw: String,
        summary: String,
        reply: String,
        step: PlanStep
    ): ExecutionPlan = ExecutionPlan(
        id = "plan_${UUID.randomUUID().toString().take(8)}",
        originalCommand = raw,
        source = "local",
        providerName = "Local Core",
        summary = summary,
        reply = reply,
        steps = listOf(step)
    )
}
