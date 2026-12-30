package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.permissions.OnboardingStep
import com.example.permissions.PermissionActionType
import com.example.permissions.PermissionId
import com.example.permissions.PermissionStatus
import com.example.permissions.ReadinessEvaluator
import com.example.permissions.RequestedPermissionFlags
import com.example.permissions.SystemPermissionEnvironment
import com.example.permissions.SystemPermissionManager
import com.example.voice.WakeModelAvailability
import com.example.voice.WakeModelInventory
import com.example.voice.WakeModelSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnboardingAndPermissionTests {

    private class FakePermissionEnv(
        override var sdkInt: Int = 36,
        override var supportedAbis: List<String> = listOf("arm64-v8a"),
        override var deviceModel: String = "Test Pixel",
        override var totalRamMb: Long = 6144L,
        val grantedPermissions: MutableSet<String> = mutableSetOf(
            Manifest.permission.INTERNET,
            Manifest.permission.FOREGROUND_SERVICE,
            "android.permission.FOREGROUND_SERVICE_MICROPHONE"
        ),
        var notificationsEnabled: Boolean = true,
        var accessibilityEnabled: Boolean = false,
        var batteryExempt: Boolean = false,
        var micHardware: Boolean = true,
        var speechAvailable: Boolean = true,
        var ttsAvailable: Boolean = true,
        var liteRtAvailable: Boolean = true,
        var dbReady: Boolean = true,
        var modelInventory: WakeModelInventory = missingModelsInventory()
    ) : SystemPermissionEnvironment {
        override fun isPermissionGranted(permission: String): Boolean = permission in grantedPermissions
        override fun isNotificationsEnabled(): Boolean = notificationsEnabled
        override fun isAccessibilityEnabled(): Boolean = accessibilityEnabled
        override fun isIgnoringBatteryOptimizations(): Boolean = batteryExempt
        override fun hasMicrophoneHardware(): Boolean = micHardware
        override fun isSpeechRecognitionAvailable(): Boolean = speechAvailable
        override fun hasTtsEngine(): Boolean = ttsAvailable
        override fun isLiteRtRuntimeAvailable(): Boolean = liteRtAvailable
        override fun isDatabaseReady(): Boolean = dbReady
        override fun inspectWakeModels(): WakeModelInventory = modelInventory
        override fun isPermissionPermanentlyDeniedHint(permission: String, requestedOnce: Boolean): Boolean =
            requestedOnce && permission !in grantedPermissions
    }

    @Test
    fun freshInstallDefaultsToOnboardingIncomplete() {
        val defaults = com.example.data.DoomPreferences()
        assertFalse(defaults.onboardingCompleted)
        assertEquals(0, defaults.onboardingLastStep)
        assertFalse(defaults.optionalIntegrationsReviewed)
        assertFalse(defaults.requestedMicOnce)
        assertFalse(defaults.textOnlyModeAcknowledged)
    }

    @Test
    fun returningUserPersistsCompletedOnboardingState() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = PreferencesRepository(ctx)
        val initial = repo.preferences.first()
        try {
            repo.setOnboardingLastStep(OnboardingStep.READINESS.index)
            repo.setOptionalIntegrationsReviewed(true)
            repo.setRequestedMicOnce(true)
            repo.setOnboardingCompleted(true)

            val loaded = repo.preferences.first()
            assertTrue(loaded.onboardingCompleted)
            assertEquals(OnboardingStep.READINESS.index, loaded.onboardingLastStep)
            assertTrue(loaded.optionalIntegrationsReviewed)
            assertTrue(loaded.requestedMicOnce)
        } finally {
            repo.setOnboardingLastStep(initial.onboardingLastStep)
            repo.setOptionalIntegrationsReviewed(initial.optionalIntegrationsReviewed)
            repo.setRequestedMicOnce(initial.requestedMicOnce)
            repo.setOnboardingCompleted(initial.onboardingCompleted)
        }
    }

    @Test
    fun micPermissionGrantedUnlocksVoiceAndFgsButNotMissingModels() {
        val env = FakePermissionEnv(sdkInt = 36).apply {
            grantedPermissions.add(Manifest.permission.RECORD_AUDIO)
        }
        val mgr = SystemPermissionManager(env)
        val compat = mgr.inspectCompatibility()
        val perms = mgr.inspectPermissions()
        val readiness = ReadinessEvaluator.evaluate(compat, perms, env.modelInventory)

        assertTrue(readiness.coreAssistantReady)
        assertTrue(readiness.voiceInputReady)
        assertTrue(readiness.foregroundMicServiceReady)
        assertFalse(readiness.modelsAvailable)
        assertFalse(readiness.wakeWordReady)
        assertTrue(readiness.canEnterMainApp)
        assertTrue(readiness.wakeWordStatusMessage.contains("MODEL_MISSING"))
    }

    @Test
    fun micPermissionDeniedBlocksEntryUntilTextOnlyAcknowledged() {
        val env = FakePermissionEnv(sdkInt = 36)
        val mgr = SystemPermissionManager(env)
        val compat = mgr.inspectCompatibility()
        val perms = mgr.inspectPermissions()

        val blocked = ReadinessEvaluator.evaluate(compat, perms, env.modelInventory, textOnlyModeAcknowledged = false)
        assertTrue(blocked.coreAssistantReady)
        assertFalse(blocked.voiceInputReady)
        assertFalse(blocked.wakeWordReady)
        assertFalse(blocked.canEnterMainApp)
        assertTrue(blocked.blockingReasons.isNotEmpty())

        val acknowledged = ReadinessEvaluator.evaluate(compat, perms, env.modelInventory, textOnlyModeAcknowledged = true)
        assertTrue(acknowledged.canEnterMainApp)
        assertFalse(acknowledged.voiceInputReady)
        assertFalse(acknowledged.wakeWordReady)
    }

    @Test
    fun deniedPermissionAfterPromptSwitchesActionToAppSettingsNoLoop() {
        val env = FakePermissionEnv(sdkInt = 36)
        val mgr = SystemPermissionManager(env)

        val beforePrompt = mgr.inspectPermissions(RequestedPermissionFlags(requestedMicOnce = false))
            .first { it.id == PermissionId.RECORD_AUDIO }
        assertEquals(PermissionActionType.RUNTIME_PROMPT, beforePrompt.actionType)
        assertFalse(beforePrompt.permanentlyDeniedHint)

        val afterPromptDenied = mgr.inspectPermissions(RequestedPermissionFlags(requestedMicOnce = true))
            .first { it.id == PermissionId.RECORD_AUDIO }
        assertEquals(PermissionActionType.APP_SETTINGS, afterPromptDenied.actionType)
        assertTrue(afterPromptDenied.permanentlyDeniedHint)
        assertEquals("OPEN SETTINGS", afterPromptDenied.actionLabel)
    }

    @Test
    fun backgroundPermissionRevocationIsDetectedOnReAudit() {
        val env = FakePermissionEnv(sdkInt = 35).apply {
            grantedPermissions.add(Manifest.permission.RECORD_AUDIO)
            modelInventory = verifiedEnglishModelInventory()
        }
        val mgr = SystemPermissionManager(env)
        val initial = ReadinessEvaluator.evaluate(mgr.inspectCompatibility(), mgr.inspectPermissions(), env.modelInventory)
        assertTrue(initial.voiceInputReady)
        assertTrue(initial.wakeWordReady)

        // Simulate user revoking mic permission in Android Settings while app is backgrounded.
        env.grantedPermissions.remove(Manifest.permission.RECORD_AUDIO)
        val afterResume = ReadinessEvaluator.evaluate(mgr.inspectCompatibility(), mgr.inspectPermissions(), env.modelInventory)
        assertFalse(afterResume.voiceInputReady)
        assertFalse(afterResume.foregroundMicServiceReady)
        assertFalse(afterResume.wakeWordReady)
    }

    @Test
    fun returningFromAndroidSettingsUpdatesAccessibilityNotificationsAndBattery() {
        val env = FakePermissionEnv(sdkInt = 34).apply {
            grantedPermissions.add(Manifest.permission.RECORD_AUDIO)
            notificationsEnabled = false
            accessibilityEnabled = false
            batteryExempt = false
        }
        val mgr = SystemPermissionManager(env)
        val before = mgr.inspectPermissions().associateBy { it.id }
        assertEquals(PermissionStatus.SYSTEM_SETTINGS_REQUIRED, before[PermissionId.ACCESSIBILITY_SERVICE]?.status)
        assertEquals(PermissionStatus.OPTIONAL_DISABLED, before[PermissionId.POST_NOTIFICATIONS]?.status)
        assertEquals(PermissionStatus.OPTIONAL_DISABLED, before[PermissionId.BATTERY_OPTIMIZATION]?.status)

        // Simulate user returning after enabling them in system Settings.
        env.grantedPermissions.add("android.permission.POST_NOTIFICATIONS")
        env.notificationsEnabled = true
        env.accessibilityEnabled = true
        env.batteryExempt = true

        val after = mgr.inspectPermissions().associateBy { it.id }
        assertEquals(PermissionStatus.GRANTED, after[PermissionId.ACCESSIBILITY_SERVICE]?.status)
        assertEquals(PermissionStatus.GRANTED, after[PermissionId.POST_NOTIFICATIONS]?.status)
        assertEquals(PermissionStatus.GRANTED, after[PermissionId.BATTERY_OPTIMIZATION]?.status)
    }

    @Test
    fun androidApiMatrix31Through36AppliesExactRules() {
        val apis = listOf(31, 33, 34, 35, 36)
        for (sdk in apis) {
            val env = FakePermissionEnv(sdkInt = sdk).apply {
                grantedPermissions.add(Manifest.permission.RECORD_AUDIO)
            }
            val mgr = SystemPermissionManager(env)
            val perms = mgr.inspectPermissions().associateBy { it.id }

            // POST_NOTIFICATIONS: N/A on API 31, optional runtime on API 33-36.
            val notifStatus = perms[PermissionId.POST_NOTIFICATIONS]?.status
            if (sdk < 33) {
                assertEquals("API $sdk notif", PermissionStatus.NOT_APPLICABLE, notifStatus)
            } else {
                assertEquals("API $sdk notif", PermissionStatus.OPTIONAL_DISABLED, notifStatus)
            }

            // FOREGROUND_SERVICE_MICROPHONE: N/A on API 31/33, granted on API 34-36 when mic granted.
            val fgsMicStatus = perms[PermissionId.FOREGROUND_SERVICE_MICROPHONE]?.status
            if (sdk < 34) {
                assertEquals("API $sdk fgsMic", PermissionStatus.NOT_APPLICABLE, fgsMicStatus)
            } else {
                assertEquals("API $sdk fgsMic", PermissionStatus.GRANTED, fgsMicStatus)
            }

            // Device Admin must ALWAYS be NOT_APPLICABLE / NONE across every API level.
            val admin = perms[PermissionId.DEVICE_ADMIN]!!
            assertEquals(PermissionStatus.NOT_APPLICABLE, admin.status)
            assertEquals(PermissionActionType.NONE, admin.actionType)
        }
    }

    @Test
    fun optionalIntegrationsSkippedDoNotBlockMainEntry() {
        val env = FakePermissionEnv(sdkInt = 36).apply {
            grantedPermissions.add(Manifest.permission.RECORD_AUDIO)
            accessibilityEnabled = false
            batteryExempt = false
        }
        val mgr = SystemPermissionManager(env)
        val readiness = ReadinessEvaluator.evaluate(mgr.inspectCompatibility(), mgr.inspectPermissions(), env.modelInventory)

        assertTrue(readiness.canEnterMainApp)
        assertFalse(readiness.accessibilityReady)
        assertFalse(readiness.optionalIntegrationsReady)
        assertTrue(readiness.optionalWarnings.any { it.contains("Accessibility") })
        assertTrue(readiness.optionalWarnings.any { it.contains("Contacts") })
    }

    @Test
    fun verifiedWakeModelsReportReadyOnlyWhenBackbonesAndHeadExist() {
        val env = FakePermissionEnv(sdkInt = 36).apply {
            grantedPermissions.add(Manifest.permission.RECORD_AUDIO)
            modelInventory = verifiedEnglishModelInventory()
        }
        val mgr = SystemPermissionManager(env)
        val ready = ReadinessEvaluator.evaluate(mgr.inspectCompatibility(), mgr.inspectPermissions(), env.modelInventory)
        assertTrue(ready.modelsAvailable)
        assertTrue(ready.wakeWordReady)
        assertEquals("READY (ENGLISH ONLY · ARABIC MISSING)", ready.wakeWordStatusMessage)
    }

    @Test
    fun officialSettingsIntentsResolveExpectedActions() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val appSettings = SystemPermissionManager.buildSettingsIntent(ctx, PermissionActionType.APP_SETTINGS)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appSettings?.action)

        val a11ySettings = SystemPermissionManager.buildSettingsIntent(ctx, PermissionActionType.ACCESSIBILITY_SETTINGS)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, a11ySettings?.action)

        val batterySettings = SystemPermissionManager.buildSettingsIntent(ctx, PermissionActionType.BATTERY_SETTINGS)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, batterySettings?.action)

        val notifSettings = SystemPermissionManager.buildSettingsIntent(ctx, PermissionActionType.NOTIFICATION_SETTINGS)
        assertNotNull(notifSettings)
    }

    @Test
    fun packagedManifestExcludesUnusedAndRestrictedPermissions() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions?.toSet().orEmpty()

        assertFalse("VIBRATE should be removed", "android.permission.VIBRATE" in requested)
        assertFalse("SYSTEM_ALERT_WINDOW must not be declared", "android.permission.SYSTEM_ALERT_WINDOW" in requested)
        assertFalse(
            "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS must not be declared",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in requested
        )
        assertFalse("BIND_DEVICE_ADMIN must not be declared", "android.permission.BIND_DEVICE_ADMIN" in requested)
        assertTrue("RECORD_AUDIO required", Manifest.permission.RECORD_AUDIO in requested)
        assertTrue("FOREGROUND_SERVICE required", Manifest.permission.FOREGROUND_SERVICE in requested)
    }

    companion object {
        private fun missingModelsInventory(): WakeModelInventory = WakeModelInventory(
            melSpectrogram = WakeModelAvailability("melspectrogram.tflite", "Mel Extractor", present = false, valid = false),
            embeddingModel = WakeModelAvailability("embedding_model.tflite", "Embedding Backbone", present = false, valid = false),
            englishDoom = WakeModelAvailability("doom_en.tflite", "DOOM (EN)", present = false, valid = false),
            arabicYaDoom = WakeModelAvailability("ya_doom_ar.tflite", "يا دوم (AR)", present = false, valid = false)
        )

        private fun verifiedEnglishModelInventory(): WakeModelInventory = WakeModelInventory(
            melSpectrogram = WakeModelAvailability("melspectrogram.tflite", "Mel Extractor", present = true, valid = true, source = WakeModelSource.PRIVATE_STORAGE),
            embeddingModel = WakeModelAvailability("embedding_model.tflite", "Embedding Backbone", present = true, valid = true, source = WakeModelSource.PRIVATE_STORAGE),
            englishDoom = WakeModelAvailability("doom_en.tflite", "DOOM (EN)", present = true, valid = true, source = WakeModelSource.PRIVATE_STORAGE),
            arabicYaDoom = WakeModelAvailability("ya_doom_ar.tflite", "يا دوم (AR)", present = false, valid = false)
        )
    }
}
