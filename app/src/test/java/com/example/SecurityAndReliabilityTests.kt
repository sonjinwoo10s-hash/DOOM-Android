package com.example

import android.app.Application
import android.content.Intent
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.automation.WhatsAppAutomator
import com.example.automation.WhatsAppBridge
import com.example.data.ContactAliasEntity
import com.example.data.CustomProviderClient
import com.example.data.DoomDatabase
import com.example.data.HostResolver
import com.example.data.ProviderEntity
import com.example.engine.ExecutionPlan
import com.example.engine.PlanExecutor
import com.example.engine.PlanStep
import com.example.engine.StepExecutionOutcome
import com.example.engine.StepStatus
import com.example.security.SecretVault
import com.example.voice.DoomSpeechState
import com.example.voice.DoomWakeService
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityAndReliabilityTests {

    private class FakeWhatsAppBridge(
        var installedPkg: String? = "com.whatsapp",
        var openDirectOk: Boolean = true,
        var launchOk: Boolean = true,
        var accessibilityReady: Boolean = true,
        var sensitive: Boolean = false,
        var sendClicked: Boolean = true,
        var openGroupOk: Boolean = true,
        var typeOk: Boolean = true,
        var draftAfterSend: String = "",
        var snippetVisible: Boolean = true
    ) : WhatsAppBridge {
        var clickSendCalls = 0
        override fun resolveInstalledPackage(): String? = installedPkg
        override fun openDirectComposer(pkg: String, phoneDigits: String, message: String): Boolean = openDirectOk
        override fun launchWhatsApp(pkg: String): Boolean = launchOk
        override fun isAccessibilityReady(): Boolean = accessibilityReady
        override fun isSensitiveScreen(): Boolean = sensitive
        override fun clickSend(): Boolean { clickSendCalls++; return sendClicked }
        override fun openGroupChat(groupName: String): Boolean = openGroupOk
        override fun typeDraft(message: String): Boolean = typeOk
        override fun getComposerDraft(): String = draftAfterSend
        override fun containsMessageSnippet(snippet: String): Boolean = snippetVisible
    }

    private val contactAhmed = ContactAliasEntity(
        id = "c1",
        displayName = "Ahmed",
        aliasesCsv = "أحمد,احمد,ahmed",
        phoneNumber = "+201012345678",
        isWhatsAppGroup = false
    )

    private val groupFamily = ContactAliasEntity(
        id = "g1",
        displayName = "Family",
        aliasesCsv = "العائلة,البيت",
        phoneNumber = "",
        isWhatsAppGroup = true
    )

    private val passThroughVault = object : SecretVault {
        override fun encrypt(plaintext: String): String = "enc:$plaintext"
        override fun decrypt(encoded: String): String = encoded.removePrefix("enc:")
    }

    // 1. WhatsApp draft-only outcome must NEVER report SUCCEEDED.
    @Test
    fun whatsApp_draftOnlyWithoutAccessibility_returnsComposerReadyNotSucceeded() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val bridge = FakeWhatsAppBridge(accessibilityReady = false)
        val automator = WhatsAppAutomator(ctx, bridge = bridge, uiRenderDelayMs = 0L, postSendVerifyDelayMs = 0L)

        val outcome = automator.sendDirectOrGroup(
            planId = "p1", stepIndex = 0, recipientQuery = "Ahmed", message = "Hello", isGroup = false,
            savedContacts = listOf(contactAhmed)
        )
        assertTrue(outcome is StepExecutionOutcome.ComposerReady)
        assertTrue((outcome as StepExecutionOutcome.ComposerReady).detail.contains("COMPOSER_READY_USER_ACTION_REQUIRED"))
        assertEquals(0, bridge.clickSendCalls)

        val executor = PlanExecutor(stepRunner = { _, _ -> outcome }, onStateChanged = {})
        val plan = ExecutionPlan("p1", "msg", "local", "Local Core", "WA", "", listOf(
            PlanStep(0, "send_message", "Send", mapOf("recipient" to "Ahmed", "message" to "Hello")),
            PlanStep(1, "open_app", "Followup", mapOf("app" to "chrome"))
        ))
        val state = executor.run(plan)
        assertEquals("COMPOSER_READY_USER_ACTION_REQUIRED", state.overallStatus)
        assertEquals(StepStatus.COMPOSER_READY_USER_ACTION_REQUIRED, state.results[0].status)
        assertEquals(StepStatus.SKIPPED, state.results[1].status)
    }

    // 2. WhatsApp verified send outcome (direct & group).
    @Test
    fun whatsApp_verifiedSend_requiresClearedDraftAndVisibleSnippet() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val directBridge = FakeWhatsAppBridge(accessibilityReady = true, sendClicked = true, draftAfterSend = "", snippetVisible = true)
        val directAuto = WhatsAppAutomator(ctx, directBridge, 0L, 0L)
        val directOutcome = directAuto.sendDirectOrGroup("p2", 0, "أحمد", "السلام عليكم", false, listOf(contactAhmed))
        assertTrue(directOutcome is StepExecutionOutcome.Succeeded)
        assertTrue((directOutcome as StepExecutionOutcome.Succeeded).detail.contains("VERIFIED_SENT"))

        val groupBridge = FakeWhatsAppBridge(accessibilityReady = true, sendClicked = true, draftAfterSend = "", snippetVisible = true)
        val groupAuto = WhatsAppAutomator(ctx, groupBridge, 0L, 0L)
        val groupOutcome = groupAuto.sendDirectOrGroup("p3", 0, "العائلة", "صباح الخير", true, listOf(groupFamily))
        assertTrue(groupOutcome is StepExecutionOutcome.Succeeded)
        assertTrue((groupOutcome as StepExecutionOutcome.Succeeded).detail.contains("VERIFIED_SENT"))
    }

    // 3. WhatsApp uncertain send outcome (no auto-retry) & missing send button.
    @Test
    fun whatsApp_uncertainWhenVerificationFails_andComposerReadyWhenSendMissing() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val unverifiedBridge = FakeWhatsAppBridge(accessibilityReady = true, sendClicked = true, draftAfterSend = "", snippetVisible = false)
        val unverifiedAuto = WhatsAppAutomator(ctx, unverifiedBridge, 0L, 0L)
        val uncertain = unverifiedAuto.sendDirectOrGroup("p4", 0, "Ahmed", "Ping", false, listOf(contactAhmed))
        assertTrue(uncertain is StepExecutionOutcome.Uncertain)
        assertEquals(1, unverifiedBridge.clickSendCalls)

        val missingBtnBridge = FakeWhatsAppBridge(accessibilityReady = true, sendClicked = false)
        val missingBtnAuto = WhatsAppAutomator(ctx, missingBtnBridge, 0L, 0L)
        val composer = missingBtnAuto.sendDirectOrGroup("p5", 0, "Family", "Hi group", true, listOf(groupFamily))
        assertTrue(composer is StepExecutionOutcome.ComposerReady)
    }

    // 4. Room MIGRATION_1_2 preserves all v1 rows and supports v2 tables cleanly.
    @Test
    fun roomMigration_1to2_preservesV1DataAndCreatesV2Tables() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "migration_test_${System.nanoTime()}.db"

        // Build a real SQLite v1 database with legacy tables and representative user data.
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(ctx)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE `memories` (`id` TEXT NOT NULL, `category` TEXT NOT NULL, `key` TEXT NOT NULL, `value` TEXT NOT NULL, `updatedDate` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE `routines` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `kind` TEXT NOT NULL, `builtinType` TEXT NOT NULL, `text` TEXT NOT NULL, `triggerType` TEXT NOT NULL, `scheduleLabel` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `quiet` INTEGER NOT NULL, `isSystem` INTEGER NOT NULL, `runs` INTEGER NOT NULL, `lastRunMillis` INTEGER NOT NULL, `lastResult` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE `tasks` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `prompt` TEXT NOT NULL, `agent` TEXT NOT NULL, `status` TEXT NOT NULL, `budgetMinutes` INTEGER NOT NULL, `result` TEXT NOT NULL, `error` TEXT NOT NULL, `eventsLog` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE `chat_messages` (`id` TEXT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `toolSummary` TEXT NOT NULL, PRIMARY KEY(`id`))")

                    db.execSQL("INSERT INTO memories VALUES ('m1','identity','city','Cairo','2026-12-01')")
                    db.execSQL("INSERT INTO routines VALUES ('r1','Morning','builtin','briefing','Hi','startup','Launch',1,0,1,3,1000,'ran')")
                    db.execSQL("INSERT INTO tasks VALUES ('t1','Research','Query','researcher','done',5,'OK','','log',100,200)")
                    db.execSQL("INSERT INTO chat_messages VALUES ('msg1','user','Hello Doom',300,'')")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val rawDb = FrameworkSQLiteOpenHelperFactory().create(helperConfig).writableDatabase
        DoomDatabase.MIGRATION_1_2.migrate(rawDb)

        // Verify v1 rows survived intact.
        rawDb.query("SELECT value FROM memories WHERE id='m1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("Cairo", c.getString(0))
        }
        rawDb.query("SELECT name, runs FROM routines WHERE id='r1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("Morning", c.getString(0)); assertEquals(3, c.getInt(1))
        }
        rawDb.query("SELECT title FROM tasks WHERE id='t1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("Research", c.getString(0))
        }
        rawDb.query("SELECT text FROM chat_messages WHERE id='msg1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("Hello Doom", c.getString(0))
        }

        // Verify v2 tables exist and persist encrypted credentials, contacts, and execution plans.
        rawDb.execSQL("INSERT INTO providers VALUES ('prov1','OpenRouter','https://openrouter.ai/api/v1','gpt-4o-mini','openai_chat','v1:iv:ct','1234',0,1,1,1024,30,'OK',120,500)")
        rawDb.execSQL("INSERT INTO contact_aliases VALUES ('c1','Ahmed','أحمد,ahmed','+201000',0,'friend',2,600)")
        rawDb.execSQL("INSERT INTO execution_plans VALUES ('pl1','open youtube','local','Local Core','SUCCEEDED','Done','[]','[]',700,800)")

        rawDb.query("SELECT encryptedApiKey, keyLast4 FROM providers WHERE id='prov1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("v1:iv:ct", c.getString(0)); assertEquals("1234", c.getString(1))
        }
        rawDb.query("SELECT displayName FROM contact_aliases WHERE id='c1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("Ahmed", c.getString(0))
        }
        rawDb.query("SELECT status FROM execution_plans WHERE id='pl1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals("SUCCEEDED", c.getString(0))
        }
        rawDb.close()
        ctx.deleteDatabase(dbName)
    }

    // 5. HTTP redirect rejection (never follows redirects or leaks Authorization header).
    @Test
    fun customProviderClient_rejectsHttpRedirectAndDisablesAutoFollow() = runBlocking {
        var observedAutoFollow = true
        var observedAuthHeader: String? = null
        val publicResolver = HostResolver { listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34.toByte()))) }
        val client = CustomProviderClient(
            vault = passThroughVault,
            hostResolver = publicResolver,
            connectionFactory = { url ->
                object : HttpURLConnection(URL(url)) {
                    override fun connect() = Unit
                    override fun disconnect() = Unit
                    override fun usingProxy(): Boolean = false
                    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                    override fun getResponseCode(): Int {
                        observedAutoFollow = instanceFollowRedirects
                        observedAuthHeader = getRequestProperty("Authorization")
                        return 302
                    }
                    override fun getHeaderField(name: String?): String? =
                        if (name.equals("Location", ignoreCase = true)) "http://169.254.169.254/latest/meta-data/" else null
                }
            }
        )
        val provider = ProviderEntity(
            id = "p1", name = "Remote", baseUrl = "https://api.example.com/v1", modelId = "test",
            encryptedApiKey = "enc:secret-key", allowLocalHttp = false
        )
        val result = client.requestStructuredPlan(provider, "hello", emptyList())
        assertTrue(result.isFailure)
        assertFalse(observedAutoFollow)
        assertEquals("Bearer secret-key", observedAuthHeader)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("redirect", ignoreCase = true))
    }

    // 6. IPv4, IPv6, and IPv4-mapped IPv6 metadata + DNS rebinding blocking.
    @Test
    fun customProviderClient_blocksIpv4Ipv6AndMappedMetadataAndPrivateRemoteDns() {
        val evilDnsResolver = HostResolver { host ->
            when (host) {
                "rebind-meta.example" -> listOf(InetAddress.getByName("169.254.169.254"))
                "rebind-private.example" -> listOf(InetAddress.getByName("10.0.0.15"))
                "pub.example" -> listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34.toByte())))
                else -> emptyList()
            }
        }
        val client = CustomProviderClient(passThroughVault, hostResolver = evilDnsResolver)

        assertTrue(client.validateBaseUrl("https://pub.example/v1", allowLocalHttp = false).isSuccess)
        assertTrue(client.validateBaseUrl("http://169.254.169.254/latest/meta-data", allowLocalHttp = true).isFailure)
        assertTrue(client.validateBaseUrl("http://[fd00:ec2::254]/latest/meta-data", allowLocalHttp = true).isFailure)
        assertTrue(client.validateBaseUrl("http://[fe80::1]/api", allowLocalHttp = true).isFailure)
        assertTrue(client.validateBaseUrl("http://[::ffff:169.254.169.254]/api", allowLocalHttp = true).isFailure)
        assertTrue(client.validateBaseUrl("https://metadata.google.internal/v1", allowLocalHttp = false).isFailure)
        assertTrue(client.validateBaseUrl("https://rebind-meta.example/v1", allowLocalHttp = false).isFailure)
        assertTrue(client.validateBaseUrl("https://rebind-private.example/v1", allowLocalHttp = false).isFailure)
    }

    // 7. LAN Ollama HTTP exception works while public remote HTTP stays blocked.
    @Test
    fun customProviderClient_allowsLocalOllamaHttpAndBlocksPublicRemoteHttp() {
        val resolver = HostResolver { host ->
            when (host) {
                "localhost", "127.0.0.1" -> listOf(InetAddress.getByName("127.0.0.1"))
                "192.168.1.50" -> listOf(InetAddress.getByName("192.168.1.50"))
                "api.openai.com" -> listOf(InetAddress.getByAddress(byteArrayOf(104, 18, 7, 192.toByte())))
                else -> emptyList()
            }
        }
        val client = CustomProviderClient(passThroughVault, hostResolver = resolver)
        assertTrue(client.validateBaseUrl("http://127.0.0.1:11434", allowLocalHttp = true).isSuccess)
        assertTrue(client.validateBaseUrl("http://localhost:11434", allowLocalHttp = true).isSuccess)
        assertTrue(client.validateBaseUrl("http://192.168.1.50:11434", allowLocalHttp = true).isSuccess)
        assertTrue(client.validateBaseUrl("http://api.openai.com/v1", allowLocalHttp = true).isFailure)
        assertTrue(client.validateBaseUrl("http://api.openai.com/v1", allowLocalHttp = false).isFailure)
    }

    // 8. Foreground service lifecycle & permission failure safety.
    @Test
    fun wakeService_rejectsStartWithoutMicPermissionAndStopsCleanlyOnColdAction() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        // By default under Robolectric RECORD_AUDIO is NOT granted.
        val startResult = DoomWakeService.start(ctx)
        assertTrue(startResult.isFailure)
        assertTrue(startResult.exceptionOrNull() is SecurityException)

        val controller = Robolectric.buildService(DoomWakeService::class.java).create()
        val svc = controller.get()
        val ret = svc.onStartCommand(Intent(ctx, DoomWakeService::class.java).apply {
            action = DoomWakeService.ACTION_ENTER_ACTIVE
        }, 0, 1)
        assertEquals(android.app.Service.START_NOT_STICKY, ret)
        assertFalse(DoomSpeechState.serviceRunning.value)
        controller.destroy()
    }
}
