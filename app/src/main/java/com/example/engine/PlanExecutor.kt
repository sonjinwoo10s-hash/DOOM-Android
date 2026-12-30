package com.example.engine

import java.util.concurrent.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

sealed interface StepExecutionOutcome {
    data class Succeeded(val detail: String) : StepExecutionOutcome
    data class ComposerReady(val detail: String) : StepExecutionOutcome
    data class Failed(val reason: String) : StepExecutionOutcome
    data class Uncertain(val reason: String) : StepExecutionOutcome
    data class NeedsClarification(val request: DisambiguationRequest) : StepExecutionOutcome
}

fun interface StepRunner {
    suspend fun execute(plan: ExecutionPlan, step: PlanStep): StepExecutionOutcome
}

/**
 * Local sequential execution engine with strict safety invariants:
 * - Persists state after every step.
 * - Enforces per-step timeouts.
 * - Only retries idempotent actions; NEVER auto-retries non-idempotent messaging
 *   actions when status is UNCERTAIN, COMPOSER_READY_USER_ACTION_REQUIRED, or FAILED.
 * - Halts cleanly on NEEDS_CLARIFICATION (e.g. ambiguous WhatsApp recipient).
 * - Supports cooperative cancellation.
 */
class PlanExecutor(
    private val stepRunner: StepRunner,
    private val onStateChanged: suspend (ActivePlanState) -> Unit
) {

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    suspend fun run(plan: ExecutionPlan, startIndex: Int = 0, existingResults: List<StepResult> = emptyList()): ActivePlanState {
        cancelled = false
        val results = existingResults.toMutableList()
        var overall = "RUNNING"
        var disambiguation: DisambiguationRequest? = null

        onStateChanged(
            ActivePlanState(
                plan = plan,
                currentStepIndex = startIndex,
                overallStatus = overall,
                results = results.toList(),
                summary = "Executing step ${startIndex + 1} of ${plan.steps.size}..."
            )
        )

        for (i in startIndex until plan.steps.size) {
            if (cancelled) {
                overall = "CANCELLED"
                for (j in i until plan.steps.size) {
                    results += StepResult(j, plan.steps[j].action, StepStatus.SKIPPED, "Cancelled by user")
                }
                break
            }

            val step = plan.steps[i]
            val spec = ActionAllowlist.specOf(step.action)
                ?: run {
                    results += StepResult(i, step.action, StepStatus.FAILED, "Action not in allowlist")
                    overall = "FAILED"
                    break
                }

            val maxAttempts = if (spec.idempotent) 1 + spec.maxRetries else 1
            var finalOutcome: StepExecutionOutcome = StepExecutionOutcome.Failed("Not executed")
            var attempts = 0

            while (attempts < maxAttempts) {
                attempts++
                if (cancelled) {
                    throw CancellationException("Plan cancelled")
                }
                val timeoutMs = spec.defaultTimeoutSec.coerceAtLeast(3) * 1000L
                val outcome = withTimeoutOrNull(timeoutMs) {
                    stepRunner.execute(plan, step)
                } ?: if (!spec.idempotent) {
                    StepExecutionOutcome.Uncertain("Timed out waiting for confirmation; not retried to prevent duplicates.")
                } else {
                    StepExecutionOutcome.Failed("Step timed out after ${spec.defaultTimeoutSec}s.")
                }
                finalOutcome = outcome

                val canRetry = spec.idempotent && outcome is StepExecutionOutcome.Failed && attempts < maxAttempts
                if (!canRetry) break
                delay(400L)
            }

            when (val o = finalOutcome) {
                is StepExecutionOutcome.Succeeded -> {
                    results += StepResult(i, step.action, StepStatus.SUCCEEDED, o.detail, attempts)
                }
                is StepExecutionOutcome.ComposerReady -> {
                    results += StepResult(i, step.action, StepStatus.COMPOSER_READY_USER_ACTION_REQUIRED, o.detail, attempts)
                    overall = "COMPOSER_READY_USER_ACTION_REQUIRED"
                    for (j in (i + 1) until plan.steps.size) {
                        results += StepResult(j, plan.steps[j].action, StepStatus.SKIPPED, "Waiting for user to tap Send")
                    }
                    break
                }
                is StepExecutionOutcome.Uncertain -> {
                    results += StepResult(i, step.action, StepStatus.UNCERTAIN, o.reason, attempts)
                    overall = "UNCERTAIN"
                    for (j in (i + 1) until plan.steps.size) {
                        results += StepResult(j, plan.steps[j].action, StepStatus.SKIPPED, "Halted after uncertain step")
                    }
                    break
                }
                is StepExecutionOutcome.NeedsClarification -> {
                    results += StepResult(i, step.action, StepStatus.NEEDS_CLARIFICATION, "User selection required: ${o.request.query}", attempts)
                    overall = "NEEDS_CLARIFICATION"
                    disambiguation = o.request
                    break
                }
                is StepExecutionOutcome.Failed -> {
                    results += StepResult(i, step.action, StepStatus.FAILED, o.reason, attempts)
                    overall = if (results.any { it.status == StepStatus.SUCCEEDED }) "PARTIAL" else "FAILED"
                    for (j in (i + 1) until plan.steps.size) {
                        results += StepResult(j, plan.steps[j].action, StepStatus.SKIPPED, "Skipped after step failure")
                    }
                    break
                }
            }

            onStateChanged(
                ActivePlanState(
                    plan = plan,
                    currentStepIndex = i,
                    overallStatus = if (i == plan.steps.lastIndex) "SUCCEEDED" else "RUNNING",
                    results = results.toList(),
                    summary = summarize(results, overall)
                )
            )
        }

        if (overall == "RUNNING") {
            overall = when {
                results.any { it.status == StepStatus.UNCERTAIN } -> "UNCERTAIN"
                results.any { it.status == StepStatus.COMPOSER_READY_USER_ACTION_REQUIRED } -> "COMPOSER_READY_USER_ACTION_REQUIRED"
                results.any { it.status == StepStatus.NEEDS_CLARIFICATION } -> "NEEDS_CLARIFICATION"
                results.any { it.status == StepStatus.FAILED } ->
                    if (results.any { it.status == StepStatus.SUCCEEDED }) "PARTIAL" else "FAILED"
                else -> "SUCCEEDED"
            }
        }

        val finalState = ActivePlanState(
            plan = plan,
            currentStepIndex = (plan.steps.lastIndex).coerceAtLeast(0),
            overallStatus = overall,
            results = results.toList(),
            summary = summarize(results, overall),
            disambiguation = disambiguation
        )
        onStateChanged(finalState)
        return finalState
    }

    private fun summarize(results: List<StepResult>, overall: String): String {
        val ok = results.count { it.status == StepStatus.SUCCEEDED }
        val total = results.size
        return when (overall) {
            "SUCCEEDED" -> "Completed $ok/$total steps."
            "COMPOSER_READY_USER_ACTION_REQUIRED" ->
                results.firstOrNull { it.status == StepStatus.COMPOSER_READY_USER_ACTION_REQUIRED }?.detail
                    ?: "Draft prepared — tap Send manually. Not sent."
            "UNCERTAIN" -> results.firstOrNull { it.status == StepStatus.UNCERTAIN }?.detail
                ?: "Outcome uncertain — verify manually."
            "NEEDS_CLARIFICATION" -> "Waiting for you to pick the exact recipient."
            "CANCELLED" -> "Cancelled after $ok completed step(s)."
            "PARTIAL" -> "Partial completion: $ok/$total succeeded. ${results.firstOrNull { it.status == StepStatus.FAILED }?.detail.orEmpty()}"
            "FAILED" -> results.firstOrNull { it.status == StepStatus.FAILED }?.detail ?: "Execution failed."
            else -> "Step $ok/$total complete."
        }
    }
}
