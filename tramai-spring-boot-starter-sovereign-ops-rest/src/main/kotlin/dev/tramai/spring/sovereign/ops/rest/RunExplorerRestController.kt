package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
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
    @Suppress("UNUSED_PARAMETER") workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
    stepEventStores: ObjectProvider<WorkflowTraceEventStore>? = null,
) {
    private val checkpointCatalog = checkpointCatalogs.ifAvailable
    private val stepEventStore = stepEventStores?.ifAvailable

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

                val checkpoints = runBlocking { catalog.listCheckpoints() }

                val summaries =
                    checkpoints
                        .map { cp -> cp.toSummary() }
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

    private fun WorkflowCheckpoint.toSummary(): RunExplorerSummaryDto =
        RunExplorerSummaryDto(
            workflowRunId = workflowId,
            workflowName = workflowName,
            recoveryState = resolveRecoveryStatus(),
            nextStepIndex = nextStepIndex,
            stepExecutions = stepExecutions,
            lastCompletedStepName = lastCompletedStepName,
            savedAtEpochMillis = savedAtEpochMillis,
            workloadId = metadata["checkpoint.identity.workload"],
            environmentId = metadata["checkpoint.identity.environment"],
            deploymentId = metadata["checkpoint.identity.deployment"],
            configurationId = metadata["checkpoint.identity.configuration"],
            configurationVersion = metadata["checkpoint.identity.configuration_version"],
        )

    private fun WorkflowCheckpoint.resolveRecoveryStatus(): String {
        val terminalEvent =
            stepEventStore?.findByWorkflowRun(workflowId)?.lastOrNull {
                it.kind == WorkflowTraceEventKind.WORKFLOW_COMPLETED ||
                    it.kind == WorkflowTraceEventKind.WORKFLOW_FAILED ||
                    it.kind == WorkflowTraceEventKind.WORKFLOW_CANCELLED
            }
        return terminalEvent?.outcome ?: recoveryState::class.simpleName ?: recoveryState.toString()
    }
}
