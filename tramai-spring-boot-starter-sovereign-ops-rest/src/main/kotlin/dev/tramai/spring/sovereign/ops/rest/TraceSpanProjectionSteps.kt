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

internal fun collectStepSpans(
    events: List<WorkflowTraceEvent>,
    rootId: String,
): List<TraceSpanDto> {
    if (events.isEmpty()) return emptyList()
    val stepEvents = events.filter { it.kind in STEP_EVENT_KINDS && it.stepName != null }
    val byExecution =
        stepEvents
            .filter { !it.metadata["stepExecutionId"].isNullOrBlank() }
            .groupBy { it.metadata.getValue("stepExecutionId") }
    val spans =
        buildList {
            byExecution.forEach { (executionId, related) -> add(knownStepSpan(executionId, related, rootId)) }
            stepEvents
                .filter { it.metadata["stepExecutionId"].isNullOrBlank() }
                .mapTo(this, ::legacyStepSpan)
            events
                .filter { it.kind == WorkflowTraceEventKind.BRANCH_EVALUATED }
                .mapTo(this, ::branchSpan)
        }
    val visibleIds = spans.map { it.spanId }.toSet()
    return spans
        .map { addRelationshipAvailability(it, visibleIds) }
        .sortedBy { it.startedAt ?: it.completedAt ?: "" }
}

internal fun knownStepSpan(
    executionId: String,
    related: List<WorkflowTraceEvent>,
    rootId: String,
): TraceSpanDto {
    val started = related.singleEventOfKind(WorkflowTraceEventKind.STEP_STARTED)
    val terminal = related.singleTerminalEvent()
    val source = terminal ?: started ?: related.first()
    val parentId = source.metadata["parentStepExecutionId"]
    return TraceSpanDto(
        spanId = stepSpanId(executionId),
        parentSpanId = parentId?.let(::stepSpanId) ?: if (parentId == null) rootId else null,
        kind = "WORKFLOW_STEP",
        name = source.stepName.orEmpty(),
        status = stepStatus(related, terminal),
        startedAt = started?.occurredAt?.toString(),
        completedAt = terminal?.occurredAt?.toString(),
        durationMillis = terminal?.durationMillis,
        metadata = stepMetadata(executionId, source, terminal, started, parentId),
    )
}

internal fun List<WorkflowTraceEvent>.singleEventOfKind(kind: WorkflowTraceEventKind): WorkflowTraceEvent? =
    filter { it.kind == kind }.singleOrNull()

internal fun List<WorkflowTraceEvent>.singleTerminalEvent() = filter { it.kind in STEP_TERMINAL_KINDS }.singleOrNull()

internal fun stepStatus(
    related: List<WorkflowTraceEvent>,
    terminal: WorkflowTraceEvent?,
): String =
    if (related.count { it.kind in STEP_TERMINAL_KINDS } > 1) {
        "CONFLICTING_TERMINAL_EVIDENCE"
    } else {
        terminal?.outcome ?: "UNKNOWN"
    }

internal fun stepMetadata(
    executionId: String,
    source: WorkflowTraceEvent,
    terminal: WorkflowTraceEvent?,
    started: WorkflowTraceEvent?,
    parentId: String?,
): Map<String, String> =
    buildMap {
        put("stepExecutionId", executionId)
        parentId?.let { put("parentStepExecutionId", it) }
        source.metadata["predecessorExecutionIds"]?.let { put("predecessorExecutionIds", it) }
        source.stepKind?.let { put("stepKind", it) }
        terminal?.reasonCode?.let { put("reasonCode", it) }
        source.metadata["persistedStepAttemptId"]?.let { put("persistedStepAttemptId", it) }
        source.metadata["retryOfStepAttemptId"]?.let { put("retryOfStepAttemptId", it) }
        source.metadata["resumeFromStepExecutionId"]?.let { put("resumeFromStepExecutionId", it) }
        if (started == null || terminal == null) put("evidenceStatus", "PARTIAL")
    }

internal fun legacyStepSpan(event: WorkflowTraceEvent): TraceSpanDto =
    TraceSpanDto(
        spanId = "step-event:${event.eventId}",
        parentSpanId = null,
        kind = "WORKFLOW_STEP",
        name = event.stepName.orEmpty(),
        status = "IDENTITY_UNAVAILABLE",
        startedAt = if (event.kind == WorkflowTraceEventKind.STEP_STARTED) event.occurredAt.toString() else null,
        completedAt = if (event.kind in STEP_TERMINAL_KINDS) event.occurredAt.toString() else null,
        metadata = mapOf("evidenceStatus" to "IDENTITY_UNAVAILABLE"),
    )

internal fun addRelationshipAvailability(
    span: TraceSpanDto,
    visibleIds: Set<String>,
): TraceSpanDto {
    if (span.kind == "WORKFLOW_STEP") {
        val unresolved = unresolvedReferences(span).distinct().filter { stepSpanId(it) !in visibleIds }
        if (unresolved.isNotEmpty()) {
            return span.copy(
                status = if (span.status == "UNKNOWN") "RELATIONSHIP_UNAVAILABLE" else span.status,
                metadata =
                    span.metadata +
                        mapOf(
                            "evidenceStatus" to "RELATIONSHIP_UNAVAILABLE",
                            "unresolvedReferences" to unresolved.joinToString(","),
                        ),
            )
        }
    }
    return span
}

internal fun unresolvedReferences(span: TraceSpanDto): List<String> =
    buildList {
        span.metadata["parentStepExecutionId"]?.let(::add)
        span.metadata["predecessorExecutionIds"]
            ?.split(',')
            ?.filter(String::isNotBlank)
            ?.let(::addAll)
        span.metadata["resumeFromStepExecutionId"]?.let(::add)
    }

internal val STEP_EVENT_KINDS =
    setOf(
        WorkflowTraceEventKind.STEP_STARTED,
        WorkflowTraceEventKind.STEP_COMPLETED,
        WorkflowTraceEventKind.STEP_FAILED,
        WorkflowTraceEventKind.STEP_SUSPENDED,
    )

internal val STEP_TERMINAL_KINDS =
    setOf(
        WorkflowTraceEventKind.STEP_COMPLETED,
        WorkflowTraceEventKind.STEP_FAILED,
        WorkflowTraceEventKind.STEP_SUSPENDED,
    )

internal fun stepSpanId(executionId: String): String = "step:$executionId"
