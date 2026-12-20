package dev.tramai.persistence.file

import dev.tramai.core.approval.Sha256Digest
import dev.tramai.core.identity.SuspensionBindingProvenance
import dev.tramai.core.policy.ApprovalMode
import dev.tramai.core.policy.AuditDetail
import dev.tramai.core.policy.ClassificationSource
import dev.tramai.core.policy.CompatibilityMode
import dev.tramai.core.policy.DataClassification
import dev.tramai.core.policy.ManagedNetworkEgress
import dev.tramai.core.policy.RiskLevel
import dev.tramai.core.policy.ToolSecurityMetadata
import dev.tramai.engine.EngineExecutionIdentity
import dev.tramai.engine.ExecutionSecurityContext
import dev.tramai.engine.ResumeOperationReference
import dev.tramai.engine.ResumeToolReference
import dev.tramai.engine.SuspendedInvocationMetadata
import dev.tramai.engine.TokenBudgetSnapshot
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals

class PersistedDtosCoverageTest {
    private val digest = Sha256Digest.of("sha256:${"0".repeat(63)}1")

    private fun metadata() =
        SuspendedInvocationMetadata(
            approvalId = "approval-1",
            toolCallId = "call-1",
            toolName = "safeTool",
            toolCallIndex = 0,
            correlationId = "corr-1",
            identity = EngineExecutionIdentity("wf-1", "corr-1", digest, "policy-v1", "actor-1"),
            securityContext =
                ExecutionSecurityContext(
                    DataClassification.CONFIDENTIAL,
                    ClassificationSource.RULE_BASED,
                ),
            operationReference =
                ResumeOperationReference(
                    "dev.example.Service",
                    "run",
                    "(Ljava/lang/String;)Ljava/lang/String;",
                    digest,
                ),
            replayEnvelopeDigest = digest,
            conversationId = "conversation-1",
            historySize = 0,
            tokenBudgetSnapshot = TokenBudgetSnapshot(10, 20, 0.1, 0.2, true),
            toolReference = ResumeToolReference("safeTool", digest),
            toolSecurity =
                ToolSecurityMetadata(
                    "files.read",
                    RiskLevel.MEDIUM,
                    ApprovalMode.HUMAN_REQUIRED,
                    ManagedNetworkEgress.ALLOWLIST_ONLY,
                    AuditDetail.FULL,
                    CompatibilityMode.STRICT,
                ),
        )

    private fun governedIdentity(runId: String = "wf-1") =
        PersistedGovernedRunIdentityV1(1, "claims", "claims-prod", "17", "production", "deployment-1", runId)

    @Test
    fun `V2 governed suspension restores its identity and legacy provenance`() {
        val record =
            PersistedSuspendedInvocationRecordV2(
                2,
                metadata().toPersistedV1(),
                PersistedReplayEnvelopeV1(1, emptyList()),
                governedIdentity(),
            )

        val decoded = decodeSuspendedInvocationRecord(record.toJson())

        assertEquals(2, decoded.schemaVersion)
        assertEquals("wf-1", decoded.governedRunIdentity?.runId?.value)
        assertEquals(SuspensionBindingProvenance.LEGACY_UNKNOWN, decoded.provenance)
    }

    @Test
    fun `V2 governed suspension rejects identity that names another run`() {
        val record =
            PersistedSuspendedInvocationRecordV2(
                2,
                metadata().toPersistedV1(),
                PersistedReplayEnvelopeV1(1, emptyList()),
                governedIdentity("different-run"),
            )

        val failure = assertThrows<FileStoreCorruptionException> { decodeSuspendedInvocationRecord(record.toJson()) }

        assertEquals("suspended-invocation-governed-identity-mismatch", failure.message)
    }

    @Test
    fun `V3 standalone suspension rejects a checkpoint binding`() {
        val record =
            PersistedSuspendedInvocationRecordV3(
                SUSPENDED_INVOCATION_RECORD_V3_SCHEMA,
                metadata().toPersistedV1(),
                PersistedReplayEnvelopeV1(1, emptyList()),
                governedIdentity(),
                SuspensionBindingProvenance.STANDALONE.name,
                PersistedWorkflowCheckpointBindingV1(CHECKPOINT_BINDING_SCHEMA, "claims", "wf-1"),
            )

        val failure = assertThrows<FileStoreCorruptionException> { decodeSuspendedInvocationRecord(record.toJson()) }

        assertEquals("suspended-invocation-provenance-binding-mismatch", failure.message)
    }

    @Test
    fun `V3 suspension rejects unsupported checkpoint binding schema`() {
        val record =
            PersistedSuspendedInvocationRecordV3(
                SUSPENDED_INVOCATION_RECORD_V3_SCHEMA,
                metadata().toPersistedV1(),
                PersistedReplayEnvelopeV1(1, emptyList()),
                governedIdentity(),
                SuspensionBindingProvenance.WORKFLOW_BOUND.name,
                PersistedWorkflowCheckpointBindingV1(CHECKPOINT_BINDING_SCHEMA + 1, "claims", "wf-1"),
            )

        val failure = assertThrows<IllegalArgumentException> { decodeSuspendedInvocationRecord(record.toJson()) }

        assertEquals("unsupported-checkpoint-binding-schema-version", failure.message)
    }
}
