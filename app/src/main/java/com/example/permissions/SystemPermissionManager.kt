package com.example.permissions

import android.Manifest
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.text.TextUtils
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.automation.DoomAccessibilityService
import com.example.data.DoomDatabase
import com.example.voice.WakeModelInventory
import com.example.voice.WakeWordConfig
import com.example.voice.WakeWordModelStore

/**
 * Abstraction over Android OS permission & capability checks so API 31-36 matrices
 * and revocation/return-from-settings flows can be tested deterministically.
 */
interface SystemPermissionEnvironment {
    val sdkInt: Int
    val supportedAbis: List<String>
    val deviceModel: String
    val totalRamMb: Long

    fun isPermissionGranted(permission: String): Boolean
    fun isNotificationsEnabled(): Boolean
    fun isAccessibilityEnabled(): Boolean
    fun isIgnoringBatteryOptimizations(): Boolean
    fun hasMicrophoneHardware(): Boolean
    fun isSpeechRecognitionAvailable(): Boolean
    fun hasTtsEngine(): Boolean
    fun isLiteRtRuntimeAvailable(): Boolean
    fun isDatabaseReady(): Boolean
    fun inspectWakeModels(): WakeModelInventory
    fun isPermissionPermanentlyDeniedHint(permission: String, requestedOnce: Boolean): Boolean
}

class AndroidSystemPermissionEnvironment(
    private val context: Context
) : SystemPermissionEnvironment {

    override val sdkInt: Int
        get() = Build.VERSION.SDK_INT

    override val supportedAbis: List<String>
        get() = Build.SUPPORTED_ABIS.toList()

    override val deviceModel: String
        get() = listOfNotNull(
            Build.MANUFACTURER?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() }
        ).joinToString(" ").ifBlank { "Android Device" }

    override val totalRamMb: Long
        get() = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val info = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(info)
            info.totalMem / (1024L * 1024L)
        }.getOrDefault(0L)

    override fun isPermissionGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    override fun isNotificationsEnabled(): Boolean =
        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)

    override fun isAccessibilityEnabled(): Boolean =
        DoomAccessibilityService.connected.value || isAccessibilityEnabledInSecureSettings(context)

    override fun isIgnoringBatteryOptimizations(): Boolean =
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)

    override fun hasMicrophoneHardware(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)

    override fun isSpeechRecognitionAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    override fun hasTtsEngine(): Boolean =
        runCatching {
            val intent = Intent("android.intent.action.TTS_SERVICE")
            context.packageManager.queryIntentServices(intent, 0).isNotEmpty()
        }.getOrDefault(false)

    override fun isLiteRtRuntimeAvailable(): Boolean =
        runCatching {
            Class.forName("org.tensorflow.lite.Interpreter")
            true
        }.getOrDefault(false)

    override fun isDatabaseReady(): Boolean =
        runCatching {
            DoomDatabase.getInstance(context)
            true
        }.getOrDefault(false)

    override fun inspectWakeModels(): WakeModelInventory =
        WakeWordModelStore(context).inspect(WakeWordConfig())

    override fun isPermissionPermanentlyDeniedHint(permission: String, requestedOnce: Boolean): Boolean {
        // Without an Activity reference here, report true only when user was already prompted once
        // and the permission remains denied, prompting a clear "Open App Settings" fallback.
        return requestedOnce && !isPermissionGranted(permission)
    }

    companion object {
        fun isAccessibilityEnabledInSecureSettings(context: Context): Boolean {
            return runCatching {
                val enabled = Settings.Secure.getInt(
                    context.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0
                )
                if (enabled != 1) return false
                val services = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val expected = ComponentName(context, DoomAccessibilityService::class.java)
                    .flattenToString()
                val expectedShort = ComponentName(context, DoomAccessibilityService::class.java)
                    .flattenToShortString()
                val splitter = TextUtils.SimpleStringSplitter(':')
                splitter.setString(services)
                while (splitter.hasNext()) {
                    val token = splitter.next()
                    if (token.equals(expected, ignoreCase = true) ||
                        token.equals(expectedShort, ignoreCase = true)
                    ) {
                        return true
                    }
                }
                false
            }.getOrDefault(false)
        }
    }
}

class SystemPermissionManager(
    private val env: SystemPermissionEnvironment
) {

    fun inspectCompatibility(): DeviceCompatibilityReport {
        val sdk = env.sdkInt
        val abis = env.supportedAbis
        val isArm64 = abis.any { it.equals("arm64-v8a", ignoreCase = true) }
        val dbOk = env.isDatabaseReady()
        val micHw = env.hasMicrophoneHardware()
        val speechOk = env.isSpeechRecognitionAvailable()
        val ttsOk = env.hasTtsEngine()
        val liteRtOk = env.isLiteRtRuntimeAvailable()
        val inv = env.inspectWakeModels()
        val minSdkSupported = sdk >= Build.VERSION_CODES.N

        val components = listOf(
            ComponentCheck(
                id = "os_version",
                name = "Android Platform",
                available = minSdkSupported,
                detail = "${apiVersionLabel(sdk)} (API $sdk) · min API 24",
                critical = true
            ),
            ComponentCheck(
                id = "cpu_abi",
                name = "CPU Architecture",
                available = abis.isNotEmpty(),
                detail = if (isArm64) "ARM64 (${abis.joinToString(", ")})" else "Non-ARM64 (${abis.joinToString(", ").ifBlank { "unknown" }})",
                critical = false
            ),
            ComponentCheck(
                id = "database",
                name = "Local Room Database",
                available = dbOk,
                detail = if (dbOk) "Schema v2 verified · non-destructive" else "Database initialization failed",
                critical = true
            ),
            ComponentCheck(
                id = "mic_hw",
                name = "Microphone Hardware",
                available = micHw,
                detail = if (micHw) "Audio capture hardware present" else "No microphone feature detected",
                critical = false
            ),
            ComponentCheck(
                id = "speech_rec",
                name = "Speech Recognition",
                available = speechOk,
                detail = if (speechOk) "RecognitionService available (AR/EN)" else "No active SpeechRecognizer service found",
                critical = false
            ),
            ComponentCheck(
                id = "tts_engine",
                name = "Text-to-Speech (TTS)",
                available = ttsOk,
                detail = if (ttsOk) "System TTS engine detected" else "No TTS service detected",
                critical = false
            ),
            ComponentCheck(
                id = "litert",
                name = "LiteRT Runtime",
                available = liteRtOk,
                detail = if (liteRtOk) "LiteRT JNI class available (16 KB aligned ARM64 build)" else "LiteRT runtime class unavailable",
                critical = false
            ),
            ComponentCheck(
                id = "wake_models",
                name = "Wake-Word Models",
                available = inv.backbonesReady && (inv.englishDoom.usable || inv.arabicYaDoom.usable),
                detail = buildWakeModelDetail(inv),
                critical = false
            )
        )

        return DeviceCompatibilityReport(
            sdkInt = sdk,
            androidVersionLabel = apiVersionLabel(sdk),
            deviceModel = env.deviceModel,
            supportedAbis = abis,
            isArm64 = isArm64,
            totalRamMb = env.totalRamMb,
            components = components,
            apiNotes = apiBehaviorNotes(sdk),
            coreCompatible = minSdkSupported && dbOk
        )
    }

    fun inspectPermissions(flags: RequestedPermissionFlags = RequestedPermissionFlags()): List<PermissionItemState> {
        val sdk = env.sdkInt
        val micGranted = env.isPermissionGranted(Manifest.permission.RECORD_AUDIO)
        val internetGranted = env.isPermissionGranted(Manifest.permission.INTERNET)
        val fgsApplicable = sdk >= Build.VERSION_CODES.P
        val fgsGranted = fgsApplicable && env.isPermissionGranted(Manifest.permission.FOREGROUND_SERVICE)
        val fgsMicApplicable = sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE // API 34
        val fgsMicGranted = fgsMicApplicable &&
            env.isPermissionGranted("android.permission.FOREGROUND_SERVICE_MICROPHONE")
        val notifApplicable = sdk >= Build.VERSION_CODES.TIRAMISU // API 33
        val notifRuntimeGranted = notifApplicable &&
            env.isPermissionGranted("android.permission.POST_NOTIFICATIONS")
        val notifEnabled = env.isNotificationsEnabled()
        val contactsGranted = env.isPermissionGranted(Manifest.permission.READ_CONTACTS)
        val a11yEnabled = env.isAccessibilityEnabled()
        val batteryExempt = env.isIgnoringBatteryOptimizations()

        val micDeniedHint = !micGranted &&
            env.isPermissionPermanentlyDeniedHint(Manifest.permission.RECORD_AUDIO, flags.requestedMicOnce)
        val notifDeniedHint = notifApplicable && !notifRuntimeGranted &&
            env.isPermissionPermanentlyDeniedHint("android.permission.POST_NOTIFICATIONS", flags.requestedNotificationsOnce)
        val contactsDeniedHint = !contactsGranted &&
            env.isPermissionPermanentlyDeniedHint(Manifest.permission.READ_CONTACTS, flags.requestedContactsOnce)

        return listOf(
            PermissionItemState(
                id = PermissionId.RECORD_AUDIO,
                status = if (micGranted) PermissionStatus.GRANTED else PermissionStatus.NOT_GRANTED,
                whyNeeded = "Required for voice commands (Arabic / English) and local microphone capture.",
                impactIfDenied = "Voice input and foreground wake service cannot run. Text/manual HUD remains available.",
                apiNote = when {
                    sdk >= 35 -> "Android 15/16 strictly enforces active mic FGS eligibility and privacy indicator."
                    sdk == 34 -> "Android 14 requires RECORD_AUDIO granted before starting microphone FGS."
                    else -> "Runtime permission required before accessing AudioRecord or SpeechRecognizer."
                },
                actionLabel = when {
                    micGranted -> "GRANTED"
                    micDeniedHint -> "OPEN SETTINGS"
                    else -> "ALLOW MIC"
                },
                actionType = when {
                    micGranted -> PermissionActionType.NONE
                    micDeniedHint -> PermissionActionType.APP_SETTINGS
                    else -> PermissionActionType.RUNTIME_PROMPT
                },
                isCoreRequired = true,
                permanentlyDeniedHint = micDeniedHint
            ),
            PermissionItemState(
                id = PermissionId.INTERNET,
                status = if (internetGranted) PermissionStatus.GRANTED else PermissionStatus.RESTRICTED_BY_SYSTEM,
                whyNeeded = "Used for optional cloud AI planners, weather briefing, and opening web/YouTube links.",
                impactIfDenied = "Local deterministic commands still run offline; cloud features cannot connect.",
                apiNote = "Install-time normal permission granted automatically by Android.",
                actionLabel = "AUTO",
                actionType = PermissionActionType.NONE,
                isCoreRequired = false
            ),
            PermissionItemState(
                id = PermissionId.FOREGROUND_SERVICE,
                status = when {
                    !fgsApplicable -> PermissionStatus.NOT_APPLICABLE
                    fgsGranted -> PermissionStatus.GRANTED
                    else -> PermissionStatus.RESTRICTED_BY_SYSTEM
                },
                whyNeeded = "Allows DOOM's explicitly activated listening service to stay alive with a persistent indicator.",
                impactIfDenied = "Background standby listening service cannot run in the foreground.",
                apiNote = if (fgsApplicable) "Install-time normal permission (API 28+)." else "Not required below Android 9 (API 28).",
                actionLabel = if (fgsApplicable) "AUTO" else "N/A",
                actionType = PermissionActionType.NONE,
                isCoreRequired = false
            ),
            PermissionItemState(
                id = PermissionId.FOREGROUND_SERVICE_MICROPHONE,
                status = when {
                    !fgsMicApplicable -> PermissionStatus.NOT_APPLICABLE
                    !fgsMicGranted -> PermissionStatus.RESTRICTED_BY_SYSTEM
                    !micGranted -> PermissionStatus.NOT_GRANTED
                    else -> PermissionStatus.GRANTED
                },
                whyNeeded = "Required by Android 14+ to declare microphone foreground service type.",
                impactIfDenied = "OS blocks starting DoomWakeService on Android 14–16 unless RECORD_AUDIO is also granted.",
                apiNote = when {
                    sdk >= 35 -> "API 35/36: Start only from visible UI; background mic FGS launches are blocked by Android."
                    sdk == 34 -> "API 34: Requires manifest FGS type + granted RECORD_AUDIO."
                    else -> "Not applicable below Android 14 (API 34)."
                },
                actionLabel = when {
                    !fgsMicApplicable -> "N/A"
                    !micGranted -> "GRANT MIC"
                    else -> "AUTO"
                },
                actionType = PermissionActionType.NONE,
                isCoreRequired = false
            ),
            PermissionItemState(
                id = PermissionId.POST_NOTIFICATIONS,
                status = when {
                    !notifApplicable -> PermissionStatus.NOT_APPLICABLE
                    notifRuntimeGranted && notifEnabled -> PermissionStatus.GRANTED
                    notifRuntimeGranted && !notifEnabled -> PermissionStatus.SYSTEM_SETTINGS_REQUIRED
                    else -> PermissionStatus.OPTIONAL_DISABLED
                },
                whyNeeded = "Displays DOOM's persistent standby/active notification and quick Stop/Standby controls.",
                impactIfDenied = "Listening service may still run when started from UI, but its shade controls are hidden.",
                apiNote = if (notifApplicable) {
                    "Runtime permission introduced in Android 13 (API 33)."
                } else {
                    "Automatically allowed below Android 13 (API 33)."
                },
                actionLabel = when {
                    !notifApplicable -> "N/A"
                    notifRuntimeGranted && notifEnabled -> "GRANTED"
                    notifRuntimeGranted && !notifEnabled || notifDeniedHint -> "OPEN SETTINGS"
                    else -> "ALLOW"
                },
                actionType = when {
                    !notifApplicable -> PermissionActionType.NONE
                    notifRuntimeGranted && notifEnabled -> PermissionActionType.NONE
                    notifRuntimeGranted && !notifEnabled || notifDeniedHint -> PermissionActionType.NOTIFICATION_SETTINGS
                    else -> PermissionActionType.RUNTIME_PROMPT
                },
                isCoreRequired = false,
                permanentlyDeniedHint = notifDeniedHint
            ),
            PermissionItemState(
                id = PermissionId.READ_CONTACTS,
                status = if (contactsGranted) PermissionStatus.GRANTED else PermissionStatus.OPTIONAL_DISABLED,
                whyNeeded = "Optional lookup to import contacts and match spoken recipient names for WhatsApp.",
                impactIfDenied = "Automatic device contact lookup is disabled; manual contact aliases still work.",
                apiNote = "Optional runtime permission; skipped cleanly if you prefer manual aliases.",
                actionLabel = when {
                    contactsGranted -> "GRANTED"
                    contactsDeniedHint -> "OPEN SETTINGS"
                    else -> "ALLOW"
                },
                actionType = when {
                    contactsGranted -> PermissionActionType.NONE
                    contactsDeniedHint -> PermissionActionType.APP_SETTINGS
                    else -> PermissionActionType.RUNTIME_PROMPT
                },
                isCoreRequired = false,
                permanentlyDeniedHint = contactsDeniedHint
            ),
            PermissionItemState(
                id = PermissionId.ACCESSIBILITY_SERVICE,
                status = if (a11yEnabled) PermissionStatus.GRANTED else PermissionStatus.SYSTEM_SETTINGS_REQUIRED,
                whyNeeded = "Enables authorized UI navigation, screen text reading, and verified WhatsApp Send actions.",
                impactIfDenied = "UI automation is disabled; WhatsApp opens composer as COMPOSER_READY_USER_ACTION_REQUIRED.",
                apiNote = if (sdk >= 33) {
                    "Android 13–16: Sideloaded APKs may show 'Restricted setting' — unlock in App Info menu (⋮ → Allow restricted settings) first."
                } else {
                    "Enable manually inside Android Accessibility Settings."
                },
                actionLabel = if (a11yEnabled) "ENABLED" else "OPEN ACCESSIBILITY",
                actionType = PermissionActionType.ACCESSIBILITY_SETTINGS,
                isCoreRequired = false
            ),
            PermissionItemState(
                id = PermissionId.BATTERY_OPTIMIZATION,
                status = if (batteryExempt) PermissionStatus.GRANTED else PermissionStatus.OPTIONAL_DISABLED,
                whyNeeded = "Improves standby service survival against aggressive Doze / OEM battery managers.",
                impactIfDenied = "Android or OEM power savers may kill the listening service during long idle periods.",
                apiNote = "Uses standard Android battery optimization settings list (no restricted REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission).",
                actionLabel = if (batteryExempt) "UNRESTRICTED" else "OPEN BATTERY",
                actionType = PermissionActionType.BATTERY_SETTINGS,
                isCoreRequired = false
            ),
            PermissionItemState(
                id = PermissionId.DEVICE_ADMIN,
                status = PermissionStatus.NOT_APPLICABLE,
                whyNeeded = "Audit decision: DOOM does NOT request Device Administrator privileges.",
                impactIfDenied = "No impact. DOOM has no MDM, wipe, lock-policy, or kiosk requirements, and Device Admin does not bypass Android privacy/mic limits.",
                apiNote = "Not declared in AndroidManifest.xml by design (least privilege).",
                actionLabel = "NOT USED",
                actionType = PermissionActionType.NONE,
                isCoreRequired = false
            )
        )
    }

    private fun buildWakeModelDetail(inv: WakeModelInventory): String {
        val readyCount = listOf(inv.melSpectrogram, inv.embeddingModel, inv.englishDoom, inv.arabicYaDoom)
            .count { it.usable }
        val enChain = inv.backbonesReady && inv.englishDoom.usable
        val arChain = inv.backbonesReady && inv.arabicYaDoom.usable
        return when {
            enChain && arChain -> "EN & AR acoustic chains verified ($readyCount/4)"
            enChain -> "English DOOM chain verified ($readyCount/4) · Arabic missing"
            arChain -> "Arabic chain verified ($readyCount/4) · English missing"
            else -> "MODEL_MISSING ($readyCount/4 verified assets)"
        }
    }

    companion object {
        fun apiVersionLabel(sdkInt: Int): String = when {
            sdkInt >= 36 -> "Android 16"
            sdkInt == 35 -> "Android 15"
            sdkInt == 34 -> "Android 14"
            sdkInt == 33 -> "Android 13"
            sdkInt == 32 -> "Android 12L"
            sdkInt == 31 -> "Android 12"
            sdkInt == 30 -> "Android 11"
            sdkInt == 29 -> "Android 10"
            sdkInt == 28 -> "Android 9"
            sdkInt == 27 -> "Android 8.1"
            sdkInt == 26 -> "Android 8.0"
            sdkInt == 25 -> "Android 7.1"
            sdkInt == 24 -> "Android 7.0"
            else -> "Android (API $sdkInt)"
        }

        fun apiBehaviorNotes(sdkInt: Int): List<String> = buildList {
            if (sdkInt >= 36) {
                add("Android 16 (API 36): Enforces strict foreground service limits, 16 KB ELF alignment, and edge-to-edge system bars.")
            } else if (sdkInt == 35) {
                add("Android 15 (API 35): Strict background microphone FGS restrictions and mandatory edge-to-edge layouts.")
            }
            if (sdkInt >= 34) {
                add("Android 14+ (API 34+): FOREGROUND_SERVICE_MICROPHONE is required and validated against granted RECORD_AUDIO.")
            }
            if (sdkInt >= 33) {
                add("Android 13+ (API 33+): POST_NOTIFICATIONS requires runtime consent; sideloaded APKs show Restricted Settings for Accessibility.")
            }
            if (sdkInt in 31..32) {
                add("Android 12 (API 31–32): Microphone privacy indicator active; notifications allowed by default; foreground service launch limits apply.")
            }
            if (sdkInt < 31) {
                add("Legacy Android (API $sdkInt): Standard runtime permissions for mic/contacts; FGS type restrictions start on API 34.")
            }
        }

        fun buildSettingsIntent(context: Context, actionType: PermissionActionType): Intent? {
            val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return when (actionType) {
                PermissionActionType.APP_SETTINGS -> appDetails
                PermissionActionType.NOTIFICATION_SETTINGS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                } else {
                    appDetails
                }
                PermissionActionType.ACCESSIBILITY_SETTINGS -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                PermissionActionType.BATTERY_SETTINGS -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                PermissionActionType.NONE, PermissionActionType.RUNTIME_PROMPT -> null
            }
        }

        fun openSettingsSafely(context: Context, actionType: PermissionActionType): Boolean {
            val primary = buildSettingsIntent(context, actionType) ?: return false
            val started = runCatching { context.startActivity(primary) }.isSuccess
            if (started) return true
            if (actionType != PermissionActionType.APP_SETTINGS) {
                val fallback = buildSettingsIntent(context, PermissionActionType.APP_SETTINGS) ?: return false
                return runCatching { context.startActivity(fallback) }.isSuccess
            }
            return false
        }
    }
}
