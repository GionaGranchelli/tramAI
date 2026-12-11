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

internal fun collectEdges(
    timeline: SemanticTimeline,
    rootId: String,
    stepEvents: List<WorkflowTraceEvent>,
    attemptStore: StepAttributedAttemptObservationStore?,
): List<TraceEdgeDto> {
    val stepSpans = collectStepSpans(stepEvents, rootId)
    val visibleStepIds = stepSpans.map { it.spanId }.toSet()
    val branchSpans = stepSpans.filter { it.kind == "BRANCH" }
    return buildList {
        governanceEdge(timeline, rootId)?.let(::add)
        stepSpans.forEach { step ->
            addAll(collectStepEdges(step, rootId, visibleStepIds, branchSpans, stepSpans))
        }
        timeline.invocations.forEach { invocation ->
            addAll(collectInvocationEdges(invocation, stepSpans, attemptStore))
        }
    }
}

internal fun governanceEdge(
    timeline: SemanticTimeline,
    rootId: String,
): TraceEdgeDto? {
    val governance = timeline.governance as? GovernanceSection.Snapshot ?: return null
    return TraceEdgeDto(
        rootId,
        "gov:${timeline.workflowRunId}",
        "GOVERNANCE",
        governance.decisionKinds.firstOrNull()?.name,
    )
}

internal fun collectStepEdges(
    step: TraceSpanDto,
    rootId: String,
    visibleStepIds: Set<String>,
    branchSpans: List<TraceSpanDto>,
    allStepSpans: List<TraceSpanDto>,
): List<TraceEdgeDto> =
    if (step.kind == "BRANCH") {
        branchEdges(step, visibleStepIds)
    } else {
        buildList {
            containmentEdge(step, rootId, visibleStepIds)?.let(::add)
            addAll(predecessorEdges(step, visibleStepIds, branchSpans))
            resumeEdge(step, visibleStepIds)?.let(::add)
            retryEdge(step, allStepSpans)?.let(::add)
        }
    }

internal fun branchEdges(
    branch: TraceSpanDto,
    visibleStepIds: Set<String>,
): List<TraceEdgeDto> =
    branch.parentSpanId
        ?.takeIf { it in visibleStepIds }
        ?.let { listOf(TraceEdgeDto(it, branch.spanId, "BRANCH", branch.metadata["branchTarget"])) }
        .orEmpty()

internal fun containmentEdge(
    step: TraceSpanDto,
    rootId: String,
    visibleStepIds: Set<String>,
): TraceEdgeDto? {
    val parentId = step.metadata["parentStepExecutionId"]
    val parent = parentId?.let(::stepSpanId) ?: if (parentId == null) rootId else null
    return parent
        ?.takeIf { it == rootId || it in visibleStepIds }
        ?.let { TraceEdgeDto(it, step.spanId, "CONTAINS") }
}

internal fun predecessorEdges(
    step: TraceSpanDto,
    visibleStepIds: Set<String>,
    branchSpans: List<TraceSpanDto>,
): List<TraceEdgeDto> =
    step.metadata["predecessorExecutionIds"]
        .orEmpty()
        .split(',')
        .filter(String::isNotBlank)
        .mapNotNull { predecessor ->
            predecessorEdge(step, predecessor, visibleStepIds, branchSpans)
        }

internal fun predecessorEdge(
    step: TraceSpanDto,
    predecessor: String,
    visibleStepIds: Set<String>,
    branchSpans: List<TraceSpanDto>,
): TraceEdgeDto? {
    val predecessorSpanId = stepSpanId(predecessor)
    if (predecessorSpanId !in visibleStepIds) return null
    val selectedBranch =
        branchSpans.firstOrNull {
            it.parentSpanId == predecessorSpanId && step.metadata["parentStepExecutionId"] == predecessor
        }
    return selectedBranch?.let {
        TraceEdgeDto(it.spanId, step.spanId, "BRANCH_PATH", it.metadata["branchTarget"])
    } ?: TraceEdgeDto(predecessorSpanId, step.spanId, "PREDECESSOR")
}

internal fun resumeEdge(
    step: TraceSpanDto,
    visibleStepIds: Set<String>,
): TraceEdgeDto? =
    step.metadata["resumeFromStepExecutionId"]
        ?.let(::stepSpanId)
        ?.takeIf { it in visibleStepIds }
        ?.let { TraceEdgeDto(it, step.spanId, "RESUME") }

internal fun retryEdge(
    step: TraceSpanDto,
    stepSpans: List<TraceSpanDto>,
): TraceEdgeDto? =
    step.metadata["retryOfStepAttemptId"]
        ?.let { id -> stepSpans.firstOrNull { it.metadata["persistedStepAttemptId"] == id } }
        ?.let { TraceEdgeDto(it.spanId, step.spanId, "RETRY", "recovered retry") }
