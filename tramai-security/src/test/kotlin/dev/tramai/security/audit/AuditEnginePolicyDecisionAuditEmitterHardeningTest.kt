package dev.tramai.security.audit

import dev.tramai.core.policy.ClassificationSource
import dev.tramai.core.policy.DataClassification
import dev.tramai.core.policy.EnforcementPoint
import dev.tramai.core.policy.PolicyContext
import dev.tramai.core.policy.PolicyDecision
import dev.tramai.core.policy.RiskLevel
import dev.tramai.core.policy.ToolSecurityMetadata
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class AuditEnginePolicyDecisionAuditEmitterHardeningTest {
    private val fixedClock = Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneId.of("UTC"))

    private val baseCtx =
        PolicyContext(
            enforcementPoint = EnforcementPoint.BEFORE_PROVIDER_INVOCATION,
            workflowId = "wf-1",
            workflowRunId = "run-1",
            correlationId = "corr-1",
            actorId = "system.anonymous",
            providerId = "ollama",
            modelName = "mistral",
            policyVersion = "v1",
            workflowDigest = "digest-1",
            dataClassification = DataClassification.PUBLIC,
        )

    @Test
    fun `emit completes reliably when underlying audit store suspends`() =
        runTest {
            val delegate = InMemoryAuditStore()
            val suspendingStore =
                object : AuditStore {
                    override suspend fun appendNext(
                        auditStreamId: String,
                        eventFactory: (latest: AuditEvent?) -> AuditEvent,
                    ): AuditEvent {
                        yield()
                        return delegate.appendNext(auditStreamId, eventFactory)
                    }

                    override suspend fun readStream(id: String): List<AuditEvent> = delegate.readStream(id)

                    override suspend fun latestEvent(id: String): AuditEvent? = delegate.latestEvent(id)
                }
            val emitter = AuditEnginePolicyDecisionAuditEmitter(AuditEngine(suspendingStore, clock = fixedClock))
            emitter.emit(EnforcementPoint.BEFORE_PROVIDER_INVOCATION, baseCtx, PolicyDecision.Allow)

            val events = suspendingStore.readStream("run-1")
            assertEquals(1, events.size)
            assertEquals("ALLOW", events[0].decision)
        }

    @Test
    fun `metadata bounds 255 256 257 and identity 257`() =
        runTest {
            val store = InMemoryAuditStore()
            val emitter = AuditEnginePolicyDecisionAuditEmitter(AuditEngine(store, clock = fixedClock))
            val v255 = "x".repeat(255)
            val v256 = "y".repeat(256)
            val v257 = "z".repeat(257)
            val toolSec = ToolSecurityMetadata.legacyPermissive().copy(risk = RiskLevel.HIGH)

            val maxValidCtx =
                PolicyContext(
                    enforcementPoint = EnforcementPoint.BEFORE_TOOL_EXECUTION,
                    workflowId = "wf-1",
                    workflowRunId = "run-max",
                    correlationId = "corr-max",
                    actorId = "actor-1",
                    providerId = v255,
                    modelName = v256,
                    toolName = v257,
                    dataClassification = DataClassification.CONFIDENTIAL,
                    classificationSource = ClassificationSource.RULE_BASED,
                    toolSecurity = toolSec,
                    fallbackProviderId = "fallback-1",
                    policyVersion = "v1",
                    workflowDigest = "digest-1",
                    attributes =
                        mapOf(
                            "identity.workloadId" to v256,
                            "identity.configurationId" to "cfg-1",
                            "identity.configurationVersion" to "1",
                            "identity.environmentId" to "prod",
                            "identity.deploymentId" to "dep-1",
                            "cacheReuse" to "true",
                            "fallbackReason" to v257,
                            "prompt" to "must-be-dropped",
                        ),
                )
            emitter.emit(EnforcementPoint.BEFORE_TOOL_EXECUTION, maxValidCtx, PolicyDecision.Allow)

            val events = store.readStream("run-max")
            assertEquals(1, events.size)
            val md = events[0].metadata
            assertEquals(14, md.size)
            assertEquals(v255, md["providerName"])
            assertEquals(v256, md["modelName"])
            assertEquals(v257.take(256), md["toolName"])
            assertEquals(v256, md["identity.workloadId"])
            assertEquals(v257.take(256), md["attr_fallbackReason"])
            assertNull(md["attr_prompt"])

            val overlengthIdentityCtx =
                maxValidCtx.copy(
                    attributes = maxValidCtx.attributes + ("identity.workloadId" to v257),
                )
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    emitter.emit(EnforcementPoint.BEFORE_TOOL_EXECUTION, overlengthIdentityCtx, PolicyDecision.Allow)
                }
            }
        }
}
