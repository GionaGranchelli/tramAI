package dev.tramai.examples.springaiboundary

import dev.tramai.core.approval.ApprovalChallenge
import dev.tramai.core.approval.ApprovalContinuation
import dev.tramai.core.approval.ApprovalContinuationStatus
import dev.tramai.core.approval.ApprovalContinuationStore
import dev.tramai.core.approval.ApprovalGateCoordinator
import dev.tramai.core.approval.ApprovalStatus
import dev.tramai.core.approval.ApprovalToken
import dev.tramai.core.approval.ApprovalTransition
import dev.tramai.core.approval.ApprovalValidation
import dev.tramai.core.approval.AuthorizeResumeCommand
import dev.tramai.core.approval.ClaimedApprovalContinuation
import dev.tramai.core.approval.CreateApprovalCommand
import dev.tramai.core.approval.SensitiveToolArguments
import dev.tramai.core.approval.ValidateResumeCommand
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
import dev.tramai.core.policy.AuditDetail
import dev.tramai.core.policy.ManagedNetworkEgress
import dev.tramai.core.policy.PolicyContext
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
import dev.tramai.security.audit.AuditEmission
import dev.tramai.security.audit.AuditEngine
import dev.tramai.security.audit.AuditEvent
import dev.tramai.security.audit.AuditStore
import dev.tramai.security.audit.InMemoryAuditStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.ai.chat.messages.ToolResponseMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.model.tool.ToolCallingChatOptions
import org.springframework.ai.model.tool.ToolCallingManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * XR1-0001 Continuation Proof (Option A) — Acceptance Criteria A1–A9.
 *
 * Proves that a Spring AI tool boundary requiring human approval suspends before any side effect,
 * binds the approval to workload/configuration/run/action/arguments via TramAI's existing
 * [ApprovalGateCoordinator] and [ApprovalContinuationStore], and executes the protected action at
 * most once after authoritative approval.
 */
class ApprovalContinuationBoundaryTest {
    private val toolName = SideEffectfulToolCallback.TOOL_NAME
    private val permission = "ledger.append"
    private val policyVersion = "policy-xr1-cont-v1"
    private val runId = "run-xr1-cont-1"
    private val correlationId = "corr-xr1-cont-1"

    // ── A1: No protected action executes before approval ────────────────────

    @Test
    fun `A1 no protected action executes before approval and suspension omits raw token`() {
        val harness = Harness()
        val result = harness.boundary.call("""{"value":"pending-effect"}""")

        assertTrue(harness.tool.invocations().isEmpty(), "tool must not execute before approval")
        assertTrue(result.contains("\"governanceOutcome\":\"SUSPENDED_REQUIRE_APPROVAL\""), "result: $result")
        assertTrue(result.contains("\"executed\":false"), "suspension must report executed=false")
        val challenge = harness.lastChallenge()
        assertFalse(result.contains(challenge.token.reveal()), "raw approval token must not enter tool result")

        val storedApproval = runBlocking { harness.approvalStore.get(challenge.approvalId) }
        assertEquals(ApprovalStatus.PENDING, storedApproval?.status)
    }

    @Test
    fun `A1 continuing while approval is still PENDING fails closed without execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"still-pending"}""")
        val challenge = harness.lastChallenge()

        val outcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                    expectedApprovalVersion = 0L,
                ),
            )

        assertFalse(outcome.executed, "PENDING approval must not authorize execution")
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("approval-not-authorized", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    // ── A2: Valid authoritative approval permits intended continuation ───────

    @Test
    fun `A2 valid authoritative approval permits intended continuation through Spring AI dispatch`() {
        val harness = Harness()
        val options =
            ToolCallingChatOptions
                .builder()
                .toolCallbacks(harness.boundary)
                .internalToolExecutionEnabled(true)
                .build()
        val prompt = Prompt(UserMessage("append a record requiring approval"), options)
        val model = StubToolRequestingChatModel(toolName, """{"value":"approved-via-dispatch"}""")

        // Phase 1: Spring AI dispatches the tool call -> suspended before side effect
        val response = model.call(prompt)
        val execution = ToolCallingManager.builder().build().executeToolCalls(prompt, response)
        val toolResponses =
            execution
                .conversationHistory()
                .filterIsInstance<ToolResponseMessage>()
                .flatMap { it.responses }

        assertTrue(harness.tool.invocations().isEmpty(), "framework dispatch must not execute before approval")
        assertTrue(
            toolResponses.any { it.responseData().contains("\"governanceOutcome\":\"SUSPENDED_REQUIRE_APPROVAL\"") },
            "Spring AI conversation history records the governed suspension",
        )

        // Phase 2: Authoritative human approval in TramAI ApprovalStore
        val challenge = harness.lastChallenge()
        runBlocking {
            harness.approvalStore.transition(
                approvalId = challenge.approvalId,
                expectedVersion = 0L,
                transition = ApprovalTransition.Approve(decidedBy = "approver-1", comment = "approved"),
            )
        }

        // Phase 3: Governed continuation executes the bound arguments exactly once
        val outcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertTrue(outcome.executed, "approved continuation must execute: $outcome")
        assertEquals(BoundaryOutcome.EXECUTED, outcome.outcome)
        assertEquals(listOf("""{"value":"approved-via-dispatch"}"""), harness.tool.invocations())
        assertNotNull(outcome.toolResult)
        assertTrue(outcome.toolResult.contains("\"applied\":true"))
    }

    // ── A3: Rejected, expired, or revoked approval prevents execution ───────

    @Test
    fun `A3 rejected approval prevents execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"rejected-effect"}""")
        val challenge = harness.lastChallenge()

        runBlocking {
            harness.approvalStore.transition(
                approvalId = challenge.approvalId,
                expectedVersion = 0L,
                transition = ApprovalTransition.Deny(decidedBy = "approver-1", comment = "rejected"),
            )
        }

        val outcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("approval-not-authorized", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    @Test
    fun `A3 expired approval prevents execution`() {
        val clock = MutableClock(Instant.parse("2026-12-08T10:00:00Z"))
        val harness = Harness(clock = clock)
        harness.boundary.call("""{"value":"expiring-effect"}""")
        val challenge = harness.lastChallenge()

        runBlocking {
            harness.approvalStore.transition(
                approvalId = challenge.approvalId,
                expectedVersion = 0L,
                transition = ApprovalTransition.Approve(decidedBy = "approver-1", comment = "approved-before-expiry"),
            )
        }
        clock.advance(Duration.ofMinutes(10))

        val outcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("approval-expired", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    @Test
    fun `A3 revoked approval prevents execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"revoked-effect"}""")
        val challenge = harness.lastChallenge()

        runBlocking {
            harness.approvalGateCoordinator.cancelApproval(
                approvalId = challenge.approvalId,
                expectedVersion = 0L,
                reason = "revoked-by-operator",
            )
        }

        val outcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("approval-not-authorized", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    // ── A4: Approval for different workload, run, or action cannot authorize ─

    @Test
    fun `A4 approval for a different workload or configuration cannot authorize execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"workload-a"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val otherWorkloadBoundary =
            harness.boundaryWithContext(
                context(
                    runId = runId,
                    workloadId = "workload-other",
                    configurationVersion = "v2",
                ),
            )
        val outcome =
            otherWorkloadBoundary.continueAfterApproval(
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
    fun `A4 approval for a different run cannot authorize execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"run-a"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val otherRunBoundary = harness.boundaryWithContext(context(runId = "run-other"))
        val outcome =
            otherRunBoundary.continueAfterApproval(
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
    fun `A4 approval for a different action cannot authorize execution`() {
        val harness =
            Harness(
                policy =
                    PolicyConfiguration(
                        allowedTools = setOf(toolName, "other_tool"),
                        allowedPermissions = setOf(permission),
                        requireApprovalForRiskLevel = setOf(RiskLevel.HIGH),
                        allowWorkflowResume = true,
                    ),
            )
        harness.boundary.call("""{"value":"action-a"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val otherTool = SideEffectfulToolCallback(name = "other_tool")
        val otherToolBoundary = harness.boundaryWithTool(otherTool)
        val outcome =
            otherToolBoundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("approval-binding-mismatch", outcome.reasonCode)
        assertTrue(otherTool.invocations().isEmpty())
        assertTrue(harness.tool.invocations().isEmpty())
    }

    @Test
    fun `A4 wrong approval token cannot authorize execution`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"wrong-token"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val outcome =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = ApprovalToken.parsePresented("forged-token-00000000000000000000"),
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, outcome.outcome)
        assertEquals("approval-token-rejected", outcome.reasonCode)
        assertTrue(harness.tool.invocations().isEmpty())
    }

    // ── A5: Repeated or concurrent continuation cannot duplicate effect ─────

    @Test
    fun `A5 repeated sequential continuation cannot duplicate the protected effect`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"once-only"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val first =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        val second =
            harness.boundary.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertTrue(first.executed)
        assertFalse(second.executed)
        assertEquals(BoundaryOutcome.REFUSED_DENY, second.outcome)
        assertEquals("approval-already-consumed", second.reasonCode)
        assertEquals(listOf("""{"value":"once-only"}"""), harness.tool.invocations())
    }

    @Test
    fun `A5 concurrent continuation attempts cannot duplicate the protected effect`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"concurrent-once"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val threads = 8
        val executor = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val start = CountDownLatch(1)
        try {
            val futures =
                (1..threads).map { idx ->
                    executor.submit(
                        Callable {
                            ready.countDown()
                            start.await(5, TimeUnit.SECONDS)
                            harness.boundary.continueAfterApproval(
                                ContinuationCommand(
                                    approvalId = challenge.approvalId,
                                    presentedToken = challenge.token,
                                    resumedBy = "operator-$idx",
                                ),
                            )
                        },
                    )
                }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            val outcomes = futures.map { it.get(10, TimeUnit.SECONDS) }

            assertEquals(1, outcomes.count { it.executed }, "exactly one concurrent continuation may execute")
            assertEquals(threads - 1, outcomes.count { !it.executed }, "all other callers must be refused")
            assertEquals(listOf("""{"value":"concurrent-once"}"""), harness.tool.invocations())
        } finally {
            executor.shutdownNow()
        }
    }

    // ── A6: Workload, configuration, run, and decision identity correlated ──

    @Test
    fun `A6 workload, configuration, run, and decision identity remain correlated end to end`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"correlated"}""")
        val challenge = harness.lastChallenge()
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
        assertEquals(runId, outcome.runId)
        assertEquals(correlationId, outcome.correlationId)

        val permissionRecord = harness.boundary.evidence().single()
        assertEquals(runId, permissionRecord.workflowRunId)
        assertEquals(correlationId, permissionRecord.correlationId)
        assertEquals("workload-xr1-cont", permissionRecord.metadata["identity.workloadId"])
        assertEquals("config-xr1-cont", permissionRecord.metadata["identity.configurationId"])
        assertEquals("v1", permissionRecord.metadata["identity.configurationVersion"])
        assertEquals("spring-ai-tool-callback", permissionRecord.metadata["boundary.id"])
        assertEquals("DECLARED", permissionRecord.metadata["boundary.enforcementStrength"])
        assertEquals("declared", permissionRecord.metadata["boundary.origin"])

        val storedRequest = runBlocking { harness.approvalStore.get(challenge.approvalId) }!!
        assertEquals(runId, storedRequest.binding.workflowRunId)
        assertEquals(
            GovernedContinuableToolCallback.deploymentDigest(harness.context),
            storedRequest.binding.workflowDigest,
        )
    }

    // ── A7: Governance or approval authority unavailability fails closed ────

    @Test
    fun `A7 unavailable PolicyEngine on initial call or continuation fails closed`() {
        val unavailableEngine =
            PolicyEngine { _ ->
                error("policy backend unreachable")
            }
        val harness = Harness(engineOverride = unavailableEngine)
        val initialResult = harness.boundary.call("""{"value":"no-policy"}""")
        assertTrue(initialResult.contains("\"governanceOutcome\":\"REFUSED_GOVERNANCE_UNAVAILABLE\""))
        assertTrue(harness.tool.invocations().isEmpty())

        // Now suspend with working engine, then fail PolicyEngine on continuation
        val working = Harness()
        working.boundary.call("""{"value":"suspend-then-fail-policy"}""")
        val challenge = working.lastChallenge()
        working.approve(challenge.approvalId)

        val boundaryWithFailingPolicy = working.boundaryWithEngine(unavailableEngine)
        val resumeOutcome =
            boundaryWithFailingPolicy.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        assertFalse(resumeOutcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE, resumeOutcome.outcome)
        assertEquals("governance-unavailable", resumeOutcome.reasonCode)
        assertTrue(working.tool.invocations().isEmpty())
    }

    @Test
    fun `A7 unavailable approval authority on suspension or continuation fails closed`() {
        val failingCoordinator =
            object : ApprovalGateCoordinator {
                override suspend fun createApproval(command: CreateApprovalCommand) = error("approval store down")

                override suspend fun validateResume(command: ValidateResumeCommand): ApprovalValidation {
                    error("approval store down")
                }

                override suspend fun authorizeResume(command: AuthorizeResumeCommand) = error("approval store down")

                override suspend fun cancelApproval(
                    approvalId: String,
                    expectedVersion: Long,
                    reason: String,
                ) = error("approval store down")
            }

        val suspendHarness = Harness(coordinatorOverride = failingCoordinator)
        val suspendResult = suspendHarness.boundary.call("""{"value":"approval-down"}""")
        assertTrue(suspendResult.contains("\"governanceOutcome\":\"REFUSED_GOVERNANCE_UNAVAILABLE\""))
        assertTrue(suspendHarness.tool.invocations().isEmpty())

        // Suspend cleanly, approve, then fail continuation store on resume
        val working = Harness()
        working.boundary.call("""{"value":"cont-store-down"}""")
        val challenge = working.lastChallenge()
        working.approve(challenge.approvalId)

        val failingContinuationStore =
            object : ApprovalContinuationStore {
                override suspend fun create(
                    continuation: ApprovalContinuation,
                    arguments: SensitiveToolArguments,
                ) = error("continuation store down")

                override suspend fun get(approvalId: String): ApprovalContinuation? = error("continuation store down")

                override suspend fun claimForExecution(
                    approvalId: String,
                    expectedVersion: Long,
                    claimedBy: String,
                ): ClaimedApprovalContinuation = error("continuation store down")

                override suspend fun complete(
                    approvalId: String,
                    expectedVersion: Long,
                    completedBy: String,
                ) = error("continuation store down")

                override suspend fun expire(
                    approvalId: String,
                    expectedVersion: Long,
                ) = error("continuation store down")

                override suspend fun cancel(
                    approvalId: String,
                    expectedVersion: Long,
                ) = error("continuation store down")

                override suspend fun findStaleClaimed(
                    claimedBefore: Instant,
                    limit: Int,
                ) = emptyList<ApprovalContinuation>()

                override suspend fun forceCancelClaimed(
                    approvalId: String,
                    expectedVersion: Long,
                    cancelledBy: String,
                    reasonCode: String,
                ) = error("continuation store down")

                override suspend fun sweepExpired(): Int = 0
            }

        val boundaryWithFailingContinuation = working.boundaryWithContinuationStore(failingContinuationStore)
        val outcome =
            boundaryWithFailingContinuation.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )
        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE, outcome.outcome)
        assertEquals("approval-authority-unavailable", outcome.reasonCode)
        assertTrue(working.tool.invocations().isEmpty())
    }

    @Test
    fun `A7 failing AuditEngine on continuation resume fails closed before execution`() {
        val working = Harness()
        working.boundary.call("""{"value":"audit-fail-on-resume"}""")
        val challenge = working.lastChallenge()
        working.approve(challenge.approvalId)

        val failingAuditEngine =
            AuditEngine(
                object : AuditStore {
                    override suspend fun appendNext(
                        auditStreamId: String,
                        eventFactory: (AuditEvent?) -> AuditEvent,
                    ): AuditEvent = error("audit ledger unavailable")

                    override suspend fun readStream(auditStreamId: String): List<AuditEvent> = emptyList()

                    override suspend fun latestEvent(auditStreamId: String): AuditEvent? = null
                },
            )
        val boundaryWithFailingAudit = working.boundaryWithAuditEngine(failingAuditEngine)
        val outcome =
            boundaryWithFailingAudit.continueAfterApproval(
                ContinuationCommand(
                    approvalId = challenge.approvalId,
                    presentedToken = challenge.token,
                    resumedBy = "operator-1",
                ),
            )

        assertFalse(outcome.executed)
        assertEquals(BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE, outcome.outcome)
        assertTrue(working.tool.invocations().isEmpty())
    }

    // ── A8: Evidence distinguishes authorization, approval, execution ───────

    @Test
    fun `A8 evidence distinguishes authorization, approval, and actual execution outcome`() {
        val harness = Harness()
        harness.boundary.call("""{"value":"evidence-chain"}""")
        val challenge = harness.lastChallenge()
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

        val stream = runBlocking { harness.auditStore.readStream(runId) }
        val points = stream.map { it.enforcementPoint to it.decision }
        assertTrue(
            points.contains("BEFORE_TOOL_EXECUTION" to "REQUIRE_APPROVAL"),
            "authorization decision recorded: $points",
        )
        assertTrue(
            points.contains("APPROVAL_SUSPENDED" to "PENDING"),
            "suspension recorded: $points",
        )
        assertTrue(
            points.contains("APPROVAL_RESUMED" to "AUTHORIZED"),
            "approval consumption recorded: $points",
        )
        assertTrue(
            points.contains("APPROVAL_COMPLETED" to "SUCCESS"),
            "actual execution outcome recorded: $points",
        )
        val completedEvent = stream.single { it.enforcementPoint == "APPROVAL_COMPLETED" }
        assertEquals(challenge.approvalId, completedEvent.metadata["approvalId"])
        assertEquals(toolName, completedEvent.metadata["toolName"])
    }

    // ── F1–F4 Regression Proofs ─────────────────────────────────────────────

    @Test
    fun `F1 A4 delimiter collision in deployment identity produces distinct digests and cannot cross-authorize`() {
        val contextA = context(runId = runId, workloadId = "payments|prod", configurationId = "v1")
        val contextB = context(runId = runId, workloadId = "payments", configurationId = "prod|v1")
        assertNotEquals(
            GovernedContinuableToolCallback.deploymentDigest(contextA),
            GovernedContinuableToolCallback.deploymentDigest(contextB),
        )

        val harness = Harness(contextOverride = contextA)
        harness.boundary.call("""{"value":"deploy-a"}""")
        val challenge = harness.lastChallenge()
        harness.approve(challenge.approvalId)

        val outcome =
            harness.boundaryWithContext(contextB).continueAfterApproval(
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

    // ── harness ─────────────────────────────────────────────────────────────

    private inner class Harness(
        val clock: Clock = Clock.fixed(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC),
        policy: PolicyConfiguration =
            PolicyConfiguration(
                allowedTools = setOf(toolName),
                allowedPermissions = setOf(permission),
                requireApprovalForRiskLevel = setOf(RiskLevel.HIGH),
                allowWorkflowResume = true,
            ),
        engineOverride: PolicyEngine? = null,
        coordinatorOverride: ApprovalGateCoordinator? = null,
        contextOverride: BoundaryContext? = null,
    ) {
        val tool = SideEffectfulToolCallback()
        val context = contextOverride ?: context(runId = runId)
        val auditStore = InMemoryAuditStore()
        val auditEngine = AuditEngine(auditStore)
        val approvalStore = InMemoryApprovalStore(clock = clock)
        val approvalContinuationStore = InMemoryApprovalContinuationStore(clock = clock)
        val approvalGateCoordinator: ApprovalGateCoordinator =
            coordinatorOverride ?: DefaultApprovalGateCoordinator(
                store = approvalStore,
                approvalIdGenerator = UuidApprovalIdGenerator(),
                approvalTokenGenerator = SecureRandomApprovalTokenGenerator(),
                approvalTokenDigester = Sha256ApprovalTokenDigester(),
                clock = clock,
            )
        val engine: PolicyEngine = engineOverride ?: DefaultPolicyEngine(policy)
        private val challenges = mutableListOf<ApprovalChallenge>()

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
            )

        fun boundaryWithTool(otherTool: SideEffectfulToolCallback): GovernedContinuableToolCallback =
            GovernedContinuableToolCallback(
                delegate = otherTool,
                engine = engine,
                auditEngine = auditEngine,
                approvalGateCoordinator = approvalGateCoordinator,
                approvalContinuationStore = approvalContinuationStore,
                context = context,
                clock = clock,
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
        workloadId: String = "workload-xr1-cont",
        configurationId: String = "config-xr1-cont",
        configurationVersion: String = "v1",
        correlationId: String = this.correlationId,
    ): BoundaryContext =
        BoundaryContext(
            identity =
                GovernedRunIdentity(
                    deployment =
                        WorkloadDeploymentIdentity(
                            workloadId = WorkloadId(workloadId),
                            configuration =
                                WorkloadConfigurationIdentity(
                                    id = ConfigurationId(configurationId),
                                    version = ConfigurationVersion(configurationVersion),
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

    private class MutableClock(
        private var current: Instant,
        private val zone: ZoneId = ZoneOffset.UTC,
    ) : Clock() {
        fun advance(duration: Duration) {
            current = current.plus(duration)
        }

        override fun getZone(): ZoneId = zone

        override fun withZone(zone: ZoneId): Clock = MutableClock(current, zone)

        override fun instant(): Instant = current
    }
}
