package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.ClassifiedRead
import dev.tramai.controlplane.QueryConsistency
import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.controlplane.WorkloadExposure
import dev.tramai.controlplane.WorkloadLifecycleState
import dev.tramai.controlplane.WorkloadStateVersion
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.identity.WorkloadMetadata
import dev.tramai.core.observation.attempt.AttemptAppendOutcome
import dev.tramai.core.observation.attempt.AttemptHistory
import dev.tramai.core.observation.attempt.AttemptObservationStore
import dev.tramai.core.observation.attempt.AttemptOutcome
import dev.tramai.core.observation.attempt.AttemptProvenance
import dev.tramai.core.observation.attempt.ModelAttemptObservation
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.operator.OperatorPrincipal
import dev.tramai.orchestration.WorkflowCheckpoint
import dev.tramai.orchestration.WorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowRecoveryState
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.http.HttpStatus
import java.time.Instant

class RunExplorerAndSpanProjectionControllerTest {
    private val identity =
        WorkloadDeploymentIdentity(
            workloadId = WorkloadId("claims"),
            configuration =
                WorkloadConfigurationIdentity(
                    id = ConfigurationId("cfg"),
                    version = ConfigurationVersion("1"),
                ),
            environmentId = EnvironmentId("prod"),
            deploymentId = DeploymentId("east"),
        )

    private val inspectAuthority =
        OperatorAuthority(
            OperatorPrincipal(
                "op-1",
                "https://issuer.example",
                Instant.parse("2026-12-10T00:00:00Z"),
                setOf(OperatorCapability.INSPECT_GOVERNANCE),
            ),
        )

    private val emptyAuthority =
        OperatorAuthority(
            OperatorPrincipal(
                "op-2",
                "https://issuer.example",
                Instant.parse("2026-12-10T00:00:00Z"),
                emptySet(),
            ),
        )

    private fun workloadQueries(): WorkloadControlPlaneQueries {
        val read =
            ClassifiedRead(
                exposure =
                    WorkloadExposure(
                        identity = identity,
                        metadata = WorkloadMetadata("owner", "claims-triage"),
                        lifecycle = WorkloadLifecycleState.ACTIVE,
                        stateVersion = WorkloadStateVersion(1L),
                    ),
                consistency = QueryConsistency.AUTHORITATIVE,
                observedVersion = WorkloadStateVersion(1L),
            )
        return object : WorkloadControlPlaneQueries {
            override suspend fun authoritative(
                workloadId: WorkloadId,
                environmentId: EnvironmentId,
                deploymentId: DeploymentId,
            ): ClassifiedRead? = if (workloadId == identity.workloadId) read else null

            override suspend fun projection(
                workloadId: WorkloadId,
                environmentId: EnvironmentId,
                deploymentId: DeploymentId,
            ): ClassifiedRead? = authoritative(workloadId, environmentId, deploymentId)

            override suspend fun listAuthoritative(): List<ClassifiedRead> = listOf(read)
        }
    }

    @Test
    fun `listRuns returns sorted checkpoints enriched with workload scope and supports filters`() {
        val bf = StaticListableBeanFactory()
        val catalog =
            WorkflowCheckpointCatalog {
                listOf(
                    WorkflowCheckpoint(
                        workflowName = "claim-triage",
                        workflowId = "run-1",
                        nextStepIndex = 1,
                        stepExecutions = 1,
                        lastCompletedStepName = "classify",
                        statePayload = "{}",
                        savedAtEpochMillis = 100L,
                        recoveryState = WorkflowRecoveryState.Normal,
                    ),
                    WorkflowCheckpoint(
                        workflowName = "invoice-review",
                        workflowId = "run-2",
                        nextStepIndex = 2,
                        stepExecutions = 2,
                        lastCompletedStepName = "approve",
                        statePayload = "{}",
                        savedAtEpochMillis = 200L,
                        recoveryState = WorkflowRecoveryState.Normal,
                    ),
                )
            }
        bf.addBean("catalog", catalog)
        bf.addBean("workloads", workloadQueries())

        val controller =
            RunExplorerRestController(
                bf.getBeanProvider(WorkflowCheckpointCatalog::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )

        val all = controller.listRuns(status = null, query = null, limit = 50, authority = inspectAuthority)
        assertEquals(HttpStatus.OK, all.statusCode)
        val body = all.body as RunExplorerResponse
        assertEquals(2, body.total)
        assertEquals("run-2", body.runs[0].workflowRunId)
        assertEquals("claims", body.runs[0].workloadId)

        val filtered = controller.listRuns(status = null, query = "claim", limit = 50, authority = inspectAuthority)
        val filteredBody = filtered.body as RunExplorerResponse
        assertEquals(1, filteredBody.total)
        assertEquals("run-1", filteredBody.runs[0].workflowRunId)
    }

    @Test
    fun `listRuns rejects missing INSPECT_GOVERNANCE capability`() {
        val bf = StaticListableBeanFactory()
        val controller =
            RunExplorerRestController(
                bf.getBeanProvider(WorkflowCheckpointCatalog::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val res = controller.listRuns(null, null, 50, emptyAuthority)
        assertEquals(HttpStatus.FORBIDDEN, res.statusCode)
    }

    @Test
    fun `spans projects hierarchical spans and retry edges for governed run`() {
        val bf = StaticListableBeanFactory()
        val obs1 =
            ModelAttemptObservation(
                invocationId = "inv-1",
                attempt = 1,
                workflowRunId = "run-42",
                correlationId = "corr-1",
                routeIndex = 0,
                providerId = "openai",
                requestedModel = "gpt-4o",
                reportedModel = null,
                startedAt = Instant.parse("2026-12-10T00:00:00Z"),
                completedAt = Instant.parse("2026-12-10T00:00:01Z"),
                durationMillis = 1000L,
                outcome = AttemptOutcome.FAILED,
                failureCategory = "RATE_LIMIT",
                finishReason = null,
                finishReasonReported = false,
                inputTokens = 100,
                outputTokens = 0,
                thinkingTokens = null,
                provenance = AttemptProvenance.OBSERVED_IN_PROCESS,
            )
        val obs2 =
            obs1.copy(
                attempt = 2,
                providerId = "anthropic",
                requestedModel = "claude-3-7-sonnet",
                outcome = AttemptOutcome.SUCCEEDED,
                failureCategory = null,
                startedAt = Instant.parse("2026-12-10T00:00:01Z"),
                completedAt = Instant.parse("2026-12-10T00:00:02Z"),
                inputTokens = 120,
                outputTokens = 80,
                thinkingTokens = 10,
            )
        val store =
            object : AttemptObservationStore {
                override fun append(observation: ModelAttemptObservation) = AttemptAppendOutcome.RECORDED

                override fun findByWorkflowRun(workflowRunId: String): AttemptHistory =
                    if (workflowRunId == "run-42") {
                        AttemptHistory.Available(listOf(obs1, obs2))
                    } else {
                        AttemptHistory.Available(emptyList())
                    }

                override fun findByInvocation(invocationId: String): AttemptHistory = AttemptHistory.Available(emptyList())
            }

        bf.addBean("timeline", SemanticTimelineQuery.of(store, null))
        bf.addBean("workloads", workloadQueries())

        val inspectionController =
            GovernanceInspectionRestController(
                bf.getBeanProvider(dev.tramai.security.governance.query.GovernanceQueryService::class.java),
                bf.getBeanProvider(SemanticTimelineQuery::class.java),
                bf.getBeanProvider(dev.tramai.security.reconstruction.EvidenceBackedReconstructor::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val spanController =
            TraceSpanProjectionController(
                inspectionController,
                bf.getBeanProvider(SemanticTimelineQuery::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )

        val res = spanController.spans("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.OK, res.statusCode)
        val body = res.body as TraceSpanResponse
        assertEquals("FOUND", body.status)
        assertEquals(4, body.spans.size)
        assertTrue(body.edges.any { it.kind == "RETRY" && it.label == "retry #2" })

        val deniedRes = spanController.spans("run-42", "claims", "prod", "east", "cfg", "1", emptyAuthority)
        assertEquals(HttpStatus.FORBIDDEN, deniedRes.statusCode)
    }
}
