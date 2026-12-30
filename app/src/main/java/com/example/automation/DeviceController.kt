package com.example.automation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.example.engine.ArabicNormalizer
import com.example.engine.StepExecutionOutcome
import java.net.URI

/**
 * Local Android device controller executing validated allowlisted actions via
 * Android Intents, PackageManager lookup, and DoomAccessibilityService.
 */
class DeviceController(private val context: Context) {

    private val appAliases: Map<String, List<String>> = mapOf(
        "com.whatsapp" to listOf("whatsapp", "whats app", "واتساب", "الواتساب", "واتس", "الواتس"),
        "com.whatsapp.w4b" to listOf("whatsapp business", "واتساب بيزنس", "واتس اعمال"),
        "com.google.android.youtube" to listOf("youtube", "يوتيوب", "اليوتيوب"),
        "com.android.chrome" to listOf("chrome", "كروم", "جوجل كروم", "browser", "المتصفح"),
        "com.google.android.apps.maps" to listOf("maps", "google maps", "خرائط", "الخرائط", "مابس"),
        "com.google.android.gm" to listOf("gmail", "جيميل", "الايميل", "email"),
        "com.spotify.music" to listOf("spotify", "سبوتيفاي"),
        "com.instagram.android" to listOf("instagram", "انستجرام", "انستا"),
        "org.telegram.messenger" to listOf("telegram", "تليجرام", "تيليجرام"),
        "com.android.settings" to listOf("settings", "الاعدادات", "اعدادات")
    )

    fun openApp(rawQuery: String): StepExecutionOutcome {
        val norm = ArabicNormalizer.normalize(rawQuery)
        if (norm.isEmpty()) return StepExecutionOutcome.Failed("App name is empty.")
        val pm = context.packageManager

        // 1. Direct alias match to known package names.
        val aliasedPkg = appAliases.entries.firstOrNull { (pkg, names) ->
            pkg.equals(rawQuery.trim(), ignoreCase = true) ||
                names.any { ArabicNormalizer.normalize(it) == norm || norm.contains(ArabicNormalizer.normalize(it)) }
        }?.key
        if (aliasedPkg != null) {
            val launch = pm.getLaunchIntentForPackage(aliasedPkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return runCatching {
                    context.startActivity(launch)
                    StepExecutionOutcome.Succeeded("Opened $aliasedPkg.")
                }.getOrElse { StepExecutionOutcome.Failed("Failed to launch $aliasedPkg: ${it.localizedMessage}") }
            }
        }

        // 2. Installed launcher apps label search.
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveList = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
        val matched = resolveList.firstOrNull { info ->
            val label = ArabicNormalizer.normalize(info.loadLabel(pm).toString())
            label == norm || label.contains(norm) || norm.contains(label)
        } ?: return StepExecutionOutcome.Failed("App '$rawQuery' was not found on this device.")

        val pkg = matched.activityInfo.packageName
        val label = matched.loadLabel(pm).toString()
        val launch = pm.getLaunchIntentForPackage(pkg)?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            ?: return StepExecutionOutcome.Failed("Cannot create launch intent for '$label'.")

        return runCatching {
            context.startActivity(launch)
            StepExecutionOutcome.Succeeded("Opened $label.")
        }.getOrElse { StepExecutionOutcome.Failed("Launch error: ${it.localizedMessage}") }
    }

    fun openUrl(rawUrl: String): StepExecutionOutcome {
        val uriObj = runCatching { URI(rawUrl.trim()) }.getOrNull()
            ?: return StepExecutionOutcome.Failed("Invalid URL.")
        val scheme = uriObj.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return StepExecutionOutcome.Failed("Blocked unsafe URL scheme: $scheme")
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl.trim())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            StepExecutionOutcome.Succeeded("Opened ${uriObj.host}.")
        }.getOrElse { StepExecutionOutcome.Failed("Could not open URL: ${it.localizedMessage}") }
    }

    fun youtubeSearch(query: String): StepExecutionOutcome {
        val clean = query.trim()
        if (clean.isEmpty()) return StepExecutionOutcome.Failed("Empty YouTube query.")
        val searchIntent = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra("query", clean)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(searchIntent) }.isSuccess
        if (launched) return StepExecutionOutcome.Succeeded("Searched YouTube for '$clean'.")
        val fallbackUrl = "https://www.youtube.com/results?search_query=${Uri.encode(clean)}"
        return openUrl(fallbackUrl)
    }

    fun openSettings(section: String): StepExecutionOutcome {
        val action = when (section.lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        return runCatching {
            context.startActivity(intent)
            StepExecutionOutcome.Succeeded("Opened $section settings.")
        }.getOrElse {
            StepExecutionOutcome.Failed("Unable to open $section settings.")
        }
    }

    fun readScreen(): StepExecutionOutcome {
        val svc = DoomAccessibilityService.instance
            ?: return StepExecutionOutcome.Failed("Accessibility Service is not enabled. Enable it in Systems to read the screen.")
        val items = svc.readVisibleText(35)
        if (items.isEmpty()) return StepExecutionOutcome.Succeeded("Screen appears empty or unreadable.")
        return StepExecutionOutcome.Succeeded("Screen text: ${items.joinToString(" | ").take(600)}")
    }

    fun clickText(text: String): StepExecutionOutcome {
        val svc = DoomAccessibilityService.instance
            ?: return StepExecutionOutcome.Failed("Accessibility Service required to tap on screen.")
        if (svc.isSensitiveScreen()) {
            return StepExecutionOutcome.Failed("Refused: protected password, payment, or verification screen detected.")
        }
        return if (svc.clickByText(text)) {
            StepExecutionOutcome.Succeeded("Tapped '$text'.")
        } else {
            StepExecutionOutcome.Failed("Could not find '$text' on screen.")
        }
    }

    fun typeText(text: String): StepExecutionOutcome {
        val svc = DoomAccessibilityService.instance
            ?: return StepExecutionOutcome.Failed("Accessibility Service required to type text.")
        if (svc.isSensitiveScreen()) {
            return StepExecutionOutcome.Failed("Refused: protected password, payment, or verification screen detected.")
        }
        return if (svc.typeIntoEditable(text)) {
            StepExecutionOutcome.Succeeded("Entered text.")
        } else {
            StepExecutionOutcome.Failed("No editable field available on screen.")
        }
    }

    fun scroll(down: Boolean): StepExecutionOutcome {
        val svc = DoomAccessibilityService.instance
            ?: return StepExecutionOutcome.Failed("Accessibility Service required to scroll.")
        return if (svc.scroll(down)) {
            StepExecutionOutcome.Succeeded("Scrolled ${if (down) "down" else "up"}.")
        } else {
            StepExecutionOutcome.Failed("No scrollable view found.")
        }
    }

    fun navigate(target: String): StepExecutionOutcome {
        val svc = DoomAccessibilityService.instance
            ?: return StepExecutionOutcome.Failed("Accessibility Service required for navigation.")
        return if (svc.navigate(target)) {
            StepExecutionOutcome.Succeeded("Navigated $target.")
        } else {
            StepExecutionOutcome.Failed("Navigation '$target' failed.")
        }
    }
}
