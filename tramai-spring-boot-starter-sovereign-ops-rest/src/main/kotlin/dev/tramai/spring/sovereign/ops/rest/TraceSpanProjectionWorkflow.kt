package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.observation.attempt.AttemptObservationStore
import dev.tramai.core.observation.attempt.StepAttributedAttemptObservationStore
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.security.timeline.GovernanceSection
import dev.tramai.security.timeline.InvocationTimeline
import dev.tramai.security.timeline.SemanticTimeline
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.security.timeline.TimelineRequest
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Duration

internal fun collectSpans(
    timeline: SemanticTimeline,
    rootId: String,
    stepEvents: List<WorkflowTraceEvent>,
    attemptStore: StepAttributedAttemptObservationStore?,
): List<TraceSpanDto> {
    val stepSpans = collectStepSpans(stepEvents, rootId)
    val visibleStepIds =
        stepSpans
            .filter { it.kind == "WORKFLOW_STEP" }
            .mapNotNull { it.metadata["stepExecutionId"] }
            .toSet()
    return buildList {
        add(workflowRunSpan(timeline, rootId, stepEvents))
        (timeline.governance as? GovernanceSection.Snapshot)?.let { gov ->
            add(governanceGateSpan(timeline.workflowRunId, rootId, gov))
        }
        addAll(stepSpans)
        timeline.invocations.forEach { invocation ->
            addAll(collectInvocationSpans(invocation, rootId, visibleStepIds, attemptStore))
        }
    }
}

internal fun workflowRunSpan(
    timeline: SemanticTimeline,
    rootId: String,
    stepEvents: List<WorkflowTraceEvent>,
): TraceSpanDto {
    val startedAt =
        stepEvents
            .filter { it.kind == WorkflowTraceEventKind.WORKFLOW_STARTED }
            .minOfOrNull { it.occurredAt }
    val terminal = stepEvents.filter { it.kind in WORKFLOW_TERMINAL_KINDS }.maxByOrNull { it.occurredAt }
    val completedAt = terminal?.occurredAt
    val duration = terminal?.durationMillis ?: workflowDuration(startedAt, completedAt)
    return TraceSpanDto(
        spanId = rootId,
        parentSpanId = null,
        kind = "WORKFLOW_RUN",
        name = "WorkflowRun ${timeline.workflowRunId}",
        status = terminalRunStatus(timeline, stepEvents),
        startedAt = startedAt?.toString(),
        completedAt = completedAt?.toString(),
        durationMillis = duration,
        metadata = mapOf("correlation" to timeline.correlation.name),
    )
}

internal fun workflowDuration(
    startedAt: java.time.Instant?,
    completedAt: java.time.Instant?,
): Long? =
    if (startedAt != null && completedAt != null) {
        Duration.between(startedAt, completedAt).toMillis().coerceAtLeast(0L)
    } else {
        null
    }

internal fun terminalRunStatus(
    timeline: SemanticTimeline,
    stepEvents: List<WorkflowTraceEvent>,
): String {
    val terminal =
        stepEvents
            .filter {
                it.kind == WorkflowTraceEventKind.WORKFLOW_COMPLETED ||
                    it.kind == WorkflowTraceEventKind.WORKFLOW_FAILED ||
                    it.kind == WorkflowTraceEventKind.WORKFLOW_CANCELLED
            }.maxByOrNull { it.occurredAt }
    return terminal?.outcome ?: timeline.history.name
}

internal val WORKFLOW_TERMINAL_KINDS =
    setOf(
        WorkflowTraceEventKind.WORKFLOW_COMPLETED,
        WorkflowTraceEventKind.WORKFLOW_FAILED,
        WorkflowTraceEventKind.WORKFLOW_CANCELLED,
    )
