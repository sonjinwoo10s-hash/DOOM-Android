package com.example.engine

import org.json.JSONArray
import org.json.JSONObject

enum class StepStatus {
    PENDING,
    RUNNING,
    SUCCEEDED,
    COMPOSER_READY_USER_ACTION_REQUIRED,
    FAILED,
    UNCERTAIN,
    SKIPPED,
    NEEDS_CLARIFICATION
}

data class ActionSpec(
    val name: String,
    val idempotent: Boolean,
    val defaultTimeoutSec: Int = 15,
    val maxRetries: Int = if (idempotent) 1 else 0
)

object ActionAllowlist {
    val SPECS: Map<String, ActionSpec> = listOf(
        ActionSpec("open_app", idempotent = true, defaultTimeoutSec = 10, maxRetries = 1),
        ActionSpec("open_url", idempotent = true, defaultTimeoutSec = 10, maxRetries = 0),
        ActionSpec("youtube_search", idempotent = true, defaultTimeoutSec = 10, maxRetries = 1),
        ActionSpec("open_settings", idempotent = true, defaultTimeoutSec = 10, maxRetries = 1),
        // Non-idempotent messaging actions: NEVER auto-retry when outcome is UNCERTAIN.
        ActionSpec("send_message", idempotent = false, defaultTimeoutSec = 25, maxRetries = 0),
        ActionSpec("send_group_message", idempotent = false, defaultTimeoutSec = 25, maxRetries = 0),
        ActionSpec("read_screen", idempotent = true, defaultTimeoutSec = 8, maxRetries = 1),
        ActionSpec("click_text", idempotent = false, defaultTimeoutSec = 10, maxRetries = 0),
        ActionSpec("type_text", idempotent = true, defaultTimeoutSec = 10, maxRetries = 1),
        ActionSpec("scroll", idempotent = true, defaultTimeoutSec = 8, maxRetries = 1),
        ActionSpec("navigate", idempotent = true, defaultTimeoutSec = 8, maxRetries = 1),
        ActionSpec("wait", idempotent = true, defaultTimeoutSec = 12, maxRetries = 0),
        ActionSpec("device_status", idempotent = true, defaultTimeoutSec = 5, maxRetries = 0),
        ActionSpec("weather_briefing", idempotent = true, defaultTimeoutSec = 15, maxRetries = 1),
        ActionSpec("save_memory", idempotent = true, defaultTimeoutSec = 5, maxRetries = 0),
        ActionSpec("speak", idempotent = true, defaultTimeoutSec = 8, maxRetries = 0)
    ).associateBy { it.name }

    const val MAX_STEPS = 12

    fun isAllowed(action: String): Boolean = SPECS.containsKey(action)
    fun specOf(action: String): ActionSpec? = SPECS[action]
}

data class PlanStep(
    val index: Int,
    val action: String,
    val description: String,
    val params: Map<String, String>
)

data class ExecutionPlan(
    val id: String,
    val originalCommand: String,
    val source: String,          // "local", "cloud_custom", "cloud_gemini"
    val providerName: String,
    val summary: String,
    val reply: String,
    val steps: List<PlanStep>,
    val createdAt: Long = System.currentTimeMillis()
)

data class DisambiguationOption(
    val id: String,
    val label: String,
    val target: String,          // phone number or exact group name
    val isGroup: Boolean
)

data class DisambiguationRequest(
    val planId: String,
    val stepIndex: Int,
    val query: String,
    val message: String,
    val isGroup: Boolean,
    val options: List<DisambiguationOption>
)

data class StepResult(
    val stepIndex: Int,
    val action: String,
    val status: StepStatus,
    val detail: String,
    val attempts: Int = 1,
    val finishedAt: Long = System.currentTimeMillis()
)

data class ActivePlanState(
    val plan: ExecutionPlan,
    val currentStepIndex: Int,
    val overallStatus: String,   // RUNNING, SUCCEEDED, PARTIAL, FAILED, UNCERTAIN, CANCELLED, NEEDS_CLARIFICATION
    val results: List<StepResult>,
    val summary: String,
    val disambiguation: DisambiguationRequest? = null
)

object PlanJsonCodec {
    fun encodeSteps(steps: List<PlanStep>): String {
        val arr = JSONArray()
        for (s in steps) {
            val paramsObj = JSONObject()
            s.params.forEach { (k, v) -> paramsObj.put(k, v) }
            arr.put(
                JSONObject()
                    .put("index", s.index)
                    .put("action", s.action)
                    .put("description", s.description)
                    .put("params", paramsObj)
            )
        }
        return arr.toString()
    }

    fun encodeResults(results: List<StepResult>): String {
        val arr = JSONArray()
        for (r in results) {
            arr.put(
                JSONObject()
                    .put("stepIndex", r.stepIndex)
                    .put("action", r.action)
                    .put("status", r.status.name)
                    .put("detail", r.detail)
                    .put("attempts", r.attempts)
                    .put("finishedAt", r.finishedAt)
            )
        }
        return arr.toString()
    }
}
