package com.example.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.voice.WakeDiagnosticCode
import com.example.voice.WakeModelAvailability
import com.example.voice.WakeModelInventory
import com.example.voice.WakeModelSource
import com.example.voice.WakeWordConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantIntegrationTests {

    private class FakeHotwordEnv(
        override var sdkInt: Int = 36,
        var micGranted: Boolean = true,
        var visActive: Boolean = false,
        var privileged: Boolean = false,
        var captureHotword: Boolean = false,
        var inventory: WakeModelInventory = missingModelsInventory()
    ) : HotwordEnvironment {
        override fun hasRecordAudioPermission(): Boolean = micGranted
        override fun isVoiceInteractionServiceActive(): Boolean = visActive
        override fun isPrivilegedSystemApp(): Boolean = privileged
        override fun hasCaptureAudioHotwordPermission(): Boolean = captureHotword
        override fun inspectWakeModels(): WakeModelInventory = inventory
    }

    private class FakeAssistantEnv(
        override var sdkInt: Int = 36,
        override var packageName: String = "com.aistudio.doctordoom.xvrktm",
        var roleAvailable: Boolean = true,
        var roleHeld: Boolean = false,
        var visActive: Boolean = false,
        var roleIntent: Intent? = Intent("android.app.role.action.REQUEST_ROLE"),
        var secureSettings: MutableMap<String, String?> = mutableMapOf(),
        var micGranted: Boolean = true,
        var notifGranted: Boolean = true,
        var batteryExempt: Boolean = false,
        var wakeRunning: Boolean = false,
        var hotwordEnv: FakeHotwordEnv = FakeHotwordEnv()
    ) : AssistantEnvironment {
        override fun isRoleAssistantAvailable(): Boolean = roleAvailable
        override fun isRoleAssistantHeld(): Boolean = roleHeld
        override fun createRequestRoleIntent(): Intent? = if (roleAvailable) roleIntent else null
        override fun isVoiceInteractionServiceActive(): Boolean = visActive
        override fun getSecureSetting(key: String): String? = secureSettings[key]
        override fun hasRecordAudioPermission(): Boolean = micGranted
        override fun hasPostNotificationsPermission(): Boolean = notifGranted
        override fun isIgnoringBatteryOptimizations(): Boolean = batteryExempt
        override fun isWakeServiceRunning(): Boolean = wakeRunning
        override fun detectHotword(config: WakeWordConfig): HotwordCapabilitySnapshot =
            HotwordCapabilityDetector(hotwordEnv).detect(config)
        override fun canResolveIntent(intent: Intent): Boolean =
            intent.action == Settings.ACTION_VOICE_INPUT_SETTINGS
    }

    @Before
    fun resetState() {
        AssistantServiceState.resetForTest()
    }

    @Test
    fun roleEligibilityAndRequestFlowOnApi29Plus() {
        val env = FakeAssistantEnv(sdkInt = 34, roleAvailable = true, roleHeld = false)
        val mgr = AssistantRoleManager(env)

        val status = mgr.inspectStatus()
        assertTrue(status.roleApiSupported)
        assertTrue(status.roleAvailable)
        assertEquals(AssistantRoleState.UNSET, status.roleState)
        assertNotNull(mgr.createRequestRoleIntent())
    }

    @Test
    fun legacyApi24To28FallsBackToAssistantSettings() {
        val env = FakeAssistantEnv(sdkInt = 28, roleAvailable = false, roleHeld = false)
        val mgr = AssistantRoleManager(env)

        val status = mgr.inspectStatus()
        assertFalse(status.roleApiSupported)
        assertNull(mgr.createRequestRoleIntent())
        assertEquals(Settings.ACTION_VOICE_INPUT_SETTINGS, mgr.createAssistantSettingsIntent().action)
    }

    @Test
    fun detectsDoomActiveDefaultVersusOtherAssistant() {
        val doomEnv = FakeAssistantEnv(roleHeld = true, visActive = true)
        val doomSnap = AssistantRoleManager(doomEnv).inspectStatus()
        assertEquals(AssistantRoleState.ACTIVE_DEFAULT, doomSnap.roleState)
        assertTrue(doomSnap.isDoomDefaultAssistant)

        val otherEnv = FakeAssistantEnv(
            roleHeld = false,
            visActive = false,
            secureSettings = mutableMapOf(
                AssistantRoleManager.SETTING_VOICE_INTERACTION_SERVICE to
                    "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService"
            )
        )
        val otherSnap = AssistantRoleManager(otherEnv).inspectStatus()
        assertEquals(AssistantRoleState.OTHER_ASSISTANT_SELECTED, otherSnap.roleState)
        assertEquals("com.google.android.googlequicksearchbox", otherSnap.defaultAssistantPackage)
        assertFalse(otherSnap.isDoomDefaultAssistant)
    }

    @Test
    fun voiceInteractionServiceLifecycleInitReadyShutdownAndRecreation() {
        val controller = Robolectric.buildService(DoomVoiceInteractionService::class.java)
        val service = controller.create().get()
        assertTrue(AssistantServiceState.voiceInteractionServiceBound.value)
        assertFalse(service.isAssistantReady())

        service.onReady()
        assertTrue(service.isAssistantReady())
        assertTrue(AssistantServiceState.voiceInteractionServiceBound.value)

        service.onShutdown()
        assertFalse(service.isAssistantReady())
        assertFalse(AssistantServiceState.voiceInteractionServiceBound.value)

        controller.destroy()
        assertFalse(AssistantServiceState.voiceInteractionServiceBound.value)

        // Recreation cleanly re-binds state.
        val recreated = Robolectric.buildService(DoomVoiceInteractionService::class.java).create().get()
        recreated.onReady()
        assertTrue(recreated.isAssistantReady())
        assertTrue(AssistantServiceState.voiceInteractionServiceBound.value)
    }

    @Test
    fun voiceInteractionSessionLifecycleAndWakeSleepContracts() {
        val spoken = mutableListOf<String>()
        var dismissed = false
        val invocations = mutableListOf<AssistantInvocationEvent>()

        val sessionController = AssistantSessionController(
            onSpeakGreeting = { spoken += it },
            onEmitInvocation = { invocations += it },
            onDismissRequested = { dismissed = true }
        )

        sessionController.onShow(Bundle(), showFlags = 1)
        assertTrue(sessionController.isVisible)
        assertTrue(AssistantServiceState.sessionVisible.value)

        sessionController.onHandleAssist("com.example.browser · webUri")
        assertEquals("com.example.browser · webUri", sessionController.lastAssistSummary)

        // Wake phrase English & Arabic
        assertEquals("YES SIR.", sessionController.handleUtterance("DOOM", preferArabic = false))
        assertEquals("أوامرك، مستر دوم جاهز.", sessionController.handleUtterance("يا دوم", preferArabic = true))

        // Sleep phrase dismisses session cleanly
        val sleepEn = sessionController.handleUtterance("DOOM OFF", preferArabic = false)
        assertTrue(sleepEn.contains("Standing by", ignoreCase = true))
        assertTrue(dismissed)

        dismissed = false
        val sleepAr = sessionController.handleUtterance("دوم اقفل", preferArabic = true)
        assertTrue(sleepAr.contains("مستر دوم"))
        assertTrue(dismissed)

        // Hide & destroy lifecycle
        sessionController.onHide()
        assertFalse(sessionController.isVisible)
        assertFalse(AssistantServiceState.sessionVisible.value)

        sessionController.onDestroy()
        assertTrue(sessionController.isDestroyed)
        assertTrue(spoken.size >= 4)
    }

    @Test
    fun hotwordCapabilityHonestlyReportsUnavailableHardwareDsp() {
        val missingEnv = FakeHotwordEnv(micGranted = true, privileged = false, captureHotword = false, inventory = missingModelsInventory())
        val missingSnap = HotwordCapabilityDetector(missingEnv).detect()
        assertFalse(missingSnap.hardwareHotwordAvailable)
        assertEquals(HotwordBackendMode.FOREGROUND_MODEL_MISSING, missingSnap.backendMode)

        val readyEnv = FakeHotwordEnv(micGranted = true, privileged = false, captureHotword = false, inventory = readyModelsInventory())
        val readySnap = HotwordCapabilityDetector(readyEnv).detect()
        assertFalse(readySnap.hardwareHotwordAvailable)
        assertEquals(HotwordBackendMode.FOREGROUND_LITERT_READY, readySnap.backendMode)
        assertTrue(readySnap.wakeModelReady)
        assertTrue(readySnap.usableWakePhrases.contains("DOOM"))
    }

    @Test
    fun permissionRevocationSwitchesHotwordToManualOnly() {
        val env = FakeAssistantEnv(
            micGranted = false,
            hotwordEnv = FakeHotwordEnv(micGranted = false, inventory = readyModelsInventory())
        )
        val snap = AssistantRoleManager(env).inspectStatus()
        assertFalse(snap.hasMicrophonePermission)
        assertEquals(HotwordBackendMode.MANUAL_INVOCATION_ONLY, snap.hotwordCapability.backendMode)
    }

    @Test
    fun bootReceiverRefreshesStateWithoutCrashing() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val receiver = DoomAssistantBootReceiver()
        receiver.onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(AssistantServiceState.lastServiceEvent.value.contains("Boot completed"))

        receiver.onReceive(ctx, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertTrue(AssistantServiceState.lastServiceEvent.value.contains("App updated"))
    }

    companion object {
        private fun missingModelsInventory(): WakeModelInventory = WakeModelInventory(
            melSpectrogram = missing("melspectrogram.tflite", "Melspectrogram"),
            embeddingModel = missing("embedding_model.tflite", "Embedding"),
            englishDoom = missing("doom_en.tflite", "DOOM"),
            arabicYaDoom = missing("ya_doom_ar.tflite", "يا دوم")
        )

        private fun readyModelsInventory(): WakeModelInventory = WakeModelInventory(
            melSpectrogram = ready("melspectrogram.tflite", "Melspectrogram"),
            embeddingModel = ready("embedding_model.tflite", "Embedding"),
            englishDoom = ready("doom_en.tflite", "DOOM"),
            arabicYaDoom = ready("ya_doom_ar.tflite", "يا دوم")
        )

        private fun missing(file: String, name: String) = WakeModelAvailability(
            fileName = file,
            displayName = name,
            present = false,
            valid = false,
            source = WakeModelSource.NONE,
            detail = "missing",
            diagnosticCode = WakeDiagnosticCode.FILE_MISSING
        )

        private fun ready(file: String, name: String) = WakeModelAvailability(
            fileName = file,
            displayName = name,
            present = true,
            valid = true,
            source = WakeModelSource.PRIVATE_STORAGE,
            sizeBytes = 1024L,
            detail = "ready",
            diagnosticCode = WakeDiagnosticCode.OK,
            manifestPresent = true,
            manifestValid = true
        )
    }
}
