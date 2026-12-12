package dev.tramai.orchestration

import dev.tramai.core.coroutines.rethrowIfCancellation
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.WorkflowStepAttributionSuppressionScope
import dev.tramai.core.observation.workflow.WorkflowStepExecutionIdentity
import dev.tramai.core.observation.workflow.WorkflowStepExecutionScope
import kotlinx.coroutines.withContext

/**
 * The one shared execution wrapper for every built-in workflow step.
 *
 * Top-level steps, nested branch steps, and (via [WorkflowStepExecutionRequest.executeNestedSteps])
 * all nested executions route through this single wrapper so that step
 * budgeting, observation, cancellation passthrough, and failure sanitisation
 * stay centralized. The polymorphic execution itself happens inside
 * [InternalWorkflowStep.execute]; this class never dispatches on a concrete
 * step type.
 *
 * Frozen contract (unchanged by the #246/#247 refactors, extended by 0.7.7b E11 and D7-A1):
 * ```
 * stepAdmission                     (governed runs only; a refusal stops the step here)
 *   → stepCounter.beforeStep        (budget check before attempt persistence)
 *   → stepAttemptAuthority.beginAttempt (synchronously persists STARTED attempt record)
 *   → observer.onStepStarted
 *   → withContext(StepAttemptScope) { step.execute(request) }
 *   → Completed?  YES → observer.onStepCompleted
 *                 NO  → no completion event (Suspended)
 * ```
 * Ordinary exception:
 * ```
 * exception
 *   → rethrow CancellationException unchanged (no sanitisation, no onStepFailed)
 *   → sanitizeStepFailure(...)
 *   → observer.onStepFailed(...)
 *   → throw sanitized failure
 * ```
 */
internal class WorkflowStepExecutor<S>(
    private val workflowName: String,
    private val failureDiagnosticObserver: WorkflowStepFailureDiagnosticObserver,
) {
    @OptIn(ExperimentalTramaiInternalApi::class)
    suspend fun executeStep(
        step: InternalWorkflowStep<S>,
        request: WorkflowStepExecutionRequest<S>,
    ): WorkflowStepExecutionResult<S> {
        // E11: the durable authority gets asked before the step exists as work. A cancelled run never gets here,
        // because the refusal happens at this line rather than somewhere inside a step that already began.
        request.services.stepAdmission?.admit(step.name)
        request.stepCounter.beforeStep(workflowName, step.name)
        val attempt =
            request.services.stepAttemptAuthority?.beginAttempt(
                workflowName = workflowName,
                workflowId = request.context.workflowId,
                stepName = step.name,
            )
        val evidence =
            request.evidence?.copy(
                persistedStepAttemptId = attempt?.attemptId,
                retryOfStepAttemptId = attempt?.retryOfAttemptId,
            )
        return when {
            evidence != null -> {
                withContext(
                    WorkflowEvidenceScope(evidence) + WorkflowStepAttributionSuppressionScope(false) +
                        WorkflowStepExecutionScope(WorkflowStepExecutionIdentity(evidence.runId, evidence.executionId)),
                ) { executeObserved(step, request, attempt) }
            }

            request.suppressEvidence -> {
                withContext(
                    WorkflowEvidenceScope(null) + WorkflowStepAttributionSuppressionScope(true),
                ) { executeObserved(step, request, attempt) }
            }

            else -> {
                executeObserved(step, request, attempt)
            }
        }
    }

    private suspend inline fun executeObserved(
        step: InternalWorkflowStep<S>,
        request: WorkflowStepExecutionRequest<S>,
        attempt: PersistedStepAttempt?,
    ): WorkflowStepExecutionResult<S> {
        request.observer.onStepStarted(workflowName, step.name, request.context)
        val result =
            try {
                if (attempt != null) {
                    withContext(StepAttemptScope(attempt)) {
                        step.execute(request)
                    }
                } else {
                    step.execute(request)
                }
            } catch (error: Throwable) {
                error.rethrowIfCancellation()
                // A refusal is not a step failure: it keeps its own type so a caller can tell "the authority said no"
                // from "the step broke", and never becomes a sanitized domain failure.
                error.rethrowIfAuthoritativeRefusal()
                val sanitized = sanitizeStepFailure(step, workflowName, failureDiagnosticObserver, error)
                request.observer.onStepFailed(workflowName, step.name, sanitized, request.context)
                throw sanitized
            }
        if (result is WorkflowStepExecutionResult.Completed) {
            request.observer.onStepCompleted(workflowName, step.name, request.context)
        } else {
            request.observer.onWorkflowEvent(
                workflowName,
                WORKFLOW_STEP_SUSPENDED_EVENT,
                mapOf(WORKFLOW_STEP_NAME_ATTRIBUTE to step.name),
                request.context,
            )
        }
        return result
    }
}

/**
 * Step-execution budget accounting for one workflow invocation.
 *
 * Counts every step execution (including nested and parallel branches) against
 * [StopPolicy.maxStepExecutions] and raises [WorkflowLimitExceededException]
 * when the bound is exceeded. Sits beside [WorkflowStepExecutor] because
 * [StepCounter.beforeStep] is literally the first call in the shared execution
 * wrapper, and [StepCounter.beforeParallelBranch] is the same budget
 * accounting for parallel branches.
 */
internal class StepCounter(
    val stopPolicy: StopPolicy,
    initialStepExecutions: Int = 0,
) {
    var stepExecutions: Int = initialStepExecutions
        private set

    init {
        require(initialStepExecutions >= 0) {
            "StepCounter.initialStepExecutions must be zero or greater"
        }
        require(initialStepExecutions <= stopPolicy.maxStepExecutions) {
            "StepCounter.initialStepExecutions must not exceed StopPolicy.maxStepExecutions"
        }
    }

    fun beforeStep(
        workflowName: String,
        stepName: String,
    ) {
        if (stepExecutions >= stopPolicy.maxStepExecutions) {
            throw WorkflowLimitExceededException(
                "Workflow '$workflowName' exceeded maxStepExecutions=${stopPolicy.maxStepExecutions} before step '$stepName'",
            )
        }
        stepExecutions += 1
    }

    fun beforeParallelBranch(
        workflowName: String,
        stepName: String,
        branchIndex: Int,
    ) {
        if (stepExecutions >= stopPolicy.maxStepExecutions) {
            throw WorkflowLimitExceededException(
                "Workflow '$workflowName' exceeded maxStepExecutions=${stopPolicy.maxStepExecutions} during branch '$stepName[$branchIndex]'",
            )
        }
        stepExecutions += 1
    }
}
