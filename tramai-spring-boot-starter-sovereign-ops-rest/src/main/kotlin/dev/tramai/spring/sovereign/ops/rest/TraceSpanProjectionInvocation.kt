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

internal fun collectInvocationSpans(
    invocation: InvocationTimeline,
    rootId: String,
    visibleStepIds: Set<String>,
    attemptStore: StepAttributedAttemptObservationStore?,
): List<TraceSpanDto> =
    buildList {
        val invocationId = "inv:${invocation.invocationId}"
        val attributedStepIds = attributedStepIds(invocation, attemptStore)
        val linkedStepId = attributedStepIds.singleOrNull()?.takeIf { it in visibleStepIds }
        val unresolvedStepId = attributedStepIds.singleOrNull()?.takeIf { it !in visibleStepIds }
        add(
            invocationSpan(
                invocation,
                rootId,
                InvocationSpanAttribution(linkedStepId, unresolvedStepId, attributedStepIds.size),
            ),
        )
        invocation.attempts.forEach { attempt -> add(attemptSpan(invocation.invocationId, invocationId, attempt)) }
    }

internal fun attributedStepIds(
    invocation: InvocationTimeline,
    attemptStore: StepAttributedAttemptObservationStore?,
): List<String> =
    invocation.attempts
        .mapNotNull { attempt -> attemptStore?.findStepExecutionId(invocation.invocationId, attempt.attempt) }
        .distinct()

internal fun invocationSpan(
    invocation: InvocationTimeline,
    rootId: String,
    attribution: InvocationSpanAttribution,
): TraceSpanDto =
    TraceSpanDto(
        spanId = "inv:${invocation.invocationId}",
        parentSpanId = attribution.linkedStepId?.let(::stepSpanId) ?: rootId,
        kind = "LLM_INVOCATION",
        name = "Invocation ${invocation.invocationId}",
        status = invocation.finalOutcome.name,
        metadata = invocationMetadata(attribution),
    )

internal fun invocationMetadata(attribution: InvocationSpanAttribution): Map<String, String> =
    buildMap {
        attribution.linkedStepId?.let { put("stepExecutionId", it) }
        attribution.unresolvedStepId?.let {
            put("evidenceStatus", "RELATIONSHIP_UNAVAILABLE")
            put("unresolvedStepExecutionId", it)
        }
        if (attribution.count > 1) put("evidenceStatus", "CONFLICTING_STEP_ATTRIBUTION")
    }

internal fun attemptSpan(
    invocationId: String,
    invId: String,
    attempt: dev.tramai.core.observation.attempt.ModelAttemptObservation,
): TraceSpanDto =
    TraceSpanDto(
        spanId = "attempt:$invocationId:${attempt.attempt}",
        parentSpanId = invId,
        kind = "LLM_ATTEMPT",
        name = "${attempt.providerId} · ${attempt.requestedModel}",
        status = attempt.outcome.name,
        startedAt = attempt.startedAt.toString(),
        completedAt = attempt.completedAt.toString(),
        durationMillis = attempt.durationMillis,
        metadata =
            buildMap {
                put("providerId", attempt.providerId)
                put("requestedModel", attempt.requestedModel)
                put("attempt", attempt.attempt.toString())
                attempt.reportedModel?.let { put("reportedModel", it) }
            },
    )

internal fun collectInvocationEdges(
    invocation: InvocationTimeline,
    stepSpans: List<TraceSpanDto>,
    attemptStore: StepAttributedAttemptObservationStore?,
): List<TraceEdgeDto> =
    buildList {
        val invocationId = "inv:${invocation.invocationId}"
        invocationStepEdge(invocation, stepSpans, attemptStore)?.let(::add)
        var previous = invocationId
        invocation.attempts.forEach { attempt ->
            val attemptId = "attempt:${invocation.invocationId}:${attempt.attempt}"
            val retry = attempt.attempt > 1
            add(
                TraceEdgeDto(
                    fromSpanId = previous,
                    toSpanId = attemptId,
                    kind = if (retry) "RETRY" else "CAUSAL",
                    label = if (retry) "retry #${attempt.attempt - 1}" else null,
                ),
            )
            previous = attemptId
        }
    }

internal fun invocationStepEdge(
    invocation: InvocationTimeline,
    stepSpans: List<TraceSpanDto>,
    attemptStore: StepAttributedAttemptObservationStore?,
): TraceEdgeDto? {
    val stepIds =
        invocation.attempts
            .mapNotNull { attempt -> attemptStore?.findStepExecutionId(invocation.invocationId, attempt.attempt) }
            .distinct()
    val stepId = stepIds.singleOrNull() ?: return null
    val exists = stepSpans.any { it.kind == "WORKFLOW_STEP" && it.metadata["stepExecutionId"] == stepId }
    return if (exists) TraceEdgeDto(stepSpanId(stepId), "inv:${invocation.invocationId}", "INVOCATION") else null
}

internal data class InvocationSpanAttribution(
    val linkedStepId: String?,
    val unresolvedStepId: String?,
    val count: Int,
)
