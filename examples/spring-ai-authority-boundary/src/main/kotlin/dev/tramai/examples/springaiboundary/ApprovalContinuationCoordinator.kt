package dev.tramai.examples.springaiboundary

import dev.tramai.core.approval.ApprovalChallenge
import dev.tramai.core.approval.ApprovalContinuation
import dev.tramai.core.approval.ApprovalContinuationStatus
import dev.tramai.core.approval.ApprovalContinuationStore
import dev.tramai.core.approval.ApprovalGateCoordinator
import dev.tramai.core.approval.AuthorizeResumeCommand
import dev.tramai.core.approval.ClaimedApprovalContinuation
import dev.tramai.core.approval.CreateApprovalCommand
import dev.tramai.core.approval.SensitiveToolArguments
import dev.tramai.core.approval.Sha256Digest
import dev.tramai.core.approval.ToolArgumentsDigester
import dev.tramai.core.approval.ValidateResumeCommand
import dev.tramai.core.exception.ApprovalAuthorizationException
import dev.tramai.core.exception.ApprovalBindingMismatchException
import dev.tramai.core.exception.ApprovalContinuationConflictException
import dev.tramai.core.exception.ApprovalContinuationNotClaimableException
import dev.tramai.core.exception.ApprovalContinuationNotFoundException
import dev.tramai.core.exception.ApprovalNotFoundException
import dev.tramai.core.exception.ApprovalStoreConflictException
import dev.tramai.core.exception.ApprovalStoreNotConsumableException
import dev.tramai.core.exception.ApprovalTokenRejectedException
import dev.tramai.core.policy.EnforcementPoint
import dev.tramai.core.policy.PolicyContext
import dev.tramai.core.policy.PolicyDecision
import dev.tramai.core.policy.PolicyEngine
import dev.tramai.security.audit.AuditEngine
import dev.tramai.security.audit.AuditEngineApprovalLifecycleAuditEmitter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.springframework.ai.tool.ToolCallback
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates approval suspension and continuation for [GovernedContinuableToolCallback] using
 * TramAI's existing [PolicyEngine], [ApprovalGateCoordinator], and [ApprovalContinuationStore].
 */
@Suppress("LongParameterList")
internal class ApprovalContinuationCoordinator(
    private val delegate: ToolCallback,
    private val engine: PolicyEngine,
    auditEngine: AuditEngine,
    private val recorder: BoundaryEvidenceRecorder,
    private val approvalGateCoordinator: ApprovalGateCoordinator,
    private val approvalContinuationStore: ApprovalContinuationStore,
    private val context: BoundaryContext,
    private val clock: Clock,
    private val argumentsDigester: ToolArgumentsDigester,
    private val approvalTtl: Duration,
    private val onApprovalChallenge: (ApprovalChallenge) -> Unit,
) {
    private val lifecycleAuditEmitter = AuditEngineApprovalLifecycleAuditEmitter(auditEngine)

    fun suspendForApproval(
        toolName: String,
        toolInput: String,
        decision: PolicyDecision.RequireApproval,
    ): String {
        val argumentsDigest = argumentsDigester.digest(SensitiveToolArguments.of(toolInput))
        val workflowDigest = deploymentDigest(context)
        val now = clock.instant()
        val expiresAt = now.plusMillis(minOf(decision.requirement.timeoutMillis, approvalTtl.toMillis()))
        val toolCallId = "call-${context.runId}-${CALL_SEQUENCE.incrementAndGet()}"
        var createdChallenge: ApprovalChallenge? = null

        val suspended =
            runCatching {
                runBlocking {
                    createChallengeAndContinuation(
                        toolName = toolName,
                        toolInput = toolInput,
                        argumentsDigest = argumentsDigest,
                        workflowDigest = workflowDigest,
                        now = now,
                        expiresAt = expiresAt,
                        toolCallId = toolCallId,
                        onChallengeCreated = { createdChallenge = it },
                    )
                }
            }.getOrElse { failure ->
                if (failure is CancellationException || failure is Error) throw failure
                compensateFailedSuspension(createdChallenge)
                try {
                    recorder.recordRefusal(toolName, APPROVAL_AUTHORITY_UNAVAILABLE_REASON_CODE)
                } catch (auditCancellation: CancellationException) {
                    throw auditCancellation
                } catch (
                    @Suppress("TooGenericExceptionCaught") _: RuntimeException,
                ) {
                    // Best-effort refusal audit; preserve unavailable outcome.
                }
                return context.refusal(
                    toolName = toolName,
                    reasonCode = APPROVAL_AUTHORITY_UNAVAILABLE_REASON_CODE,
                    reason = "approval authority unavailable: ${failure::class.simpleName}",
                    outcome = BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE,
                )
            }

        onApprovalChallenge(suspended)
        return BoundarySuspension(
            approvalId = suspended.approvalId,
            toolName = toolName,
            reasonCode = REQUIRE_APPROVAL_CONTINUATION_REASON_CODE,
            reason = decision.requirement.reason,
            correlationId = context.correlationId,
            runId = context.runId,
            expiresAt = suspended.expiresAt.toString(),
            enforcementStrength = EnforcementStrength.AUTHORITATIVE,
        ).toJson()
    }

    @Suppress("LongParameterList")
    private suspend fun createChallengeAndContinuation(
        toolName: String,
        toolInput: String,
        argumentsDigest: Sha256Digest,
        workflowDigest: Sha256Digest,
        now: java.time.Instant,
        expiresAt: java.time.Instant,
        toolCallId: String,
        onChallengeCreated: (ApprovalChallenge) -> Unit,
    ): ApprovalChallenge {
        recorder.recordRequireApproval(toolName, REQUIRE_APPROVAL_CONTINUATION_REASON_CODE, toolCallId)
        val challenge =
            approvalGateCoordinator.createApproval(
                CreateApprovalCommand(
                    workflowRunId = context.runId,
                    toolName = toolName,
                    argumentsDigest = argumentsDigest,
                    policyVersion = context.policyVersion,
                    workflowDigest = workflowDigest,
                    requestedBy = context.actorId,
                    expiresAt = expiresAt,
                ),
            )
        onChallengeCreated(challenge)
        approvalContinuationStore.create(
            ApprovalContinuation(
                approvalId = challenge.approvalId,
                workflowRunId = context.runId,
                correlationId = context.correlationId,
                toolCallId = toolCallId,
                toolName = toolName,
                argumentsDigest = argumentsDigest,
                policyVersion = context.policyVersion,
                workflowDigest = workflowDigest,
                status = ApprovalContinuationStatus.PENDING,
                createdAt = now,
                approvalExpiresAt = challenge.expiresAt,
                claimedBy = null,
                claimedAt = null,
                completedAt = null,
                version = 0L,
            ),
            SensitiveToolArguments.of(toolInput),
        )
        lifecycleAuditEmitter.onToolExecutionSuspended(
            approvalId = challenge.approvalId,
            workflowRunId = context.runId,
            toolName = toolName,
            toolCallId = toolCallId,
            correlationId = context.correlationId,
            argumentsDigest = argumentsDigest,
            expiresAt = challenge.expiresAt,
        )
        return challenge
    }

    fun continueAfterApproval(command: ContinuationCommand): ContinuationOutcome {
        val toolName = delegate.toolDefinition.name()
        if (command.toolContext != null) {
            recorder.recordRefusal(toolName, UNSUPPORTED_TOOL_CONTEXT_REASON_CODE)
            return context.continuationFailure(
                outcome = BoundaryOutcome.REFUSED_DENY,
                approvalId = command.approvalId,
                toolName = toolName,
                reasonCode = UNSUPPORTED_TOOL_CONTEXT_REASON_CODE,
                reason = "context-bearing continuation is not supported",
            )
        }
        val policyFailure = evaluateResumePolicy(toolName, command)
        val continuationResult = if (policyFailure == null) loadContinuable(toolName, command) else null
        val loaded = continuationResult?.continuation
        val authResult = if (loaded != null) authorizeAndClaim(toolName, command, loaded) else null
        val claimed = authResult?.claimed
        val auditFailure = if (claimed != null) emitResumedAudit(toolName, command) else null

        return when {
            policyFailure != null -> {
                policyFailure
            }

            continuationResult?.failure != null -> {
                continuationResult.failure
            }

            authResult?.failure != null -> {
                authResult.failure
            }

            auditFailure != null -> {
                auditFailure
            }

            else -> {
                executeAndComplete(
                    toolName = toolName,
                    command = command,
                    claimed = claimed!!,
                    authorizationVersion = authResult.authorizationVersion!!,
                    replayedAuthorization = authResult.replayed,
                )
            }
        }
    }

    private fun compensateFailedSuspension(createdChallenge: ApprovalChallenge?) {
        createdChallenge?.let { challenge ->
            runCatching {
                runBlocking {
                    approvalGateCoordinator.cancelApproval(challenge.approvalId, 0L, "suspension-failed")
                }
            }
        }
    }

    private fun evaluateResumePolicy(
        toolName: String,
        command: ContinuationCommand,
    ): ContinuationOutcome? {
        val decision =
            runCatching {
                runBlocking {
                    engine.evaluate(
                        context.policyContextFor(
                            toolName = toolName,
                            enforcementPoint = EnforcementPoint.BEFORE_WORKFLOW_RESUME,
                            actorOverride = command.resumedBy,
                        ),
                    )
                }
            }.getOrElse { failure ->
                if (failure is CancellationException || failure is Error) throw failure
                runCatching { recorder.recordRefusal(toolName, UNAVAILABLE_REASON_CODE) }
                return context.continuationFailure(
                    outcome = BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE,
                    approvalId = command.approvalId,
                    toolName = toolName,
                    reasonCode = UNAVAILABLE_REASON_CODE,
                    reason = "governance evaluation unavailable: ${failure::class.simpleName}",
                )
            }

        return when (decision) {
            PolicyDecision.Allow -> {
                null
            }

            is PolicyDecision.Deny -> {
                recorder.recordRefusal(toolName, decision.reasonCode)
                context.continuationFailure(
                    outcome = BoundaryOutcome.REFUSED_DENY,
                    approvalId = command.approvalId,
                    toolName = toolName,
                    reasonCode = decision.reasonCode,
                    reason = decision.reason,
                )
            }

            is PolicyDecision.RequireApproval -> {
                recorder.recordRefusal(toolName, NESTED_APPROVAL_REASON_CODE)
                context.continuationFailure(
                    outcome = BoundaryOutcome.REFUSED_DENY,
                    approvalId = command.approvalId,
                    toolName = toolName,
                    reasonCode = NESTED_APPROVAL_REASON_CODE,
                    reason = "nested approval is not supported on continuation",
                )
            }
        }
    }

    private fun loadContinuable(
        toolName: String,
        command: ContinuationCommand,
    ): LoadedContinuationResult {
        val loaded =
            runCatching { runBlocking { approvalContinuationStore.get(command.approvalId) } }
                .getOrElse { failure ->
                    if (failure is CancellationException || failure is Error) throw failure
                    return LoadedContinuationResult(
                        failure =
                            context.continuationFailure(
                                outcome = BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE,
                                approvalId = command.approvalId,
                                toolName = toolName,
                                reasonCode = APPROVAL_AUTHORITY_UNAVAILABLE_REASON_CODE,
                                reason = "approval continuation store unavailable: ${failure::class.simpleName}",
                            ),
                    )
                }

        val failure =
            when {
                loaded == null -> {
                    "approval-not-found" to "no approval continuation found for ${command.approvalId}"
                }

                loaded.status == ApprovalContinuationStatus.EXPIRED -> {
                    "approval-expired" to "approval continuation has expired"
                }

                loaded.status == ApprovalContinuationStatus.CANCELLED ||
                    loaded.status == ApprovalContinuationStatus.CANCELLED_UNCERTAIN -> {
                    "approval-revoked" to "approval continuation was cancelled"
                }

                loaded.status == ApprovalContinuationStatus.CLAIMED ||
                    loaded.status == ApprovalContinuationStatus.COMPLETED -> {
                    "approval-already-consumed" to
                        "approval continuation already ${loaded.status.name.lowercase()}"
                }

                loaded.correlationId != context.correlationId -> {
                    "approval-binding-mismatch" to "approval continuation correlationId mismatch"
                }

                else -> {
                    null
                }
            }

        return if (failure != null) {
            LoadedContinuationResult(
                failure =
                    context.continuationFailure(
                        outcome = BoundaryOutcome.REFUSED_DENY,
                        approvalId = command.approvalId,
                        toolName = toolName,
                        reasonCode = failure.first,
                        reason = failure.second,
                    ),
            )
        } else {
            LoadedContinuationResult(continuation = loaded)
        }
    }

    private fun authorizeAndClaim(
        toolName: String,
        command: ContinuationCommand,
        loaded: ApprovalContinuation,
    ): AuthorizeAndClaimResult {
        val authorization =
            validateAndAuthorizeApproval(toolName, command, loaded).getOrElse { failure ->
                if (failure is CancellationException || failure is Error) throw failure
                return AuthorizeAndClaimResult(
                    failure = mapAuthorizationFailure(context, toolName, command.approvalId, failure),
                )
            }

        val claimedOutcome =
            runCatching {
                runBlocking {
                    approvalContinuationStore.claimForExecution(
                        approvalId = command.approvalId,
                        expectedVersion = command.expectedContinuationVersion,
                        claimedBy = command.resumedBy,
                    )
                }
            }

        return claimedOutcome.fold(
            onSuccess = { claimed ->
                AuthorizeAndClaimResult(
                    claimed = claimed,
                    authorizationVersion = authorization.version,
                    replayed = authorization.replayed,
                )
            },
            onFailure = { failure ->
                if (failure is CancellationException || failure is Error) throw failure
                AuthorizeAndClaimResult(failure = mapClaimFailure(context, toolName, command.approvalId, failure))
            },
        )
    }

    private fun validateAndAuthorizeApproval(
        toolName: String,
        command: ContinuationCommand,
        loaded: ApprovalContinuation,
    ) = runCatching {
        val workflowDigest = deploymentDigest(context)
        runBlocking {
            approvalGateCoordinator.validateResume(
                ValidateResumeCommand(
                    approvalId = command.approvalId,
                    expectedVersion = command.expectedApprovalVersion,
                    presentedToken = command.presentedToken,
                    consumedBy = command.resumedBy,
                    workflowRunId = context.runId,
                    toolName = toolName,
                    argumentsDigest = loaded.argumentsDigest,
                    policyVersion = context.policyVersion,
                    workflowDigest = workflowDigest,
                ),
            )
            approvalGateCoordinator.authorizeResume(
                AuthorizeResumeCommand(
                    approvalId = command.approvalId,
                    expectedVersion = command.expectedApprovalVersion,
                    presentedToken = command.presentedToken,
                    consumedBy = command.resumedBy,
                    workflowRunId = context.runId,
                    toolName = toolName,
                    argumentsDigest = loaded.argumentsDigest,
                    policyVersion = context.policyVersion,
                    workflowDigest = workflowDigest,
                ),
            )
        }
    }

    private fun emitResumedAudit(
        toolName: String,
        command: ContinuationCommand,
    ): ContinuationOutcome? =
        runCatching {
            runBlocking {
                lifecycleAuditEmitter.onToolExecutionResumed(
                    approvalId = command.approvalId,
                    workflowRunId = context.runId,
                    toolName = toolName,
                    resumedBy = command.resumedBy,
                )
            }
            null
        }.getOrElse { failure ->
            if (failure is CancellationException || failure is Error) throw failure
            context.continuationFailure(
                outcome = BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE,
                approvalId = command.approvalId,
                toolName = toolName,
                reasonCode = APPROVAL_AUTHORITY_UNAVAILABLE_REASON_CODE,
                reason = "failed to persist resume audit: ${failure::class.simpleName}",
            )
        }

    private fun executeAndComplete(
        toolName: String,
        command: ContinuationCommand,
        claimed: ClaimedApprovalContinuation,
        authorizationVersion: Long,
        replayedAuthorization: Boolean,
    ): ContinuationOutcome {
        val toolResult =
            runWithUncertainAudit(
                onUncertain = {
                    lifecycleAuditEmitter.onUncertainOutcome(
                        approvalId = command.approvalId,
                        workflowRunId = context.runId,
                        toolName = toolName,
                        reason = "continuation-execution-failed",
                    )
                },
            ) {
                delegate.call(claimed.arguments.reveal())
            }

        runWithUncertainAudit(
            onUncertain = {
                lifecycleAuditEmitter.onUncertainOutcome(
                    approvalId = command.approvalId,
                    workflowRunId = context.runId,
                    toolName = toolName,
                    reason = "continuation-completion-failed",
                )
            },
        ) {
            runBlocking {
                approvalContinuationStore.complete(
                    approvalId = command.approvalId,
                    expectedVersion = claimed.continuation.version,
                    completedBy = command.resumedBy,
                )
                lifecycleAuditEmitter.onToolExecutionCompleted(
                    approvalId = command.approvalId,
                    workflowRunId = context.runId,
                    toolName = toolName,
                    completedBy = command.resumedBy,
                )
            }
        }

        return ContinuationOutcome(
            outcome = BoundaryOutcome.EXECUTED,
            approvalId = command.approvalId,
            toolName = toolName,
            runId = context.runId,
            correlationId = context.correlationId,
            executed = true,
            toolResult = toolResult,
            authorizationVersion = authorizationVersion,
            replayedAuthorization = replayedAuthorization,
        )
    }

    private data class LoadedContinuationResult(
        val continuation: ApprovalContinuation? = null,
        val failure: ContinuationOutcome? = null,
    )

    private data class AuthorizeAndClaimResult(
        val claimed: ClaimedApprovalContinuation? = null,
        val authorizationVersion: Long? = null,
        val replayed: Boolean = false,
        val failure: ContinuationOutcome? = null,
    )

    companion object {
        private val CALL_SEQUENCE = AtomicLong(0L)
        const val UNAVAILABLE_REASON_CODE = "governance-unavailable"
        const val APPROVAL_AUTHORITY_UNAVAILABLE_REASON_CODE = "approval-authority-unavailable"
        const val REQUIRE_APPROVAL_CONTINUATION_REASON_CODE = "require-approval-suspended"
        const val NESTED_APPROVAL_REASON_CODE = "nested-approval-not-supported"
        const val UNSUPPORTED_TOOL_CONTEXT_REASON_CODE = "unsupported-tool-context"

        fun deploymentDigest(context: BoundaryContext): Sha256Digest {
            val d = context.identity.deployment
            val components =
                listOf(
                    d.workloadId.value,
                    d.configuration.id.value,
                    d.configuration.version.value,
                    d.environmentId.value,
                    d.deploymentId.value,
                )
            val buffer = ByteArrayOutputStream()
            DataOutputStream(buffer).use { out ->
                components.forEach { component ->
                    val componentBytes = component.toByteArray(StandardCharsets.UTF_8)
                    out.writeInt(componentBytes.size)
                    out.write(componentBytes)
                }
            }
            val bytes = MessageDigest.getInstance("SHA-256").digest(buffer.toByteArray())
            val hex = bytes.joinToString(separator = "") { "%02x".format(it) }
            return Sha256Digest.of("sha256:$hex")
        }
    }
}

private fun mapAuthorizationFailure(
    context: BoundaryContext,
    toolName: String,
    approvalId: String,
    failure: Throwable,
): ContinuationOutcome {
    val (outcome, reasonCode) =
        when (failure) {
            is ApprovalNotFoundException -> {
                BoundaryOutcome.REFUSED_DENY to "approval-not-found"
            }

            is ApprovalTokenRejectedException -> {
                BoundaryOutcome.REFUSED_DENY to "approval-token-rejected"
            }

            is ApprovalBindingMismatchException -> {
                BoundaryOutcome.REFUSED_DENY to "approval-binding-mismatch"
            }

            is ApprovalAuthorizationException,
            is ApprovalStoreNotConsumableException,
            -> {
                BoundaryOutcome.REFUSED_DENY to "approval-not-authorized"
            }

            is ApprovalStoreConflictException -> {
                BoundaryOutcome.REFUSED_DENY to "approval-conflict"
            }

            else -> {
                BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE to
                    ApprovalContinuationCoordinator.APPROVAL_AUTHORITY_UNAVAILABLE_REASON_CODE
            }
        }
    return context.continuationFailure(
        outcome = outcome,
        approvalId = approvalId,
        toolName = toolName,
        reasonCode = reasonCode,
        reason = failure.message ?: failure::class.simpleName ?: reasonCode,
    )
}

private fun mapClaimFailure(
    context: BoundaryContext,
    toolName: String,
    approvalId: String,
    failure: Throwable,
): ContinuationOutcome {
    val (outcome, reasonCode) =
        when (failure) {
            is ApprovalContinuationNotFoundException -> {
                BoundaryOutcome.REFUSED_DENY to "approval-not-found"
            }

            is ApprovalContinuationNotClaimableException,
            is ApprovalContinuationConflictException,
            -> {
                BoundaryOutcome.REFUSED_DENY to "approval-already-claimed"
            }

            else -> {
                BoundaryOutcome.REFUSED_GOVERNANCE_UNAVAILABLE to
                    ApprovalContinuationCoordinator.APPROVAL_AUTHORITY_UNAVAILABLE_REASON_CODE
            }
        }
    return context.continuationFailure(
        outcome = outcome,
        approvalId = approvalId,
        toolName = toolName,
        reasonCode = reasonCode,
        reason = failure.message ?: failure::class.simpleName ?: reasonCode,
    )
}

private fun BoundaryContext.policyContextFor(
    toolName: String,
    enforcementPoint: EnforcementPoint,
    actorOverride: String = actorId,
): PolicyContext =
    PolicyContext(
        enforcementPoint = enforcementPoint,
        workflowRunId = runId,
        correlationId = correlationId,
        actorId = actorOverride,
        toolName = toolName,
        toolSecurity = security,
        policyVersion = policyVersion,
        attributes = identityAttribution,
    )

private fun BoundaryContext.refusal(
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
        correlationId = correlationId,
        runId = runId,
        enforcementStrength = EnforcementStrength.AUTHORITATIVE,
    ).toJson()

private fun BoundaryContext.continuationFailure(
    outcome: BoundaryOutcome,
    approvalId: String,
    toolName: String,
    reasonCode: String,
    reason: String,
): ContinuationOutcome =
    ContinuationOutcome(
        outcome = outcome,
        approvalId = approvalId,
        toolName = toolName,
        runId = runId,
        correlationId = correlationId,
        executed = false,
        reasonCode = reasonCode,
        reason = reason,
    )

@Suppress("TooGenericExceptionCaught")
private fun <T> runWithUncertainAudit(
    onUncertain: suspend () -> Unit,
    block: () -> T,
): T =
    try {
        block()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: RuntimeException) {
        try {
            runBlocking {
                onUncertain()
            }
        } catch (auditCancellation: CancellationException) {
            throw auditCancellation
        } catch (
            @Suppress("TooGenericExceptionCaught") _: RuntimeException,
        ) {
            // Preserve the original failure even if uncertain-outcome audit emission fails.
        }
        throw failure
    }
