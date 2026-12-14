@file:OptIn(dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi::class)

package dev.tramai.examples.spring

import com.fasterxml.jackson.databind.ObjectMapper
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.zaxxer.hikari.HikariDataSource
import dev.tramai.controlplane.ConfigurationFingerprint
import dev.tramai.controlplane.WorkloadRegistrationAuthority
import dev.tramai.controlplane.WorkloadRegistrationStore
import dev.tramai.core.annotations.AiService
import dev.tramai.core.annotations.Operation
import dev.tramai.core.approval.ApprovalBinding
import dev.tramai.core.approval.ApprovalContinuation
import dev.tramai.core.approval.ApprovalContinuationStatus
import dev.tramai.core.approval.ApprovalContinuationStore
import dev.tramai.core.approval.ApprovalRequest
import dev.tramai.core.approval.ApprovalResumeAdmissionRequest
import dev.tramai.core.approval.ApprovalStatus
import dev.tramai.core.approval.ApprovalStore
import dev.tramai.core.approval.SensitiveToolArguments
import dev.tramai.core.approval.Sha256Digest
import dev.tramai.core.exception.ApprovalResumeAdmissionRefusedException
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkflowCheckpointBinding
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.identity.WorkloadMetadata
import dev.tramai.core.model.FinishReason
import dev.tramai.core.model.ModelRequest
import dev.tramai.core.model.ModelResponse
import dev.tramai.core.observation.attempt.AttemptHistory
import dev.tramai.core.observation.attempt.AttemptObservationStore
import dev.tramai.core.observation.attempt.AttemptOutcome
import dev.tramai.core.observation.attempt.AttemptProvenance
import dev.tramai.core.observation.attempt.InMemoryTracePayloadStore
import dev.tramai.core.observation.attempt.ModelAttemptObservation
import dev.tramai.core.observation.attempt.TracePayloadStore
import dev.tramai.core.operator.ActorIdentityDigest
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.core.provider.ModelProvider
import dev.tramai.dashboard.DashboardAutoConfiguration
import dev.tramai.orchestration.JdbcWorkflowCheckpointStore
import dev.tramai.orchestration.WorkflowApprovalResumeAdmission
import dev.tramai.orchestration.WorkflowCheckpoint
import dev.tramai.orchestration.WorkflowCheckpointStore
import dev.tramai.orchestration.WorkflowLifecycleStatus
import dev.tramai.persistence.jdbc.JdbcModelAttemptObservationStore
import dev.tramai.persistence.jdbc.JdbcWorkloadRegistrationStore
import dev.tramai.security.audit.AuditEngine
import dev.tramai.security.audit.AuditStore
import dev.tramai.security.governance.query.Completeness
import dev.tramai.security.governance.query.DecisionKind
import dev.tramai.security.governance.query.DecisionRecordCoverage
import dev.tramai.security.governance.query.FactAuthority
import dev.tramai.security.governance.query.FactFreshness
import dev.tramai.security.governance.query.GovernanceCurrencyAssessment
import dev.tramai.security.governance.query.GovernanceDecisionFact
import dev.tramai.security.governance.query.GovernanceFactSummary
import dev.tramai.security.governance.query.GovernanceProjectionIdentity
import dev.tramai.security.governance.query.GovernanceProjectionView
import dev.tramai.security.governance.query.GovernanceQueryResult
import dev.tramai.security.governance.query.GovernanceQueryService
import dev.tramai.security.governance.query.GovernanceSourceProvenance
import dev.tramai.security.governance.query.RawStreamCoverage
import dev.tramai.security.governance.query.ReadConsistency
import dev.tramai.security.governance.query.ReasonCodeExposure
import dev.tramai.security.governance.query.SourceCurrency
import dev.tramai.security.governance.query.VerifiedStreamRange
import dev.tramai.security.reconstruction.EvidenceBackedReconstructor
import dev.tramai.security.reconstruction.HistoricalConfigurationReference
import dev.tramai.security.reconstruction.HistoricalConfigurationSource
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.sovereign.SovereignTramai
import dev.tramai.spring.sovereign.SovereignTramaiAutoConfiguration
import dev.tramai.spring.sovereign.ops.ApprovalDecisionControlPlaneAutoConfiguration
import dev.tramai.spring.sovereign.ops.ApprovalResumeControlPlaneAutoConfiguration
import dev.tramai.spring.sovereign.ops.SovereignOpsAutoConfiguration
import dev.tramai.spring.sovereign.ops.WorkflowCancellationControlPlaneAutoConfiguration
import dev.tramai.spring.sovereign.ops.outbox.SovereignOpsAuditEvidenceKind
import dev.tramai.spring.sovereign.ops.outbox.SovereignOpsAuditOutboxDispatcher
import dev.tramai.spring.sovereign.ops.outbox.SovereignOpsAuditOutboxStatus
import dev.tramai.spring.sovereign.ops.outbox.SovereignOpsAuditOutboxStore
import dev.tramai.spring.sovereign.ops.rest.ApprovalControlPlaneRestAutoConfiguration
import dev.tramai.spring.sovereign.ops.rest.ApproveDenyRequest
import dev.tramai.spring.sovereign.ops.rest.CancelWorkflowRunRequest
import dev.tramai.spring.sovereign.ops.rest.TracePayloadDisclosurePolicy
import dev.tramai.spring.sovereign.ops.rest.security.OperatorAuthenticationAutoConfiguration
import dev.tramai.spring.sovereign.ops.rest.security.OperatorAuthenticationDependencyCheckAutoConfiguration
import dev.tramai.spring.sovereign.persistence.jdbc.SovereignJdbcPersistenceAutoConfiguration
import jakarta.servlet.Filter
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPrivateKey
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

/**
 * 0.7.8h — End-to-end release proof over embedded PostgreSQL, Spring Security OIDC JWT auth,
 * Dashboard 2.0 HTTP bootstrap, governed routing + evidence, headless observation/reconstruction,
 * and authoritative persisted suspended-run cancellation with no-reactivation fencing.
 */
@Tag("e2e")
class DashboardControlPlaneReleaseProofE2ETest {
    companion object {
        private const val ISSUER = "https://idp.release-proof.example/"
        private const val AUDIENCE = "tramai-control-plane"
        private const val WORKLOAD_ID = "claim-triage"
        private const val ENV_ID = "production"
        private const val DEPLOYMENT_ID = "eu-local-01"
        private const val CONFIG_ID = "triage-config"
        private const val CONFIG_VERSION = "17"
        private const val POLICY_VERSION = "v1"
        private const val LOCAL_MODEL = "local-triage-model"
        private const val LOCAL_PROVIDER = "local-sovereign-provider"
        private const val DISALLOWED_CLOUD_MODEL = "forbidden-cloud-model"

        private val keyPair: KeyPair =
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        private val localCounter = AtomicInteger(0)
        private val VALID_BASE64_KEY: String =
            Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        private val mapper = ObjectMapper()

        @JvmStatic
        @BeforeAll
        fun startPg() {
            PgEmbeddedTestSupport.start()
            HikariDataSource()
                .apply {
                    jdbcUrl = PgEmbeddedTestSupport.jdbcUrl
                    username = PgEmbeddedTestSupport.username
                    password = PgEmbeddedTestSupport.password
                    maximumPoolSize = 2
                }.use { ds ->
                    runExtraControlPlaneMigrations(ds)
                }
        }

        @JvmStatic
        @AfterAll
        fun stopPg() = PgEmbeddedTestSupport.stop()

        internal fun countRows(
            dataSource: DataSource,
            sql: String,
        ): Int =
            dataSource.connection.use { conn ->
                conn.createStatement().use { stmt ->
                    stmt.executeQuery(sql).use { rs ->
                        check(rs.next())
                        rs.getInt(1)
                    }
                }
            }

        private fun runExtraControlPlaneMigrations(dataSource: DataSource) {
            val cl = DashboardControlPlaneReleaseProofE2ETest::class.java.classLoader
            val extraMigrations =
                listOf(
                    "tramai/persistence/jdbc/postgres/V7__approval_continuations_resume_retry.sql",
                    "tramai/persistence/jdbc/postgres/V8__control_plane_workload_registration.sql",
                    "tramai/persistence/jdbc/postgres/V9__model_attempt_observations.sql",
                    "tramai/persistence/jdbc/postgres/V11__model_attempt_step_attribution.sql",
                    "tramai/persistence/jdbc/postgres/V12__workflow_trace_events.sql",
                    "tramai/persistence/jdbc/postgres/V13__model_attempt_governed_scope.sql",
                )
            dataSource.connection.use { conn ->
                conn.createStatement().use { stmt ->
                    for (path in extraMigrations) {
                        val sql = cl.getResourceAsStream(path)?.bufferedReader()?.readText() ?: error("Missing: $path")
                        stmt.execute(sql)
                    }
                    stmt.execute(JdbcWorkflowCheckpointStore(dataSource).createTableSql())
                }
            }
        }
    }

    @TempDir
    lateinit var tempDir: Path
    private lateinit var keyFile: Path

    @BeforeEach
    fun setUp() {
        localCounter.set(0)
        keyFile = tempDir.resolve("release-proof-key.b64")
        keyFile.toFile().writeText(VALID_BASE64_KEY)
        HikariDataSource()
            .apply {
                jdbcUrl = PgEmbeddedTestSupport.jdbcUrl
                username = PgEmbeddedTestSupport.username
                password = PgEmbeddedTestSupport.password
                maximumPoolSize = 2
            }.use { ds ->
                ds.connection.use { conn ->
                    conn.createStatement().use { stmt ->
                        stmt.execute(
                            "TRUNCATE TABLE approval_continuations, suspended_invocations, " +
                                "audit_outbox, approvals, audit_events, " +
                                "tramai_workflow_checkpoint, tramai_workload_registration, " +
                                "tramai_configuration_revision, model_attempt_observations CASCADE",
                        )
                    }
                }
            }
    }

    @Test
    fun `dashboard bootstrap, governed route, and side-effect-free reconstruction succeed end-to-end`() {
        val governedRunId = "run-governed-${UUID.randomUUID()}"
        createWebRunner().run { ctx ->
            val mockMvc = buildSecuredMockMvc(ctx)
            verifyDashboardBootstrap(mockMvc)
            val dataSource = ctx.getBean(DataSource::class.java)
            val auditBefore = countRows(dataSource, "SELECT COUNT(*) FROM audit_events")
            executeGovernedRouteAndRecordObservation(ctx, governedRunId)
            assertThat(countRows(dataSource, "SELECT COUNT(*) FROM audit_events")).isGreaterThan(auditBefore)
            verifyObservationAndSideEffectFreeReconstruction(ctx, mockMvc, dataSource, governedRunId)
        }
    }

    @Test
    fun `persisted suspended run cancellation enforces auth, dispatches evidence, and fences reactivation`() {
        val suspendedRunId = "run-suspended-${UUID.randomUUID()}"
        createWebRunner().run { ctx ->
            val mockMvc = buildSecuredMockMvc(ctx)
            val approvalId = "approval-$suspendedRunId"
            val revision = seedSuspendedRun(ctx, suspendedRunId, approvalId)
            verifyCancellationAndOutbox(ctx, mockMvc, suspendedRunId, revision)
            verifyNoReactivationAfterCancellation(ctx, mockMvc, suspendedRunId, approvalId)
        }
    }

    private fun verifyDashboardBootstrap(mockMvc: MockMvc) {
        mockMvc
            .perform(get("/dashboard"))
            .andExpect(status().is3xxRedirection)
            .andExpect(header().string("Location", "/dashboard/"))

        mockMvc
            .perform(get("/dashboard/"))
            .andExpect(status().isOk)
            .andExpect(forwardedUrl("/dashboard/index.html"))

        val indexBody =
            mockMvc
                .perform(get("/dashboard/index.html"))
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertThat(indexBody).contains("./tramai-settings.js")

        val settingsBody =
            mockMvc
                .perform(get("/dashboard/tramai-settings.js"))
                .andExpect(status().isOk)
                .andExpect(content().contentTypeCompatibleWith("text/javascript"))
                .andReturn()
                .response.contentAsString
        assertThat(settingsBody)
            .startsWith("window.__TRAMAI__ = ")
            .contains("\"required\":true")
            .contains("\"provider\":\"oauth\"")
            .doesNotContain(VALID_BASE64_KEY)
            .doesNotContain("release-proof-key.b64")
    }

    private fun executeGovernedRouteAndRecordObservation(
        ctx: WebApplicationContext,
        governedRunId: String,
    ) {
        val authority = ctx.getBean(WorkloadRegistrationAuthority::class.java)
        runBlocking {
            authority.register(
                deploymentIdentity(),
                ConfigurationFingerprint("sha256:${"a".repeat(64)}"),
                WorkloadMetadata(owner = "Claims Platform", purpose = "Regulated triage"),
            )
        }

        val sovereign = ctx.getBean(SovereignTramai::class.java)
        val localService = sovereign.create(ReleaseProofTriageService::class)
        val responseText = runBlocking { localService.triage("Patient SSN 123-45-6789 restricted claim") }
        assertThat(responseText).contains("triaged-locally")
        assertThat(localCounter.get()).isEqualTo(1)

        // Disallowed cloud model must fail closed without touching any provider
        val cloudService = sovereign.create(DisallowedCloudTriageService::class)
        assertThatThrownBy { runBlocking { cloudService.triage("Patient SSN 123-45-6789") } }
            .isInstanceOf(RuntimeException::class.java)
            .hasMessageContaining(DISALLOWED_CLOUD_MODEL)
        assertThat(localCounter.get()).isEqualTo(1)

        val observationStore = ctx.getBean(AttemptObservationStore::class.java)
        (observationStore as dev.tramai.core.observation.attempt.GovernedAttemptObservationStore).appendGoverned(
            ModelAttemptObservation(
                invocationId = "inv-1",
                attempt = 0,
                workflowRunId = governedRunId,
                correlationId = "corr-1",
                routeIndex = 0,
                providerId = LOCAL_PROVIDER,
                requestedModel = LOCAL_MODEL,
                reportedModel = LOCAL_MODEL,
                startedAt = Instant.parse("2026-06-15T12:00:00Z"),
                completedAt = Instant.parse("2026-06-15T12:00:01Z"),
                durationMillis = 12L,
                outcome = AttemptOutcome.SUCCEEDED,
                failureCategory = null,
                finishReason = "STOP",
                finishReasonReported = true,
                inputTokens = 12,
                outputTokens = 4,
                thinkingTokens = null,
                provenance = AttemptProvenance.OBSERVED_IN_PROCESS,
            ),
            null,
            GovernedRunIdentity(deploymentIdentity(), RunId(governedRunId)),
        )
    }

    private fun verifyObservationAndSideEffectFreeReconstruction(
        ctx: WebApplicationContext,
        mockMvc: MockMvc,
        dataSource: DataSource,
        governedRunId: String,
    ) {
        val readerToken = mintJwt("governance-auditor", listOf("governance-reader"))
        val approverToken = mintJwt("approver-user", listOf("approval-reviewer"))
        val scopeQuery =
            "workloadId=$WORKLOAD_ID&environmentId=$ENV_ID&deploymentId=$DEPLOYMENT_ID" +
                "&configurationId=$CONFIG_ID&configurationVersion=$CONFIG_VERSION"

        verifyGovernanceEndpointGuards(mockMvc, governedRunId, scopeQuery, readerToken, approverToken)

        mockMvc
            .perform(
                get("/tramai/sovereign/governance/runs/$governedRunId?$scopeQuery")
                    .header("Authorization", "Bearer $readerToken"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("FOUND"))
            .andExpect(jsonPath("$.projection.identity.workloadId").value(WORKLOAD_ID))
            .andExpect(jsonPath("$.projection.decisions[0].decision").value("ALLOW"))
            .andExpect(jsonPath("$.projection.decisions[0].reasonCode").value("LOCAL_TRUST_ZONE"))

        mockMvc
            .perform(
                get("/tramai/sovereign/governance/runs/$governedRunId/timeline?$scopeQuery")
                    .header("Authorization", "Bearer $readerToken"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("FOUND"))
            .andExpect(jsonPath("$.timeline.invocations.length()").value(1))
            .andExpect(jsonPath("$.timeline.invocations[0].invocationId").value("inv-1"))

        val auditBefore = countRows(dataSource, "SELECT COUNT(*) FROM audit_events")
        val outboxBefore = countRows(dataSource, "SELECT COUNT(*) FROM audit_outbox")
        val reconPath = "/tramai/sovereign/governance/runs/$governedRunId/reconstruction?$scopeQuery"
        val reconBodies =
            (1..2).map {
                mockMvc
                    .perform(get(reconPath).header("Authorization", "Bearer $readerToken"))
                    .andExpect(status().isOk)
                    .andExpect(jsonPath("$.status").value("RECONSTRUCTED"))
                    .andExpect(jsonPath("$.reconstruction.historicalConfiguration.status").value("UNAVAILABLE"))
                    .andExpect(jsonPath("$.reconstruction.historicalConfiguration.configuration").doesNotExist())
                    .andExpect(jsonPath("$.reconstruction.historicalConfiguration.policyVersion").doesNotExist())
                    .andExpect(jsonPath("$.reconstruction.timeline.invocations[0].invocationId").value("inv-1"))
                    .andReturn()
                    .response.contentAsString
            }
        assertThat(reconBodies[1]).isEqualTo(reconBodies[0])
        assertThat(reconBodies[0]).contains("HISTORICAL_CONFIGURATION_SCOPE_UNAVAILABLE")
        HostOwnedPayloadDisclosureProof.verify(
            HostOwnedPayloadDisclosureInput(
                ctx = ctx,
                mockMvc = mockMvc,
                workflowRunId = governedRunId,
                scopeQuery = scopeQuery,
                governanceReaderToken = readerToken,
                payloadInspectorToken =
                    mintJwt("payload-inspector", listOf("governance-reader", "payload-inspector")),
                deploymentIdentity = deploymentIdentity(),
            ),
        )
        assertThat(localCounter.get()).isEqualTo(1)
        assertThat(countRows(dataSource, "SELECT COUNT(*) FROM audit_events")).isEqualTo(auditBefore)
        assertThat(countRows(dataSource, "SELECT COUNT(*) FROM audit_outbox")).isEqualTo(outboxBefore)
    }

    private fun verifyGovernanceEndpointGuards(
        mockMvc: MockMvc,
        governedRunId: String,
        scopeQuery: String,
        readerToken: String,
        approverToken: String,
    ) {
        val mismatchedScope =
            "workloadId=wrong-workload&environmentId=$ENV_ID&deploymentId=$DEPLOYMENT_ID" +
                "&configurationId=$CONFIG_ID&configurationVersion=$CONFIG_VERSION"
        val blankScope =
            "workloadId=&environmentId=$ENV_ID&deploymentId=$DEPLOYMENT_ID" +
                "&configurationId=$CONFIG_ID&configurationVersion=$CONFIG_VERSION"
        listOf("", "/timeline", "/reconstruction").forEach { suffix ->
            val path = "/tramai/sovereign/governance/runs/$governedRunId$suffix?$scopeQuery"
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized)
            mockMvc
                .perform(get(path).header("Authorization", "Bearer invalid-jwt-token"))
                .andExpect(status().isUnauthorized)
            mockMvc
                .perform(get(path).header("Authorization", "Bearer $approverToken"))
                .andExpect(status().isForbidden)
            val expectedNotFoundStatus = if (suffix == "/reconstruction") "NOT_AVAILABLE" else "NOT_MATERIALIZED"
            mockMvc
                .perform(
                    get("/tramai/sovereign/governance/runs/unknown-run$suffix?$scopeQuery")
                        .header("Authorization", "Bearer $readerToken"),
                ).andExpect(status().isNotFound)
                .andExpect(jsonPath("$.status").value(expectedNotFoundStatus))
            mockMvc
                .perform(
                    get("/tramai/sovereign/governance/runs/$governedRunId$suffix?$mismatchedScope")
                        .header("Authorization", "Bearer $readerToken"),
                ).andExpect(status().isConflict)
                .andExpect(jsonPath("$.status").value("SCOPE_MISMATCH"))
            mockMvc
                .perform(
                    get("/tramai/sovereign/governance/runs/$governedRunId$suffix?$blankScope")
                        .header("Authorization", "Bearer $readerToken"),
                ).andExpect(status().isBadRequest)
        }
    }

    private fun seedSuspendedRun(
        ctx: WebApplicationContext,
        suspendedRunId: String,
        approvalId: String,
    ): Long {
        val argsJson = "{}"
        val argsDigest = sha256DigestOf(argsJson)
        val now = Instant.now()
        return runBlocking {
            val cp =
                ctx.getBean(WorkflowCheckpointStore::class.java).save(
                    WorkflowCheckpoint(
                        workflowName = WORKLOAD_ID,
                        workflowId = suspendedRunId,
                        nextStepIndex = 1,
                        stepExecutions = 1,
                        lastCompletedStepName = "classify-and-gate",
                        statePayload = "{\"status\":\"suspended\"}",
                        metadata =
                            mapOf(
                                "checkpoint.identity.workload" to WORKLOAD_ID,
                                "checkpoint.identity.configuration" to CONFIG_ID,
                                "checkpoint.identity.configuration_version" to CONFIG_VERSION,
                                "checkpoint.identity.environment" to ENV_ID,
                                "checkpoint.identity.deployment" to DEPLOYMENT_ID,
                            ),
                        savedAtEpochMillis = 1_750_000_001_000L,
                    ),
                )
            ctx.getBean(ApprovalStore::class.java).create(pendingApproval(approvalId, suspendedRunId, argsDigest, now))
            ctx.getBean(ApprovalContinuationStore::class.java).create(
                pendingContinuation(approvalId, suspendedRunId, argsDigest, now),
                arguments = SensitiveToolArguments.of(argsJson),
            )
            cp.revision
        }
    }

    private fun sha256DigestOf(value: String): Sha256Digest {
        val hex =
            MessageDigest
                .getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        return Sha256Digest.of("sha256:$hex")
    }

    private fun pendingApproval(
        approvalId: String,
        runId: String,
        argsDigest: Sha256Digest,
        now: Instant,
    ): ApprovalRequest =
        ApprovalRequest(
            approvalId = approvalId,
            binding =
                ApprovalBinding(
                    workflowRunId = runId,
                    toolName = "claim-payout",
                    argumentsDigest = argsDigest,
                    policyVersion = POLICY_VERSION,
                    workflowDigest = Sha256Digest.of("sha256:" + "22".repeat(32)),
                    approvalTokenDigest = Sha256Digest.of("sha256:" + "33".repeat(32)),
                ),
            status = ApprovalStatus.PENDING,
            requestedBy = "workflow-engine",
            requestedAt = now,
            expiresAt = now.plusSeconds(600),
            decidedBy = null,
            decidedAt = null,
            decisionComment = null,
            consumedBy = null,
            consumedAt = null,
            version = 0L,
        )

    private fun pendingContinuation(
        approvalId: String,
        runId: String,
        argsDigest: Sha256Digest,
        now: Instant,
    ): ApprovalContinuation =
        ApprovalContinuation(
            approvalId = approvalId,
            workflowRunId = runId,
            correlationId = "corr-$runId",
            toolCallId = "tool-call-1",
            toolName = "claim-payout",
            argumentsDigest = argsDigest,
            policyVersion = POLICY_VERSION,
            workflowDigest = Sha256Digest.of("sha256:" + "22".repeat(32)),
            status = ApprovalContinuationStatus.PENDING,
            createdAt = now,
            approvalExpiresAt = now.plusSeconds(600),
            claimedBy = null,
            claimedAt = null,
            completedAt = null,
            version = 0L,
        )

    private fun verifyCancellationAndOutbox(
        ctx: WebApplicationContext,
        mockMvc: MockMvc,
        suspendedRunId: String,
        expectedRevision: Long,
    ) {
        val cancelPath = "/tramai/sovereign/workflows/$WORKLOAD_ID/runs/$suspendedRunId/cancel"
        val readerToken = mintJwt("governance-auditor", listOf("governance-reader"))
        val cancellerToken = mintJwt("ops-canceller", listOf("workflow-canceller"))
        val cancelBody = mapper.writeValueAsString(CancelWorkflowRunRequest(expectedRevision, "Operator aborted"))
        val staleBody = mapper.writeValueAsString(CancelWorkflowRunRequest(expectedRevision + 99, "Stale rev"))

        mockMvc
            .perform(post(cancelPath).contentType(MediaType.APPLICATION_JSON).content(cancelBody))
            .andExpect(status().isUnauthorized)
        mockMvc
            .perform(
                post(cancelPath)
                    .header("Authorization", "Bearer $readerToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(cancelBody),
            ).andExpect(status().isForbidden)
        mockMvc
            .perform(
                post("/tramai/sovereign/workflows/$WORKLOAD_ID/runs/unknown-run/cancel")
                    .header("Authorization", "Bearer $cancellerToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(cancelBody),
            ).andExpect(status().isNotFound)
        mockMvc
            .perform(
                post(cancelPath)
                    .header("Authorization", "Bearer $cancellerToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(staleBody),
            ).andExpect(status().isConflict)

        mockMvc
            .perform(
                post(cancelPath)
                    .header("Authorization", "Bearer $cancellerToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(cancelBody),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("cancelled"))
            .andExpect(jsonPath("$.alreadyCancelled").value(false))
            .andExpect(jsonPath("$.revision").value(expectedRevision + 1))

        val dataSource = ctx.getBean(DataSource::class.java)
        val outboxCountAfterCancel = countRows(dataSource, "SELECT COUNT(*) FROM audit_outbox")
        assertCancellationOutboxDispatched(ctx, dataSource, suspendedRunId)

        // Idempotent replay does not increment revision or emit a second outbox row
        mockMvc
            .perform(
                post(cancelPath)
                    .header("Authorization", "Bearer $cancellerToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(cancelBody),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.alreadyCancelled").value(true))
            .andExpect(jsonPath("$.revision").value(expectedRevision + 1))
        assertThat(countRows(dataSource, "SELECT COUNT(*) FROM audit_outbox")).isEqualTo(outboxCountAfterCancel)
    }

    private fun assertCancellationOutboxDispatched(
        ctx: WebApplicationContext,
        dataSource: DataSource,
        suspendedRunId: String,
    ) {
        runBlocking {
            val lifecycle = ctx.getBean(WorkflowCheckpointStore::class.java).lifecycle(WORKLOAD_ID, suspendedRunId)
            assertThat(lifecycle?.status).isEqualTo(WorkflowLifecycleStatus.CANCELLED)
            assertThat(lifecycle?.cancelledBy).isEqualTo("ops-canceller")

            val outboxStore = ctx.getBean(SovereignOpsAuditOutboxStore::class.java)
            val pending = outboxStore.listByStatus(SovereignOpsAuditOutboxStatus.PENDING, 10)
            assertThat(pending).anySatisfy { record ->
                assertThat(record.evidenceKind).isEqualTo(SovereignOpsAuditEvidenceKind.WORKFLOW_CANCELLED)
                assertThat(record.actorIssuer).isEqualTo(ISSUER)
                assertThat(record.actorIdentityDigest).isEqualTo(ActorIdentityDigest.of(ISSUER, "ops-canceller"))
            }

            val auditBefore = countRows(dataSource, "SELECT COUNT(*) FROM audit_events")
            val dispatch = ctx.getBean(SovereignOpsAuditOutboxDispatcher::class.java).dispatchPending(10)
            // 1 AUTHORIZATION_REFUSAL from the 403 cancel attempt + 1 WORKFLOW_CANCELLED
            assertThat(dispatch.emitted).isEqualTo(2)
            assertThat(dispatch.failedRetryable).isZero()
            assertThat(dispatch.failedPermanent).isZero()
            assertThat(countRows(dataSource, "SELECT COUNT(*) FROM audit_events")).isEqualTo(auditBefore + 2)
        }
    }

    private fun verifyNoReactivationAfterCancellation(
        ctx: WebApplicationContext,
        mockMvc: MockMvc,
        suspendedRunId: String,
        approvalId: String,
    ) {
        val approvePath = "/tramai/sovereign/approvals/$approvalId/approve"
        val readerToken = mintJwt("governance-auditor", listOf("governance-reader"))
        val cancellerToken = mintJwt("ops-canceller", listOf("workflow-canceller"))
        val approverToken = mintJwt("approver-user", listOf("approval-reviewer"))
        val approveBody = mapper.writeValueAsString(ApproveDenyRequest(expectedVersion = 0L, comment = "late"))
        val staleApproveBody = mapper.writeValueAsString(ApproveDenyRequest(expectedVersion = 99L, comment = "stale"))

        verifyApprovalStatusRead(mockMvc, approvalId, approverToken, cancellerToken)

        mockMvc
            .perform(post(approvePath).contentType(MediaType.APPLICATION_JSON).content(approveBody))
            .andExpect(status().isUnauthorized)
        mockMvc
            .perform(
                post(approvePath)
                    .header("Authorization", "Bearer $readerToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(approveBody),
            ).andExpect(status().isForbidden)
        mockMvc
            .perform(
                post(approvePath)
                    .header("Authorization", "Bearer $approverToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(staleApproveBody),
            ).andExpect(status().isConflict)

        // Even an authorized late approval is fenced at workflow resume admission by the CANCELLED checkpoint
        mockMvc
            .perform(
                post(approvePath)
                    .header("Authorization", "Bearer $approverToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(approveBody),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("APPROVED"))

        val checkpointStore = ctx.getBean(WorkflowCheckpointStore::class.java)
        val continuationStore = ctx.getBean(ApprovalContinuationStore::class.java)
        val admission = WorkflowApprovalResumeAdmission(checkpointStore, continuationStore)
        assertThatThrownBy {
            runBlocking {
                admission.admitResume(
                    ApprovalResumeAdmissionRequest(
                        approvalId = approvalId,
                        toolName = "claim-payout",
                        runIdentity = GovernedRunIdentity(deploymentIdentity(), RunId(suspendedRunId)),
                        checkpointBinding = WorkflowCheckpointBinding(WORKLOAD_ID, suspendedRunId),
                    ),
                )
            }
        }.isInstanceOf(ApprovalResumeAdmissionRefusedException::class.java)
            .hasMessageContaining("CANCELLED")
        val continuationAfter = runBlocking { continuationStore.get(approvalId) }
        assertThat(continuationAfter?.status).isEqualTo(ApprovalContinuationStatus.PENDING)
        assertThat(localCounter.get()).isZero()
    }

    private fun verifyApprovalStatusRead(
        mockMvc: MockMvc,
        approvalId: String,
        approverToken: String,
        cancellerToken: String,
    ) {
        val approvalStatusPath = "/tramai/sovereign/approvals/$approvalId"
        mockMvc.perform(get(approvalStatusPath)).andExpect(status().isUnauthorized)
        mockMvc
            .perform(get(approvalStatusPath).header("Authorization", "Bearer $cancellerToken"))
            .andExpect(status().isForbidden)
        val approvalStatusBody =
            mockMvc
                .perform(get(approvalStatusPath).header("Authorization", "Bearer $approverToken"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.approvalId").value(approvalId))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.continuationStatus").value("PENDING"))
                .andReturn()
                .response.contentAsString
        assertThat(approvalStatusBody).doesNotContain("33".repeat(32))
    }

    private fun deploymentIdentity(): WorkloadDeploymentIdentity =
        WorkloadDeploymentIdentity(
            workloadId = WorkloadId(WORKLOAD_ID),
            environmentId = EnvironmentId(ENV_ID),
            deploymentId = DeploymentId(DEPLOYMENT_ID),
            configuration =
                WorkloadConfigurationIdentity(ConfigurationId(CONFIG_ID), ConfigurationVersion(CONFIG_VERSION)),
        )

    private fun createWebRunner(): WebApplicationContextRunner {
        val publicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        return WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    JacksonAutoConfiguration::class.java,
                    WebMvcAutoConfiguration::class.java,
                    SecurityAutoConfiguration::class.java,
                    SovereignJdbcPersistenceAutoConfiguration::class.java,
                    SovereignTramaiAutoConfiguration::class.java,
                    SovereignOpsAutoConfiguration::class.java,
                    ApprovalDecisionControlPlaneAutoConfiguration::class.java,
                    ApprovalResumeControlPlaneAutoConfiguration::class.java,
                    WorkflowCancellationControlPlaneAutoConfiguration::class.java,
                    OperatorAuthenticationDependencyCheckAutoConfiguration::class.java,
                    OperatorAuthenticationAutoConfiguration::class.java,
                    ApprovalControlPlaneRestAutoConfiguration::class.java,
                    DashboardAutoConfiguration::class.java,
                ),
            ).withUserConfiguration(
                ReleaseProofInfraConfig::class.java,
                ReleaseProofGovernanceConfig::class.java,
            ).withPropertyValues(
                "tramai.sovereign.enabled=true",
                "tramai.sovereign.allowed-models[0]=$LOCAL_MODEL",
                "tramai.sovereign.allowed-providers[0]=$LOCAL_PROVIDER",
                "tramai.sovereign.provider-zones.$LOCAL_PROVIDER=LOCAL",
                "tramai.sovereign.models.$LOCAL_MODEL=$LOCAL_PROVIDER",
                "tramai.sovereign.persistence.type=jdbc",
                "tramai.sovereign.persistence.encryption.key-file=${keyFile.toAbsolutePath()}",
                "tramai.sovereign.ops.mutations-enabled=true",
                "tramai.sovereign.ops.resume-enabled=true",
                "tramai.sovereign.ops.rest-control-plane-enabled=true",
                "tramai.sovereign.ops.trace-payloads.enabled=true",
                "tramai.sovereign.ops.security.enabled=true",
                "tramai.sovereign.ops.security.issuer=$ISSUER",
                "tramai.sovereign.ops.security.audience=$AUDIENCE",
                "tramai.sovereign.ops.security.jwk-set-uri=https://idp.release-proof.example/jwks",
                "tramai.sovereign.ops.security.public-key=$publicKeyBase64",
                "tramai.sovereign.ops.security.role-claim=roles",
                "tramai.sovereign.ops.security.role-mappings.approval-reviewer=decide-approval",
                "tramai.sovereign.ops.security.role-mappings.governance-reader=inspect-governance",
                "tramai.sovereign.ops.security.role-mappings.payload-inspector[0]=inspect-governance",
                "tramai.sovereign.ops.security.role-mappings.payload-inspector[1]=inspect-payload",
                "tramai.sovereign.ops.security.role-mappings.workflow-canceller=cancel-workflow",
                "tramai.sovereign.ops.security.approver-role-mappings.approval-reviewer=claim-reviewer",
                "tramai.sovereign.ops.security.approver-role-mappings.workflow-canceller=triage-admin",
                "tramai.sovereign.ops.security.approval-policies.$POLICY_VERSION=claim-reviewer",
                "tramai.sovereign.ops.security.workflow-cancellation-policies.$WORKLOAD_ID=triage-admin",
            )
    }

    private fun buildSecuredMockMvc(ctx: WebApplicationContext): MockMvc {
        val securityFilter = ctx.getBean("springSecurityFilterChain", Filter::class.java)
        return MockMvcBuilders
            .webAppContextSetup(ctx)
            .addFilter<DefaultMockMvcBuilder>(securityFilter)
            .build()
    }

    private fun mintJwt(
        subject: String,
        roles: List<String>,
    ): String {
        val now = Instant.now()
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(ISSUER)
                .subject(subject)
                .audience(AUDIENCE)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim("roles", roles)
                .build()
        val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(), claims)
        jwt.sign(RSASSASigner(keyPair.private as RSAPrivateKey))
        return jwt.serialize()
    }

    @Configuration(proxyBeanMethods = false)
    class ReleaseProofInfraConfig {
        @Bean(destroyMethod = "close")
        fun dataSource(): HikariDataSource =
            HikariDataSource().apply {
                jdbcUrl = PgEmbeddedTestSupport.jdbcUrl
                username = PgEmbeddedTestSupport.username
                password = PgEmbeddedTestSupport.password
                maximumPoolSize = 4
            }

        @Bean
        fun clock(): Clock = Clock.fixed(Instant.parse("2026-06-15T12:00:00Z"), ZoneOffset.UTC)

        @Bean
        fun tracePayloadStore(): TracePayloadStore = InMemoryTracePayloadStore()

        @Bean
        fun tracePayloadDisclosurePolicy(): TracePayloadDisclosurePolicy =
            TracePayloadDisclosurePolicy { operator, record ->
                record.payload.takeIf {
                    operator.subject == "payload-inspector" &&
                        OperatorCapability.INSPECT_PAYLOAD in operator.capabilities
                }
            }

        @Bean
        fun localProvider(): ModelProvider = CountingProvider(LOCAL_PROVIDER, localCounter)

        @Bean
        fun auditEngine(auditStore: AuditStore): AuditEngine = AuditEngine(auditStore)
    }

    @Configuration(proxyBeanMethods = false)
    class ReleaseProofGovernanceConfig {
        @Bean
        fun workloadRegistrationStore(ds: DataSource): WorkloadRegistrationStore = JdbcWorkloadRegistrationStore(ds)

        @Bean
        fun workloadRegistrationAuthority(store: WorkloadRegistrationStore): WorkloadRegistrationAuthority =
            WorkloadRegistrationAuthority(store)

        @Bean
        fun workflowCheckpointStore(ds: DataSource): WorkflowCheckpointStore = JdbcWorkflowCheckpointStore(ds)

        @Bean
        fun attemptObservationStore(ds: DataSource): AttemptObservationStore = JdbcModelAttemptObservationStore(ds)

        @Bean
        fun governanceQueryService(
            dataSource: DataSource,
            observationStore: AttemptObservationStore,
        ): GovernanceQueryService =
            GovernanceQueryService { req ->
                val runId = req.workflowRunId ?: return@GovernanceQueryService GovernanceQueryResult.NotMaterialized
                val history = observationStore.findByWorkflowRun(runId) as? AttemptHistory.Available
                if (history == null || history.attempts.isEmpty()) {
                    return@GovernanceQueryService GovernanceQueryResult.NotMaterialized
                }
                val auditCount = countRows(dataSource, "SELECT COUNT(*) FROM audit_events").toLong().coerceAtLeast(1L)
                GovernanceQueryResult.Found(
                    buildProjectionView(req.workloadId, req.environmentId, req.deploymentId, runId, auditCount),
                )
            }

        @Bean
        fun semanticTimelineQuery(
            attemptObservationStore: AttemptObservationStore,
            governanceQueryService: GovernanceQueryService,
        ): SemanticTimelineQuery = SemanticTimelineQuery.of(attemptObservationStore, governanceQueryService)

        @Bean
        fun evidenceBackedReconstructor(semanticTimelineQuery: SemanticTimelineQuery): EvidenceBackedReconstructor =
            EvidenceBackedReconstructor(
                semanticTimelineQuery,
                HistoricalConfigurationSource {
                    HistoricalConfigurationReference.Recorded(
                        configuration =
                            WorkloadConfigurationIdentity(
                                ConfigurationId(CONFIG_ID),
                                ConfigurationVersion(CONFIG_VERSION),
                            ),
                        policyVersion = POLICY_VERSION,
                        workflowDigest = "sha256:${"b".repeat(64)}",
                    )
                },
            )
    }

    @AiService
    interface ReleaseProofTriageService {
        @Operation(model = LOCAL_MODEL)
        suspend fun triage(input: String): String
    }

    @AiService
    interface DisallowedCloudTriageService {
        @Operation(model = DISALLOWED_CLOUD_MODEL)
        suspend fun triage(input: String): String
    }

    private class CountingProvider(
        private val id: String,
        private val counter: AtomicInteger,
    ) : ModelProvider {
        override fun providerId(): String = id

        override suspend fun complete(request: ModelRequest): ModelResponse {
            counter.incrementAndGet()
            return ModelResponse(content = "triaged-locally", finishReason = FinishReason.STOP)
        }
    }
}

private fun buildProjectionView(
    workloadId: String,
    environmentId: String,
    deploymentId: String,
    runId: String,
    auditCount: Long,
): GovernanceProjectionView {
    val mustNotInfer = listOf("Do not infer runtime execution truth")
    return GovernanceProjectionView(
        identity = GovernanceProjectionIdentity(workloadId, environmentId, deploymentId, runId),
        formatVersion = "governance-read-model.v1",
        materializedAt = Instant.parse("2026-06-15T12:00:00Z"),
        provenance = GovernanceSourceProvenance(1L, auditCount, null, "rev-1", ReadConsistency.INDEPENDENT_SOURCES),
        currency = GovernanceCurrencyAssessment(SourceCurrency.CURRENT, SourceCurrency.CURRENT, "live read"),
        registration =
            GovernanceFactSummary(
                FactAuthority.AUTHORITATIVE_PERSISTED,
                FactFreshness.CURRENT_AT_VERSION,
                "Workload registration verified",
                mustNotInfer,
                true,
                observedVersion = 1L,
            ),
        declaredRunIdentity =
            GovernanceFactSummary(
                FactAuthority.PRODUCER_DECLARED,
                FactFreshness.STALE_OR_UNKNOWN,
                "Declared run identity matches",
                mustNotInfer,
                true,
            ),
        decisions =
            listOf(
                GovernanceDecisionFact(
                    kind = DecisionKind.POLICY_DECISION,
                    rawCoverage = RawStreamCoverage(VerifiedStreamRange(1L, auditCount), null),
                    recordCoverage =
                        DecisionRecordCoverage(Completeness.COMPLETE, auditCount, emptySet(), emptySet(), "rev-1"),
                    fact =
                        GovernanceFactSummary(
                            FactAuthority.POLICY_AUTHORIZATION_RECORD,
                            FactFreshness.STALE_OR_UNKNOWN,
                            "Local provider route authorized",
                            mustNotInfer,
                            true,
                        ),
                    decision = "ALLOW",
                    reasonCode = "LOCAL_TRUST_ZONE",
                    reasonExposure = ReasonCodeExposure.EXPOSED,
                    boundaryId = "local-sovereign-provider",
                    boundaryStrength = "LOCAL",
                ),
            ),
        telemetry =
            GovernanceFactSummary(
                FactAuthority.NOT_OBSERVED,
                FactFreshness.ABSENT,
                "Telemetry not queried",
                emptyList(),
                false,
            ),
    )
}
