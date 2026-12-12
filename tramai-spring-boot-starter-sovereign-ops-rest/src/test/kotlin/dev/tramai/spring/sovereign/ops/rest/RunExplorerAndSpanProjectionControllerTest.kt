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
import dev.tramai.core.observation.attempt.AttemptObservationStore
import dev.tramai.core.observation.attempt.AttemptOutcome
import dev.tramai.core.observation.attempt.AttemptProvenance
import dev.tramai.core.observation.attempt.ModelAttemptObservation
import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.operator.OperatorPrincipal
import dev.tramai.orchestration.BoundedWorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowCheckpoint
import dev.tramai.orchestration.WorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowCheckpointPage
import dev.tramai.orchestration.WorkflowCheckpointPageCapacityException
import dev.tramai.orchestration.WorkflowCheckpointPageQuery
import dev.tramai.orchestration.WorkflowRecoveryState
import dev.tramai.security.governance.query.FactAuthority
import dev.tramai.security.governance.query.FactFreshness
import dev.tramai.security.governance.query.GovernanceCurrencyAssessment
import dev.tramai.security.governance.query.GovernanceFactSummary
import dev.tramai.security.governance.query.GovernanceProjectionIdentity
import dev.tramai.security.governance.query.GovernanceProjectionView
import dev.tramai.security.governance.query.GovernanceQueryResult
import dev.tramai.security.governance.query.GovernanceQueryService
import dev.tramai.security.governance.query.GovernanceSourceProvenance
import dev.tramai.security.governance.query.ReadConsistency
import dev.tramai.security.governance.query.SourceCurrency
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import dev.tramai.testing.observation.InMemoryStepAttributedAttemptObservationStore
import dev.tramai.testing.observation.InMemoryWorkflowTraceEventStore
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
    fun `listRuns uses only checkpoint identity and supports filters`() {
        val bf = StaticListableBeanFactory()
        val records = checkpointFixtures()
        val catalog = dev.tramai.orchestration.InMemoryWorkflowCheckpointStore()
        kotlinx.coroutines.runBlocking { records.forEach { catalog.save(it, null) } }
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
        assertEquals(2L, body.total)
        assertEquals("run-2", body.runs[0].workflowRunId)
        assertEquals("claims", body.runs[0].workloadId)
        assertEquals(null, body.runs[1].workloadId)

        val filtered = controller.listRuns(status = null, query = "claim", limit = 50, authority = inspectAuthority)
        val filteredBody = filtered.body as RunExplorerResponse
        assertEquals(1L, filteredBody.total)
        assertEquals("run-1", filteredBody.runs[0].workflowRunId)
        val second =
            controller.listRuns(
                status = null,
                query = null,
                limit = 1,
                authority = inspectAuthority,
                offset = 1,
            )
        val secondPage = second.body as RunExplorerResponse
        assertEquals(2L, secondPage.total)
        assertEquals(listOf("run-1"), secondPage.runs.map { it.workflowRunId })
    }

    private fun checkpointFixtures(): List<WorkflowCheckpoint> =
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
                metadata = mapOf("checkpoint.identity.workload" to "claims"),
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
                metadata =
                    mapOf(
                        "checkpoint.identity.workload" to "claims",
                        "checkpoint.identity.environment" to "prod",
                        "checkpoint.identity.deployment" to "primary",
                        "checkpoint.identity.configuration" to "cfg",
                        "checkpoint.identity.configuration_version" to "1",
                    ),
            ),
        )

    @Test
    fun `unbounded catalog is never read by run explorer`() {
        val bf = StaticListableBeanFactory()
        bf.addBean("catalog", WorkflowCheckpointCatalog { error("unbounded catalog was read") })
        val controller =
            RunExplorerRestController(
                bf.getBeanProvider(WorkflowCheckpointCatalog::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, controller.listRuns(null, null, 50, inspectAuthority).statusCode)
    }

    @Test
    fun `catalog safety limit is reported without an unbounded fallback`() {
        val bf = StaticListableBeanFactory()
        bf.addBean(
            "catalog",
            object : WorkflowCheckpointCatalog, BoundedWorkflowCheckpointCatalog {
                override suspend fun listCheckpoints(): List<WorkflowCheckpoint> = error("unbounded catalog was read")

                override suspend fun findCheckpointPage(query: WorkflowCheckpointPageQuery): WorkflowCheckpointPage =
                    throw WorkflowCheckpointPageCapacityException()
            },
        )
        val controller =
            RunExplorerRestController(
                bf.getBeanProvider(WorkflowCheckpointCatalog::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val response = controller.listRuns(null, null, 50, inspectAuthority)
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.statusCode)
        assertEquals("checkpoint-catalog-capacity-exceeded", (response.body as GovernanceInspectionError).message)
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

    private fun sampleAttempt1(): ModelAttemptObservation =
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

    @Test
    fun `span projection preserves timeline refusal for invalid governance states`() {
        val results =
            listOf(
                GovernanceQueryResult.NotMaterialized,
                GovernanceQueryResult.UnsupportedFormat("unsupported"),
                GovernanceQueryResult.InvalidStoredProjection("invalid"),
            )
        for (result in results) {
            val bf = StaticListableBeanFactory()
            val store = InMemoryStepAttributedAttemptObservationStore().apply { append(sampleAttempt1()) }
            bf.addBean("timeline", SemanticTimelineQuery.of(store, GovernanceQueryService { result }))
            bf.addBean("workloads", workloadQueries())
            val inspection =
                GovernanceInspectionRestController(
                    bf.getBeanProvider(GovernanceQueryService::class.java),
                    bf.getBeanProvider(SemanticTimelineQuery::class.java),
                    bf.getBeanProvider(dev.tramai.security.reconstruction.EvidenceBackedReconstructor::class.java),
                    bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
                )
            val spans =
                TraceSpanProjectionController(
                    inspection,
                    bf.getBeanProvider(SemanticTimelineQuery::class.java),
                    bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
                )
            val expected = inspection.timeline("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
            val actual = spans.spans("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
            assertEquals(expected.statusCode, actual.statusCode)
            assertEquals(expected.body, actual.body)
            assertTrue(!actual.statusCode.is2xxSuccessful)
        }
    }

    @Test
    fun `span projection refuses a timeline with no configured governance query`() {
        val bf = StaticListableBeanFactory()
        val store = InMemoryStepAttributedAttemptObservationStore().apply { append(sampleAttempt1()) }
        bf.addBean("timeline", SemanticTimelineQuery.of(store, null))
        bf.addBean("workloads", workloadQueries())
        val inspection =
            GovernanceInspectionRestController(
                bf.getBeanProvider(GovernanceQueryService::class.java),
                bf.getBeanProvider(SemanticTimelineQuery::class.java),
                bf.getBeanProvider(dev.tramai.security.reconstruction.EvidenceBackedReconstructor::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val spans =
            TraceSpanProjectionController(
                inspection,
                bf.getBeanProvider(SemanticTimelineQuery::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val expected = inspection.timeline("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
        val actual = spans.spans("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.NOT_FOUND, actual.statusCode)
        assertEquals(expected.body, actual.body)
    }

    @Test
    fun `concurrent invocations do not acquire a causal edge between them`() {
        val first = sampleAttempt1()
        val second = first.copy(invocationId = "inv-2")
        val store =
            InMemoryStepAttributedAttemptObservationStore().apply {
                val governed =
                    dev.tramai.core.identity
                        .GovernedRunIdentity(
                            identity,
                            dev.tramai.core.identity
                                .RunId("run-42"),
                        )
                appendGoverned(first, null, governed)
                appendGoverned(second, null, governed)
            }
        val bf = StaticListableBeanFactory()
        bf.addBean(
            "timeline",
            SemanticTimelineQuery.of(
                store,
                GovernanceQueryService { GovernanceQueryResult.Found(governanceProjection()) },
            ),
        )
        bf.addBean("workloads", workloadQueries())
        val inspection =
            GovernanceInspectionRestController(
                bf.getBeanProvider(GovernanceQueryService::class.java),
                bf.getBeanProvider(SemanticTimelineQuery::class.java),
                bf.getBeanProvider(dev.tramai.security.reconstruction.EvidenceBackedReconstructor::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val controller =
            TraceSpanProjectionController(
                inspection,
                bf.getBeanProvider(SemanticTimelineQuery::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val response = controller.spans("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.OK, response.statusCode)
        val body = response.body as TraceSpanResponse
        assertEquals(2, body.spans.count { it.kind == "LLM_INVOCATION" })
        assertTrue(
            body.edges.none { edge ->
                (edge.fromSpanId.contains("inv-1") && edge.toSpanId.contains("inv-2")) ||
                    (edge.fromSpanId.contains("inv-2") && edge.toSpanId.contains("inv-1"))
            },
        )
    }

    @Test
    fun `same run id across workloads cannot contaminate authorized spans`() {
        val own =
            dev.tramai.core.identity
                .GovernedRunIdentity(
                    identity,
                    dev.tramai.core.identity
                        .RunId("run-42"),
                )
        val foreign = own.copy(deployment = identity.copy(workloadId = WorkloadId("other")))
        val attempts =
            InMemoryStepAttributedAttemptObservationStore().apply {
                appendGoverned(sampleAttempt1(), "own-step", own)
                appendGoverned(sampleAttempt1().copy(invocationId = "foreign-inv"), "foreign-step", foreign)
                append(sampleAttempt1().copy(invocationId = "legacy-inv"))
            }
        val events = crossScopeEvents(foreign)
        val beans = StaticListableBeanFactory()
        beans.addBean(
            "timeline",
            SemanticTimelineQuery.of(
                attempts,
                GovernanceQueryService {
                    GovernanceQueryResult.Found(governanceProjection())
                },
            ),
        )
        beans.addBean("workloads", workloadQueries())
        beans.addBean("attempts", attempts)
        beans.addBean("events", events)
        val inspection =
            GovernanceInspectionRestController(
                beans.getBeanProvider(GovernanceQueryService::class.java),
                beans.getBeanProvider(SemanticTimelineQuery::class.java),
                beans.getBeanProvider(dev.tramai.security.reconstruction.EvidenceBackedReconstructor::class.java),
                beans.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        val controller =
            TraceSpanProjectionController(
                inspection,
                beans.getBeanProvider(SemanticTimelineQuery::class.java),
                beans.getBeanProvider(WorkloadControlPlaneQueries::class.java),
                beans.getBeanProvider(WorkflowTraceEventStore::class.java),
                beans.getBeanProvider(AttemptObservationStore::class.java),
            )
        val response = controller.spans("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.OK, response.statusCode)
        val spans = (response.body as TraceSpanResponse).spans
        assertTrue(spans.any { it.spanId.contains("inv-1") })
        assertTrue(spans.none { it.spanId.contains("foreign") || it.spanId.contains("legacy") })
    }

    @Test
    fun `spans projects hierarchical spans and retry edges for governed run`() {
        val bf = StaticListableBeanFactory()
        val obs1 = sampleAttempt1()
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
            InMemoryStepAttributedAttemptObservationStore().apply {
                val governed =
                    dev.tramai.core.identity
                        .GovernedRunIdentity(
                            identity,
                            dev.tramai.core.identity
                                .RunId("run-42"),
                        )
                appendGoverned(obs1, "step-2", governed)
                appendGoverned(obs2, "step-2", governed)
            }
        val traceStore = reimbursementTraceEvents()
        val governance = GovernanceQueryService { GovernanceQueryResult.Found(governanceProjection()) }
        bf.addBean("timeline", SemanticTimelineQuery.of(store, governance))
        bf.addBean("workloads", workloadQueries())
        bf.addBean("traceEvents", traceStore)
        bf.addBean("attemptStore", store)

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
                bf.getBeanProvider(WorkflowTraceEventStore::class.java),
                bf.getBeanProvider(AttemptObservationStore::class.java),
            )

        val res = spanController.spans("run-42", "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.OK, res.statusCode)
        val body = res.body as TraceSpanResponse
        assertFlowProjection(body)

        val deniedRes = spanController.spans("run-42", "claims", "prod", "east", "cfg", "1", emptyAuthority)
        assertEquals(HttpStatus.FORBIDDEN, deniedRes.statusCode)
    }

    private fun crossScopeEvents(foreign: dev.tramai.core.identity.GovernedRunIdentity) =
        InMemoryWorkflowTraceEventStore().apply {
            append(traceEvent("own", WorkflowTraceEventKind.STEP_STARTED, "own-step", "own-step"))
            val event = traceEvent("foreign", WorkflowTraceEventKind.STEP_STARTED, "foreign-step", "foreign-step")
            append(
                event.copy(
                    metadata =
                        event.metadata +
                            dev.tramai.core.observation.workflow.GovernedTraceAttribution
                                .metadata(foreign),
                ),
            )
            append(event.copy(eventId = "legacy", stepName = "legacy-step", metadata = emptyMap()))
        }

    private fun governanceProjection(): GovernanceProjectionView {
        val fact =
            GovernanceFactSummary(
                authority = FactAuthority.AUTHORITATIVE_PERSISTED,
                freshness = FactFreshness.CURRENT_AT_VERSION,
                established = "registered",
                mustNotInfer = emptyList(),
                valuePresent = true,
                observedVersion = 1L,
            )
        return GovernanceProjectionView(
            identity = GovernanceProjectionIdentity("claims", "prod", "east", "run-42"),
            formatVersion = "governance-read-model.v1",
            materializedAt = Instant.parse("2026-12-10T00:00:00Z"),
            provenance = GovernanceSourceProvenance(1L, 0L, null, "revision-1", ReadConsistency.INDEPENDENT_SOURCES),
            currency = GovernanceCurrencyAssessment(SourceCurrency.UNKNOWN, SourceCurrency.UNKNOWN, "unknown"),
            registration = fact,
            declaredRunIdentity =
                fact.copy(
                    authority = FactAuthority.PRODUCER_DECLARED,
                    freshness = FactFreshness.STALE_OR_UNKNOWN,
                    mustNotInfer = listOf("identity authenticity"),
                ),
            decisions = emptyList(),
            telemetry = fact.copy(authority = FactAuthority.TELEMETRY, freshness = FactFreshness.STALE_OR_UNKNOWN),
        )
    }

    private fun assertFlowProjection(body: TraceSpanResponse) {
        assertEquals("FOUND", body.status)
        assertEquals(10, body.spans.size)
        assertTrue(body.edges.any { it.kind == "RETRY" && it.label == "retry #1" })
        val stepSpans = body.spans.filter { it.kind == "WORKFLOW_STEP" }
        assertEquals(4, stepSpans.size)
        assertEquals(2, stepSpans.count { it.name == "summarize-expense" })
        val invocation = body.spans.single { it.kind == "LLM_INVOCATION" }
        assertEquals("step:step-2", invocation.parentSpanId)
        assertTrue(
            body.edges.any {
                it.fromSpanId == "step:step-1" && it.toSpanId == "branch:branch-choice" && it.kind == "BRANCH"
            },
        )
        assertTrue(
            body.edges.any {
                it.fromSpanId == "branch:branch-choice" && it.toSpanId == "step:step-2" && it.kind == "BRANCH_PATH"
            },
        )
        assertTrue(
            body.edges.any {
                it.fromSpanId == "step:step-2" && it.toSpanId == "step:step-3" && it.kind == "PREDECESSOR"
            },
        )
        assertTrue(body.spans.any { it.kind == "BRANCH" && it.metadata["branchTarget"] == "ELIGIBLE" })
        val partialStep = body.spans.single { it.metadata["stepExecutionId"] == "step-4" }
        assertEquals("RELATIONSHIP_UNAVAILABLE", partialStep.metadata["evidenceStatus"])
        assertEquals("missing-parent,missing-predecessor", partialStep.metadata["unresolvedReferences"])
        assertTrue(body.edges.none { it.fromSpanId.contains("missing") || it.toSpanId.contains("missing") })
    }
}

private fun reimbursementTraceEvents(): InMemoryWorkflowTraceEventStore =
    InMemoryWorkflowTraceEventStore().apply {
        appendRoutePolicyEvents()
        appendSummaryStepEvents()
        appendPartialStepEvent()
    }

private fun InMemoryWorkflowTraceEventStore.appendRoutePolicyEvents() {
    append(traceEvent("start-route", WorkflowTraceEventKind.STEP_STARTED, "route-policy", "step-1"))
    append(
        traceEvent(
            "finish-route",
            WorkflowTraceEventKind.STEP_COMPLETED,
            "route-policy",
            "step-1",
            TraceEventDetails(outcome = "COMPLETED"),
        ),
    )
    append(
        traceEvent(
            "branch-choice",
            WorkflowTraceEventKind.BRANCH_EVALUATED,
            "route-policy",
            "step-1",
            TraceEventDetails(branch = "ELIGIBLE"),
        ),
    )
}

private fun InMemoryWorkflowTraceEventStore.appendSummaryStepEvents() {
    append(
        traceEvent(
            "start-summary-1",
            WorkflowTraceEventKind.STEP_STARTED,
            "summarize-expense",
            "step-2",
            TraceEventDetails("step-1", "step-1"),
        ),
    )
    append(
        traceEvent(
            "finish-summary-1",
            WorkflowTraceEventKind.STEP_COMPLETED,
            "summarize-expense",
            "step-2",
            TraceEventDetails("step-1", "step-1", outcome = "COMPLETED"),
        ),
    )
    append(
        traceEvent(
            "start-summary-2",
            WorkflowTraceEventKind.STEP_STARTED,
            "summarize-expense",
            "step-3",
            TraceEventDetails("step-1", "step-2"),
        ),
    )
    append(
        traceEvent(
            "finish-summary-2",
            WorkflowTraceEventKind.STEP_COMPLETED,
            "summarize-expense",
            "step-3",
            TraceEventDetails("step-1", "step-2", outcome = "COMPLETED"),
        ),
    )
}

private fun InMemoryWorkflowTraceEventStore.appendPartialStepEvent() {
    append(
        traceEvent(
            "start-partial",
            WorkflowTraceEventKind.STEP_STARTED,
            "partial-step",
            "step-4",
            TraceEventDetails("missing-parent", "missing-predecessor"),
        ),
    )
}

private fun traceEvent(
    eventId: String,
    kind: WorkflowTraceEventKind,
    stepName: String,
    executionId: String,
    details: TraceEventDetails = TraceEventDetails(),
) = WorkflowTraceEvent(
    eventId = eventId,
    workflowRunId = "run-42",
    workflowName = "reimbursement",
    kind = kind,
    stepName = stepName,
    branchTarget = details.branch,
    outcome = details.outcome,
    occurredAt = Instant.parse("2026-12-10T00:00:00Z").plusMillis(eventId.length.toLong()),
    metadata =
        buildMap {
            putAll(
                dev.tramai.core.observation.workflow.GovernedTraceAttribution.metadata(
                    dev.tramai.core.identity.GovernedRunIdentity(
                        WorkloadDeploymentIdentity(
                            WorkloadId("claims"),
                            WorkloadConfigurationIdentity(ConfigurationId("cfg"), ConfigurationVersion("1")),
                            EnvironmentId("prod"),
                            DeploymentId("east"),
                        ),
                        dev.tramai.core.identity
                            .RunId("run-42"),
                    ),
                ),
            )
            put("stepExecutionId", executionId)
            details.parent?.let { put("parentStepExecutionId", it) }
            details.predecessors?.let { put("predecessorExecutionIds", it) }
        },
)

private data class TraceEventDetails(
    val parent: String? = null,
    val predecessors: String? = null,
    val branch: String? = null,
    val outcome: String? = null,
)
