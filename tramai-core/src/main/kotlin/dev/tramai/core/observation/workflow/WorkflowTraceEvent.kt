package dev.tramai.core.observation.workflow

import java.time.Instant

/**
 * Kind of structured workflow-lifecycle, step, or branch event recorded for a run.
 */
public enum class WorkflowTraceEventKind {
    WORKFLOW_STARTED,
    WORKFLOW_COMPLETED,
    WORKFLOW_FAILED,
    WORKFLOW_CANCELLED,
    STEP_STARTED,
    STEP_COMPLETED,
    STEP_FAILED,
    STEP_SUSPENDED,
    BRANCH_EVALUATED,
}

/**
 * Content-free structured workflow execution event with timestamps and explicit relationships.
 *
 * Designed for building truthful execution graphs and timelines without exposing
 * raw prompts, expense descriptions, or credentials.
 */
public data class WorkflowTraceEvent(
    public val eventId: String,
    public val workflowRunId: String,
    public val workflowName: String,
    public val kind: WorkflowTraceEventKind,
    public val stepName: String? = null,
    public val stepKind: String? = null,
    public val parentStepId: String? = null,
    public val branchTarget: String? = null,
    public val outcome: String? = null,
    public val reasonCode: String? = null,
    public val occurredAt: Instant,
    public val durationMillis: Long? = null,
    public val metadata: Map<String, String> = emptyMap(),
)

/**
 * Optional, append-only observation store. Replaying an identical event ID is
 * idempotent; reusing an ID for different content fails without changing the
 * original. Queries return snapshots of retained events in append order, which
 * must not be interpreted as causal or timestamp order. Implementations must
 * document their retention and durability.
 */
public interface WorkflowTraceEventStore {
    public fun append(event: WorkflowTraceEvent)

    public fun findByWorkflowRun(workflowRunId: String): List<WorkflowTraceEvent>
}
