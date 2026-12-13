package dev.tramai.orchestration

import dev.tramai.core.identity.GovernedRunScope
import dev.tramai.core.observation.event.RuntimeEvent
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.GovernedTraceAttribution
import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import dev.tramai.core.time.defaultRuntimeClock
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * [WorkflowObserver] that records content-free [WorkflowTraceEvent]s into a
 * [WorkflowTraceEventStore] with wall-clock timestamps, durations, and recorded branch selections.
 * Parent relationships are omitted when observer callbacks do not establish them.
 */
public class WorkflowTraceRecordingObserver
    @JvmOverloads
    @OptIn(ExperimentalTramaiInternalApi::class)
    constructor(
        private val store: WorkflowTraceEventStore,
        private val clock: Clock = defaultRuntimeClock(),
        private val delegate: WorkflowObserver? = null,
    ) : WorkflowObserver {
        private val eventIdentitySource: WorkflowObservationIdentitySource = DefaultWorkflowObservationIdentitySource
        private val forwarder = WorkflowObserverForwarder(delegate)

        override fun onWorkflowStarted(
            workflowName: String,
            context: WorkflowContext,
        ) {
            val now = clock.instant()
            store.append(
                WorkflowTraceEvent(
                    eventId = eventIdentitySource.newId(),
                    workflowRunId = context.workflowId,
                    workflowName = workflowName,
                    kind = WorkflowTraceEventKind.WORKFLOW_STARTED,
                    outcome = "STARTED",
                    occurredAt = now,
                    metadata = governedMetadata(context),
                ),
            )
            forwarder.workflowStarted(workflowName, context)
        }

        override fun onWorkflowEvent(
            workflowName: String,
            name: String,
            attributes: Map<String, Any?>,
            context: WorkflowContext,
        ) {
            if (name == WORKFLOW_STEP_SUSPENDED_EVENT) {
                val stepName = attributes[WORKFLOW_STEP_NAME_ATTRIBUTE] as? String
                if (stepName != null) {
                    val now = clock.instant()
                    val durationMillis = stepDuration(store, context.workflowId, stepExecutionId(context), now)
                    store.append(
                        WorkflowTraceEvent(
                            eventId = eventIdentitySource.newId(),
                            workflowRunId = context.workflowId,
                            workflowName = workflowName,
                            kind = WorkflowTraceEventKind.STEP_SUSPENDED,
                            stepName = stepName,
                            outcome = "SUSPENDED",
                            occurredAt = now,
                            durationMillis = durationMillis,
                            metadata = stepEvidence(context),
                        ),
                    )
                }
            }
            forwarder.workflowEvent(workflowName, name, attributes, context)
        }

        override fun onWorkflowEvent(
            workflowName: String,
            event: RuntimeEvent,
            context: WorkflowContext,
        ) {
            forwarder.workflowEvent(workflowName, event, context)
        }

        override fun onStepStarted(
            workflowName: String,
            stepName: String,
            context: WorkflowContext,
        ) {
            val now = clock.instant()
            store.append(
                WorkflowTraceEvent(
                    eventId = eventIdentitySource.newId(),
                    workflowRunId = context.workflowId,
                    workflowName = workflowName,
                    kind = WorkflowTraceEventKind.STEP_STARTED,
                    stepName = stepName,
                    outcome = "STARTED",
                    occurredAt = now,
                    metadata = stepEvidence(context),
                ),
            )
            forwarder.stepStarted(workflowName, stepName, context)
        }

        override fun onStepCompleted(
            workflowName: String,
            stepName: String,
            context: WorkflowContext,
        ) {
            val now = clock.instant()
            val durationMillis = stepDuration(store, context.workflowId, stepExecutionId(context), now)
            store.append(
                WorkflowTraceEvent(
                    eventId = eventIdentitySource.newId(),
                    workflowRunId = context.workflowId,
                    workflowName = workflowName,
                    kind = WorkflowTraceEventKind.STEP_COMPLETED,
                    stepName = stepName,
                    outcome = "COMPLETED",
                    occurredAt = now,
                    durationMillis = durationMillis,
                    metadata = stepEvidence(context),
                ),
            )
            forwarder.stepCompleted(workflowName, stepName, context)
        }

        override fun onStepFailed(
            workflowName: String,
            stepName: String,
            error: Throwable,
            context: WorkflowContext,
        ) {
            val now = clock.instant()
            val durationMillis = stepDuration(store, context.workflowId, stepExecutionId(context), now)
            store.append(
                WorkflowTraceEvent(
                    eventId = eventIdentitySource.newId(),
                    workflowRunId = context.workflowId,
                    workflowName = workflowName,
                    kind = WorkflowTraceEventKind.STEP_FAILED,
                    stepName = stepName,
                    outcome = "FAILED",
                    reasonCode = error::class.simpleName,
                    occurredAt = now,
                    durationMillis = durationMillis,
                    metadata = stepEvidence(context),
                ),
            )
            forwarder.stepFailed(workflowName, stepName, error, context)
        }

        override fun onBranchEvaluated(
            workflowName: String,
            stepName: String,
            branchKey: String,
            context: WorkflowContext,
        ) {
            val now = clock.instant()
            store.append(
                WorkflowTraceEvent(
                    eventId = eventIdentitySource.newId(),
                    workflowRunId = context.workflowId,
                    workflowName = workflowName,
                    kind = WorkflowTraceEventKind.BRANCH_EVALUATED,
                    stepName = stepName,
                    stepKind = "BRANCH",
                    branchTarget = branchKey,
                    outcome = "BRANCH_SELECTED",
                    occurredAt = now,
                    metadata = stepEvidence(context),
                ),
            )
            forwarder.branchEvaluated(workflowName, stepName, branchKey, context)
        }

        override fun onWorkflowCompleted(
            workflowName: String,
            context: WorkflowContext,
        ) {
            val now = clock.instant()
            val durationMillis = workflowDuration(store, context.workflowId, now)
            store.append(
                WorkflowTraceEvent(
                    eventId = eventIdentitySource.newId(),
                    workflowRunId = context.workflowId,
                    workflowName = workflowName,
                    kind = WorkflowTraceEventKind.WORKFLOW_COMPLETED,
                    outcome = "COMPLETED",
                    occurredAt = now,
                    durationMillis = durationMillis,
                    metadata = governedMetadata(context),
                ),
            )
            forwarder.workflowCompleted(workflowName, context)
        }

        override fun onWorkflowFailed(
            workflowName: String,
            error: Throwable,
            context: WorkflowContext,
        ) {
            val now = clock.instant()
            val durationMillis = workflowDuration(store, context.workflowId, now)
            val isCancelled = error is kotlinx.coroutines.CancellationException
            store.append(
                WorkflowTraceEvent(
                    eventId = eventIdentitySource.newId(),
                    workflowRunId = context.workflowId,
                    workflowName = workflowName,
                    kind =
                        if (isCancelled) {
                            WorkflowTraceEventKind.WORKFLOW_CANCELLED
                        } else {
                            WorkflowTraceEventKind.WORKFLOW_FAILED
                        },
                    outcome = if (isCancelled) "CANCELLED" else "FAILED",
                    reasonCode = error::class.simpleName,
                    occurredAt = now,
                    durationMillis = durationMillis,
                    metadata = governedMetadata(context),
                ),
            )
            forwarder.workflowFailed(workflowName, error, context)
        }

        override fun onScheduledTick(
            workflowName: String,
            scheduledFireAt: Instant,
            context: WorkflowContext,
        ) {
            forwarder.scheduledTick(workflowName, scheduledFireAt, context)
        }
    }

@OptIn(ExperimentalTramaiInternalApi::class)
private fun workflowDuration(
    store: WorkflowTraceEventStore,
    workflowId: String,
    now: Instant,
): Long? {
    val identity = GovernedRunScope.currentThreadIdentity()?.takeIf { it.runId.value == workflowId }
    val start =
        store
            .findByWorkflowRun(
                workflowId,
            ).filter {
                it.kind == WorkflowTraceEventKind.WORKFLOW_STARTED &&
                    (identity == null || GovernedTraceAttribution.matches(it, identity))
            }.minByOrNull { it.occurredAt }
    return start?.let { Duration.between(it.occurredAt, now).toMillis().coerceAtLeast(0L) }
}

// shortcut: scans retained run events for each step; use indexed occurrence IDs for long-running workflows.
@OptIn(ExperimentalTramaiInternalApi::class)
private fun stepDuration(
    store: WorkflowTraceEventStore,
    workflowId: String,
    stepExecutionId: String?,
    now: Instant,
): Long? =
    stepExecutionId
        ?.let { id ->
            val identity = GovernedRunScope.currentThreadIdentity()?.takeIf { it.runId.value == workflowId }
            store.findByWorkflowRun(workflowId).filter {
                it.kind == WorkflowTraceEventKind.STEP_STARTED && it.metadata["stepExecutionId"] == id &&
                    (identity == null || GovernedTraceAttribution.matches(it, identity))
            }
        }?.singleOrNull()
        ?.occurredAt
        ?.let { started -> Duration.between(started, now).toMillis().coerceAtLeast(0L) }

private fun stepExecutionId(context: WorkflowContext): String? =
    WorkflowEvidenceScope.current()?.takeIf { it.runId == context.workflowId }?.executionId

@OptIn(ExperimentalTramaiInternalApi::class)
private fun stepEvidence(context: WorkflowContext): Map<String, String> {
    val evidence =
        WorkflowEvidenceScope
            .current()
            ?.takeIf { it.runId == context.workflowId }
            ?.metadata()
            .orEmpty()
    val identity = GovernedRunScope.currentThreadIdentity()?.takeIf { it.runId.value == context.workflowId }
    return evidence + (identity?.let(GovernedTraceAttribution::metadata) ?: emptyMap())
}

@OptIn(ExperimentalTramaiInternalApi::class)
private fun governedMetadata(context: WorkflowContext): Map<String, String> =
    GovernedRunScope
        .currentThreadIdentity()
        ?.takeIf { it.runId.value == context.workflowId }
        ?.let(GovernedTraceAttribution::metadata)
        .orEmpty()
