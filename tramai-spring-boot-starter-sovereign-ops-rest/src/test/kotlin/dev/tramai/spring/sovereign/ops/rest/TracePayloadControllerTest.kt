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
import dev.tramai.core.observation.attempt.AttemptPayloadRecord
import dev.tramai.core.observation.attempt.InMemoryTracePayloadStore
import dev.tramai.core.observation.attempt.TraceMessageRecord
import dev.tramai.core.observation.attempt.TracePayloadStore
import dev.tramai.core.observation.attempt.TraceToolCallRecord
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.operator.OperatorPrincipal
import dev.tramai.security.governance.query.GovernanceQueryService
import dev.tramai.security.reconstruction.EvidenceBackedReconstructor
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.spring.sovereign.ops.OperatorAuthority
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
        }
    }

    private fun controller(
        enabled: Boolean,
        store: TracePayloadStore? = null,
    ): TracePayloadController {
        val bf = StaticListableBeanFactory()
        bf.addBean("workloads", workloadQueries())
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
                recordAttemptPayload(
                    AttemptPayloadRecord(
                        workflowRunId = "run-42",
                        invocationId = "inv-1",
                        attempt = 1,
                        systemPrompt = "You are a claims assistant. Use Bearer supersecret12345.",
                        inputMessages = listOf(TraceMessageRecord("user", "apiKey=my_secret_key_999 classify claim")),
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
}
