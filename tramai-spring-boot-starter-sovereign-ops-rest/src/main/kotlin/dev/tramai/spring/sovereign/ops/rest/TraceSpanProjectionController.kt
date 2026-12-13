package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.observation.attempt.AttemptObservationStore
import dev.tramai.core.observation.attempt.StepAttributedAttemptObservationStore
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.workflow.GovernedTraceAttribution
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

/**
 * Projects hierarchical [TraceSpanDto]s and causal [TraceEdgeDto]s from a governed run's
 * [SemanticTimeline] under the same authorization and scope-binding boundary as [GovernanceInspectionRestController].
 */
@OptIn(ExperimentalTramaiInternalApi::class)
@Suppress("UNUSED_PARAMETER")
@RestController
@RequestMapping("/tramai/sovereign/governance/runs/{workflowRunId}/spans")
@ConditionalOnProperty(prefix = "tramai.sovereign.ops", name = ["rest-control-plane-enabled"], havingValue = "true")
internal class TraceSpanProjectionController(
    private val inspectionController: GovernanceInspectionRestController,
    timelineQueries: ObjectProvider<SemanticTimelineQuery>,
    workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
    stepEventStores: ObjectProvider<WorkflowTraceEventStore>? = null,
    attemptStores: ObjectProvider<AttemptObservationStore>? = null,
) {
    private val stepEventStore = stepEventStores?.ifAvailable

    @OptIn(ExperimentalTramaiInternalApi::class)
    private val attemptAttributionStore = attemptStores?.ifAvailable as? StepAttributedAttemptObservationStore

    @GetMapping
    @Suppress("LongParameterList", "ReturnCount")
    fun spans(
        @PathVariable workflowRunId: String,
        @RequestParam workloadId: String,
        @RequestParam environmentId: String,
        @RequestParam deploymentId: String,
        @RequestParam configurationId: String,
        @RequestParam configurationVersion: String,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> {
        val response =
            inspectionController.timeline(
                workflowRunId,
                workloadId,
                environmentId,
                deploymentId,
                configurationId,
                configurationVersion,
                authority,
            )
        if (!response.statusCode.is2xxSuccessful) return response
        val timeline =
            (response.body as? SemanticTimelineResponse)?.timeline
                ?: return inspectionController.unavailable(workflowRunId)
        val scope =
            inspectionController.validateScope(
                workflowRunId,
                ValidatedGovernedScope(workloadId, environmentId, deploymentId, configurationId, configurationVersion),
            ) ?: return inspectionController.invalidScope(workflowRunId)
        return ResponseEntity.ok(projectSpans(timeline, scope.governedRun(workflowRunId)))
    }

    private fun projectSpans(
        timeline: SemanticTimeline,
        identity: dev.tramai.core.identity.GovernedRunIdentity,
    ): TraceSpanResponse {
        val rootId = "run:${timeline.workflowRunId}"
        val stepEvents =
            stepEventStore
                ?.findByWorkflowRun(timeline.workflowRunId)
                .orEmpty()
                .filter { GovernedTraceAttribution.matches(it, identity) }
        return TraceSpanResponse(
            status = "FOUND",
            workflowRunId = timeline.workflowRunId,
            spans = collectSpans(timeline, rootId, stepEvents, attemptAttributionStore),
            edges = collectEdges(timeline, rootId, stepEvents, attemptAttributionStore),
        )
    }
}
