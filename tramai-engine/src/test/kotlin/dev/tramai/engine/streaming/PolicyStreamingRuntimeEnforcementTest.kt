package dev.tramai.engine.streaming

import dev.tramai.core.annotations.AiService
import dev.tramai.core.annotations.Operation
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.memory.ChatMemory
import dev.tramai.core.memory.ConversationIdProvider
import dev.tramai.core.model.ClassifiedDocument
import dev.tramai.core.model.Message
import dev.tramai.core.model.ModelRegistry
import dev.tramai.core.model.ModelRegistrySettings
import dev.tramai.core.model.ModelRequest
import dev.tramai.core.model.ModelResponse
import dev.tramai.core.model.StreamChunk
import dev.tramai.core.observation.NoOpOperationInterceptor
import dev.tramai.core.observation.NoOpOperationObserver
import dev.tramai.core.policy.ClassificationSource
import dev.tramai.core.policy.DataClassification
import dev.tramai.core.policy.PolicyDecision
import dev.tramai.core.policy.PolicyEngine
import dev.tramai.core.provider.ModelProvider
import dev.tramai.core.provider.ProviderCapability
import dev.tramai.core.provider.ProviderRoutingPlan
import dev.tramai.core.provider.StreamCapable
import dev.tramai.engine.CircuitBreakerSettings
import dev.tramai.engine.DefaultEngineIdentitySource
import dev.tramai.engine.ModelRegistryEnforcer
import dev.tramai.engine.OperationDefinition
import dev.tramai.engine.PolicyEnforcementHelper
import dev.tramai.engine.ProviderCircuitBreaker
import dev.tramai.engine.ProviderRetryDelayPolicy
import dev.tramai.engine.RetryPolicySettings
import dev.tramai.engine.TokenBudgetSettings
import dev.tramai.engine.ToolRegistry
import dev.tramai.engine.budget.TokenBudgetCoordinator
import dev.tramai.engine.memory.ConversationMemoryCoordinator
import dev.tramai.engine.planning.OperationDefinitionCompiler
import dev.tramai.engine.planning.OperationFingerprintFactory
import dev.tramai.engine.planning.ServiceDefinitionCompiler
import dev.tramai.engine.provider.ProviderFallbackGate
import dev.tramai.engine.provider.ProviderGovernanceConfiguration
import dev.tramai.engine.provider.ProviderInvocationGate
import dev.tramai.engine.provider.ProviderResolutionGate
import dev.tramai.engine.provider.ProviderRetryPolicy
import dev.tramai.engine.tool.ToolExposureCoordinator
import dev.tramai.policy.dsl.PolicyIdentityRef
import dev.tramai.policy.dsl.eq
import dev.tramai.policy.dsl.factRef
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.runtime.PolicyBackedProviderMinimizationPolicy
import dev.tramai.policy.runtime.ProviderInputRuntimeSchema
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.security.ClassificationRoutingRule
import dev.tramai.security.ProviderRoutingConfiguration
import dev.tramai.security.ProviderTrustZone
import dev.tramai.security.governance.MinimizationObligation
import dev.tramai.security.governance.MinimizationOutcome
import dev.tramai.security.governance.MinimizationRequirement
import dev.tramai.security.governance.NamedTrustZone
import dev.tramai.security.governance.ObligationMinimizer
import dev.tramai.security.governance.ProviderDeployment
import dev.tramai.security.governance.ProviderMinimizationPolicy
import dev.tramai.security.governance.TrustZoneName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicBoolean

/**
 * PAC-4 Track D (streaming): actual runtime enforcement on the streaming provider path.
 *
 * These tests wire the real [PolicyBackedProviderMinimizationPolicy] adapter through the existing
 * host configuration path and drive the real [StreamingExecutionCoordinator], verifying provider
 * invocation counts and actual request contents for lazy collection and subscription.
 */
@Suppress("MaxLineLength")
class PolicyStreamingRuntimeEnforcementTest {
    private val scope = PolicyScopeRef(ScopeNamespace("test"), ScopeId("scope-1"))
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC)

    private val workloadIdentity =
        WorkloadDeploymentIdentity(
            WorkloadId("wl-1"),
            WorkloadConfigurationIdentity(ConfigurationId("cfg-1"), ConfigurationVersion("v1")),
            EnvironmentId("prod"),
            DeploymentId("dep-1"),
        )
    private val governedRun = GovernedRunIdentity(workloadIdentity, RunId("run-1"))

    private val euDeployment =
        ProviderDeployment("eu-prod", "openai", NamedTrustZone(TrustZoneName("eu-west"), ProviderTrustZone.EU_CLOUD))

    private fun policyIdentity() =
        PolicyIdentityRef(
            id = "pac-stream",
            scopeNamespace = scope.namespace.value,
            scopeId = scope.id.value,
            revision = "1",
            schemaIdentity = ProviderInputRuntimeSchema.identity,
        )

    private fun recordingMinimizer(marker: String): ObligationMinimizer =
        ObligationMinimizer { text ->
            val replaced = text.replace(marker, "[REDACTED]")
            MinimizationOutcome(replaced, if (replaced != text) 1 else 0, inspectionCompleted = true)
        }

    private fun allMinimizers(): Map<MinimizationObligation, ObligationMinimizer> =
        mapOf(
            MinimizationObligation.REDACT_PII to recordingMinimizer("pii-canary"),
            MinimizationObligation.REDACT_SECRETS to recordingMinimizer("sk-secret-12345"),
            MinimizationObligation.MINIMIZE_TO_POLICY to recordingMinimizer("policy-canary"),
        )

    private fun adapter(
        definition: dev.tramai.policy.model.PolicyDefinition,
        base: ProviderMinimizationPolicy,
    ) = PolicyBackedProviderMinimizationPolicy(base, definition, scope, allMinimizers(), clock)

    private fun routing(): ProviderRoutingConfiguration =
        ProviderRoutingConfiguration(
            enabled = true,
            workloadZones = mapOf(workloadIdentity to ProviderTrustZone.LOCAL),
            providerDeployments = mapOf(euDeployment.providerId to euDeployment),
            allowedZonePairs = setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD),
            rules =
                mapOf(
                    DataClassification.INTERNAL to
                        ClassificationRoutingRule(
                            allowedZones = setOf(ProviderTrustZone.LOCAL, ProviderTrustZone.EU_CLOUD),
                            allowedFallbackZones = setOf(ProviderTrustZone.EU_CLOUD),
                        ),
                ),
        )

    private fun denyDeploymentPolicy(deploymentId: String) =
        policy(policyIdentity()) {
            rule(
                "r-deny-deployment",
                ProviderInputRuntimeSchema.boundary.value,
                eq(
                    factRef(ProviderInputRuntimeSchema.factDeploymentId.value, StringPolicyType.STRING),
                    literal(deploymentId, StringPolicyType.STRING),
                ),
            ) {
                deny()
            }
        }

    private fun piiMinimizationPolicy() =
        policy(policyIdentity()) {
            rule(
                "r-pii",
                ProviderInputRuntimeSchema.boundary.value,
                literal(true, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN),
            ) {
                requireMinimization {
                    obligation(
                        ProviderInputRuntimeSchema.obligationRedactPii.value,
                        ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
                    )
                }
            }
        }

    // ── Streaming service and coordinator harness ───────────────────────────────────────

    @AiService
    private interface StreamingChatService {
        @Operation(prompt = "Answer", model = "logical-model")
        fun stream(input: ClassifiedDocument<String>): Flow<StreamChunk>
    }

    private fun operation(): OperationDefinition =
        ServiceDefinitionCompiler(
            OperationDefinitionCompiler(ToolRegistry(), null, OperationFingerprintFactory()),
        ).compile(StreamingChatService::class).operations.entries.single().value.definition

    private class RecordingStreamProvider(
        private val name: String,
    ) : ModelProvider,
        StreamCapable {
        val streamRequests = mutableListOf<ModelRequest>()

        override suspend fun complete(request: ModelRequest): ModelResponse = error("complete is not used")

        override fun stream(request: ModelRequest): Flow<StreamChunk> {
            streamRequests += request
            return flow {
                emit(StreamChunk.Token("tok"))
                emit(StreamChunk.Complete(""))
            }
        }

        override fun providerId(): String = name

        override fun supportsCapability(capability: ProviderCapability): Boolean = capability == ProviderCapability.STREAMING
    }

    private class NoOpChatMemory : ChatMemory {
        override fun get(conversationId: String): List<Message> = emptyList()

        override fun add(
            conversationId: String,
            messages: List<Message>,
        ) = Unit

        override fun add(
            conversationId: String,
            message: Message,
        ) = Unit

        override fun clear(conversationId: String) = Unit
    }

    private fun coordinator(
        routingPlan: ProviderRoutingPlan,
        governance: ProviderGovernanceConfiguration?,
    ): StreamingExecutionCoordinator {
        val budgetSettings = TokenBudgetSettings(hardMaxTokensPerOperation = 20)
        val policy = PolicyEngine { PolicyDecision.Allow }
        return StreamingExecutionCoordinator(
            runtime =
                StreamingEngineRuntime(
                    identitySource = DefaultEngineIdentitySource,
                    routingPlan = routingPlan,
                    lifecycleScope = CoroutineScope(Dispatchers.Default),
                    isClosed = AtomicBoolean(false),
                    serviceTypeName = "test.StreamingService",
                    qualifiedServiceName = "test.StreamingService",
                ),
            services =
                StreamingCoordinationServices(
                    operationObserver = NoOpOperationObserver,
                    operationInterceptor = NoOpOperationInterceptor,
                    toolExposureCoordinator =
                        ToolExposureCoordinator(
                            ToolRegistry(),
                            PolicyEnforcementHelper(policy, AtomicBoolean(false)),
                        ),
                    conversationMemoryCoordinator =
                        ConversationMemoryCoordinator(NoOpChatMemory(), ConversationIdProvider { "cid" }),
                    tokenBudgetCoordinator = TokenBudgetCoordinator(budgetSettings),
                    modelRegistryEnforcer =
                        ModelRegistryEnforcer(
                            object : ModelRegistry {
                                override suspend fun findApprovedModel(
                                    providerId: String,
                                    modelName: String,
                                ) = dev.tramai.core.model.RegisteredModel(
                                    "id",
                                    providerId,
                                    modelName,
                                    "r1",
                                    dev.tramai.core.model.ModelArtifactDigest
                                        .of("sha256:${"a".repeat(64)}"),
                                    true,
                                )
                            },
                            ModelRegistrySettings(enabled = true),
                        ),
                ),
            gates =
                StreamingCallGates(
                    beforeResolution = ProviderResolutionGate { _, _, _ -> },
                    beforeInvocation = ProviderInvocationGate { _, _, _, _ -> },
                    fallbackGate = ProviderFallbackGate { _ -> },
                    beforeResponseReturn = StreamingBeforeResponseReturnGate { _, _, _ -> },
                ),
            failurePolicy =
                StreamingFailurePolicy(
                    circuitBreaker = ProviderCircuitBreaker(CircuitBreakerSettings()),
                    retryPolicy =
                        ProviderRetryPolicy(ProviderRetryDelayPolicy(RetryPolicySettings(jitterRatio = 0.0)) { 0.0 }),
                ),
            governance = governance,
        )
    }

    private fun streamRequest(classification: DataClassification = DataClassification.INTERNAL) =
        StreamingExecutionRequest(
            operation(),
            listOf(
                ClassifiedDocument(
                    "input pii-canary and sk-secret-12345",
                    classification,
                    ClassificationSource.DECLARED,
                ),
            ),
            TokenBudgetCoordinator(TokenBudgetSettings(hardMaxTokensPerOperation = 20)).createTracker(),
            "cid",
            governedRun,
        )

    private fun plan(provider: ModelProvider): ProviderRoutingPlan =
        ProviderRoutingPlan
            .builder()
            .provider("openai", provider)
            .model("logical-model", "openai")
            .defaultProvider("openai")
            .build()

    // ── D02: streaming invocation denied by PAC produces zero transport calls ───────────

    @Test
    fun `D02 streaming invocation denied by PAC produces zero provider transport calls including lazy collection`() {
        runBlocking {
            val provider = RecordingStreamProvider("openai")
            val configured =
                routing().withMinimization(
                    minimizationPolicy =
                        adapter(
                            denyDeploymentPolicy("eu-prod"),
                            ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val governance = ProviderGovernanceConfiguration.from(configured)
            val coord = coordinator(plan(provider), governance)

            // The flow is lazy: even collecting it must not reach the provider, because the
            // governed release refuses before any stream subscription.
            val chunks = runCatching { coord.execute(streamRequest()).toList() }
            assertTrue(chunks.isFailure)
            assertEquals(0, provider.streamRequests.size)
        }
    }

    // ── D04: streaming invocation with PAC obligations sends only the projected request ──

    @Test
    fun `D04 streaming invocation with PAC obligation sends only projected request`() {
        runBlocking {
            val provider = RecordingStreamProvider("openai")
            // The existing base requires REDACT_SECRETS and PAC adds REDACT_PII: both obligations
            // must be enforced together on the streaming path.
            val configured =
                routing().withMinimization(
                    minimizationPolicy =
                        adapter(
                            piiMinimizationPolicy(),
                            ProviderMinimizationPolicy { _, _ ->
                                MinimizationRequirement.Required(
                                    setOf(MinimizationObligation.REDACT_SECRETS),
                                )
                            },
                        ),
                    minimizers = allMinimizers(),
                )
            val governance = ProviderGovernanceConfiguration.from(configured)
            val coord = coordinator(plan(provider), governance)

            val chunks = coord.execute(streamRequest()).toList()
            // The stream completed normally.
            assertEquals(listOf(StreamChunk.Token("tok"), StreamChunk.Complete("")), chunks)
            assertEquals(1, provider.streamRequests.size)
            val sent = provider.streamRequests.single()
            val content = sent.messages.last().content
            // Both the existing and the PAC-added minimization transformations were applied:
            // neither canary reaches the provider.
            assertFalse(content.contains("pii-canary"))
            assertFalse(content.contains("sk-secret-12345"))
            assertTrue(content.endsWith("input [REDACTED] and [REDACTED]"))
        }
    }

    // ── D11 (streaming): existing non-PAC configuration retains prior behaviour ─────────

    @Test
    fun `D11 streaming non-PAC configuration retains prior behaviour`() {
        runBlocking {
            val provider = RecordingStreamProvider("openai")
            val configured =
                routing().withMinimization(
                    minimizationPolicy = ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted },
                    minimizers = allMinimizers(),
                )
            val governance = ProviderGovernanceConfiguration.from(configured)
            val coord = coordinator(plan(provider), governance)

            val chunks = coord.execute(streamRequest()).toList()
            assertEquals(listOf(StreamChunk.Token("tok"), StreamChunk.Complete("")), chunks)
            assertEquals(1, provider.streamRequests.size)
            // Raw permitted: the input crosses unchanged.
            assertTrue(
                provider.streamRequests
                    .single()
                    .messages
                    .last()
                    .content
                    .contains("pii-canary"),
            )
        }
    }

    // ── E05 (streaming): denial evidence records the selected deployment and attempt ────

    @Test
    fun `E05 streaming denial records evidence for the selected deployment and attempt`() {
        runBlocking {
            val provider = RecordingStreamProvider("openai")
            val recorded = mutableListOf<dev.tramai.engine.provider.ProviderInputReleaseEvidence>()
            val configured =
                routing().withMinimization(
                    minimizationPolicy =
                        adapter(
                            denyDeploymentPolicy("eu-prod"),
                            ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val governance =
                ProviderGovernanceConfiguration.from(configured)!!.apply {
                    releaseEvidenceRecorder =
                        dev.tramai.engine.provider
                            .ProviderInputReleaseEvidenceRecorder { recorded.add(it) }
                }
            val coord = coordinator(plan(provider), governance)

            val chunks = runCatching { coord.execute(streamRequest()).toList() }
            assertTrue(chunks.isFailure)
            assertEquals(0, provider.streamRequests.size)
            val ev = recorded.single()
            assertEquals(dev.tramai.engine.provider.ProviderInputReleaseOutcome.DENIED, ev.outcome)
            assertEquals("MISSING_RELEASE_POLICY", ev.reasonCode)
            assertEquals("eu-prod", ev.selectedDeploymentId)
            assertEquals("run-1", ev.runId)
            // The streaming governed path supplies the production attempt identity through the
            // same AttemptCounter mechanism as the synchronous path (StreamingGovernedWalk).
            assertEquals(0, ev.attempt)
            assertFalse(ev.toString().contains("pii-canary"))
        }
    }
}
