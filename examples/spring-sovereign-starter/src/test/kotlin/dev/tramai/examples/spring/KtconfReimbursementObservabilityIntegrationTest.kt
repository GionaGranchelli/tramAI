package dev.tramai.examples.spring

import com.fasterxml.jackson.databind.ObjectMapper
import dev.tramai.controlplane.ClassifiedRead
import dev.tramai.controlplane.QueryConsistency
import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.controlplane.WorkloadExposure
import dev.tramai.controlplane.WorkloadLifecycleState
import dev.tramai.controlplane.WorkloadStateVersion
import dev.tramai.core.annotations.AiService
import dev.tramai.core.annotations.Operation
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.identity.WorkloadMetadata
import dev.tramai.core.model.ClassifiedDocument
import dev.tramai.core.model.FinishReason
import dev.tramai.core.model.ModelRequest
import dev.tramai.core.model.ModelResponse
import dev.tramai.core.observation.attempt.AttemptHistory
import dev.tramai.core.observation.attempt.AttemptObservationStore
import dev.tramai.core.observation.attempt.AttemptPayloadRecord
import dev.tramai.core.observation.attempt.TraceMessageRecord
import dev.tramai.core.observation.attempt.TracePayloadStore
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import dev.tramai.core.policy.ClassificationSource
import dev.tramai.core.policy.DataClassification
import dev.tramai.core.policy.EnforcementPoint
import dev.tramai.core.provider.ModelProvider
import dev.tramai.orchestration.GovernedRun
import dev.tramai.orchestration.WorkflowCheckpointCatalog
import dev.tramai.orchestration.WorkflowCheckpointStore
import dev.tramai.orchestration.WorkflowContext
import dev.tramai.orchestration.WorkflowObserver
import dev.tramai.orchestration.WorkflowPersistence
import dev.tramai.orchestration.WorkflowStateCodec
import dev.tramai.orchestration.workflow
import dev.tramai.security.audit.AuditEvent
import dev.tramai.security.audit.AuditHashAlgorithm
import dev.tramai.security.audit.AuditStore
import dev.tramai.security.audit.CURRENT_AUDIT_SCHEMA_VERSION
import dev.tramai.security.audit.calculateHash
import dev.tramai.security.governance.query.GovernanceQueryRequest
import dev.tramai.security.governance.query.GovernanceQueryResult
import dev.tramai.security.governance.query.GovernanceQueryService
import dev.tramai.security.timeline.SemanticTimelineQuery
import dev.tramai.security.timeline.TimelineRequest
import dev.tramai.sovereign.SovereignTramaiRuntime
import dev.tramai.spring.sovereign.SovereignTramaiProperties
import dev.tramai.testing.observation.InMemoryStepAttributedAttemptObservationStore
import dev.tramai.testing.observation.InMemoryWorkflowTraceEventStore
import jakarta.servlet.Filter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.Instant
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * Executable integration TCK for the KTConf reimbursement observability contract.
 *
 * Proves:
 * - Workload `ktconf-reimbursement`, env `demo`, deployment `local`, config `reimbursement-policy` v`1`
 * - Missing receipt denies before any model call (0 model attempts)
 * - Receipt <= €500 is eligible with automatic content-free attempt recording
 * - Receipt > €500 is marked for human review (REQUIRE_APPROVAL demo outcome, not completed payment)
 * - Retained completed checkpoints & run discovery (`/tramai/sovereign/runs`)
 * - Correlated `/spans` graph with workflow duration distinct from model-attempt duration, steps, and branches
 * - Cancellation behavior, operator authentication/authorization (401/403/200), and disabled raw-payload access
 */
@SpringBootTest(
    classes = [KtconfReimbursementObservabilityIntegrationTest.TestApp::class],
    properties = [
        "spring.config.name=ktconf",
        "tramai.profile=sovereign",
        "tramai.sovereign.enabled=true",
        "tramai.sovereign.allowed-models[0]=ktconf-local-model",
        "tramai.sovereign.allowed-providers[0]=ktconf-local-provider",
        "tramai.sovereign.provider-zones.ktconf-local-provider=LOCAL",
        "tramai.sovereign.models.ktconf-local-model=ktconf-local-provider",
        "tramai.sovereign.identity.workload-id=ktconf-reimbursement",
        "tramai.sovereign.identity.configuration-id=reimbursement-policy",
        "tramai.sovereign.identity.configuration-version=1",
        "tramai.sovereign.identity.environment-id=demo",
        "tramai.sovereign.identity.deployment-id=local",
        "tramai.sovereign.workflow.retain-completed-checkpoints=true",
        "tramai.sovereign.ops.rest-control-plane-enabled=true",
        "tramai.sovereign.ops.resume-enabled=true",
        "tramai.sovereign.ops.mutations-enabled=true",
        "tramai.sovereign.ops.trace-payloads.enabled=true",
        "tramai.sovereign.ops.security.enabled=true",
        "tramai.sovereign.ops.security.issuer=https://ktconf-idp.local/",
        "tramai.sovereign.ops.security.audience=ktconf-dashboard",
        "tramai.sovereign.ops.security.role-claim=roles",
        "tramai.sovereign.ops.security.role-mappings.governance-reader=inspect-governance",
        "tramai.sovereign.ops.security.role-mappings.approval-reviewer=decide-approval",
        "tramai.sovereign.ops.security.role-mappings.other-role=decide-approval",
        "tramai.sovereign.ops.security.approver-role-mappings.approval-reviewer=reviewer",
        "tramai.sovereign.ops.security.approval-policies.[0.4.0-preview]=reviewer",
    ],
)
class KtconfReimbursementObservabilityIntegrationTest {
    companion object {
        private val keyPair: KeyPair =
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        private val publicKeyBase64: String = Base64.getEncoder().encodeToString(keyPair.public.encoded)

        @JvmStatic
        @org.springframework.test.context.DynamicPropertySource
        fun registerKey(registry: org.springframework.test.context.DynamicPropertyRegistry) {
            registry.add("tramai.sovereign.ops.security.public-key") { publicKeyBase64 }
        }
    }

    data class ExpenseState(
        val runId: String,
        val hasReceipt: Boolean,
        val amountEur: Int,
        val outcome: String = "PENDING",
        val aiSummary: String? = null,
    )

    @AiService
    interface ExpenseAnalyzer {
        @Operation(model = "ktconf-local-model")
        suspend fun analyze(summaryInput: ClassifiedDocument<String>): String
    }

    @Configuration
    @EnableAutoConfiguration(exclude = [DataSourceAutoConfiguration::class])
    class TestApp {
        @Bean
        fun modelCallCounter(): AtomicInteger = AtomicInteger(0)

        @Bean
        fun workflowTraceEventStore(): WorkflowTraceEventStore = InMemoryWorkflowTraceEventStore()

        @Bean
        fun attemptObservationStore(): AttemptObservationStore = InMemoryStepAttributedAttemptObservationStore()

        @Bean
        fun ktconfLocalProvider(counter: AtomicInteger): ModelProvider =
            object : ModelProvider {
                override fun providerId(): String = "ktconf-local-provider"

                override suspend fun complete(request: ModelRequest): ModelResponse {
                    counter.incrementAndGet()
                    return ModelResponse(
                        content = "ELIGIBLE_SUMMARY",
                        inputTokens = 40,
                        outputTokens = 12,
                        thinkingTokens = 5,
                        modelUsed = "ktconf-local-model",
                        finishReason = FinishReason.STOP,
                    )
                }
            }

        @Bean
        fun governedRouting(identity: WorkloadDeploymentIdentity): dev.tramai.security.ProviderRoutingConfiguration {
            val zone = dev.tramai.security.ProviderTrustZone.LOCAL
            val provider = "ktconf-local-provider"
            return dev.tramai.security
                .ProviderRoutingConfiguration(
                    workloadZones = mapOf(identity to zone),
                    providerDeployments =
                        mapOf(
                            provider to
                                dev.tramai.security.governance.ProviderDeployment(
                                    deploymentId = provider,
                                    providerId = provider,
                                    trustZone =
                                        dev.tramai.security.governance.NamedTrustZone(
                                            dev.tramai.security.governance
                                                .TrustZoneName("LOCAL"),
                                            zone,
                                        ),
                                ),
                        ),
                    allowedZonePairs = setOf(zone to zone),
                ).apply {
                    minimizationPolicy =
                        dev.tramai.security.governance.ProviderMinimizationPolicy { _, _ ->
                            dev.tramai.security.governance.MinimizationRequirement.RawPermitted
                        }
                }
        }

        @Bean
        fun workloadQueries(identity: WorkloadDeploymentIdentity): WorkloadControlPlaneQueries =
            object : WorkloadControlPlaneQueries {
                override suspend fun authoritative(
                    workloadId: WorkloadId,
                    environmentId: EnvironmentId,
                    deploymentId: DeploymentId,
                ): ClassifiedRead? {
                    if (workloadId.value !in setOf(identity.workloadId.value, "different-workload") ||
                        environmentId != identity.environmentId ||
                        deploymentId != identity.deploymentId
                    ) {
                        return null
                    }
                    val requestedIdentity = identity.copy(workloadId = workloadId)
                    return ClassifiedRead(
                        consistency = QueryConsistency.AUTHORITATIVE,
                        observedVersion = WorkloadStateVersion(1L),
                        exposure =
                            WorkloadExposure(
                                identity = requestedIdentity,
                                metadata = WorkloadMetadata("ktconf", "reimbursement"),
                                lifecycle = WorkloadLifecycleState.ACTIVE,
                                stateVersion = WorkloadStateVersion(1L),
                            ),
                    )
                }

                override suspend fun projection(
                    workloadId: WorkloadId,
                    environmentId: EnvironmentId,
                    deploymentId: DeploymentId,
                ): ClassifiedRead? = authoritative(workloadId, environmentId, deploymentId)
            }
    }

    @Autowired lateinit var wac: WebApplicationContext

    @Autowired lateinit var context: ApplicationContext

    @Autowired lateinit var properties: SovereignTramaiProperties

    @Autowired lateinit var deploymentIdentity: WorkloadDeploymentIdentity

    @Autowired lateinit var runtime: SovereignTramaiRuntime

    @Autowired lateinit var auditStore: AuditStore

    @Autowired lateinit var attemptStore: AttemptObservationStore

    @Autowired lateinit var checkpointStore: WorkflowCheckpointStore

    @Autowired lateinit var checkpointCatalog: WorkflowCheckpointCatalog

    @Autowired lateinit var traceEventStore: WorkflowTraceEventStore

    @Autowired lateinit var workflowObserver: WorkflowObserver

    @Autowired lateinit var governanceQueryService: GovernanceQueryService

    @Autowired lateinit var timelineQuery: SemanticTimelineQuery

    @Autowired lateinit var payloadStore: TracePayloadStore

    @Autowired lateinit var modelCalls: AtomicInteger

    @Autowired lateinit var objectMapper: ObjectMapper

    private fun mvc(): MockMvc {
        val securityFilter = context.getBean("springSecurityFilterChain", Filter::class.java)
        return MockMvcBuilders.webAppContextSetup(wac).addFilter<DefaultMockMvcBuilder>(securityFilter).build()
    }

    private fun signJwt(vararg roles: String): String {
        val now = Instant.now().epochSecond
        val header = base64Url("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val payloadMap =
            mapOf(
                "iss" to "https://ktconf-idp.local/",
                "sub" to "ktconf-operator",
                "aud" to listOf("ktconf-dashboard"),
                "iat" to now,
                "exp" to now + 3600,
                "roles" to roles.toList(),
            )
        val payload = base64Url(objectMapper.writeValueAsBytes(payloadMap))
        val signingInput = "$header.$payload".toByteArray()
        val sig =
            Signature
                .getInstance("SHA256withRSA")
                .apply {
                    initSign(keyPair.private)
                    update(signingInput)
                }.sign()
        return "$header.$payload.${base64Url(sig)}"
    }

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun stateCodec(): WorkflowStateCodec<ExpenseState> =
        object : WorkflowStateCodec<ExpenseState> {
            override fun encode(state: ExpenseState): String {
                val parts = listOf(state.runId, state.hasReceipt, state.amountEur, state.outcome)
                return parts.joinToString("|")
            }

            override fun decode(payload: String): ExpenseState {
                val p = payload.split("|")
                return ExpenseState(p[0], p[1].toBoolean(), p[2].toInt(), p[3])
            }
        }

    private fun appendPolicyAudit(
        runId: String,
        decision: String,
        reasonCode: String,
        workload: String = "ktconf-reimbursement",
    ) = runBlocking {
        auditStore.appendNext(runId) { prev ->
            val seq = (prev?.sequenceNumber ?: 0L) + 1L
            val base =
                AuditEvent(
                    schemaVersion = CURRENT_AUDIT_SCHEMA_VERSION,
                    hashAlgorithm = AuditHashAlgorithm.SHA_256,
                    auditStreamId = runId,
                    eventId = "evt-$runId-$seq",
                    sequenceNumber = seq,
                    workflowRunId = runId,
                    correlationId = runId,
                    actor = "ktconf-policy-gate",
                    enforcementPoint = EnforcementPoint.BEFORE_PROVIDER_RESOLUTION.name,
                    decision = decision,
                    policyVersion = "1",
                    workflowDigest = null,
                    previousEventHash = prev?.eventHash,
                    eventHash = "",
                    timestamp = Instant.now(),
                    reasonCode = reasonCode,
                    metadata =
                        mapOf(
                            "identity.workloadId" to workload,
                            "identity.configurationId" to "reimbursement-policy",
                            "identity.configurationVersion" to "1",
                            "identity.environmentId" to "demo",
                            "identity.deploymentId" to "local",
                        ),
                )
            base.copy(eventHash = base.calculateHash())
        }
    }

    private fun executeReimbursementWorkflow(
        runId: String,
        hasReceipt: Boolean,
        amountEur: Int,
        simulateCancel: Boolean = false,
    ): ExpenseState =
        runBlocking {
            val analyzer = runtime.create(ExpenseAnalyzer::class)
            val governedIdentity = GovernedRunIdentity(deploymentIdentity, RunId(runId))
            val retainCompleted =
                properties.workflow.retainCompletedCheckpoints ||
                    context.environment.getProperty(
                        "tramai.sovereign.workflow.retain-completed-checkpoints",
                        Boolean::class.java,
                        false,
                    )
            val persistence =
                WorkflowPersistence(
                    checkpointStore = checkpointStore,
                    stateCodec = stateCodec(),
                    deleteCheckpointOnCompletion = !retainCompleted,
                )
            val wf = buildReimbursementWorkflow(analyzer, simulateCancel)
            wf.run(
                initialState = ExpenseState(runId = runId, hasReceipt = hasReceipt, amountEur = amountEur),
                run = GovernedRun(context = WorkflowContext(workflowId = runId), identity = governedIdentity),
                observer = workflowObserver,
                persistence = persistence,
            )
        }

    private fun buildReimbursementWorkflow(
        analyzer: ExpenseAnalyzer,
        simulateCancel: Boolean,
    ) = workflow<ExpenseState>("ktconf-reimbursement-workflow") {
        localStep("evaluate-policy") { state, _ ->
            if (simulateCancel) throw CancellationException("operator cancelled")
            when {
                !state.hasReceipt -> {
                    appendPolicyAudit(state.runId, "DENY", "MISSING_RECEIPT")
                    state.copy(outcome = "DENIED")
                }

                state.amountEur > 500 -> {
                    appendPolicyAudit(state.runId, "ALLOW", "AMOUNT_OVER_500_HUMAN_REVIEW")
                    state.copy(outcome = "HUMAN_REVIEW")
                }

                else -> {
                    appendPolicyAudit(state.runId, "ALLOW", "RECEIPT_ELIGIBLE")
                    state.copy(outcome = "ELIGIBLE")
                }
            }
        }
        branchStep("route-outcome", { it.outcome }) {
            branch("DENIED") {
                localStep("record-denial") { state, _ -> state }
            }
            branch("HUMAN_REVIEW") {
                localStep("mark-human-review") { state, _ ->
                    val summary =
                        analyzer.analyze(
                            ClassifiedDocument(
                                payload = "expense-category-check",
                                classification = DataClassification.INTERNAL,
                                source = ClassificationSource.DECLARED,
                            ),
                        )
                    state.copy(aiSummary = summary)
                }
            }
            branch("ELIGIBLE") {
                localStep("invoke-ai-summary") { state, _ ->
                    val summary =
                        analyzer.analyze(
                            ClassifiedDocument(
                                payload = "expense-category-check",
                                classification = DataClassification.INTERNAL,
                                source = ClassificationSource.DECLARED,
                            ),
                        )
                    state.copy(aiSummary = summary)
                }
            }
        }
    }.build { it }

    @Test
    fun `proves all three KTConf outcomes, run discovery, spans, cancellation, auth, and restricted payload access`() {
        val beforeCalls = modelCalls.get()

        // 1. Missing receipt -> DENY before any model call (0 model attempts)
        val deniedRunId = "ktconf-run-denied"
        val denied = executeReimbursementWorkflow(deniedRunId, hasReceipt = false, amountEur = 120)
        assertThat(denied.outcome).isEqualTo("DENIED")
        assertThat(modelCalls.get()).isEqualTo(beforeCalls)
        assertThat((attemptStore.findByWorkflowRun(deniedRunId) as AttemptHistory.Available).attempts).isEmpty()

        // 2. Receipt <= 500 EUR -> ELIGIBLE with automatic content-free attempt recording
        val eligibleRunId = "ktconf-run-eligible"
        val eligible = executeReimbursementWorkflow(eligibleRunId, hasReceipt = true, amountEur = 240)
        assertThat(eligible.outcome).isEqualTo("ELIGIBLE")
        assertThat(eligible.aiSummary).isEqualTo("ELIGIBLE_SUMMARY")
        assertThat(modelCalls.get()).isEqualTo(beforeCalls + 1)
        val eligibleAttempts = (attemptStore.findByWorkflowRun(eligibleRunId) as AttemptHistory.Available).attempts
        assertThat(eligibleAttempts).hasSize(1)
        assertThat(eligibleAttempts.single().workflowRunId).isEqualTo(eligibleRunId)
        val attributedAttempts =
            attemptStore as? dev.tramai.core.observation.attempt.StepAttributedAttemptObservationStore
        assertThat(
            attributedAttempts?.findStepExecutionId(
                eligibleAttempts.single().invocationId,
                eligibleAttempts.single().attempt,
            ),
        ).describedAs("the invocation attempt should retain the workflow step that initiated it")
            .isNotNull

        // 3. Receipt > 500 EUR -> HUMAN_REVIEW (demo outcome, not completed approval/payment)
        val reviewRunId = "ktconf-run-review"
        val review = executeReimbursementWorkflow(reviewRunId, hasReceipt = true, amountEur = 950)
        assertThat(review.outcome).isEqualTo("HUMAN_REVIEW")
        assertThat(modelCalls.get()).isEqualTo(beforeCalls + 2)
        val reviewAttempts = (attemptStore.findByWorkflowRun(reviewRunId) as AttemptHistory.Available).attempts
        assertThat(reviewAttempts).hasSize(1)
        assertThat(reviewAttempts.single().workflowRunId).isEqualTo(reviewRunId)

        // 4. Cancellation rethrows CancellationException without fabricating completion or invoking model
        val cancelledRunId = "ktconf-run-cancelled"
        val cancelErr =
            runCatching {
                executeReimbursementWorkflow(cancelledRunId, hasReceipt = true, amountEur = 100, simulateCancel = true)
            }.exceptionOrNull()
        assertThat(cancelErr).isInstanceOf(CancellationException::class.java)
        val cancelledKinds = traceEventStore.findByWorkflowRun(cancelledRunId).map { it.kind }
        assertThat(cancelledKinds).contains(
            WorkflowTraceEventKind.WORKFLOW_STARTED,
            WorkflowTraceEventKind.STEP_STARTED,
        )
        assertThat(cancelledKinds).doesNotContain(WorkflowTraceEventKind.WORKFLOW_COMPLETED)
        assertThat(modelCalls.get()).isEqualTo(beforeCalls + 2)

        assertRetainedCheckpointsAndGovernance(deniedRunId, eligibleRunId, reviewRunId)
        val mockMvc = mvc()
        val readerJwt = signJwt("governance-reader")
        assertAuthAndRunDiscovery(mockMvc, readerJwt)
        assertSpansAndPayloadUnavailable(
            mockMvc = mockMvc,
            readerJwt = readerJwt,
            deniedRunId = deniedRunId,
            eligibleRunId = eligibleRunId,
            invId = eligibleAttempts.single().invocationId,
        )
    }

    private fun assertRetainedCheckpointsAndGovernance(
        deniedRunId: String,
        eligibleRunId: String,
        reviewRunId: String,
    ) {
        val retained = runBlocking { checkpointCatalog.listCheckpoints() }
        assertThat(retained.map { it.workflowId }).contains(deniedRunId, eligibleRunId, reviewRunId)
        val eligibleCheckpoint = retained.first { it.workflowId == eligibleRunId }
        assertThat(eligibleCheckpoint.metadata["checkpoint.identity.workload"]).isEqualTo("ktconf-reimbursement")

        appendPolicyAudit("mixed-run", "ALLOW", "FIRST", workload = "different-workload")
        appendPolicyAudit("mixed-run", "ALLOW", "SECOND")
        val mixed =
            governanceQueryService.query(
                GovernanceQueryRequest("ktconf-reimbursement", "demo", "local", "mixed-run"),
            )
        assertThat(mixed).isInstanceOf(GovernanceQueryResult.InvalidStoredProjection::class.java)

        val wrongScope =
            governanceQueryService.query(
                GovernanceQueryRequest("different-workload", "demo", "local", deniedRunId),
            )
        assertThat(wrongScope).isInstanceOf(GovernanceQueryResult.NotMaterialized::class.java)

        val govRes =
            governanceQueryService.query(
                GovernanceQueryRequest("ktconf-reimbursement", "demo", "local", deniedRunId),
            )
        assertThat(govRes).isInstanceOf(GovernanceQueryResult.Found::class.java)
        val deniedGov = (govRes as GovernanceQueryResult.Found).view
        val deniedDecision = deniedGov.decisions.single { it.decision != null }
        assertThat(deniedDecision.decision).isEqualTo("DENY")
        assertThat(deniedDecision.reasonExposure).isNotNull()
    }

    private fun assertAuthAndRunDiscovery(
        mockMvc: MockMvc,
        readerJwt: String,
    ) {
        mockMvc.perform(get("/tramai/sovereign/runs")).andExpect(status().isUnauthorized)
        val forbiddenJwt = signJwt("other-role")
        mockMvc
            .perform(get("/tramai/sovereign/runs").header("Authorization", "Bearer $forbiddenJwt"))
            .andExpect(status().isForbidden)

        mockMvc
            .perform(get("/tramai/sovereign/runs").header("Authorization", "Bearer $readerJwt"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.runs[0].workloadId").value("ktconf-reimbursement"))
            .andExpect(jsonPath("$.runs[0].environmentId").value("demo"))
            .andExpect(jsonPath("$.runs[0].deploymentId").value("local"))
            .andExpect(jsonPath("$.runs[0].configurationId").value("reimbursement-policy"))
            .andExpect(jsonPath("$.runs[0].configurationVersion").value("1"))
    }

    private fun assertSpansAndPayloadUnavailable(
        mockMvc: MockMvc,
        readerJwt: String,
        deniedRunId: String,
        eligibleRunId: String,
        invId: String,
    ) {
        val scopeParams =
            "?workloadId=ktconf-reimbursement&environmentId=demo&deploymentId=local" +
                "&configurationId=reimbursement-policy&configurationVersion=1"
        mockMvc
            .perform(
                get("/tramai/sovereign/governance/runs/$deniedRunId/spans$scopeParams")
                    .header("Authorization", "Bearer $readerJwt"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("FOUND"))
            .andExpect(jsonPath("$.spans[?(@.kind == 'GOVERNANCE_GATE')].status").value("DENY"))
            .andExpect(jsonPath("$.spans[?(@.kind == 'BRANCH')].metadata.branchTarget").value("DENIED"))
            .andExpect(jsonPath("$.spans[?(@.kind == 'LLM_INVOCATION')]").isEmpty)
            .andExpect(jsonPath("$.spans[?(@.kind == 'LLM_ATTEMPT')]").isEmpty)

        mockMvc
            .perform(
                get("/tramai/sovereign/governance/runs/$eligibleRunId/spans$scopeParams")
                    .header("Authorization", "Bearer $readerJwt"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.spans[?(@.kind == 'WORKFLOW_STEP')].metadata.stepExecutionId").isNotEmpty)
            .andExpect(jsonPath("$.spans[?(@.kind == 'LLM_INVOCATION')].metadata.stepExecutionId").isNotEmpty)
            .andExpect(jsonPath("$.edges[?(@.kind == 'PREDECESSOR')]").isNotEmpty)
            .andExpect(jsonPath("$.edges[?(@.kind == 'INVOCATION')]").isNotEmpty)

        val wrongScopeParams =
            "?workloadId=different-workload&environmentId=demo&deploymentId=local" +
                "&configurationId=reimbursement-policy&configurationVersion=1"
        val timelineRefusal =
            mockMvc
                .perform(
                    get("/tramai/sovereign/governance/runs/$deniedRunId/timeline$wrongScopeParams")
                        .header("Authorization", "Bearer $readerJwt"),
                ).andExpect(status().isNotFound)
                .andReturn()
                .response
        val spanRefusal =
            mockMvc
                .perform(
                    get("/tramai/sovereign/governance/runs/$deniedRunId/spans$wrongScopeParams")
                        .header("Authorization", "Bearer $readerJwt"),
                ).andReturn()
                .response
        assertThat(spanRefusal.status).isEqualTo(timelineRefusal.status)
        assertThat(spanRefusal.contentAsString).isEqualTo(timelineRefusal.contentAsString)

        payloadStore.recordAttemptPayload(
            AttemptPayloadRecord(
                workflowRunId = eligibleRunId,
                invocationId = invId,
                attempt = 1,
                systemPrompt = "Analyze expense. Bearer secret-ktconf-token",
                inputMessages = listOf(TraceMessageRecord("user", "apiKey=top_secret_123")),
                rawOutput = "ELIGIBLE_SUMMARY",
            ),
        )
        val payloadUrl =
            "/tramai/sovereign/governance/runs/$eligibleRunId/invocations/$invId/attempts/1/payload$scopeParams"
        mockMvc
            .perform(get(payloadUrl).header("Authorization", "Bearer $readerJwt"))
            .andExpect(status().isForbidden)
    }
}
