package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.orchestration.BoundedWorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowCheckpoint
import dev.tramai.orchestration.WorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowCheckpointPageCapacityException
import dev.tramai.orchestration.WorkflowCheckpointPageQuery
import dev.tramai.orchestration.WorkflowCheckpointRecoveryFilter
import dev.tramai.orchestration.WorkflowCheckpointStore
import dev.tramai.orchestration.boundedCheckpointCatalog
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
@Suppress("UNUSED_PARAMETER")
internal class RunExplorerRestController(
    checkpointCatalogs: ObjectProvider<WorkflowCheckpointCatalog>,
    @Suppress("UNUSED_PARAMETER") workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
    stepEventStores: ObjectProvider<WorkflowTraceEventStore>? = null,
    private val checkpointStores: ObjectProvider<WorkflowCheckpointStore>? = null,
) {
    private val catalogs = checkpointCatalogs

    @GetMapping
    fun listRuns(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) query: String?,
        @RequestParam(defaultValue = "50") limit: Int,
        authority: OperatorAuthority,
        @RequestParam(defaultValue = "0") offset: Int = 0,
    ): ResponseEntity<Any> {
        val catalog = boundedCheckpointCatalog(checkpointCatalog())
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
                queryPage(catalog, status, query, limit, offset)
            }
        }
    }

    private fun checkpointCatalog(): WorkflowCheckpointCatalog? =
        catalogs.ifUnique ?: run {
            // Instantiate an interface-declared host store before discovering its runtime catalog type.
            checkpointStores?.ifUnique
            catalogs.ifUnique ?: catalogs.stream().toList().let { candidates ->
                val overrides = candidates.filterNot { it is WorkflowCheckpointStore }
                if (overrides.isEmpty()) candidates.singleOrNull() else overrides.singleOrNull()
            }
        }

    private fun queryPage(
        catalog: BoundedWorkflowCheckpointCatalog,
        status: String?,
        query: String?,
        limit: Int,
        offset: Int,
    ): ResponseEntity<Any> {
        val normalized = status?.trim()?.uppercase().orEmpty()
        val recovery =
            when (normalized) {
                "NORMAL" -> WorkflowCheckpointRecoveryFilter.NORMAL
                "REQUIRED" -> WorkflowCheckpointRecoveryFilter.REQUIRED
                else -> null
            }
        val search = query?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            normalized.isNotEmpty() && recovery == null -> {
                ResponseEntity.badRequest().body(
                    GovernanceInspectionError("BAD_REQUEST", "*", "invalid-recovery-filter"),
                )
            }

            offset !in 0..MAX_PAGE_OFFSET || (search?.length ?: 0) > MAX_QUERY_LENGTH -> {
                ResponseEntity.badRequest().body(GovernanceInspectionError("BAD_REQUEST", "*", "invalid-page-query"))
            }

            else -> {
                executePage(
                    catalog,
                    WorkflowCheckpointPageQuery(search, recovery, offset, limit.coerceIn(1, MAX_PAGE_SIZE)),
                )
            }
        }
    }

    private fun executePage(
        catalog: BoundedWorkflowCheckpointCatalog,
        request: WorkflowCheckpointPageQuery,
    ): ResponseEntity<Any> =
        try {
            val page = runBlocking { catalog.findCheckpointPage(request) }
            ResponseEntity.ok(
                RunExplorerResponse("OK", page.checkpoints.map { it.toSummary() }, page.total, request.offset),
            )
        } catch (_: WorkflowCheckpointPageCapacityException) {
            ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(
                GovernanceInspectionError("UNAVAILABLE", "*", "checkpoint-catalog-capacity-exceeded"),
            )
        }

    private fun WorkflowCheckpoint.toSummary(): RunExplorerSummaryDto {
        val keys =
            listOf(
                "checkpoint.identity.workload",
                "checkpoint.identity.environment",
                "checkpoint.identity.deployment",
                "checkpoint.identity.configuration",
                "checkpoint.identity.configuration_version",
            )
        val scope = metadata.takeIf { values -> keys.all { !values[it].isNullOrBlank() } }.orEmpty()
        return RunExplorerSummaryDto(
            workflowRunId = workflowId,
            workflowName = workflowName,
            recoveryState = recoveryState::class.simpleName ?: recoveryState.toString(),
            nextStepIndex = nextStepIndex,
            stepExecutions = stepExecutions,
            lastCompletedStepName = lastCompletedStepName,
            savedAtEpochMillis = savedAtEpochMillis,
            workloadId = scope["checkpoint.identity.workload"],
            environmentId = scope["checkpoint.identity.environment"],
            deploymentId = scope["checkpoint.identity.deployment"],
            configurationId = scope["checkpoint.identity.configuration"],
            configurationVersion = scope["checkpoint.identity.configuration_version"],
        )
    }
}

private const val MAX_PAGE_OFFSET = 10_000
private const val MAX_PAGE_SIZE = 100
private const val MAX_QUERY_LENGTH = 200
