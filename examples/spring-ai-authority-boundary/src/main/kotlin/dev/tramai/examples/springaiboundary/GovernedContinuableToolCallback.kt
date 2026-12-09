@file:OptIn(dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi::class)

package dev.tramai.examples.springaiboundary

import dev.tramai.core.approval.ApprovalChallenge
import dev.tramai.core.approval.ApprovalContinuationStore
import dev.tramai.core.approval.ApprovalGateCoordinator
import dev.tramai.core.approval.ApprovalToken
import dev.tramai.core.approval.Sha256Digest
import dev.tramai.core.approval.ToolArgumentsDigester
import dev.tramai.core.policy.EnforcementPoint
import dev.tramai.core.policy.PolicyContext
import dev.tramai.core.policy.PolicyDecision
import dev.tramai.core.policy.PolicyEngine
import dev.tramai.core.time.defaultRuntimeClock
import dev.tramai.security.approval.Sha256ToolArgumentsDigester
import dev.tramai.security.audit.AuditEngine
import dev.tramai.security.audit.AuditEvent
import dev.tramai.security.evidence.RuntimeEvidenceRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.springframework.ai.chat.model.ToolContext
import org.springframework.ai.tool.ToolCallback
import org.springframework.ai.tool.definition.ToolDefinition
import java.time.Clock
import java.time.Duration

/**
 * Command to resume a suspended Spring AI tool invocation after authoritative human approval.
 */
data class ContinuationCommand(
    val approvalId: String,
    val presentedToken: ApprovalToken,
    val resumedBy: String,
    val expectedApprovalVersion: Long = 1L,
    val expectedContinuationVersion: Long = 0L,
    val toolContext: ToolContext? = null,
)

/**
 * Outcome of an approval-continuation attempt, distinguishing authorization, approval, and execution.
 */
data class ContinuationOutcome(
    val outcome: BoundaryOutcome,
    val approvalId: String,
    val toolName: String,
    val runId: String,
    val correlationId: String,
    val executed: Boolean,
    val toolResult: String? = null,
    val reasonCode: String? = null,
    val reason: String? = null,
    val authorizationVersion: Long? = null,
    val replayedAuthorization: Boolean = false,
)

/**
 * Structured suspension payload returned to Spring AI when a tool requires approval.
 *
 * The raw [ApprovalToken] is deliberately omitted so it never enters LLM conversation history.
 */
data class BoundarySuspension(
    val approvalId: String,
    val toolName: String,
    val reasonCode: String,
    val reason: String,
    val correlationId: String,
    val runId: String,
    val expiresAt: String,
    val enforcementStrength: EnforcementStrength,
) {
    fun toJson(): String =
        BoundaryRefusal(
            outcome = BoundaryOutcome.SUSPENDED_REQUIRE_APPROVAL,
            toolName = toolName,
            reasonCode = reasonCode,
            reason = "$reason (approvalId=$approvalId, expiresAt=$expiresAt)",
            correlationId = correlationId,
            runId = runId,
            enforcementStrength = enforcementStrength,
        ).toJson()
}

/**
 * XR1-0001 continuation-capable Spring AI [ToolCallback] boundary.
 *
 * Reuses TramAI's existing [PolicyEngine], [ApprovalGateCoordinator], [ApprovalContinuationStore],
 * [AuditEngine], and [dev.tramai.security.audit.AuditEngineApprovalLifecycleAuditEmitter] without
 * introducing a second policy or approval authority.
 */
@Suppress("LongParameterList")
class GovernedContinuableToolCallback(
    private val delegate: ToolCallback,
    private val engine: PolicyEngine,
    auditEngine: AuditEngine,
    approvalGateCoordinator: ApprovalGateCoordinator,
    approvalContinuationStore: ApprovalContinuationStore,
    private val context: BoundaryContext,
    clock: Clock = defaultRuntimeClock(),
    argumentsDigester: ToolArgumentsDigester = Sha256ToolArgumentsDigester(),
    approvalTtl: Duration = Duration.ofMinutes(DEFAULT_APPROVAL_TTL_MINUTES),
    onApprovalChallenge: (ApprovalChallenge) -> Unit = {},
) : ToolCallback {
    private val recorder = BoundaryEvidenceRecorder(auditEngine, context)
    private val coordinator =
        ApprovalContinuationCoordinator(
            delegate = delegate,
            engine = engine,
            auditEngine = auditEngine,
            recorder = recorder,
            approvalGateCoordinator = approvalGateCoordinator,
            approvalContinuationStore = approvalContinuationStore,
            context = context,
            clock = clock,
            argumentsDigester = argumentsDigester,
            approvalTtl = approvalTtl,
            onApprovalChallenge = onApprovalChallenge,
        )

    fun evidence(): List<RuntimeEvidenceRecord> = recorder.evidence()

    fun events(): List<AuditEvent> = recorder.events()

    override fun getToolDefinition(): ToolDefinition = delegate.toolDefinition

    override fun call(toolInput: String): String = govern(toolInput) { delegate.call(it) }

    override fun call(
        toolInput: String,
        toolContext: ToolContext?,
    ): String {
        if (toolContext != null && toolContext.context.isNotEmpty()) {
            val toolName = delegate.toolDefinition.name()
            recorder.recordRefusal(toolName, ApprovalContinuationCoordinator.UNSUPPORTED_TOOL_CONTEXT_REASON_CODE)
            return refusal(
                toolName = toolName,
                reasonCode = ApprovalContinuationCoordinator.UNSUPPORTED_TOOL_CONTEXT_REASON_CODE,
                reason = "context-bearing tool invocation is not supported by this continuable boundary",
                outcome = BoundaryOutcome.REFUSED_DENY,
            )
        }
        return govern(toolInput) { delegate.call(it, toolContext) }
    }

    /**
     * Continues a previously suspended invocation after authoritative approval.
     *
     * Re-evaluates resume policy, validates and consumes the one-time approval token, atomically
     * claims the continuation, emits lifecycle audit, and executes the delegate at most once.
     */
    fun continueAfterApproval(command: ContinuationCommand): ContinuationOutcome {
        val result = coordinator.continueAfterApproval(command)
        return result
    }

    private fun govern(
        toolInput: String,
        execute: (String) -> String,
    ): String {
        val toolName = delegate.toolDefinition.name()
        val decision =
            runCatching {
                runBlocking { engine.evaluate(contextFor(toolName)) }
            }.getOrElse { failure ->
                if (failure is CancellationException || failure is Error) throw failure
                recorder.recordRefusal(toolName, ApprovalContinuationCoordinator.UNAVAILABLE_REASON_CODE)
                return refusal(
                    toolName = toolName,
                    reasonCode = ApprovalContinuationCoordinator.UNAVAILABLE_REASON_CODE,
                    reason = "governance evaluation unavailable: ${failure::class.simpleName}",
                    outcome = BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE,
                )
            }

        return when (decision) {
            PolicyDecision.Allow -> {
                recorder.recordAllow(toolName)
                execute(toolInput)
            }

            is PolicyDecision.Deny -> {
                recorder.recordRefusal(toolName, decision.reasonCode)
                refusal(toolName, decision.reasonCode, decision.reason, BoundaryOutcome.REFUSED_DENY)
            }

            is PolicyDecision.RequireApproval -> {
                coordinator.suspendForApproval(toolName, toolInput, decision)
            }
        }
    }

    private fun contextFor(toolName: String): PolicyContext =
        PolicyContext(
            enforcementPoint = EnforcementPoint.BEFORE_TOOL_EXECUTION,
            workflowRunId = context.runId,
            correlationId = context.correlationId,
            actorId = context.actorId,
            toolName = toolName,
            toolSecurity = context.security,
            policyVersion = context.policyVersion,
            attributes = context.identityAttribution,
        )

    private fun refusal(
        toolName: String,
        reasonCode: String,
        reason: String,
        outcome: BoundaryOutcome,
    ): String =
        BoundaryRefusal(
            outcome = outcome,
            toolName = toolName,
            reasonCode = reasonCode,
            reason = reason,
            correlationId = context.correlationId,
            runId = context.runId,
            enforcementStrength = EnforcementStrength.AUTHORITATIVE,
        ).toJson()

    internal companion object {
        const val DEFAULT_APPROVAL_TTL_MINUTES = 5L

        fun deploymentDigest(context: BoundaryContext): Sha256Digest {
            val digest = ApprovalContinuationCoordinator.deploymentDigest(context)
            return digest
        }
    }
}
