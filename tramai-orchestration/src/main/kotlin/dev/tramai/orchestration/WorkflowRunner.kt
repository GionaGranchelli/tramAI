@file:OptIn(ExperimentalTramaiInternalApi::class)

package dev.tramai.orchestration

import dev.tramai.core.coroutines.rethrowIfCancellation
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.GovernedRunScope
import dev.tramai.core.identity.GovernedRunSuppressionScope
import dev.tramai.core.identity.WorkflowCheckpointBinding
import dev.tramai.core.identity.WorkflowCheckpointBindingScope
import dev.tramai.core.observation.event.RuntimeAttributes
import dev.tramai.core.observation.event.RuntimeEvent
import dev.tramai.core.observation.event.RuntimeEvents
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.WorkflowStepExecutionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Explicit execution bounds for one workflow run.
 */
data class StopPolicy(
    val maxStepExecutions: Int = 100,
    val maxParallelBranches: Int = 16,
) {
    init {
        require(maxStepExecutions > 0) { "StopPolicy.maxStepExecutions must be greater than zero" }
        require(maxParallelBranches > 0) { "StopPolicy.maxParallelBranches must be greater than zero" }
    }
}

/**
 * Owns the lifecycle of one workflow invocation: initial run, resume, top-level
 * and nested step iteration, initial/after-step checkpoints, completion,
 * suspension, failure, and cancellation cleanup.
 *
 * The sequencing here is contractual and must remain unchanged:
 *
 * Normal run:
 * ```
 * onWorkflowStarted
 *   → create persistence session
 *   → initial checkpoint
 *   → execute steps
 *   → complete persistence
 *   → onWorkflowCompleted
 *   → resultSelector
 * ```
 * Failure: step/runtime failure → abort persistence → onWorkflowFailed → rethrow.
 * Cancellation: CancellationException → NonCancellable { persistence.abort(...) }
 *   → same cancellation escapes.
 * Suspension: WorkflowSuspendedException → abort session → tramai.workflow.suspended
 *   → rethrow suspension.
 *
 * Step-level execution is delegated to [WorkflowStepExecutor], the one shared
 * wrapper for top-level and nested steps.
 */
internal class WorkflowRunner<S, R>(
    private val name: String,
    private val steps: List<InternalWorkflowStep<S>>,
    private val resultSelector: (S) -> R,
    private val stopPolicy: StopPolicy,
    private val runtimeServices: WorkflowStepExecutionServices,
    private val definitionCompatibility: WorkflowDefinitionCompatibility,
) {
    private val stepExecutor = WorkflowStepExecutor<S>(name, runtimeServices.failureDiagnosticObserver)
    private val completionTarget = WorkflowCompletionTarget(name, resultSelector)

    suspend fun run(
        initialState: S,
        context: WorkflowContext,
        observer: WorkflowObserver,
        persistence: WorkflowPersistence<S>?,
        governedRunIdentity: GovernedRunIdentity? = null,
    ): R =
        withContext(
            if (governedRunIdentity == null) {
                GovernedRunSuppressionScope(true)
            } else {
                GovernedRunScope(governedRunIdentity) + GovernedRunSuppressionScope(false)
            },
        ) { runInternal(initialState, context, observer, persistence, governedRunIdentity) }

    private suspend fun runInternal(
        initialState: S,
        context: WorkflowContext,
        observer: WorkflowObserver,
        persistence: WorkflowPersistence<S>?,
        governedRunIdentity: GovernedRunIdentity?,
    ): R {
        // Epic 5.3: the isolated observer is the single failure boundary for
        // every workflow telemetry callback. A throwing observer can never
        // turn a successful run into a failure or replace the primary error.
        val isolatedObserver = FailureIsolatingWorkflowObserver(observer)
        isolatedObserver.onWorkflowStarted(name, context)
        var persistenceSession: WorkflowPersistenceSession<S>? = null
        return try {
            val stepCounter = StepCounter(stopPolicy)
            persistenceSession =
                persistence?.session(
                    WorkflowSessionInputs(
                        workflowName = name,
                        context = context,
                        observer = isolatedObserver,
                        workflowDefinitionCompatibility = definitionCompatibility,
                        clock = runtimeServices.clock,
                        governedRunIdentity = governedRunIdentity,
                    ),
                )
            saveInitialWorkflowCheckpoint(persistenceSession, initialState, stepCounter.stepExecutions)
            val finalState =
                withContext(
                    workflowEffectAdmissionContext(
                        workflowName = name,
                        runtimeServices = runtimeServices,
                        persistenceSession = persistenceSession,
                        governedRunIdentity = governedRunIdentity,
                        context = context,
                    ),
                ) {
                    executeTopLevelSteps(
                        startIndex = 0,
                        state = initialState,
                        stepCounter = stepCounter,
                        frame =
                            WorkflowExecutionFrame(
                                context = context,
                                observer = isolatedObserver,
                                persistenceSession = persistenceSession,
                                resumedCheckpointMetadata = null,
                                governedRunIdentity = governedRunIdentity,
                            ),
                    )
                }
            completeWorkflowRun(completionTarget, finalState, persistenceSession, isolatedObserver, context)
        } catch (suspended: WorkflowSuspendedException) {
            failSuspended(name, suspended, persistenceSession, isolatedObserver, context)
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                persistenceSession?.runCatchingAbort(error)
            }
            throw error
        } catch (error: Throwable) {
            error.rethrowIfCancellation()
            failRun(error, persistenceSession, isolatedObserver, context)
        }
    }

    suspend fun resume(
        context: WorkflowContext,
        observer: WorkflowObserver,
        persistence: WorkflowPersistence<S>,
        governedRunIdentity: GovernedRunIdentity? = null,
    ): R =
        withContext(
            if (governedRunIdentity == null) {
                GovernedRunSuppressionScope(true)
            } else {
                GovernedRunScope(governedRunIdentity) + GovernedRunSuppressionScope(false)
            },
        ) { resumeInternal(context, observer, persistence, governedRunIdentity) }

    private suspend fun resumeInternal(
        context: WorkflowContext,
        observer: WorkflowObserver,
        persistence: WorkflowPersistence<S>,
        governedRunIdentity: GovernedRunIdentity?,
    ): R {
        val isolatedObserver = FailureIsolatingWorkflowObserver(observer)
        // Phases 1-2: load the run's own checkpoint and validate every continuity
        // precondition. Read-only — a failure here has mutated nothing.
        val (checkpoint, persistedDefinitionCompatibility) =
            loadResumeCheckpoint(context, persistence, governedRunIdentity, isolatedObserver)
        // Phase 3: establish the session that will checkpoint the resumed run.
        val sessionInputs =
            WorkflowSessionInputs(
                name,
                context,
                isolatedObserver,
                definitionCompatibility,
                runtimeServices.clock,
                governedRunIdentity,
            )
        val session = persistence.session(sessionInputs, checkpoint.revision, checkpoint.checkpointGeneration)
        // Phase 4: execute the remaining steps.
        return try {
            val resumedState = persistence.stateCodec.decode(checkpoint.statePayload)
            val finalState =
                withContext(
                    workflowEffectAdmissionContext(
                        workflowName = name,
                        runtimeServices = runtimeServices,
                        persistenceSession = session,
                        governedRunIdentity = governedRunIdentity,
                        context = context,
                    ),
                ) {
                    executeTopLevelSteps(
                        startIndex = checkpoint.nextStepIndex,
                        state = resumedState,
                        stepCounter =
                            StepCounter(
                                stopPolicy = stopPolicy,
                                initialStepExecutions = checkpoint.stepExecutions,
                            ),
                        frame =
                            WorkflowExecutionFrame(
                                context = context,
                                observer = isolatedObserver,
                                persistenceSession = session,
                                resumedCheckpointMetadata = checkpoint.metadata,
                                governedRunIdentity = governedRunIdentity,
                            ),
                    )
                }
            completeWorkflowRun(completionTarget, finalState, session, isolatedObserver, context)
        } catch (suspended: WorkflowSuspendedException) {
            failSuspended(name, suspended, session, isolatedObserver, context)
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                session.runCatchingAbort(error)
            }
            throw error
        } catch (error: Throwable) {
            error.rethrowIfCancellation()
            failRun(error, session, isolatedObserver, context)
        }
    }

    /**
     * Resume phases 1-2: the checkpoint, the identity-continuity gate, resumability, and
     * definition compatibility — everything that must hold before a single step runs.
     */

    private suspend fun loadResumeCheckpoint(
        context: WorkflowContext,
        persistence: WorkflowPersistence<S>,
        governedRunIdentity: GovernedRunIdentity?,
        observer: FailureIsolatingWorkflowObserver,
    ): Pair<WorkflowCheckpoint, WorkflowDefinitionCompatibility> {
        val checkpoint =
            persistence.checkpointStore.load(name, context.workflowId)
                ?: throw WorkflowResumeException(
                    "No checkpoint exists for workflow '$name' and workflowId='${context.workflowId}'",
                )
        // Identity gate before any other resume validation: whole-identity continuity
        // (never run-id-only) and fail-closed decoding of partial attribution.
        requireGovernedRunAttributionContinuity(
            workflowName = name,
            workflowId = context.workflowId,
            persisted = decodeGovernedRunAttribution(checkpoint.workflowId, checkpoint.metadata),
            requested = governedRunIdentity,
        )
        checkpoint.requireResumePreconditions(name, steps.size)
        val persistedDefinitionCompatibility =
            checkpoint.requireWorkflowDefinitionCompatibility(
                workflowName = name,
                workflowId = context.workflowId,
            )
        requireCompatibleDefinition(
            workflowName = name,
            workflowId = context.workflowId,
            persisted = persistedDefinitionCompatibility,
            current = definitionCompatibility,
        )
        emitResumeStarted(name, context, observer, checkpoint, persistedDefinitionCompatibility)
        return checkpoint to persistedDefinitionCompatibility
    }

    private suspend fun executeTopLevelSteps(
        startIndex: Int,
        state: S,
        stepCounter: StepCounter,
        frame: WorkflowExecutionFrame<S>,
    ): S {
        var currentState = state
        var predecessorExecutionId =
            frame.resumedCheckpointMetadata
                ?.takeIf { startIndex > 0 }
                ?.get(LAST_COMPLETED_STEP_EXECUTION_ID_METADATA_KEY)
        val needsEvidence =
            frame.observer.needsExecutionEvidence() || currentCoroutineContext()[WorkflowStepExecutionScope] != null
        val services =
            runtimeServices.copy(
                stepAdmission = frame.persistenceSession?.stepAdmission(),
                stepAttemptAuthority = resolveStepAttemptAuthority(frame),
            )
        for (index in startIndex until steps.size) {
            val step = steps[index]
            val evidence = topLevelEvidence(index, startIndex, predecessorExecutionId, needsEvidence, frame)
            val execution =
                TopLevelStepExecution(
                    workflowName = name,
                    step = step,
                    stepCounter = stepCounter,
                    frame = frame,
                    index = index,
                    state = currentState,
                    needsEvidence = needsEvidence,
                    evidence = evidence,
                    resumedCheckpointMetadata =
                        if (index == startIndex) frame.resumedCheckpointMetadata else null,
                )
            val request = executeTopLevelStep(services, execution)
            val stepResult =
                if (frame.governedRunIdentity == null) {
                    stepExecutor.executeStep(step, request)
                } else {
                    withContext(governedStepContext(name, frame)) { stepExecutor.executeStep(step, request) }
                }
            currentState =
                completeTopLevelStep(execution, stepResult)
            predecessorExecutionId = evidence?.executionId
        }
        return currentState
    }

    private fun topLevelEvidence(
        index: Int,
        startIndex: Int,
        predecessorExecutionId: String?,
        needsEvidence: Boolean,
        frame: WorkflowExecutionFrame<S>,
    ): WorkflowExecutionEvidence? {
        if (!needsEvidence || frame.context.workflowId.isBlank()) return null
        val resumeFromExecutionId =
            if (index == startIndex) {
                frame.resumedCheckpointMetadata?.get(SUSPENDED_STEP_EXECUTION_ID_METADATA_KEY)
            } else {
                null
            }
        return newWorkflowExecutionEvidence(
            runId = frame.context.workflowId,
            lineage =
                WorkflowExecutionLineage(
                    parentExecutionId = null,
                    predecessorExecutionIds = listOfNotNull(predecessorExecutionId),
                    resumeFromExecutionId = resumeFromExecutionId,
                ),
            observer = frame.observer,
            source = runtimeServices.observationIdentitySource,
        )
    }

    private fun executeTopLevelStep(
        services: WorkflowStepExecutionServices,
        execution: TopLevelStepExecution<S>,
    ): WorkflowStepExecutionRequest<S> =
        WorkflowStepExecutionRequest(
            workflowName = execution.workflowName,
            state = execution.state,
            context = execution.frame.context,
            observer = execution.frame.observer,
            stepCounter = execution.stepCounter,
            persistenceSession = execution.frame.persistenceSession,
            topLevelStepIndex = execution.index,
            resumedCheckpointMetadata = execution.resumedCheckpointMetadata,
            services = services,
            evidence = execution.evidence,
            suppressEvidence =
                execution.frame.context.workflowId
                    .isBlank() ||
                    (execution.needsEvidence && execution.evidence == null),
            executeNestedSteps = { nestedSteps, nestedState ->
                executeSteps(
                    steps = nestedSteps,
                    state = nestedState,
                    context = execution.frame.context,
                    observer = execution.frame.observer,
                    stepCounter = execution.stepCounter,
                    services = services,
                )
            },
        )

    private suspend fun executeSteps(
        steps: List<InternalWorkflowStep<S>>,
        state: S,
        context: WorkflowContext,
        observer: WorkflowObserver,
        stepCounter: StepCounter,
        services: WorkflowStepExecutionServices,
    ): S {
        var currentState = state
        val coroutineContext = currentCoroutineContext()
        val parentEvidence = coroutineContext[WorkflowEvidenceScope]?.evidence
        var predecessorExecutionId = parentEvidence?.executionId?.takeIf { parentEvidence.selectedBranch != null }
        val needsEvidence = observer.needsExecutionEvidence() || coroutineContext[WorkflowStepExecutionScope] != null
        for (step in steps) {
            val evidence =
                if (needsEvidence && context.workflowId.isNotBlank()) {
                    newWorkflowExecutionEvidence(
                        runId = context.workflowId,
                        lineage =
                            WorkflowExecutionLineage(
                                parentExecutionId = parentEvidence?.executionId,
                                predecessorExecutionIds = listOfNotNull(predecessorExecutionId),
                            ),
                        observer = observer,
                        source = runtimeServices.observationIdentitySource,
                    )
                } else {
                    null
                }
            val request =
                WorkflowStepExecutionRequest(
                    workflowName = name,
                    state = currentState,
                    context = context,
                    observer = observer,
                    stepCounter = stepCounter,
                    persistenceSession = null,
                    topLevelStepIndex = null,
                    resumedCheckpointMetadata = null,
                    services = services,
                    evidence = evidence,
                    suppressEvidence = context.workflowId.isBlank() || (needsEvidence && evidence == null),
                    executeNestedSteps = { nestedSteps, nestedState ->
                        executeSteps(
                            steps = nestedSteps,
                            state = nestedState,
                            context = context,
                            observer = observer,
                            stepCounter = stepCounter,
                            services = services,
                        )
                    },
                )
            val stepResult = stepExecutor.executeStep(step, request)
            currentState = executeNestedWorkflowStep(stepResult, step, name)
            predecessorExecutionId = evidence?.executionId
        }
        return currentState
    }

    /**
     * Terminal failure handling for one run: a cancellation aborts under [NonCancellable]
     * without notifying the observer as a failure, anything else aborts and is reported.
     * Never returns — the failure is always rethrown to the caller.
     */
    private suspend fun failRun(
        error: Throwable,
        persistenceSession: WorkflowPersistenceSession<S>?,
        observer: FailureIsolatingWorkflowObserver,
        context: WorkflowContext,
    ): Nothing {
        persistenceSession?.runCatchingAbort(error)
        observer.onWorkflowFailed(name, error, context)
        throw error
    }
}

// Effect authorities are installed for the whole step execution. Governed runs fail closed
// when no session can admit the effect; ordinary runs keep their existing dispatch behavior.
private fun <S> workflowEffectAdmissionContext(
    workflowName: String,
    runtimeServices: WorkflowStepExecutionServices,
    persistenceSession: WorkflowPersistenceSession<S>?,
    governedRunIdentity: GovernedRunIdentity?,
    context: WorkflowContext,
): CoroutineContext {
    val effects = persistenceSession?.effectAdmissions()
    val refusing = governedRunIdentity?.let { refusingEffectAdmissions(workflowName, context.workflowId) }
    val process = effects?.process ?: refusing?.process
    val http = effects?.http ?: refusing?.http
    val mcp = effects?.mcp ?: refusing?.mcp
    val external = effects?.external ?: refusing?.external
    val evidenceStore =
        if (governedRunIdentity == null) {
            null
        } else {
            persistenceSession?.persistence?.evidenceStore
                ?: persistenceSession?.persistence?.checkpointStore.resolveEvidenceStore()
        }
    return WorkflowProcessAdmissionScope(process) +
        WorkflowHttpAdmissionScope(http) +
        WorkflowMcpAdmissionScope(mcp) +
        WorkflowExternalAdmissionScope(external) +
        WorkflowEffectEvidenceStoreScope(evidenceStore, runtimeServices.clock)
}

/**
 * Everything the top-level step loop needs to stay stable across one run: the run context,
 * its observer, the session that checkpoints it, the metadata recovered on resume, and the
 * governed attribution it must carry unchanged. Threaded as one value so the loop cannot be
 * called with a half-updated shape.
 *
 * Operational per-step state (current state, step index, per-step metadata) is deliberately
 * NOT here: that belongs to the loop, not to the frame.
 */
internal data class WorkflowExecutionFrame<S>(
    val context: WorkflowContext,
    val observer: WorkflowObserver,
    val persistenceSession: WorkflowPersistenceSession<S>?,
    val resumedCheckpointMetadata: Map<String, String>?,
    val governedRunIdentity: GovernedRunIdentity?,
)

private data class TopLevelStepExecution<S>(
    val workflowName: String,
    val step: InternalWorkflowStep<S>,
    val stepCounter: StepCounter,
    val frame: WorkflowExecutionFrame<S>,
    val index: Int,
    val state: S,
    val needsEvidence: Boolean,
    val evidence: WorkflowExecutionEvidence?,
    val resumedCheckpointMetadata: Map<String, String>?,
)

private suspend fun <S> saveInitialWorkflowCheckpoint(
    session: WorkflowPersistenceSession<S>?,
    state: S,
    stepExecutions: Int,
) {
    session?.saveCheckpoint(
        state = state,
        nextStepIndex = 0,
        lastCompletedStepName = null,
        stepExecutions = stepExecutions,
    )
}

private suspend fun <S> completeTopLevelStep(
    execution: TopLevelStepExecution<S>,
    stepResult: WorkflowStepExecutionResult<S>,
): S {
    val step = execution.step
    val frame = execution.frame
    val nextState =
        when (stepResult) {
            is WorkflowStepExecutionResult.Completed -> stepResult.state

            WorkflowStepExecutionResult.Suspended -> throw WorkflowSuspendedException(
                "Workflow '${execution.workflowName}' suspended at step '${step.name}' " +
                    "for workflowId='${frame.context.workflowId}'",
            )
        }
    frame.persistenceSession?.saveCheckpoint(
        state = nextState,
        nextStepIndex = execution.index + 1,
        lastCompletedStepName = step.name,
        stepExecutions = execution.stepCounter.stepExecutions,
        extraMetadata =
            execution.evidence
                ?.executionId
                ?.let { mapOf(LAST_COMPLETED_STEP_EXECUTION_ID_METADATA_KEY to it) }
                .orEmpty(),
    )
    return nextState
}

private fun <S> executeNestedWorkflowStep(
    result: WorkflowStepExecutionResult<S>,
    step: InternalWorkflowStep<S>,
    workflowName: String,
): S =
    when (result) {
        is WorkflowStepExecutionResult.Completed -> {
            result.state
        }

        WorkflowStepExecutionResult.Suspended -> {
            throw WorkflowSuspendedException(
                "Workflow '$workflowName' suspended at nested step '${step.name}', " +
                    "but nested checkpoint suspension is not supported",
            )
        }
    }

private fun emitResumeStarted(
    workflowName: String,
    context: WorkflowContext,
    observer: WorkflowObserver,
    checkpoint: WorkflowCheckpoint,
    persistedDefinitionCompatibility: WorkflowDefinitionCompatibility,
) {
    observer.onWorkflowStarted(workflowName, context)
    observer.emitWorkflowEvent(
        workflowName = workflowName,
        context = context,
        event =
            RuntimeEvent.of(RuntimeEvents.WORKFLOW_CHECKPOINT_LOADED) {
                set(RuntimeAttributes.WORKFLOW_ID_BARE, checkpoint.workflowId)
                set(RuntimeAttributes.NEXT_STEP_INDEX, checkpoint.nextStepIndex.toLong())
                set(RuntimeAttributes.STEP_EXECUTIONS, checkpoint.stepExecutions.toLong())
                set(RuntimeAttributes.REVISION, checkpoint.revision)
                set(RuntimeAttributes.HAS_LAST_COMPLETED_STEP, checkpoint.lastCompletedStepName != null)
                set(RuntimeAttributes.DEFINITION_VERSION, persistedDefinitionCompatibility.version)
                set(RuntimeAttributes.DEFINITION_DIGEST_ALGORITHM, persistedDefinitionCompatibility.digestAlgorithm)
            },
    )
}

private data class WorkflowCompletionTarget<S, R>(
    val workflowName: String,
    val resultSelector: (S) -> R,
)

private suspend fun <S, R> completeWorkflowRun(
    target: WorkflowCompletionTarget<S, R>,
    state: S,
    persistenceSession: WorkflowPersistenceSession<S>?,
    observer: FailureIsolatingWorkflowObserver,
    context: WorkflowContext,
): R {
    persistenceSession?.complete(workflowName = target.workflowName, context = context)
    observer.onWorkflowCompleted(target.workflowName, context)
    return target.resultSelector(state)
}

private suspend fun <S> failSuspended(
    name: String,
    suspended: WorkflowSuspendedException,
    persistenceSession: WorkflowPersistenceSession<S>?,
    observer: FailureIsolatingWorkflowObserver,
    context: WorkflowContext,
): Nothing {
    persistenceSession?.abort()
    observer.emitWorkflowEvent(
        workflowName = name,
        context = context,
        event =
            RuntimeEvent.of(RuntimeEvents.WORKFLOW_SUSPENDED) {
                set(RuntimeAttributes.WORKFLOW_ID_BARE, context.workflowId)
            },
    )
    throw suspended
}
