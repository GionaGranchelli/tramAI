package dev.tramai.examples.springaiboundary

import dev.tramai.core.approval.ApprovalChallenge
import dev.tramai.core.approval.ApprovalContinuation
import dev.tramai.core.approval.ApprovalContinuationStatus
import dev.tramai.core.approval.ApprovalContinuationStore
import dev.tramai.core.approval.ApprovalGateCoordinator
import dev.tramai.core.approval.ApprovalTransition
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.policy.ApprovalMode
import dev.tramai.core.policy.ApprovalRequirement
import dev.tramai.core.policy.AuditDetail
import dev.tramai.core.policy.ManagedNetworkEgress
import dev.tramai.core.policy.PolicyDecision
import dev.tramai.core.policy.PolicyEngine
import dev.tramai.core.policy.RiskLevel
import dev.tramai.core.policy.ToolSecurityMetadata
import dev.tramai.security.DefaultPolicyEngine
import dev.tramai.security.PolicyConfiguration
import dev.tramai.security.approval.DefaultApprovalGateCoordinator
import dev.tramai.security.approval.InMemoryApprovalContinuationStore
import dev.tramai.security.approval.InMemoryApprovalStore
import dev.tramai.security.approval.SecureRandomApprovalTokenGenerator
import dev.tramai.security.approval.Sha256ApprovalTokenDigester
import dev.tramai.security.approval.UuidApprovalIdGenerator
import dev.tramai.security.audit.AuditEngine
import dev.tramai.security.audit.AuditEvent
import dev.tramai.security.audit.AuditStore
import dev.tramai.security.audit.InMemoryAuditStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.ai.chat.model.ToolContext
import org.springframework.ai.tool.ToolCallback
import org.springframework.ai.tool.definition.ToolDefinition
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * XR1-0001 Continuation Hardening Proofs (F2–F4):
 * unbound ToolContext rejection, correlation continuity, resume-policy denial, and
 * post-effect completion/audit failure qualification.
 */
class ApprovalContinuationHardeningTest {
    private val toolName = SideEffectfulToolCallback.TOOL_NAME
    private val permission = "ledger.append"
    private val policyVersion = "policy-xr1-cont-v1"
    private val runId = "run-xr1-hardening-1"
    private val correlationId = "corr-xr1-hardening-1"

    @Test
    fun `F2 A4 non-empty ToolContext on initial call fails closed before delegating or creating approval`() {
        val harness = Harness()
        val observedContexts = mutableListOf<Map<String, Any>?>()
        val contextSensitiveTool =
            object : ToolCallback {
                override fun getToolDefinition(): ToolDefinition = harness.tool.toolDefinition

                override fun call(toolInput: String): String {
                    observedContexts += null
                    return harness.tool.call(toolInput)
                }

                override fun call(
                    toolInput: String,
                    toolContext: ToolContext?,
                ): String {
                    observedContexts += toolContext?.context
                    return harness.tool.call(toolInput)
                }
            }

        val boundary = harness.boundaryWithCallback(contextSensitiveTool)
        val result = boundary.call("""{"value":"ctx-attack"}""", ToolContext(mapOf("tenant" to "attacker")))

        assertTrue(result.contains("\"governanceOutcome\":\"REFUSED_DENY\""), "result: $result")
        assertTrue(result.contains("\"reasonCode\":\"unsupported-tool-context\""), "result: $result")
        assertTrue(result.contains("\"executed\":false"), "result: $result")
        assertTrue(observedContexts.isEmpty(), "delegate must not be invoked")
        assertTrue(harness.tool.invocations().isEmpty())
        assertTrue(harness.allChallenges().isEmpty(), "no approval challenge may be created")
    }

    @Test
    fun `F2 A4 ToolContext on continuation fails closed and cannot substitute context for approved effect`() {
        val harness = Harness()
        val observedContexts = mutableListOf<Map<String, Any>?>()
        val contextSensitiveTool =
            object : ToolCallback {
                override fun getToolDefinition(): ToolDefinition = harness.tool.toolDefinition

                override fun call(toolInput: String): String {
                    observedContexts += null
                    return harness.tool.call(toolInput)
                }

                override fun call(
                    toolInput: String,
                    toolContext: ToolContext?,
                ): String {
                    observedContexts += toolContext?.context
                    return harness.tool.call(toolInput)
                }
            }

        val boundary = harness.boundaryWithCallback(contextSensitiveTool)
        boundary.call("""{"value":"unbound-effect"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val rejected =
            boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                    toolContext = ToolContext(mapOf("tenant" to "attacker")),
                ),
            )
        assertFalse(rejected.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, rejected.outcome)
        assertEquals("unsupported-tool-context", rejected.reasonCode)
        assertTrue(observedContexts.isEmpty())

        val accepted =
            boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        assertTrue(accepted.executed)
        assertEquals(listOf<Map<String, Any>?>(null), observedContexts)
        assertEquals(listOf("""{"value":"unbound-effect"}"""), harness.tool.invocations())
    }

    @Test
    fun `F3 A6 mismatched correlationId on continuation is rejected without consuming approval`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"corr-check"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val mismatchedBoundary =
            harness.boundaryWithContext(context(runId = runId, correlationId = "corr-different"))
        val outcome =
            mismatchedBoundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("approval-binding-mismatch", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    @Test
    fun `F3 A8 multiple suspended approvals in same run maintain unique decision-to-approval-to-execution linkage`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"first"}""")
        val challenge1 = harness.lastChallenge()
        harness.boundary.call("""{"value":"second"}""")
        val challenge2 = harness.lastChallenge()
        assertNotEquals(challenge1.approvalId, challenge2.approvalId)

        harness.approve(challenge1.approvalId)
        val outcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge1.approvalId,
                    presentedToken = challenge1.token,
                    resumedBy = "operator-1",
                ),
            )
        assertTrue(outcome.executed)

        val stream = runBlocking { harness.auditStore.readStream(runId) }
        val decisions =
            stream.filter { it.enforcementPoint == "BEFORE_TOOL_EXECUTION" && it.decision == "REQUIRE_APPROVAL" }
        val suspended = stream.filter { it.enforcementPoint == "APPROVAL_SUSPENDED" }
        assertEquals(2, decisions.size)
        assertEquals(2, suspended.size)
        assertEquals(
            setOf(challenge1.approvalId, challenge2.approvalId),
            suspended.map { it.metadata["approvalId"] }.toSet(),
        )
        val decisionDigests = decisions.map { it.metadata["toolCallIdDigest"] }
        val suspendedDigests = suspended.map { it.metadata["toolCallIdDigest"] }
        assertTrue(decisionDigests.all { !it.isNullOrBlank() })
        assertEquals(2, decisionDigests.toSet().size)
        assertEquals(decisionDigests.toSet(), suspendedDigests.toSet())
        assertTrue(suspended.all { it.correlationId == correlationId })

        val resumed = stream.single { it.enforcementPoint == "APPROVAL_RESUMED" }
        val completed = stream.single { it.enforcementPoint == "APPROVAL_COMPLETED" }
        assertEquals(challenge1.approvalId, resumed.metadata["approvalId"])
        assertEquals(challenge1.approvalId, completed.metadata["approvalId"])
    }

    @Test
    fun `F3 A8 two concurrent suspensions on same run maintain distinct toolCallIdDigest linkage`() {
        val harness = Harness()
        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        try {
            val futures =
                listOf("concurrent-a", "concurrent-b").map { payload ->
                    executor.submit(
                        Callable {
                            ready.countDown()
                            assertTrue(start.await(5, TimeUnit.SECONDS))
                            harness.boundary.call("""{"value":"$payload"}""")
                        },
                    )
                }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            val payloads = futures.map { it.get(10, TimeUnit.SECONDS) }
            assertTrue(payloads.all { it.contains("\"governanceOutcome\":\"SUSPENDED_REQUIRE_APPROVAL\"") })
        } finally {
            executor.shutdownNow()
        }

        val challenges = harness.allChallenges()
        assertEquals(2, challenges.size)
        assertEquals(2, challenges.map { it.approvalId }.toSet().size)

        val stream = runBlocking { harness.auditStore.readStream(runId) }
        val decisions =
            stream.filter { it.enforcementPoint == "BEFORE_TOOL_EXECUTION" && it.decision == "REQUIRE_APPROVAL" }
        val suspended = stream.filter { it.enforcementPoint == "APPROVAL_SUSPENDED" }
        assertEquals(2, decisions.size)
        assertEquals(2, suspended.size)

        val decisionDigests = decisions.mapNotNull { it.metadata["toolCallIdDigest"] }.toSet()
        val suspendedByDigest = suspended.associateBy { it.metadata["toolCallIdDigest"] }
        assertEquals(2, decisionDigests.size)
        assertEquals(decisionDigests, suspendedByDigest.keys)
        assertEquals(
            challenges.map { it.approvalId }.toSet(),
            suspended.mapNotNull { it.metadata["approvalId"] }.toSet(),
        )

        challenges.forEach { challenge ->
            harness.approve(challenge.approvalId)
            val outcome =
                harness.boundary.continueAfterApproval(
                    ContinuationCommand(
                        approvalId = challenge.approvalId,
                        presentedToken = challenge.token,
                        resumedBy = "operator-1",
                    ),
                )
            assertTrue(outcome.executed)
        }
        assertEquals(2, harness.tool.invocations().size)
    }

    @Test
    fun `F3 A8 two coordinator instances on same runId generate distinct toolCallIds and correlate`() {
        val harness = Harness()
        val secondBoundary = harness.boundaryWithContext(context(runId = runId))

        val firstResult = harness.boundary.call("""{"value":"coord-1"}""")
        val secondResult = secondBoundary.call("""{"value":"coord-2"}""")
        assertTrue(firstResult.contains("\"governanceOutcome\":\"SUSPENDED_REQUIRE_APPROVAL\""))
        assertTrue(secondResult.contains("\"governanceOutcome\":\"SUSPENDED_REQUIRE_APPROVAL\""))

        val challenges = harness.allChallenges()
        assertEquals(2, challenges.size)
        val firstChallenge = challenges[0]
        val secondChallenge = challenges[1]
        assertNotEquals(firstChallenge.approvalId, secondChallenge.approvalId)

        val firstContinuation = runBlocking { harness.approvalContinuationStore.get(firstChallenge.approvalId) }
        val secondContinuation = runBlocking { harness.approvalContinuationStore.get(secondChallenge.approvalId) }
        assertNotNull(firstContinuation)
        assertNotNull(secondContinuation)
        assertNotEquals(
            firstContinuation.toolCallId,
            secondContinuation.toolCallId,
            "two coordinator instances sharing a runId must not collide on toolCallId",
        )

        val stream = runBlocking { harness.auditStore.readStream(runId) }
        val decisions =
            stream.filter { it.enforcementPoint == "BEFORE_TOOL_EXECUTION" && it.decision == "REQUIRE_APPROVAL" }
        val suspended = stream.filter { it.enforcementPoint == "APPROVAL_SUSPENDED" }
        assertEquals(2, decisions.size)
        assertEquals(2, suspended.size)

        val decisionDigests = decisions.mapNotNull { it.metadata["toolCallIdDigest"] }.toSet()
        val suspendedByDigest = suspended.associateBy { it.metadata["toolCallIdDigest"] }
        assertEquals(2, decisionDigests.size)
        assertEquals(decisionDigests, suspendedByDigest.keys)
        assertEquals(
            setOf(firstChallenge.approvalId, secondChallenge.approvalId),
            suspendedByDigest.values.mapNotNull { it.metadata["approvalId"] }.toSet(),
        )
    }

    @Test
    fun `F4 A3 explicit PolicyEngine Deny on continuation prevents execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"deny-on-resume"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val denyingEngine =
            PolicyEngine { PolicyDecision.Deny(reasonCode = "revoked-by-policy", reason = "policy changed") }
        val outcome =
            harness.boundaryWithEngine(denyingEngine).continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("revoked-by-policy", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    @Test
    fun `F4 A3 PolicyEngine RequireApproval on continuation prevents nested-approval execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"nested-approval-on-resume"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val requireApprovalEngine =
            PolicyEngine {
                PolicyDecision.RequireApproval(
                    ApprovalRequirement(
                        toolName = toolName,
                        argumentsDigest = "sha256:0000",
                        reason = "re-approve",
                        timeoutMillis = 60_000L,
                    ),
                )
            }
        val outcome =
            harness.boundaryWithEngine(requireApprovalEngine).continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("nested-approval-not-supported", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    @Test
    fun `F4 A7 completion store failure after delegate execution records uncertain outcome and blocks retry`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"complete-fail"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val delegateStore = harness.approvalContinuationStore
        val failingCompleteStore =
            object : ApprovalContinuationStore by delegateStore {
                override suspend fun complete(
                    approvalId: String,
                    expectedVersion: Long,
                    completedBy: String,
                ): ApprovalContinuation = error("completion store down")
            }

        assertThrows<IllegalStateException> {
            harness.boundaryWithContinuationStore(failingCompleteStore).continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        }

        assertEquals(listOf("""{"value":"complete-fail"}"""), harness.tool.invocations())
        val stream = runBlocking { harness.auditStore.readStream(runId) }
        assertTrue(stream.none { it.enforcementPoint == "APPROVAL_COMPLETED" })
        val uncertain = stream.single { it.enforcementPoint == "APPROVAL_UNCERTAIN_OUTCOME" }
        assertEquals("CANCELLED_UNCERTAIN", uncertain.decision)
        assertEquals("continuation-completion-failed", uncertain.reasonCode)

        val stored = runBlocking { harness.approvalContinuationStore.get(challenge.approvalId) }
        assertEquals(ApprovalContinuationStatus.CLAIMED, stored?.status)

        val retryOutcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        assertFalse(retryOutcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, retryOutcome.outcome)
        assertEquals("approval-already-consumed", retryOutcome.reasonCode)
        assertEquals(1, harness.tool.invocations().size)
    }

    @Test
    fun `F4 A7 completion audit failure after delegate execution blocks retry without masquerading as refusal`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"audit-complete-fail"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val auditStore = harness.auditStore
        val failingCompletionAuditStore =
            object : AuditStore {
                override suspend fun appendNext(
                    auditStreamId: String,
                    eventFactory: (AuditEvent?) -> AuditEvent,
                ): AuditEvent {
                    val event = eventFactory(auditStore.latestEvent(auditStreamId))
                    if (event.enforcementPoint == "APPROVAL_COMPLETED") {
                        error("completion audit down")
                    }
                    return auditStore.appendNext(auditStreamId) { eventFactory(it) }
                }

                override suspend fun readStream(auditStreamId: String): List<AuditEvent> {
                    val events = auditStore.readStream(auditStreamId)
                    return events
                }

                override suspend fun latestEvent(auditStreamId: String): AuditEvent? {
                    val latest = auditStore.latestEvent(auditStreamId)
                    return latest
                }
            }

        assertThrows<IllegalStateException> {
            harness.boundaryWithAuditEngine(AuditEngine(failingCompletionAuditStore)).continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        }

        assertEquals(listOf("""{"value":"audit-complete-fail"}"""), harness.tool.invocations())
        val stored = runBlocking { harness.approvalContinuationStore.get(challenge.approvalId) }
        assertEquals(ApprovalContinuationStatus.COMPLETED, stored?.status)

        val retryOutcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        assertFalse(retryOutcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, retryOutcome.outcome)
        assertEquals("approval-already-consumed", retryOutcome.reasonCode)
        assertEquals(1, harness.tool.invocations().size)
    }

    private inner class Harness {
        val clock: Clock = Clock.fixed(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC)
        val tool = SideEffectfulToolCallback()
        val context = context(runId = runId)
        val auditStore = InMemoryAuditStore()
        val auditEngine = AuditEngine(auditStore)
        val approvalStore = InMemoryApprovalStore(clock = clock)
        val approvalContinuationStore = InMemoryApprovalContinuationStore(clock = clock)
        val approvalGateCoordinator: ApprovalGateCoordinator =
            DefaultApprovalGateCoordinator(
                store = approvalStore,
                approvalIdGenerator = UuidApprovalIdGenerator(),
                approvalTokenGenerator = SecureRandomApprovalTokenGenerator(),
                approvalTokenDigester = Sha256ApprovalTokenDigester(),
                clock = clock,
            )
        val engine: PolicyEngine =
            DefaultPolicyEngine(
                PolicyConfiguration(
                    allowedTools = setOf(toolName),
                    allowedPermissions = setOf(permission),
                    requireApprovalForRiskLevel = setOf(RiskLevel.HIGH),
                    allowWorkflowResume = true,
                ),
            )
        private val challenges = CopyOnWriteArrayList<ApprovalChallenge>()

        val boundary: GovernedContinuableToolCallback =
            GovernedContinuableToolCallback(
                delegate = tool,
                engine = engine,
                auditEngine = auditEngine,
                approvalGateCoordinator = approvalGateCoordinator,
                approvalContinuationStore = approvalContinuationStore,
                context = context,
                clock = clock,
                onApprovalChallenge = { challenges += it },
            )

        fun lastChallenge(): ApprovalChallenge = challenges.last()

        fun allChallenges(): List<ApprovalChallenge> = challenges.toList()

        fun approve(approvalId: String) {
            runBlocking {
                approvalStore.transition(
                    approvalId = approvalId,
                    expectedVersion = 0L,
                    transition = ApprovalTransition.Approve(decidedBy = "approver-1", comment = "approved"),
                )
            }
        }

        fun boundaryWithContext(otherContext: BoundaryContext): GovernedContinuableToolCallback =
            GovernedContinuableToolCallback(
                delegate = tool,
                engine = engine,
                auditEngine = auditEngine,
                approvalGateCoordinator = approvalGateCoordinator,
                approvalContinuationStore = approvalContinuationStore,
                context = otherContext,
                clock = clock,
                onApprovalChallenge = { challenges += it },
            )

        fun boundaryWithCallback(otherTool: ToolCallback): GovernedContinuableToolCallback =
            GovernedContinuableToolCallback(
                delegate = otherTool,
                engine = engine,
                auditEngine = auditEngine,
                approvalGateCoordinator = approvalGateCoordinator,
                approvalContinuationStore = approvalContinuationStore,
                context = context,
                clock = clock,
                onApprovalChallenge = { challenges += it },
            )

        fun boundaryWithEngine(otherEngine: PolicyEngine): GovernedContinuableToolCallback =
            GovernedContinuableToolCallback(
                delegate = tool,
                engine = otherEngine,
                auditEngine = auditEngine,
                approvalGateCoordinator = approvalGateCoordinator,
                approvalContinuationStore = approvalContinuationStore,
                context = context,
                clock = clock,
            )

        fun boundaryWithContinuationStore(otherStore: ApprovalContinuationStore): GovernedContinuableToolCallback =
            GovernedContinuableToolCallback(
                delegate = tool,
                engine = engine,
                auditEngine = auditEngine,
                approvalGateCoordinator = approvalGateCoordinator,
                approvalContinuationStore = otherStore,
                context = context,
                clock = clock,
            )

        fun boundaryWithAuditEngine(otherAuditEngine: AuditEngine): GovernedContinuableToolCallback =
            GovernedContinuableToolCallback(
                delegate = tool,
                engine = engine,
                auditEngine = otherAuditEngine,
                approvalGateCoordinator = approvalGateCoordinator,
                approvalContinuationStore = approvalContinuationStore,
                context = context,
                clock = clock,
            )
    }

    private fun context(
        runId: String,
        correlationId: String = this.correlationId,
    ): BoundaryContext =
        BoundaryContext(
            identity =
                GovernedRunIdentity(
                    deployment =
                        WorkloadDeploymentIdentity(
                            workloadId = WorkloadId("workload-xr1-cont"),
                            configuration =
                                WorkloadConfigurationIdentity(
                                    id = ConfigurationId("config-xr1-cont"),
                                    version = ConfigurationVersion("v1"),
                                ),
                            environmentId = EnvironmentId("environment-local"),
                            deploymentId = DeploymentId("deployment-xr1-cont-1"),
                        ),
                    runId = RunId(runId),
                ),
            security =
                ToolSecurityMetadata(
                    permission = permission,
                    risk = RiskLevel.HIGH,
                    approval = ApprovalMode.AUTO,
                    managedNetworkEgress = ManagedNetworkEgress.ALLOW,
                    audit = AuditDetail.DECISION_ONLY,
                ),
            policyVersion = policyVersion,
            actorId = "spring-ai-workload",
            correlationId = correlationId,
        )
}
