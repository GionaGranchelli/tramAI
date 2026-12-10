package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.security.timeline.GovernanceSection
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

/**
 * Projects hierarchical [TraceSpanDto]s and causal [TraceEdgeDto]s from a governed run's
 * [SemanticTimeline] under the same authorization and scope-binding boundary as [GovernanceInspectionRestController].
 */
@RestController
@RequestMapping("/tramai/sovereign/governance/runs/{workflowRunId}/spans")
@ConditionalOnProperty(prefix = "tramai.sovereign.ops", name = ["rest-control-plane-enabled"], havingValue = "true")
internal class TraceSpanProjectionController(
    private val inspectionController: GovernanceInspectionRestController,
    timelineQueries: ObjectProvider<SemanticTimelineQuery>,
    workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
) {
    private val timelineQueries = timelineQueries.ifAvailable
    private val workloadQueries = workloadQueries.ifAvailable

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
        val scope =
            inspectionController.validateScope(
                workflowRunId,
                ValidatedGovernedScope(workloadId, environmentId, deploymentId, configurationId, configurationVersion),
            )
                ?: return inspectionController.invalidScope(workflowRunId)
        if (!authority.holds(OperatorCapability.INSPECT_GOVERNANCE)) {
            return inspectionController.denied(workflowRunId)
        }
        val scopeBinding = scope.authoritativeWorkloadBinding(workloadQueries)
        if (scopeBinding.match == ScopeMatch.UNAVAILABLE) return inspectionController.unavailable(workflowRunId)
        if (scopeBinding.match == ScopeMatch.MISMATCH) return inspectionController.scopeMismatch(workflowRunId)

        val service = timelineQueries ?: return inspectionController.unavailable(workflowRunId)
        val timeline = service.timeline(TimelineRequest(workflowRunId, scope.toQuery(workflowRunId)))
        if (timeline.workflowRunId != workflowRunId) return inspectionController.scopeMismatch(workflowRunId)
        val snapshot = timeline.governance as? GovernanceSection.Snapshot
        if (snapshot != null &&
            !scope.matchesProjection(snapshot.view, workflowRunId, scopeBinding.registrationVersion)
        ) {
            return inspectionController.scopeMismatch(workflowRunId)
        }
        return ResponseEntity.ok(projectSpans(timeline))
    }

    private fun projectSpans(timeline: SemanticTimeline): TraceSpanResponse {
        val rootId = "run:${timeline.workflowRunId}"
        val gov = timeline.governance
        val spans =
            buildList {
                add(
                    TraceSpanDto(
                        spanId = rootId,
                        parentSpanId = null,
                        kind = "WORKFLOW_RUN",
                        name = "WorkflowRun ${timeline.workflowRunId}",
                        status = timeline.history.name,
                        startedAt = timeline.firstAttemptAt?.toString(),
                        metadata = mapOf("correlation" to timeline.correlation.name),
                    ),
                )
                if (gov is GovernanceSection.Snapshot) {
                    add(
                        TraceSpanDto(
                            spanId = "gov:${timeline.workflowRunId}",
                            parentSpanId = rootId,
                            kind = "GOVERNANCE_GATE",
                            name = "Governance Policy Gate",
                            status = gov.view.currency.registration.name,
                            metadata =
                                mapOf(
                                    "decisions" to gov.decisionKinds.joinToString(","),
                                    "auditHead" to
                                        gov.view.provenance.auditHeadPosition
                                            .toString(),
                                ),
                        ),
                    )
                }
                for (inv in timeline.invocations) {
                    val invId = "inv:${inv.invocationId}"
                    add(
                        TraceSpanDto(
                            spanId = invId,
                            parentSpanId = rootId,
                            kind = "LLM_INVOCATION",
                            name = "Invocation ${inv.invocationId}",
                            status = inv.finalOutcome.name,
                        ),
                    )
                    for (attempt in inv.attempts) {
                        add(
                            TraceSpanDto(
                                spanId = "attempt:${inv.invocationId}:${attempt.attempt}",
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
                            ),
                        )
                    }
                }
            }
        val edges =
            buildList {
                var prevSpanId = rootId
                if (gov is GovernanceSection.Snapshot) {
                    val govId = "gov:${timeline.workflowRunId}"
                    add(TraceEdgeDto(prevSpanId, govId, "GOVERNANCE", gov.decisionKinds.firstOrNull()?.name))
                    prevSpanId = govId
                }
                for (inv in timeline.invocations) {
                    var attemptPrev = prevSpanId
                    for (attempt in inv.attempts) {
                        val attemptId = "attempt:${inv.invocationId}:${attempt.attempt}"
                        val isRetry = attempt.attempt > 1
                        add(
                            TraceEdgeDto(
                                fromSpanId = attemptPrev,
                                toSpanId = attemptId,
                                kind = if (isRetry) "RETRY" else "CAUSAL",
                                label = if (isRetry) "retry #${attempt.attempt}" else null,
                            ),
                        )
                        attemptPrev = attemptId
                    }
                    prevSpanId = attemptPrev
                }
            }
        return TraceSpanResponse("FOUND", timeline.workflowRunId, spans, edges)
    }
}
