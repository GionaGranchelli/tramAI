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

internal fun branchSpan(event: WorkflowTraceEvent): TraceSpanDto {
    val target = event.branchTarget
    val sourceExecutionId = event.metadata["stepExecutionId"]
    return TraceSpanDto(
        spanId = "branch:${event.eventId}",
        parentSpanId = sourceExecutionId?.let(::stepSpanId),
        kind = "BRANCH",
        name = target?.let { "Branch -> $it" } ?: "Branch selection",
        status = event.outcome ?: "UNKNOWN",
        startedAt = event.occurredAt.toString(),
        completedAt = event.occurredAt.toString(),
        metadata =
            buildMap {
                target?.let { put("branchTarget", it) }
                event.stepName?.let { put("stepName", it) }
                sourceExecutionId?.let { put("stepExecutionId", it) }
            },
    )
}

internal fun governanceGateSpan(
    workflowRunId: String,
    rootId: String,
    gov: GovernanceSection.Snapshot,
): TraceSpanDto {
    val verdicts = gov.view.decisions.mapNotNull { it.decision?.uppercase() }
    val gateStatus =
        when {
            verdicts.any { it.contains("DENY") || it.contains("REJECT") || it.contains("BLOCK") } -> "DENY"
            verdicts.any { it.contains("APPROVAL") || it.contains("REVIEW") } -> "REQUIRE_APPROVAL"
            verdicts.isNotEmpty() -> verdicts.last()
            else -> gov.view.currency.registration.name
        }
    return TraceSpanDto(
        spanId = "gov:$workflowRunId",
        parentSpanId = rootId,
        kind = "GOVERNANCE_GATE",
        name = "Governance Policy Gate",
        status = gateStatus,
        metadata =
            mapOf(
                "decisions" to gov.decisionKinds.joinToString(","),
                "verdicts" to verdicts.joinToString(","),
                "auditHead" to
                    gov.view.provenance.auditHeadPosition
                        .toString(),
            ),
    )
}
