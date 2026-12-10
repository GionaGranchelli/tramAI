package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.orchestration.WorkflowCheckpoint
import dev.tramai.orchestration.WorkflowCheckpointCatalog
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import kotlinx.coroutines.runBlocking
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/tramai/sovereign/runs")
@ConditionalOnClass(WorkflowCheckpointCatalog::class)
@ConditionalOnProperty(prefix = "tramai.sovereign.ops", name = ["rest-control-plane-enabled"], havingValue = "true")
internal class RunExplorerRestController(
    checkpointCatalogs: ObjectProvider<WorkflowCheckpointCatalog>,
    workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
) {
    private val checkpointCatalog = checkpointCatalogs.ifAvailable
    private val workloadQueries = workloadQueries.ifAvailable

    @Suppress("MagicNumber")
    private val maxRunLimit: Int = 100

    @GetMapping
    fun listRuns(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) query: String?,
        @RequestParam(defaultValue = "50") limit: Int,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> {
        val catalog = checkpointCatalog
        return when {
            !authority.holds(OperatorCapability.INSPECT_GOVERNANCE) -> {
                ResponseEntity.status(HttpStatus.FORBIDDEN).body(
                    GovernanceInspectionError("UNAUTHORIZED", "*", "missing-capability"),
                )
            }

            catalog == null -> {
                ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(
                    GovernanceInspectionError("UNAVAILABLE", "*", "run-explorer-store-unavailable"),
                )
            }

            else -> {
                val boundedLimit = limit.coerceIn(1, maxRunLimit)
                val statusFilter = status?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
                val textFilter = query?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()

                val (checkpoints, identities) =
                    runBlocking<Pair<List<WorkflowCheckpoint>, List<WorkloadDeploymentIdentity>>> {
                        val cps = catalog.listCheckpoints()
                        val ids = workloadQueries?.listAuthoritative().orEmpty().map { it.exposure.identity }
                        cps to ids
                    }

                val summaries =
                    checkpoints
                        .map { cp -> cp.toSummary(identities) }
                        .filter { s ->
                            (statusFilter == null || s.recoveryState.uppercase() == statusFilter) &&
                                (
                                    textFilter == null ||
                                        s.workflowRunId.lowercase().contains(textFilter) ||
                                        s.workflowName.lowercase().contains(textFilter)
                                )
                        }.sortedByDescending { it.savedAtEpochMillis }

                ResponseEntity.ok(
                    RunExplorerResponse(
                        status = "OK",
                        runs = summaries.take(boundedLimit),
                        total = summaries.size,
                    ),
                )
            }
        }
    }

    private fun WorkflowCheckpoint.toSummary(identities: List<WorkloadDeploymentIdentity>): RunExplorerSummaryDto {
        val metaWorkloadId = metadata["workloadId"]
        val matched =
            if (metaWorkloadId != null) {
                identities.singleOrNull { it.workloadId.value == metaWorkloadId }
            } else {
                identities.singleOrNull()
            }
        return RunExplorerSummaryDto(
            workflowRunId = workflowId,
            workflowName = workflowName,
            recoveryState = recoveryState::class.simpleName ?: recoveryState.toString(),
            nextStepIndex = nextStepIndex,
            stepExecutions = stepExecutions,
            lastCompletedStepName = lastCompletedStepName,
            savedAtEpochMillis = savedAtEpochMillis,
            workloadId = metaWorkloadId ?: matched?.workloadId?.value,
            environmentId = metadata["environmentId"] ?: matched?.environmentId?.value,
            deploymentId = metadata["deploymentId"] ?: matched?.deploymentId?.value,
            configurationId = metadata["configurationId"] ?: matched?.configuration?.id?.value,
            configurationVersion = metadata["configurationVersion"] ?: matched?.configuration?.version?.value,
        )
    }
}
