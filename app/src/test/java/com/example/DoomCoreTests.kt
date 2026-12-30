package com.example

import com.example.data.CustomProviderClient
import com.example.engine.ArabicNormalizer
import com.example.engine.DisambiguationOption
import com.example.engine.DisambiguationRequest
import com.example.engine.ExecutionPlan
import com.example.engine.LocalIntent
import com.example.engine.LocalIntentClassifier
import com.example.engine.PlanExecutor
import com.example.engine.PlanStep
import com.example.engine.PlanValidator
import com.example.engine.StepExecutionOutcome
import com.example.engine.StepStatus
import com.example.security.SecretVault
import com.example.voice.WakeAction
import com.example.voice.WakeWordMatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DoomCoreTests {

    @Test
    fun arabicNormalizer_stripsDiacriticsAndUnifiesLettersAndDigits() {
        val out = ArabicNormalizer.normalize("أَبْعَتْ رِسَالَة لـ إِبْرَاهِيمَ ٢٠٢٦!")
        assertEquals("ابعت رساله ل ابراهيم 2026", out)
        assertTrue(ArabicNormalizer.containsArabic("افتح يوتيوب"))
        assertFalse(ArabicNormalizer.containsArabic("open youtube"))
    }

    @Test
    fun wakeWordMatcher_handlesDoomAndDoomOffInArabicAndEnglish() {
        assertEquals(WakeAction.WAKE, WakeWordMatcher.match("DOOM").action)
        assertEquals(WakeAction.WAKE, WakeWordMatcher.match("يا دوم").action)
        val trailing = WakeWordMatcher.match("يا دوم افتح يوتيوب")
        assertEquals(WakeAction.WAKE, trailing.action)
        assertEquals("افتح يوتيوب", trailing.trailingCommand)

        assertEquals(WakeAction.SLEEP, WakeWordMatcher.match("DOOM OFF").action)
        assertEquals(WakeAction.SLEEP, WakeWordMatcher.match("دوم أوف").action)
        assertEquals(WakeAction.SLEEP, WakeWordMatcher.match("دوم اقفل").action)
        assertEquals(WakeAction.INTERRUPT, WakeWordMatcher.match("بس").action)
        assertEquals(WakeAction.NONE, WakeWordMatcher.match("What is the weather tomorrow").action)
    }

    @Test
    fun localIntentClassifier_keepsSimpleCommandsLocalAndEscalatesMultiStep() {
        val openYoutube = LocalIntentClassifier.classify("افتح يوتيوب", isArabicPreferred = true)
        assertTrue(openYoutube is LocalIntent.DeterministicPlan)
        assertEquals("open_app", (openYoutube as LocalIntent.DeterministicPlan).plan.steps.first().action)

        val status = LocalIntentClassifier.classify("حالة الجهاز", isArabicPreferred = true)
        assertTrue(status is LocalIntent.DeterministicPlan)
        assertEquals("device_status", (status as LocalIntent.DeterministicPlan).plan.steps.first().action)

        val wa = LocalIntentClassifier.classify("send whatsapp to Ahmed saying I will be late", isArabicPreferred = false)
        assertTrue(wa is LocalIntent.DeterministicPlan)
        val waStep = (wa as LocalIntent.DeterministicPlan).plan.steps.first()
        assertEquals("send_message", waStep.action)
        assertEquals("Ahmed", waStep.params["recipient"])
        assertEquals("I will be late", waStep.params["message"])

        val multi = LocalIntentClassifier.classify("افتح واتساب وبعدين ابعت رسالة لأحمد ثم افتح يوتيوب", isArabicPreferred = true)
        assertTrue(multi is LocalIntent.ComplexInstruction)
    }

    @Test
    fun planValidator_acceptsSafePlanAndBlocksDangerousActionsAndUrls() {
        val validJson = """
            ```json
            {"summary":"Open YouTube","reply":"حاضر","steps":[
              {"action":"open_app","description":"Launch YouTube","params":{"app":"youtube"}},
              {"action":"youtube_search","description":"Search","params":{"query":"Android Compose"}}
            ]}
            ```
        """.trimIndent()
        val parsed = PlanValidator.parseAndValidate(validJson, "open youtube", "cloud_custom", "Test")
        assertTrue(parsed.isSuccess)
        assertEquals(2, parsed.getOrThrow().steps.size)

        val badAction = """{"summary":"Shell","steps":[{"action":"exec_shell","params":{"cmd":"ls"}}]}"""
        assertTrue(PlanValidator.parseAndValidate(badAction, "run ls", "cloud_custom", "Test").isFailure)

        val badUrl = """{"summary":"XSS","steps":[{"action":"open_url","params":{"url":"javascript:alert(1)"}}]}"""
        assertTrue(PlanValidator.parseAndValidate(badUrl, "open url", "cloud_custom", "Test").isFailure)

        val tooManySteps = (1..14).joinToString(",") { """{"action":"wait","params":{"seconds":1}}""" }
        val overLimit = """{"summary":"Long","steps":[$tooManySteps]}"""
        assertTrue(PlanValidator.parseAndValidate(overLimit, "wait", "cloud_custom", "Test").isFailure)
    }

    @Test
    fun planExecutor_neverAutoRetriesUncertainSendMessage() = runBlocking {
        var callCount = 0
        val plan = ExecutionPlan(
            id = "p_test",
            originalCommand = "send message",
            source = "local",
            providerName = "Local Core",
            summary = "Send WA",
            reply = "",
            steps = listOf(
                PlanStep(0, "send_message", "Send WA", mapOf("recipient" to "Ahmed", "message" to "Hi")),
                PlanStep(1, "open_app", "Open Chrome", mapOf("app" to "chrome"))
            )
        )
        val states = mutableListOf<String>()
        val executor = PlanExecutor(
            stepRunner = { _, step ->
                callCount++
                if (step.action == "send_message") {
                    StepExecutionOutcome.Uncertain("Could not verify send")
                } else {
                    StepExecutionOutcome.Succeeded("Opened")
                }
            },
            onStateChanged = { states += it.overallStatus }
        )

        val finalState = executor.run(plan)
        assertEquals(1, callCount) // MUST NOT retry send_message AND MUST skip step 2
        assertEquals("UNCERTAIN", finalState.overallStatus)
        assertEquals(StepStatus.UNCERTAIN, finalState.results[0].status)
        assertEquals(StepStatus.SKIPPED, finalState.results[1].status)
        assertTrue(states.contains("UNCERTAIN"))
    }

    @Test
    fun planExecutor_haltsForRecipientDisambiguation() = runBlocking {
        val plan = ExecutionPlan(
            id = "p_ambig",
            originalCommand = "message ahmed",
            source = "local",
            providerName = "Local Core",
            summary = "Send WA",
            reply = "",
            steps = listOf(PlanStep(0, "send_message", "Send WA", mapOf("recipient" to "Ahmed", "message" to "Hello")))
        )
        val executor = PlanExecutor(
            stepRunner = { p, s ->
                StepExecutionOutcome.NeedsClarification(
                    DisambiguationRequest(
                        planId = p.id,
                        stepIndex = s.index,
                        query = "Ahmed",
                        message = "Hello",
                        isGroup = false,
                        options = listOf(
                            DisambiguationOption("1", "Ahmed Ali", "+201000000001", false),
                            DisambiguationOption("2", "Ahmed Hassan", "+201000000002", false)
                        )
                    )
                )
            },
            onStateChanged = {}
        )
        val finalState = executor.run(plan)
        assertEquals("NEEDS_CLARIFICATION", finalState.overallStatus)
        assertEquals(2, finalState.disambiguation?.options?.size)
    }

    @Test
    fun customProviderClient_blocksInsecureRemoteHttpAndMetadataIps() {
        val dummyVault = object : SecretVault {
            override fun encrypt(plaintext: String): String = plaintext
            override fun decrypt(encoded: String): String = encoded
        }
        val client = CustomProviderClient(dummyVault)

        assertTrue(client.validateBaseUrl("https://api.openai.com/v1", allowLocalHttp = false).isSuccess)
        assertTrue(client.validateBaseUrl("http://api.openai.com/v1", allowLocalHttp = false).isFailure)
        assertTrue(client.validateBaseUrl("http://api.openai.com/v1", allowLocalHttp = true).isFailure)
        assertTrue(client.validateBaseUrl("http://192.168.1.50:11434", allowLocalHttp = true).isSuccess)
        assertTrue(client.validateBaseUrl("http://169.254.169.254/latest/meta-data", allowLocalHttp = true).isFailure)
    }
}
