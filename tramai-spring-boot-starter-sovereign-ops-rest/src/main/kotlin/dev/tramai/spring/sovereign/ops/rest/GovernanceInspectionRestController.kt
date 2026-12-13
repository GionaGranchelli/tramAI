package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.QueryConsistency
import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.security.governance.query.GovernanceProjectionView
import dev.tramai.security.governance.query.GovernanceQueryRequest
import dev.tramai.security.governance.query.GovernanceQueryResult
import dev.tramai.security.governance.query.GovernanceQueryService
import dev.tramai.security.reconstruction.EvidenceBackedReconstructor
import dev.tramai.security.reconstruction.ReconstructionResult
import dev.tramai.security.timeline.AttemptHistoryState
import dev.tramai.security.timeline.CorrelationEvidence
import dev.tramai.security.timeline.GovernanceSection
import dev.tramai.security.timeline.GovernedSemanticTimelineQuery
import dev.tramai.security.timeline.SemanticTimeline
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.security.timeline.TimelineRequest
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import kotlinx.coroutines.runBlocking
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Closed, safe response envelope for one governance projection read. */
data class GovernanceInspectionResponse(
    val status: String,
    val workflowRunId: String,
    val projection: GovernanceProjectionView? = null,
    val reasonCode: String? = null,
)

/** Closed, safe response envelope for one semantic timeline read. */
data class SemanticTimelineResponse(
    val status: String,
    val workflowRunId: String,
    val timeline: SemanticTimeline? = null,
    val reasonCode: String? = null,
)

/** Closed, safe response envelope for one forensic reconstruction read. */
data class ForensicReconstructionResponse(
    val status: String,
    val workflowRunId: String,
    val reconstruction: ReconstructionResult? = null,
    val reasonCode: String? = null,
)

/** Stable error body that carries no queried or stored scope values. */
data class GovernanceInspectionError(
    val status: String,
    val workflowRunId: String,
    val message: String,
)

/**
 * Thin HTTP translation layer over the existing read-only governance services.
 * All routes are protected by the operator filter chain and repeat the capability
 * check at the handler boundary before any service is called.
 */
@RestController
@RequestMapping("/tramai/sovereign/governance/runs/{workflowRunId}")
@ConditionalOnProperty(prefix = "tramai.sovereign.ops", name = ["rest-control-plane-enabled"], havingValue = "true")
class GovernanceInspectionRestController(
    governanceQueries: ObjectProvider<GovernanceQueryService>,
    timelineQueries: ObjectProvider<SemanticTimelineQuery>,
    reconstructors: ObjectProvider<EvidenceBackedReconstructor>,
    workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
) {
    private val governanceQueries = governanceQueries.ifAvailable
    private val timelineQueries = timelineQueries.ifAvailable
    private val reconstructors = reconstructors.ifAvailable
    private val workloadQueries = workloadQueries.ifAvailable

    @GetMapping
    // Spring binds each query parameter explicitly; early returns keep authorization failures visible.
    @Suppress("LongParameterList", "ReturnCount")
    fun governance(
        @PathVariable workflowRunId: String,
        @RequestParam workloadId: String,
        @RequestParam environmentId: String,
        @RequestParam deploymentId: String,
        @RequestParam configurationId: String,
        @RequestParam configurationVersion: String,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> {
        val scope =
            validateScope(
                workflowRunId,
                ValidatedGovernedScope(workloadId, environmentId, deploymentId, configurationId, configurationVersion),
            )
                ?: return invalidScope(workflowRunId)
        if (!authority.holds(OperatorCapability.INSPECT_GOVERNANCE)) return denied(workflowRunId)
        val scopeBinding = scope.authoritativeWorkloadBinding(workloadQueries)
        when (scopeBinding.match) {
            ScopeMatch.UNAVAILABLE -> return unavailable(workflowRunId)
            ScopeMatch.MISMATCH -> return scopeMismatch(workflowRunId)
            ScopeMatch.MATCH -> Unit
        }
        val service = governanceQueries ?: return unavailable(workflowRunId)
        val result = service.query(scope.toQuery(workflowRunId))
        return when (result) {
            is GovernanceQueryResult.Found -> {
                if (!scope.matchesProjection(result.view, workflowRunId, scopeBinding.registrationVersion)) {
                    return scopeMismatch(workflowRunId)
                }
                ResponseEntity.ok(
                    GovernanceInspectionResponse("FOUND", workflowRunId, result.view),
                )
            }

            GovernanceQueryResult.NotMaterialized -> {
                ResponseEntity
                    .status(HttpStatus.NOT_FOUND)
                    .body(GovernanceInspectionResponse("NOT_MATERIALIZED", workflowRunId))
            }

            is GovernanceQueryResult.UnsupportedFormat -> {
                ResponseEntity
                    .status(HttpStatus.CONFLICT)
                    .body(
                        GovernanceInspectionResponse(
                            "UNSUPPORTED_FORMAT",
                            workflowRunId,
                            reasonCode = "UNSUPPORTED_FORMAT",
                        ),
                    )
            }

            is GovernanceQueryResult.InvalidStoredProjection -> {
                val mismatch = result.reason.startsWith(SCOPE_MISMATCH_REASON)
                ResponseEntity.status(HttpStatus.CONFLICT).body(
                    GovernanceInspectionResponse(
                        if (mismatch) "SCOPE_MISMATCH" else "INVALID_STORED_PROJECTION",
                        workflowRunId,
                        reasonCode = if (mismatch) "SCOPE_MISMATCH" else "INVALID_STORED_PROJECTION",
                    ),
                )
            }
        }
    }

    @GetMapping("/timeline")
    // Spring binds each query parameter explicitly; early returns keep authorization failures visible.
    @Suppress("LongParameterList", "ReturnCount")
    fun timeline(
        @PathVariable workflowRunId: String,
        @RequestParam workloadId: String,
        @RequestParam environmentId: String,
        @RequestParam deploymentId: String,
        @RequestParam configurationId: String,
        @RequestParam configurationVersion: String,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> {
        val scope =
            validateScope(
                workflowRunId,
                ValidatedGovernedScope(workloadId, environmentId, deploymentId, configurationId, configurationVersion),
            )
                ?: return invalidScope(workflowRunId)
        if (!authority.holds(OperatorCapability.INSPECT_GOVERNANCE)) return denied(workflowRunId)
        val scopeBinding = scope.authoritativeWorkloadBinding(workloadQueries)
        when (scopeBinding.match) {
            ScopeMatch.UNAVAILABLE -> return unavailable(workflowRunId)
            ScopeMatch.MISMATCH -> return scopeMismatch(workflowRunId)
            ScopeMatch.MATCH -> Unit
        }
        val service = timelineQueries ?: return unavailable(workflowRunId)
        val request = TimelineRequest(workflowRunId, scope.toQuery(workflowRunId))
        val result =
            if (service is GovernedSemanticTimelineQuery) {
                service.governedTimeline(request, scope.governedRun(workflowRunId))
            } else {
                service.timeline(request).copy(
                    history = AttemptHistoryState.UNINSTRUMENTED,
                    invocations = emptyList(),
                    usage = null,
                    correlation = CorrelationEvidence.NONE,
                )
            }
        if (result.workflowRunId != workflowRunId) return scopeMismatch(workflowRunId)
        val snapshot = result.governance as? GovernanceSection.Snapshot
        if (snapshot != null &&
            !scope.matchesProjection(snapshot.view, workflowRunId, scopeBinding.registrationVersion)
        ) {
            return scopeMismatch(workflowRunId)
        }
        return result.timelineResponse(workflowRunId)
    }

    @GetMapping("/reconstruction")
    // Spring binds each query parameter explicitly; early returns keep authorization failures visible.
    @Suppress("LongParameterList", "ReturnCount")
    fun reconstruction(
        @PathVariable workflowRunId: String,
        @RequestParam workloadId: String,
        @RequestParam environmentId: String,
        @RequestParam deploymentId: String,
        @RequestParam configurationId: String,
        @RequestParam configurationVersion: String,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> {
        val scope =
            validateScope(
                workflowRunId,
                ValidatedGovernedScope(workloadId, environmentId, deploymentId, configurationId, configurationVersion),
            )
                ?: return invalidScope(workflowRunId)
        if (!authority.holds(OperatorCapability.INSPECT_GOVERNANCE)) return denied(workflowRunId)
        val scopeBinding = scope.authoritativeWorkloadBinding(workloadQueries)
        when (scopeBinding.match) {
            ScopeMatch.UNAVAILABLE -> return unavailable(workflowRunId)
            ScopeMatch.MISMATCH -> return scopeMismatch(workflowRunId)
            ScopeMatch.MATCH -> Unit
        }
        val service = reconstructors ?: return unavailable(workflowRunId)
        val result =
            service.reconstruct(scope.governedRun(workflowRunId), scope.toQuery(workflowRunId))
                ?: return unavailable(workflowRunId)
        return when (val governance = result.governance) {
            is GovernanceSection.Snapshot -> {
                if (!scope.matchesProjection(governance.view, workflowRunId, scopeBinding.registrationVersion)) {
                    return scopeMismatch(workflowRunId)
                }
                ResponseEntity.ok(ForensicReconstructionResponse("RECONSTRUCTED", workflowRunId, result))
            }

            GovernanceSection.NotMaterialized, GovernanceSection.NotConfigured, GovernanceSection.NotQueried -> {
                reconstructionFailure(workflowRunId, "NOT_AVAILABLE", HttpStatus.NOT_FOUND)
            }

            is GovernanceSection.UnsupportedFormat -> {
                reconstructionFailure(workflowRunId, "UNSUPPORTED_FORMAT", HttpStatus.CONFLICT)
            }

            is GovernanceSection.InvalidStoredProjection -> {
                reconstructionFailure(
                    workflowRunId,
                    if (governance.reason.startsWith(SCOPE_MISMATCH_REASON)) {
                        "SCOPE_MISMATCH"
                    } else {
                        "INVALID_STORED_PROJECTION"
                    },
                    HttpStatus.CONFLICT,
                )
            }
        }
    }

    private fun reconstructionFailure(
        runId: String,
        status: String,
        httpStatus: HttpStatus,
    ): ResponseEntity<Any> =
        ResponseEntity.status(httpStatus).body(
            ForensicReconstructionResponse(status, runId, reasonCode = status),
        )

    internal fun validateScope(
        workflowRunId: String,
        scope: ValidatedGovernedScope,
    ): ValidatedGovernedScope? =
        runCatching {
            listOf(
                workflowRunId,
                scope.workloadId,
                scope.environmentId,
                scope.deploymentId,
                scope.configurationId,
                scope.configurationVersion,
            ).forEach { requireSafeScopeToken(it) }
            scope
        }.getOrNull()

    internal fun invalidScope(runId: String): ResponseEntity<Any> =
        ResponseEntity.badRequest().body<Any>(
            GovernanceInspectionError("BAD_REQUEST", runId, "invalid-governance-query-scope"),
        )

    internal fun denied(runId: String): ResponseEntity<Any> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body<Any>(
            GovernanceInspectionError("UNAUTHORIZED", runId, "missing-capability"),
        )

    internal fun unavailable(runId: String): ResponseEntity<Any> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body<Any>(
            GovernanceInspectionError("UNAVAILABLE", runId, "governance-query-service-unavailable"),
        )

    internal fun scopeMismatch(runId: String): ResponseEntity<Any> =
        ResponseEntity.status(HttpStatus.CONFLICT).body<Any>(
            GovernanceInspectionError("SCOPE_MISMATCH", runId, "governance-query-scope-mismatch"),
        )
}

internal data class ValidatedGovernedScope(
    val workloadId: String,
    val environmentId: String,
    val deploymentId: String,
    val configurationId: String,
    val configurationVersion: String,
) {
    fun authoritativeWorkloadBinding(queries: WorkloadControlPlaneQueries?): WorkloadScopeBinding {
        if (queries == null) return WorkloadScopeBinding(ScopeMatch.UNAVAILABLE)
        return runBlocking {
            val read =
                queries.authoritative(
                    WorkloadId(workloadId),
                    EnvironmentId(environmentId),
                    DeploymentId(deploymentId),
                )
            val identity = read?.exposure?.identity
            if (identity == null) {
                WorkloadScopeBinding(ScopeMatch.MISMATCH)
            } else if (read.consistency == QueryConsistency.AUTHORITATIVE &&
                sameDeployment(identity) && sameConfiguration(identity)
            ) {
                WorkloadScopeBinding(ScopeMatch.MATCH, read.observedVersion.value)
            } else {
                WorkloadScopeBinding(ScopeMatch.MISMATCH)
            }
        }
    }

    private fun sameDeployment(identity: dev.tramai.core.identity.WorkloadDeploymentIdentity): Boolean =
        identity.workloadId == WorkloadId(workloadId) &&
            identity.environmentId == EnvironmentId(environmentId) &&
            identity.deploymentId == DeploymentId(deploymentId)

    private fun sameConfiguration(identity: dev.tramai.core.identity.WorkloadDeploymentIdentity): Boolean =
        identity.configuration.id == ConfigurationId(configurationId) &&
            identity.configuration.version == ConfigurationVersion(configurationVersion)

    fun toQuery(runId: String) = GovernanceQueryRequest(workloadId, environmentId, deploymentId, runId)

    fun governedRun(runId: String) =
        GovernedRunIdentity(
            WorkloadDeploymentIdentity(
                WorkloadId(workloadId),
                WorkloadConfigurationIdentity(
                    id = ConfigurationId(configurationId),
                    version = ConfigurationVersion(configurationVersion),
                ),
                EnvironmentId(environmentId),
                DeploymentId(deploymentId),
            ),
            RunId(runId),
        )

    fun matchesProjection(
        view: GovernanceProjectionView,
        runId: String,
        registrationVersion: Long?,
    ): Boolean =
        view.identity.workloadId == workloadId &&
            view.identity.environmentId == environmentId &&
            view.identity.deploymentId == deploymentId &&
            view.identity.workflowRunId == runId &&
            registrationVersion != null &&
            view.provenance.registrationVersion == registrationVersion
}

internal data class WorkloadScopeBinding(
    val match: ScopeMatch,
    val registrationVersion: Long? = null,
)

internal enum class ScopeMatch {
    MATCH,
    MISMATCH,
    UNAVAILABLE,
}

private fun requireSafeScopeToken(value: String) {
    require(value.matches(Regex("[A-Za-z0-9._:-]{1,200}")))
}

private fun SemanticTimeline.timelineResponse(runId: String): ResponseEntity<Any> =
    when (val section = governance) {
        is GovernanceSection.Snapshot -> {
            ResponseEntity.ok(SemanticTimelineResponse("FOUND", runId, this))
        }

        GovernanceSection.NotMaterialized -> {
            ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(SemanticTimelineResponse("NOT_MATERIALIZED", runId))
        }

        is GovernanceSection.UnsupportedFormat -> {
            ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(SemanticTimelineResponse("UNSUPPORTED_FORMAT", runId, reasonCode = "UNSUPPORTED_FORMAT"))
        }

        is GovernanceSection.InvalidStoredProjection -> {
            val mismatch = section.reason.startsWith(SCOPE_MISMATCH_REASON)
            ResponseEntity.status(HttpStatus.CONFLICT).body(
                SemanticTimelineResponse(
                    if (mismatch) "SCOPE_MISMATCH" else "INVALID_STORED_PROJECTION",
                    runId,
                    reasonCode = if (mismatch) "SCOPE_MISMATCH" else "INVALID_STORED_PROJECTION",
                ),
            )
        }

        GovernanceSection.NotConfigured, GovernanceSection.NotQueried -> {
            ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(SemanticTimelineResponse("NOT_AVAILABLE", runId, reasonCode = "NOT_AVAILABLE"))
        }
    }

private const val SCOPE_MISMATCH_REASON = "stored governance projection identity does not match the requested scope"
