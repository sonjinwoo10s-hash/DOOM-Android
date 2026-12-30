package com.example.engine

import java.net.URI
import java.util.UUID
import org.json.JSONObject

/**
 * Validates structured JSON execution plans returned by any cloud/custom AI provider
 * BEFORE the local engine touches a single Android API.
 * Enforces: strict JSON schema, explicit action allowlist, max step count, safe URL schemes,
 * and rejection of shell/payment/CAPTCHA/auth-bypass instructions.
 */
object PlanValidator {

    private val FORBIDDEN_PARAM_KEYWORDS = listOf(
        "rm -rf", "su ", "adb shell", "pm clear", "chmod ", "curl ", "wget ",
        "password=", "otp ", "cvv", "captcha"
    )

    private val ALLOWED_SETTINGS_SECTIONS = setOf(
        "wifi", "bluetooth", "sound", "display", "battery", "apps", "accessibility", "general"
    )

    fun parseAndValidate(
        rawModelOutput: String,
        originalCommand: String,
        source: String,
        providerName: String
    ): Result<ExecutionPlan> {
        val jsonText = extractJsonObject(rawModelOutput)
            ?: return Result.failure(IllegalArgumentException("Model response did not contain a valid JSON object."))

        val root = runCatching { JSONObject(jsonText) }
            .getOrElse { return Result.failure(IllegalArgumentException("Invalid JSON syntax: ${it.localizedMessage}")) }

        val stepsArr = root.optJSONArray("steps")
            ?: return Result.failure(IllegalArgumentException("Execution plan is missing required 'steps' array."))

        if (stepsArr.length() == 0) {
            return Result.failure(IllegalArgumentException("Execution plan contains zero steps."))
        }
        if (stepsArr.length() > ActionAllowlist.MAX_STEPS) {
            return Result.failure(
                IllegalArgumentException("Plan exceeds safety limit of ${ActionAllowlist.MAX_STEPS} steps (got ${stepsArr.length()}).")
            )
        }

        val validatedSteps = mutableListOf<PlanStep>()
        for (i in 0 until stepsArr.length()) {
            val obj = stepsArr.optJSONObject(i)
                ?: return Result.failure(IllegalArgumentException("Step $i is not a JSON object."))
            val action = obj.optString("action").trim().lowercase()
            if (!ActionAllowlist.isAllowed(action)) {
                return Result.failure(IllegalArgumentException("Blocked disallowed action '$action' at step ${i + 1}."))
            }
            val desc = obj.optString("description").trim().ifEmpty { action }.take(120)
            val paramsObj = obj.optJSONObject("params") ?: JSONObject()
            val paramsMap = mutableMapOf<String, String>()
            val keys = paramsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = paramsObj.opt(k)?.toString()?.trim().orEmpty()
                if (containsForbiddenPattern(v)) {
                    return Result.failure(IllegalArgumentException("Blocked unsafe parameter content in step ${i + 1}."))
                }
                paramsMap[k] = v.take(500)
            }

            // Action-specific schema validation.
            val check = validateActionParams(action, paramsMap, i + 1)
            if (check.isFailure) return Result.failure(check.exceptionOrNull()!!)

            validatedSteps += PlanStep(
                index = i,
                action = action,
                description = desc,
                params = paramsMap
            )
        }

        val summary = root.optString("summary").trim().ifEmpty { "Execution plan (${validatedSteps.size} steps)" }.take(100)
        val reply = root.optString("reply").trim().take(500)

        return Result.success(
            ExecutionPlan(
                id = "plan_${UUID.randomUUID().toString().take(8)}",
                originalCommand = originalCommand.take(2000),
                source = source,
                providerName = providerName,
                summary = summary,
                reply = reply,
                steps = validatedSteps
            )
        )
    }

    private fun validateActionParams(action: String, params: MutableMap<String, String>, stepNumber: Int): Result<Unit> {
        when (action) {
            "open_app" -> {
                if (params["app"].isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("Step $stepNumber (open_app) missing 'app'."))
                }
            }
            "open_url" -> {
                val url = params["url"].orEmpty()
                val uri = runCatching { URI(url) }.getOrNull()
                val scheme = uri?.scheme?.lowercase().orEmpty()
                if (scheme != "http" && scheme != "https") {
                    return Result.failure(
                        IllegalArgumentException("Step $stepNumber (open_url) rejected unsafe URL scheme '$scheme'. Only http/https allowed.")
                    )
                }
            }
            "youtube_search" -> {
                if (params["query"].isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("Step $stepNumber (youtube_search) missing 'query'."))
                }
            }
            "open_settings" -> {
                val section = params["section"].orEmpty().lowercase().ifEmpty { "general" }
                params["section"] = if (section in ALLOWED_SETTINGS_SECTIONS) section else "general"
            }
            "send_message" -> {
                if (params["recipient"].isNullOrBlank() || params["message"].isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("Step $stepNumber (send_message) requires 'recipient' and 'message'."))
                }
            }
            "send_group_message" -> {
                if (params["group"].isNullOrBlank() || params["message"].isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("Step $stepNumber (send_group_message) requires 'group' and 'message'."))
                }
            }
            "click_text" -> {
                if (params["text"].isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("Step $stepNumber (click_text) missing 'text'."))
                }
            }
            "type_text" -> {
                if (params["text"].isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("Step $stepNumber (type_text) missing 'text'."))
                }
            }
            "wait" -> {
                val secs = (params["seconds"]?.toIntOrNull() ?: 1).coerceIn(1, 10)
                params["seconds"] = secs.toString()
            }
            "scroll" -> {
                val dir = params["direction"].orEmpty().lowercase()
                params["direction"] = if (dir == "up") "up" else "down"
            }
            "navigate" -> {
                val target = params["target"].orEmpty().lowercase()
                if (target !in setOf("back", "home", "recents")) {
                    params["target"] = "back"
                }
            }
            "speak" -> {
                if (params["text"].isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("Step $stepNumber (speak) missing 'text'."))
                }
            }
        }
        return Result.success(Unit)
    }

    private fun containsForbiddenPattern(value: String): Boolean {
        val low = value.lowercase()
        return FORBIDDEN_PARAM_KEYWORDS.any { low.contains(it) }
    }

    private fun extractJsonObject(raw: String): String? {
        val stripped = raw
            .replace(Regex("```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start == -1 || end <= start) return null
        return stripped.substring(start, end + 1)
    }
}
