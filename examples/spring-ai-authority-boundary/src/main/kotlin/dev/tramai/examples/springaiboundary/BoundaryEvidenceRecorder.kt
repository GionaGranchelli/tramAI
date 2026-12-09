package dev.tramai.examples.springaiboundary

import dev.tramai.security.audit.AuditEmission
import dev.tramai.security.audit.AuditEngine
import dev.tramai.security.audit.AuditEvent
import dev.tramai.security.evidence.RuntimeEvidenceRecord
import dev.tramai.security.evidence.ToolPermissionRuntimeEvidenceExporter
import kotlinx.coroutines.runBlocking
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/** Enforcement point reused from the engine's own tool vocabulary, not invented here. */
internal const val BOUNDARY_ENFORCEMENT_POINT = "BEFORE_TOOL_EXECUTION"

/**
 * The declared boundary identifier this example is registered under.
 *
 * Only the identifier travels in evidence. Its enforcement strength is resolved by the framework from
 * the registration, so nothing in this module asserts a strength anywhere on the evidence path.
 */
internal const val BOUNDARY_ID = "spring-ai-tool-callback"

/**
 * Records what this boundary decided and whether the operation ran, through the repository's existing
 * audit chain and its existing `tool.permission` evidence exporter.
 *
 * The recorded identity comes from one [BoundaryContext] per wiring. This class alone cannot prevent a
 * caller from building it around a second context; the guarantee is a property of the wiring, and it is
 * held by [GovernedToolCallback], which constructs its recorder from its own context so that no parameter
 * exists through which a foreign identity could arrive.
 *
 * What this evidence does *and does not* mean:
 * - it identifies the enforcement point, the tool, the decision and its reason code;
 * - an `ALLOW` record attests that authorization was granted before delegation, **not** that the
 *   action subsequently executed or succeeded;
 * - it carries the governed identity of the run this boundary was wired with, as the reserved
 *   `identity.*` keys plus the canonical `workflowRunId`, so evaluation and evidence cannot drift;
 * - it resolves the enforcement strength the registration grants **this declared boundary**, from the
 *   identifier the producer declares. It is **not** an attestation that this boundary emitted or
 *   enforced this particular event: the identifier is producer-declared and its origin is not verified;
 * - it says nothing about any other execution path in the host application.
 *
 * It does **not** independently prove where that identity came from: the reserved keys are carried,
 * not re-derived or cryptographically bound, so the guarantee that they are the governed run's own
 * identity is a property of the wiring (one [BoundaryContext] per boundary), not of this evidence.
 *
 * A governance *availability* failure is recorded as a `DENY` whose reason code is
 * `governance-unavailable`: the operation was refused, and the reason code carries why. That keeps the
 * vocabulary inside the existing tool-permission family rather than inventing a second one.
 */
class BoundaryEvidenceRecorder(
    private val auditEngine: AuditEngine,
    private val context: BoundaryContext,
) {
    // Governed invocations can be concurrent; the ledger is shared state.
    private val events = CopyOnWriteArrayList<AuditEvent>()

    fun recordAllow(toolName: String) = record(toolName, DECISION_ALLOW, reasonCode = null)

    fun recordRefusal(
        toolName: String,
        reasonCode: String,
    ) = record(toolName, DECISION_DENY, reasonCode = reasonCode)

    fun recordRequireApproval(
        toolName: String,
        reasonCode: String,
    ) = record(toolName, DECISION_REQUIRE_APPROVAL, reasonCode = reasonCode)

    internal fun recordRequireApproval(
        toolName: String,
        reasonCode: String,
        toolCallId: String,
    ) = record(
        toolName = toolName,
        decision = DECISION_REQUIRE_APPROVAL,
        reasonCode = reasonCode,
        additionalMetadata = mapOf(TOOL_CALL_ID_DIGEST_KEY to toolCallIdDigest(toolCallId)),
    )

    /**
     * The evidence this boundary produced, projected through the existing exporter so the shape is the
     * repository's runtime-evidence schema rather than one invented here.
     */
    fun evidence(): List<RuntimeEvidenceRecord> = ToolPermissionRuntimeEvidenceExporter().export(events.toList())

    /** Recorded events, for assertions about count and order. */
    fun events(): List<AuditEvent> = events.toList()

    private fun record(
        toolName: String,
        decision: String,
        reasonCode: String?,
        additionalMetadata: Map<String, String> = emptyMap(),
    ) {
        val event =
            runBlocking {
                auditEngine.emit(
                    AuditEmission(
                        auditStreamId = context.runId,
                        workflowRunId = context.runId,
                        correlationId = context.correlationId,
                        actor = context.actorId,
                        enforcementPoint = BOUNDARY_ENFORCEMENT_POINT,
                        decision = decision,
                        policyVersion = context.policyVersion,
                        workflowDigest = null,
                        reasonCode = reasonCode,
                        // Only allowlisted metadata keys, plus the reserved governed-identity keys and
                        // this boundary's declared identifier. The exporter FILTERS unrecognised keys
                        // out and fails closed only for a missing required toolName
                        // (ToolPermissionRuntimeEvidenceExporter: :62 filters, :54 requires). Nothing
                        // may rely on an unrecognised key being rejected. The identity keys are not
                        // left to that path: they are read as attribution, and the exporter refuses a
                        // partial tuple rather than recording it (:74). The boundary id is read as
                        // provenance on the same terms: the exporter resolves its strength from the
                        // framework-owned registration, and an unregistered id, or any
                        // caller-supplied strength, refuses there rather than degrading to legacy
                        // evidence. A strength is deliberately NOT written here — that is exactly the
                        // self-assertion the registration exists to replace.
                        metadata =
                            additionalMetadata +
                                mapOf(
                                    "toolName" to toolName,
                                    "enforcementPoint" to BOUNDARY_ENFORCEMENT_POINT,
                                    "boundary.id" to BOUNDARY_ID,
                                ) +
                                context.identityAttribution,
                    ),
                )
            }
        events += event
    }

    private companion object {
        const val DECISION_ALLOW = "ALLOW"
        const val DECISION_DENY = "DENY"
        const val DECISION_REQUIRE_APPROVAL = "REQUIRE_APPROVAL"
        const val TOOL_CALL_ID_DIGEST_KEY = "toolCallIdDigest"

        fun toolCallIdDigest(toolCallId: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest
                .digest("tool-call-id:$toolCallId".toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
