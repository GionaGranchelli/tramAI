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
import dev.tramai.core.observation.attempt.AttemptPayloadRecord
import dev.tramai.core.observation.attempt.AttemptProvenance
import dev.tramai.core.observation.attempt.InMemoryTracePayloadStore
import dev.tramai.core.observation.attempt.ModelAttemptObservation
import dev.tramai.core.observation.attempt.ScopedAttemptPayloadRecord
import dev.tramai.core.observation.attempt.ScopedTracePayloadStore
import dev.tramai.core.observation.attempt.TraceMessageRecord
import dev.tramai.core.observation.attempt.TracePayloadStore
import dev.tramai.core.observation.attempt.TraceToolCallRecord
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.operator.OperatorPrincipal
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
import dev.tramai.security.reconstruction.EvidenceBackedReconstructor
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import dev.tramai.testing.observation.InMemoryStepAttributedAttemptObservationStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.http.HttpStatus
import java.time.Instant

class TracePayloadControllerTest {
    private val identity =
        WorkloadDeploymentIdentity(
            workloadId = WorkloadId("claims"),
            configuration = WorkloadConfigurationIdentity(ConfigurationId("cfg"), ConfigurationVersion("1")),
            environmentId = EnvironmentId("prod"),
            deploymentId = DeploymentId("east"),
        )

    private val inspectAuthority =
        OperatorAuthority(
            OperatorPrincipal(
                "op-1",
                "https://issuer.example",
                Instant.parse("2026-12-10T00:00:00Z"),
                setOf(OperatorCapability.INSPECT_GOVERNANCE, OperatorCapability.INSPECT_PAYLOAD),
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
        }
    }

    private fun controller(
        enabled: Boolean,
        store: TracePayloadStore? = null,
        policy: TracePayloadDisclosurePolicy? = TracePayloadDisclosurePolicy { _, record -> record.payload },
        queries: WorkloadControlPlaneQueries = workloadQueries(),
    ): TracePayloadController {
        val bf = StaticListableBeanFactory()
        bf.addBean("workloads", queries)
        val attempts =
            InMemoryStepAttributedAttemptObservationStore().apply {
                appendGoverned(
                    sampleAttempt1(),
                    null,
                    dev.tramai.core.identity
                        .GovernedRunIdentity(
                            identity,
                            dev.tramai.core.identity
                                .RunId("run-42"),
                        ),
                )
            }
        bf.addBean(
            "timeline",
            SemanticTimelineQuery.of(
                attempts,
                GovernanceQueryService { GovernanceQueryResult.Found(governanceProjection()) },
            ),
        )
        if (policy != null) bf.addBean("policy", policy)
        if (store != null) bf.addBean("payloadStore", store)
        val inspectionController =
            GovernanceInspectionRestController(
                bf.getBeanProvider(GovernanceQueryService::class.java),
                bf.getBeanProvider(SemanticTimelineQuery::class.java),
                bf.getBeanProvider(EvidenceBackedReconstructor::class.java),
                bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            )
        return TracePayloadController(
            inspectionController = inspectionController,
            payloadStores = bf.getBeanProvider(TracePayloadStore::class.java),
            workloadQueries = bf.getBeanProvider(WorkloadControlPlaneQueries::class.java),
            tracePayloadsEnabled = enabled,
            disclosurePolicies = bf.getBeanProvider(TracePayloadDisclosurePolicy::class.java),
        )
    }

    @Test
    fun `fails closed with 404 DISABLED when trace payloads are disabled by default`() {
        val ctrl = controller(enabled = false)
        val res = ctrl.attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.NOT_FOUND, res.statusCode)
        val body = res.body as TracePayloadResponse
        assertEquals("DISABLED", body.status)
    }

    @Test
    fun `returns 403 when INSPECT_GOVERNANCE capability is missing`() {
        val ctrl = controller(enabled = true)
        val res = ctrl.attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", emptyAuthority)
        assertEquals(HttpStatus.FORBIDDEN, res.statusCode)
    }

    @Test
    fun `returns redacted payload when enabled and recorded`() {
        val store =
            InMemoryTracePayloadStore().apply {
                recordScopedAttemptPayload(
                    ScopedAttemptPayloadRecord(
                        identity,
                        1L,
                        AttemptPayloadRecord(
                            workflowRunId = "run-42",
                            invocationId = "inv-1",
                            attempt = 1,
                            systemPrompt = "You are a claims assistant. Use Bearer supersecret12345.",
                            inputMessages =
                                listOf(
                                    TraceMessageRecord("user", "apiKey=my_secret_key_999 classify claim"),
                                ),
                            rawOutput = """{"decision":"APPROVE"}""",
                            parsedStructuredOutput = """{"decision":"APPROVE"}""",
                            toolCalls =
                                listOf(
                                    TraceToolCallRecord(
                                        name = "lookupClaim",
                                        argumentsJson = """{"id":"c-1"}""",
                                        resultJson = """{"amount":420}""",
                                        policyVerdict = "ALLOW",
                                    ),
                                ),
                        ),
                    ),
                )
            }
        val ctrl = controller(enabled = true, store = store)
        val res = ctrl.attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.OK, res.statusCode)
        val body = res.body as TracePayloadResponse
        assertEquals("FOUND", body.status)
        val payload = body.payload
        assertNotNull(payload)
        assertTrue(payload!!.redacted)
        val prompt = payload.systemPrompt
        assertNotNull(prompt)
        assertFalse(prompt!!.contains("supersecret12345"))
        assertTrue(prompt.contains("Bearer [REDACTED]"))
        assertFalse(payload.inputMessages[0].content.contains("my_secret_key_999"))
        assertEquals("lookupClaim", payload.toolCalls[0].name)
    }

    private fun scopedStore(
        scope: WorkloadDeploymentIdentity = identity,
        version: Long = 1L,
    ): InMemoryTracePayloadStore =
        InMemoryTracePayloadStore().apply {
            recordScopedAttemptPayload(
                ScopedAttemptPayloadRecord(
                    scope,
                    version,
                    AttemptPayloadRecord("run-42", "inv-1", 1, rawOutput = "private"),
                ),
            )
        }

    @Test
    fun `scope binding rejects projected or unrelated registration results`() {
        val scope = ValidatedGovernedScope("claims", "prod", "east", "cfg", "1")
        val foreign = identity.copy(workloadId = WorkloadId("other"))
        val reads = listOf(identity to QueryConsistency.PROJECTION, foreign to QueryConsistency.AUTHORITATIVE)
        for ((reported, consistency) in reads) {
            val queries =
                object : WorkloadControlPlaneQueries {
                    override suspend fun authoritative(
                        workloadId: WorkloadId,
                        environmentId: EnvironmentId,
                        deploymentId: DeploymentId,
                    ): ClassifiedRead =
                        ClassifiedRead(
                            WorkloadExposure(
                                reported,
                                WorkloadMetadata("owner", "claims"),
                                WorkloadLifecycleState.ACTIVE,
                                WorkloadStateVersion(1),
                            ),
                            consistency,
                            WorkloadStateVersion(1),
                        )

                    override suspend fun projection(
                        workloadId: WorkloadId,
                        environmentId: EnvironmentId,
                        deploymentId: DeploymentId,
                    ): ClassifiedRead = authoritative(workloadId, environmentId, deploymentId)
                }
            assertEquals(ScopeMatch.MISMATCH, scope.authoritativeWorkloadBinding(queries).match)
        }
    }

    @Test
    fun `cross-workload and stale registration provenance cannot disclose payloads`() {
        val foreign = scopedStore(identity.copy(workloadId = WorkloadId("other")))
        val stale = scopedStore(version = 0L)
        for (store in listOf(foreign, stale)) {
            val response =
                controller(
                    true,
                    store,
                ).attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", inspectAuthority)
            assertEquals(HttpStatus.CONFLICT, response.statusCode)
            assertFalse(response.body?.toString()?.contains("private") == true)
        }
    }

    @Test
    fun `invocation and attempt must be recorded in the bound timeline`() {
        val ctrl = controller(true, scopedStore())
        assertEquals(
            HttpStatus.CONFLICT,
            ctrl
                .attemptPayload(
                    "run-42",
                    "other",
                    1,
                    "claims",
                    "prod",
                    "east",
                    "cfg",
                    "1",
                    inspectAuthority,
                ).statusCode,
        )
        assertEquals(
            HttpStatus.CONFLICT,
            ctrl
                .attemptPayload(
                    "run-42",
                    "inv-1",
                    2,
                    "claims",
                    "prod",
                    "east",
                    "cfg",
                    "1",
                    inspectAuthority,
                ).statusCode,
        )
    }

    @Test
    fun `store cannot substitute a different invocation or attempt`() {
        val store = org.mockito.Mockito.mock(ScopedTracePayloadStore::class.java)
        for (record in listOf(
            AttemptPayloadRecord("run-42", "other", 1, rawOutput = "private"),
            AttemptPayloadRecord("run-42", "inv-1", 2, rawOutput = "private"),
            AttemptPayloadRecord("other", "inv-1", 1, rawOutput = "private"),
        )) {
            org.mockito.Mockito
                .`when`(store.findScopedAttemptPayload("run-42", "inv-1", 1))
                .thenReturn(ScopedAttemptPayloadRecord(identity, 1L, record))
            val response =
                controller(
                    true,
                    store,
                ).attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", inspectAuthority)
            assertEquals(HttpStatus.CONFLICT, response.statusCode)
            assertFalse(response.body?.toString()?.contains("private") == true)
        }
    }

    @Test
    fun `payload disclosure requires its own capability and explicit policy`() {
        val governanceOnly =
            OperatorAuthority(
                OperatorPrincipal(
                    "governance",
                    "https://issuer.example",
                    Instant.parse("2026-12-10T00:00:00Z"),
                    setOf(OperatorCapability.INSPECT_GOVERNANCE),
                ),
            )
        val ctrl = controller(true, scopedStore())
        assertEquals(
            HttpStatus.FORBIDDEN,
            ctrl.attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", governanceOnly).statusCode,
        )
        val withoutPolicy = controller(true, scopedStore(), policy = null)
        assertEquals(
            HttpStatus.FORBIDDEN,
            withoutPolicy
                .attemptPayload(
                    "run-42",
                    "inv-1",
                    1,
                    "claims",
                    "prod",
                    "east",
                    "cfg",
                    "1",
                    inspectAuthority,
                ).statusCode,
        )
        val denies = controller(true, scopedStore(), policy = TracePayloadDisclosurePolicy { _, _ -> null })
        assertEquals(
            HttpStatus.FORBIDDEN,
            denies
                .attemptPayload(
                    "run-42",
                    "inv-1",
                    1,
                    "claims",
                    "prod",
                    "east",
                    "cfg",
                    "1",
                    inspectAuthority,
                ).statusCode,
        )
    }

    @Test
    fun `registration change between timeline and payload lookup fails closed`() {
        var reads = 0
        val queries =
            object : WorkloadControlPlaneQueries {
                override suspend fun authoritative(
                    workloadId: WorkloadId,
                    environmentId: EnvironmentId,
                    deploymentId: DeploymentId,
                ): ClassifiedRead {
                    val version = if (++reads == 1) 1L else 2L
                    return ClassifiedRead(
                        WorkloadExposure(
                            identity,
                            WorkloadMetadata("owner", "claims"),
                            WorkloadLifecycleState.ACTIVE,
                            WorkloadStateVersion(version),
                        ),
                        QueryConsistency.AUTHORITATIVE,
                        WorkloadStateVersion(version),
                    )
                }

                override suspend fun projection(
                    workloadId: WorkloadId,
                    environmentId: EnvironmentId,
                    deploymentId: DeploymentId,
                ): ClassifiedRead = authoritative(workloadId, environmentId, deploymentId)
            }
        val ctrl = controller(true, scopedStore(version = 2L), queries = queries)
        val response = ctrl.attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.CONFLICT, response.statusCode)
        assertFalse(response.body?.toString()?.contains("private") == true)
    }

    @Test
    fun `registration change during disclosure fails closed`() {
        var version = 1L
        val queries =
            object : WorkloadControlPlaneQueries {
                override suspend fun authoritative(
                    workloadId: WorkloadId,
                    environmentId: EnvironmentId,
                    deploymentId: DeploymentId,
                ): ClassifiedRead =
                    ClassifiedRead(
                        WorkloadExposure(
                            identity,
                            WorkloadMetadata("owner", "claims"),
                            WorkloadLifecycleState.ACTIVE,
                            WorkloadStateVersion(version),
                        ),
                        QueryConsistency.AUTHORITATIVE,
                        WorkloadStateVersion(version),
                    )

                override suspend fun projection(
                    workloadId: WorkloadId,
                    environmentId: EnvironmentId,
                    deploymentId: DeploymentId,
                ): ClassifiedRead = authoritative(workloadId, environmentId, deploymentId)
            }
        val ctrl =
            controller(
                true,
                scopedStore(),
                policy =
                    TracePayloadDisclosurePolicy {
                        _,
                        record,
                        ->
                        version = 2L
                        record.payload
                    },
                queries = queries,
            )
        val response = ctrl.attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.CONFLICT, response.statusCode)
        assertFalse(response.body?.toString()?.contains("private") == true)
    }

    @Test
    fun `disclosure policy can withhold arbitrary confidential content`() {
        val policy =
            TracePayloadDisclosurePolicy { _, record ->
                record.payload.copy(rawOutput = "[WITHHELD]", redacted = true)
            }
        val response =
            controller(true, scopedStore(), policy = policy)
                .attemptPayload("run-42", "inv-1", 1, "claims", "prod", "east", "cfg", "1", inspectAuthority)
        assertEquals(HttpStatus.OK, response.statusCode)
        val result = response.body as TracePayloadResponse
        assertEquals("[WITHHELD]", result.payload!!.rawOutput)
        assertFalse(result.toString().contains("private"))
    }

    @Test
    fun `disabled access never reads the payload store`() {
        val store = org.mockito.Mockito.mock(TracePayloadStore::class.java)
        val response =
            controller(false, store).attemptPayload(
                "run-42",
                "inv-1",
                1,
                "claims",
                "prod",
                "east",
                "cfg",
                "1",
                inspectAuthority,
            )
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        org.mockito.Mockito.verifyNoInteractions(store)
    }

    @Test
    fun `supplemental redaction masks nested json credentials`() {
        val payload =
            LlmInteractionPayloadDto(
                "inv-1",
                1,
                rawOutput =
                    """{"password":"example-password","nested":{"api_key":"example-secret", """ +
                        """"refresh_token":"example-refresh"}}""",
            )
        val safe = TracePayloadRedactor.redact(payload)
        assertTrue(safe.redacted)
        assertFalse(safe.rawOutput!!.contains("example-password"))
        assertFalse(safe.rawOutput.contains("example-secret"))
        assertFalse(safe.rawOutput.contains("example-refresh"))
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
}
