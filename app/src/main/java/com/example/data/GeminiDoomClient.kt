package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiDoomClient"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
internal const val FIREBASE_NOT_CONFIGURED_MESSAGE =
    "Optional Firebase Gemini fallback is not configured in this build (missing google-services.json). Local commands, custom providers, and verified offline AI models remain available."

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

/**
 * Firebase AI Logic wrapper for Doctor Doom using gemini-4-hydrogen (ThinkingLevel.LOW)
 * with automatic transient failover to gemini-3.5-flash-lite (ThinkingLevel.MINIMAL).
 */
class GeminiDoomClient(
    private val firebaseConfigured: Boolean = BuildConfig.FIREBASE_CONFIGURED
) {

    fun isConfigured(): Boolean = firebaseConfigured

    private fun requireConfigured() {
        if (!firebaseConfigured) {
            throw IllegalStateException(FIREBASE_NOT_CONFIGURED_MESSAGE)
        }
    }

    private fun buildModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstruction: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemInstruction) }
    )

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        systemInstruction: String,
        block: suspend (GenerativeModel) -> T
    ): T {
        requireConfigured()
        val primary = try {
            buildModel("gemini-4-hydrogen", ThinkingLevel.LOW, systemInstruction)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Firebase AI Logic unavailable", e)
            throw IllegalStateException(FIREBASE_NOT_CONFIGURED_MESSAGE, e)
        }
        val fallback = buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, systemInstruction)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamChatReply(
        systemInstruction: String,
        history: List<ChatMessageEntity>,
        userMessage: String,
        onPartial: (String) -> Unit
    ): String {
        val chatHistory: List<Content> = history
            .filter { it.role == "user" || it.role == "model" }
            .takeLast(14)
            .map { msg -> content(msg.role) { text(msg.text) } }

        return runWithFallback(systemInstruction) { model ->
            val chat = model.startChat(history = chatHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onPartial(buffer.toString())
                }
            }
            buffer.toString()
        }
    }

    suspend fun streamTaskExecution(
        title: String,
        agent: String,
        prompt: String,
        onPartial: (String) -> Unit
    ): String {
        val roleNote = if (agent == "researcher") {
            "You are Doctor Doom's Research Agent. Produce a concise, structured, evidence-oriented brief with clear findings, numbers where known, and actionable conclusions. No emojis."
        } else {
            "You are Doctor Doom's General Operations Agent. Execute this request thoroughly and concisely in structured plain text. No emojis."
        }
        return runWithFallback(roleNote) { model ->
            val buffer = StringBuilder()
            model.generateContentStream("Task: $title\n\nInstructions:\n$prompt").collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onPartial(buffer.toString())
                }
            }
            buffer.toString()
        }
    }

    suspend fun requestStructuredPlan(
        userCommand: String,
        contactNamesHint: List<String>
    ): Result<String> {
        val systemPrompt = CustomProviderClient.buildPlannerSystemPrompt(contactNamesHint)
        return runCatching {
            runWithFallback(systemPrompt) { model ->
                val resp = model.generateContent(userCommand.trim().take(2000))
                resp.text?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Gemini returned an empty plan.")
            }
        }
    }
}

