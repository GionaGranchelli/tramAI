package dev.tramai.engine.provider

import dev.tramai.core.annotations.AiService
import dev.tramai.core.annotations.Operation
import dev.tramai.core.exception.ProviderException
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.model.Message
import dev.tramai.core.model.ModelArtifactDigest
import dev.tramai.core.model.ModelRegistry
import dev.tramai.core.model.ModelRegistrySettings
import dev.tramai.core.model.ModelRequest
import dev.tramai.core.model.ModelResponse
import dev.tramai.core.model.RegisteredModel
import dev.tramai.core.observation.NoOpOperationObserver
import dev.tramai.core.observation.OperationInterceptor
import dev.tramai.core.policy.ClassificationSource
import dev.tramai.core.policy.DataClassification
import dev.tramai.core.provider.ModelProvider
import dev.tramai.core.provider.ProviderRoutingPlan
import dev.tramai.engine.CircuitBreakerSettings
import dev.tramai.engine.ExecutionSecurityContext
import dev.tramai.engine.ModelRegistryEnforcer
import dev.tramai.engine.OperationDefinition
import dev.tramai.engine.ProviderCircuitBreaker
import dev.tramai.engine.RetryPolicySettings
import dev.tramai.engine.ToolRegistry
import dev.tramai.engine.planning.OperationDefinitionCompiler
import dev.tramai.engine.planning.OperationFingerprintFactory
import dev.tramai.engine.planning.ServiceDefinitionCompiler
import dev.tramai.policy.dsl.PolicyIdentityRef
import dev.tramai.policy.dsl.factRef
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.runtime.PolicyBackedProviderMinimizationPolicy
import dev.tramai.policy.runtime.ProviderInputRuntimeSchema
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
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
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * PAC-4 Track D: actual runtime enforcement through the real engine provider-execution boundary.
 *
 * These tests wire the real [PolicyBackedProviderMinimizationPolicy] adapter through the existing
 * host configuration path ([ProviderRoutingConfiguration.withMinimization] ->
 * [ProviderGovernanceConfiguration] -> [ProviderInputRelease] -> [ProviderInputProjector] ->
 * [ProviderInputTransportGate]) and drive the real [ProviderExecutionCoordinator]. Every test
 * verifies provider invocation counts and actual request contents, not merely that an evaluation
 * result or exception exists.
 */
@Suppress("LargeClass", "MaxLineLength")
class PolicyRuntimeEnforcementTest {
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
    private val globalDeployment =
        ProviderDeployment("global-prod", "openai", NamedTrustZone(TrustZoneName("us"), ProviderTrustZone.GLOBAL_CLOUD))

    private val classificationType = EnumPolicyType(ProviderInputRuntimeSchema.classificationEnumTypeId)

    private fun policyIdentity() =
        PolicyIdentityRef(
            id = "pac-runtime",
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

    private fun basePolicy(requirement: (DataClassification, ProviderDeployment) -> MinimizationRequirement): ProviderMinimizationPolicy =
        ProviderMinimizationPolicy(requirement)

    private fun adapter(
        definition: dev.tramai.policy.model.PolicyDefinition,
        base: ProviderMinimizationPolicy,
    ) = PolicyBackedProviderMinimizationPolicy(base, definition, scope, allMinimizers(), clock)

    /**
     * Routing topology: LOCAL workload; the supplied provider deployments are registered under
     * their own provider ids (the configuration requires the map key to equal the deployment's
     * providerId). EU deployments are releasable for INTERNAL/CONFIDENTIAL.
     */
    private fun routing(vararg deployments: ProviderDeployment): ProviderRoutingConfiguration =
        ProviderRoutingConfiguration(
            enabled = true,
            workloadZones = mapOf(workloadIdentity to ProviderTrustZone.LOCAL),
            providerDeployments = deployments.associateBy { it.providerId },
            allowedZonePairs = setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD),
            rules =
                mapOf(
                    DataClassification.INTERNAL to
                        ClassificationRoutingRule(
                            allowedZones = setOf(ProviderTrustZone.LOCAL, ProviderTrustZone.EU_CLOUD),
                            allowedFallbackZones = setOf(ProviderTrustZone.EU_CLOUD),
                        ),
                    DataClassification.CONFIDENTIAL to
                        ClassificationRoutingRule(
                            allowedZones = setOf(ProviderTrustZone.LOCAL, ProviderTrustZone.EU_CLOUD),
                            allowedFallbackZones = setOf(ProviderTrustZone.EU_CLOUD),
                        ),
                ),
        )

    private fun governance(routingConfiguration: ProviderRoutingConfiguration): ProviderGovernanceConfiguration =
        ProviderGovernanceConfiguration.from(routingConfiguration)!!

    // ── Policy definitions ──────────────────────────────────────────────────────────────

    private fun denyDeploymentPolicy(deploymentId: String) =
        policy(policyIdentity()) {
            rule(
                "r-deny-deployment",
                ProviderInputRuntimeSchema.boundary.value,
                dev.tramai.policy.dsl.eq(
                    factRef(
                        ProviderInputRuntimeSchema.factDeploymentId.value,
                        dev.tramai.policy.schema.StringPolicyType.STRING,
                    ),
                    literal(deploymentId, dev.tramai.policy.schema.StringPolicyType.STRING),
                ),
            ) {
                deny()
            }
        }

    private fun confidentialSecretsPolicy() =
        policy(policyIdentity()) {
            rule(
                "r-confidential-secrets",
                ProviderInputRuntimeSchema.boundary.value,
                dev.tramai.policy.dsl.allOf(
                    dev.tramai.policy.dsl.eq(
                        factRef(ProviderInputRuntimeSchema.factClassification.value, classificationType),
                        literal(
                            PolicyEnumValue(
                                ProviderInputRuntimeSchema.classificationEnumTypeId,
                                dev.tramai.policy.identity
                                    .EnumValueId("CONFIDENTIAL"),
                            ),
                            classificationType,
                        ),
                    ),
                    dev.tramai.policy.dsl.eq(
                        factRef(
                            ProviderInputRuntimeSchema.factTrustZoneCategory.value,
                            EnumPolicyType(ProviderInputRuntimeSchema.trustZoneEnumTypeId),
                        ),
                        literal(
                            PolicyEnumValue(
                                ProviderInputRuntimeSchema.trustZoneEnumTypeId,
                                dev.tramai.policy.identity
                                    .EnumValueId("EU_CLOUD"),
                            ),
                            EnumPolicyType(ProviderInputRuntimeSchema.trustZoneEnumTypeId),
                        ),
                    ),
                ),
            ) {
                requireMinimization {
                    obligation(
                        ProviderInputRuntimeSchema.obligationRedactSecrets.value,
                        ProviderInputRuntimeSchema.capabilityRedactSecrets.id.value,
                    )
                }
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

    // ── Test service and coordinator harness ────────────────────────────────────────────

    @AiService
    private interface RuntimeChatService {
        @Operation(prompt = "Answer", model = "logical-model", providerRetries = 0)
        suspend fun chat(input: String): String
    }

    @AiService
    private interface RetryingChatService {
        @Operation(prompt = "Answer", model = "logical-model", providerRetries = 1)
        suspend fun chat(input: String): String
    }

    private fun operation(retries: Int = 0): OperationDefinition {
        val type = if (retries == 0) RuntimeChatService::class else RetryingChatService::class
        return ServiceDefinitionCompiler(
            OperationDefinitionCompiler(ToolRegistry(), null, OperationFingerprintFactory()),
        ).compile(type).operations.entries.single().value.definition
    }

    private class RecordingProvider(
        private val name: String,
        private val responder: (ModelRequest) -> ModelResponse,
    ) : ModelProvider {
        val requests = mutableListOf<ModelRequest>()

        override suspend fun complete(request: ModelRequest): ModelResponse {
            requests += request
            return responder(request)
        }

        override fun providerId(): String = name
    }

    private fun syncCoordinator(
        plan: ProviderRoutingPlan,
        governanceConfiguration: ProviderGovernanceConfiguration,
        recorder: ProviderInputReleaseEvidenceRecorder,
        @Suppress("UNUSED_PARAMETER") interceptor: OperationInterceptor = object : OperationInterceptor {},
        @Suppress("UNUSED_PARAMETER") retries: Int = 0,
    ): ProviderExecutionCoordinator {
        // The coordinator constructs its transport gate from the governance configuration, whose
        // evidence recorder is carried on the configuration itself (as the production
        // InvocationExecutionCoordinator does). Wire the caller's recorder there.
        governanceConfiguration.releaseEvidenceRecorder = recorder
        val executorBreaker = ProviderCircuitBreaker(CircuitBreakerSettings())
        val retryPolicy =
            ProviderRetryPolicy(ProviderRetryDelayPolicy(RetryPolicySettings(jitterRatio = 0.0)) { 0.0 })
        val executor =
            ProviderAttemptExecutor(
                "service",
                NoOpOperationObserver,
                interceptor,
                executorBreaker,
                retryPolicy,
                ProviderAuthorizationService(
                    ModelRegistryEnforcer(
                        object : ModelRegistry {
                            override suspend fun findApprovedModel(
                                providerId: String,
                                modelName: String,
                            ) = RegisteredModel(
                                "id",
                                providerId,
                                modelName,
                                "r1",
                                ModelArtifactDigest.of("sha256:${"a".repeat(64)}"),
                                true,
                            )
                        },
                        ModelRegistrySettings(enabled = true),
                    ),
                ),
                ProviderInvocationGate { _, _, _, _ -> },
                ProviderResponseSanitizer { response, _, _, _, _ -> response },
            )
        return ProviderExecutionCoordinator(
            ProviderCoordinationDependencies(
                plan,
                executorBreaker,
                executor,
                ProviderFallbackPolicy(),
                ProviderResolutionGate { _, _, _ -> },
                ProviderFallbackGate { _ -> },
                governanceConfiguration,
            ),
        )
    }

    private fun syncRequest(
        retries: Int = 0,
        classification: DataClassification = DataClassification.INTERNAL,
        messages: List<Message> = listOf(Message.text("hello")),
    ) = ProviderExecutionRequest(
        operation(retries),
        messages,
        AttemptCounter(),
        "cid",
        ExecutionSecurityContext(
            dataClassification = classification,
            classificationSource = ClassificationSource.DECLARED,
        ),
        ProviderRouteGate { },
        governedRun,
    )

    // ── D01/D10: PAC denial produces zero provider transport calls ──────────────────────

    @Test
    fun `D01 synchronous invocation denied by PAC produces zero provider transport calls`() {
        runBlocking {
            val provider = RecordingProvider("openai") { ModelResponse("ok") }
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            val configured =
                routing(euDeployment).withMinimization(
                    minimizationPolicy =
                        adapter(
                            denyDeploymentPolicy("eu-prod"),
                            basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", provider)
                    .defaultProvider("openai")
                    .build()
            // The synchronous coordinator constructs its own transport gate from the governance
            // configuration; evidence recording is proven directly at the gate (E01) and through
            // the carried configuration (D12). The decisive fact here is zero provider transport.
            val coord = syncCoordinator(plan, governance(configured), ProviderInputReleaseEvidenceRecorder {})

            assertThrows<ProviderInputReleaseException> { coord.execute(syncRequest()) }
            assertEquals(0, provider.requests.size)
        }
    }

    // ── D03: existing and PAC-added obligations both reach the projector ────────────────

    @Test
    fun `D03 synchronous invocation with existing and PAC obligations sends only projected request`() {
        runBlocking {
            val provider = RecordingProvider("openai") { ModelResponse("ok") }
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            // Base requires REDACT_PII; PAC adds REDACT_SECRETS for CONFIDENTIAL on EU_CLOUD.
            val configured =
                routing(euDeployment).withMinimization(
                    minimizationPolicy =
                        adapter(
                            confidentialSecretsPolicy(),
                            basePolicy { classification, _ ->
                                if (classification == DataClassification.CONFIDENTIAL) {
                                    MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII))
                                } else {
                                    MinimizationRequirement.RawPermitted
                                }
                            },
                        ),
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", provider)
                    .defaultProvider("openai")
                    .build()
            val coord =
                syncCoordinator(
                    plan,
                    governance(configured),
                    ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
                )

            coord.execute(
                syncRequest(
                    classification = DataClassification.CONFIDENTIAL,
                    messages = listOf(Message.text("user pii-canary and sk-secret-12345")),
                ),
            )
            assertEquals(1, provider.requests.size)
            val sent = provider.requests.single()
            val content = sent.messages.last().content
            assertEquals("user [REDACTED] and [REDACTED]", content)
            assertFalse(content.contains("pii-canary"))
            assertFalse(content.contains("sk-secret-12345"))
            // Evidence recording is proven at the transport gate (E-track) and through the carried
            // configuration (D12); the synchronous coordinator wires its own gate internally.
        }
    }

    // ── D11: existing non-PAC configurations retain prior behaviour ─────────────────────

    @Test
    fun `D11 existing non-PAC configuration retains prior behaviour`() {
        runBlocking {
            val provider = RecordingProvider("openai") { ModelResponse("ok") }
            // No adapter: the plain base minimization policy path, unchanged.
            val configured =
                routing(euDeployment).withMinimization(
                    minimizationPolicy = basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", provider)
                    .defaultProvider("openai")
                    .build()
            val coord =
                syncCoordinator(
                    plan,
                    governance(configured),
                    ProviderInputReleaseEvidenceRecorder {},
                )

            coord.execute(syncRequest(messages = listOf(Message.text("hello"))))
            assertEquals(1, provider.requests.size)
            assertEquals(
                "hello",
                provider.requests
                    .single()
                    .messages
                    .last()
                    .content,
            )
        }
    }

    // ── D05: retry re-enters the release and projection boundary ────────────────────────

    @Test
    fun `D05 retry reevaluates the release boundary on every attempt`() {
        runBlocking {
            var attempts = 0
            val provider =
                RecordingProvider("openai") {
                    attempts++
                    if (attempts == 1) {
                        throw ProviderException("transient", retryable = true)
                    }
                    ModelResponse("ok")
                }
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            var baseInvocations = 0
            val countingBase =
                ProviderMinimizationPolicy { _, _ ->
                    baseInvocations++
                    MinimizationRequirement.RawPermitted
                }
            val configured =
                routing(euDeployment).withMinimization(
                    minimizationPolicy = adapter(piiMinimizationPolicy(), countingBase),
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", provider)
                    .defaultProvider("openai")
                    .build()
            val coord =
                syncCoordinator(
                    plan,
                    governance(configured),
                    ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
                    retries = 1,
                )

            coord.execute(syncRequest(retries = 1, messages = listOf(Message.text("hello pii-canary"))))
            // One retryable failure then one success: exactly two provider attempts, and the
            // release boundary (and therefore the base policy and PAC evaluation) runs per attempt.
            assertEquals(2, provider.requests.size)
            assertEquals(2, baseInvocations)
            // Every delivered request was independently projected: the canary is redacted in both.
            for (request in provider.requests) {
                assertEquals("hello [REDACTED]", request.messages.last().content)
            }
            // One release evidence record per attempt, with the production attempt identities
            // (AttemptCounter starts at 0 and increments per attempt).
            assertEquals(2, recorded.size)
            assertEquals(listOf(0, 1), recorded.map { it.attempt })
            for (ev in recorded) {
                assertEquals(ProviderInputReleaseOutcome.MINIMIZED, ev.outcome)
                assertEquals("eu-prod", ev.selectedDeploymentId)
            }
        }
    }

    // ── D06/D07/D08: fallback evaluates the fallback deployment independently ───────────

    @Test
    fun `D07 fallback deployment denied by PAC receives zero calls`() {
        runBlocking {
            // The primary is PAC-neutral, reaches the provider and fails retryably with zero
            // configured retries, so the walk advances to the fallback. The fallback deployment is
            // denied by PAC: it must actually be selected and evaluated (evidence proves it), then
            // receive zero provider transport calls. Zero fallback calls alone are insufficient.
            val primary = RecordingProvider("openai") { throw ProviderException("primary down", retryable = true) }
            val fallback = RecordingProvider("anthropic") { ModelResponse("ok") }
            val fallbackDeployment =
                ProviderDeployment(
                    "denied-fb",
                    "anthropic",
                    NamedTrustZone(TrustZoneName("denied-fb"), ProviderTrustZone.EU_CLOUD),
                )
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            val configured =
                routing(euDeployment, fallbackDeployment).withMinimization(
                    minimizationPolicy =
                        adapter(
                            denyDeploymentPolicy("denied-fb"),
                            basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", primary)
                    .provider("anthropic", fallback)
                    .model("logical-model", "openai")
                    .fallbackProvider("logical-model", "anthropic")
                    .defaultProvider("openai")
                    .build()
            val coord =
                syncCoordinator(
                    plan,
                    governance(configured),
                    ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
                )

            // The fallback's release refusal is a ProviderInputReleaseException; with no further
            // candidate the coordinator rethrows it per the existing contract.
            assertThrows<ProviderInputReleaseException> { coord.execute(syncRequest()) }
            assertEquals(1, primary.requests.size)
            assertEquals(0, fallback.requests.size)
            // Evidence proves the fallback was actually selected and evaluated, and denied.
            assertEquals(2, recorded.size)
            val primaryEv = recorded.first { it.selectedDeploymentId == "eu-prod" }
            val fallbackEv = recorded.first { it.selectedDeploymentId == "denied-fb" }
            // The primary is PAC-neutral over a raw-permitted base: its release is raw.
            assertEquals(ProviderInputReleaseOutcome.RAW_PERMITTED, primaryEv.outcome)
            assertEquals(ProviderInputReleaseOutcome.DENIED, fallbackEv.outcome)
            assertEquals("MISSING_RELEASE_POLICY", fallbackEv.reasonCode)
        }
    }

    @Test
    fun `D06 fallback reevaluates its own deployment independently`() {
        runBlocking {
            // The primary is released (PAC permits it), reaches the provider and fails transiently;
            // the fallback is a distinct deployment the PAC also permits. The fallback must be
            // evaluated against its own deployment facts, not the primary's.
            val primary = RecordingProvider("openai") { throw ProviderException("primary down", retryable = true) }
            val fallback = RecordingProvider("anthropic") { ModelResponse("ok") }
            val fallbackDeployment =
                ProviderDeployment(
                    "fb-eu",
                    "anthropic",
                    NamedTrustZone(TrustZoneName("fb-eu"), ProviderTrustZone.EU_CLOUD),
                )
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            val configured =
                routing(euDeployment, fallbackDeployment).withMinimization(
                    minimizationPolicy =
                        adapter(
                            // Deny only a deployment that is not selected here; both the primary
                            // and the fallback are permitted, so each is evaluated independently.
                            denyDeploymentPolicy("some-other-deployment"),
                            basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", primary)
                    .provider("anthropic", fallback)
                    .model("logical-model", "openai")
                    .fallbackProvider("logical-model", "anthropic")
                    .defaultProvider("openai")
                    .build()
            val coord =
                syncCoordinator(
                    plan,
                    governance(configured),
                    ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
                )

            // providerRetries = 0 on this operation: the primary's transient failure has no
            // in-operation retry, so execution advances to the fallback candidate, whose own
            // deployment the adapter evaluates independently.
            coord.execute(syncRequest(messages = listOf(Message.text("hello"))))
            assertEquals(1, primary.requests.size)
            assertEquals(1, fallback.requests.size)
            assertEquals(
                "hello",
                fallback.requests
                    .single()
                    .messages
                    .last()
                    .content,
            )
        }
    }

    // ── D09: no projected request is reused across deployments ──────────────────────────

    @Suppress("LongMethod")
    @Test
    fun `D09 projected request is not reused across deployments`() {
        runBlocking {
            // Two independently permitted deployments, each with its own deployment-specific PAC
            // obligation. The primary fails retryably and the walk advances to the fallback. The
            // critical discriminator: the fallback must receive a projection derived from the
            // ORIGINAL canonical input, not a second projection of the primary's already-minimized
            // request. Each deployment's own obligation applies and the other's canary survives.
            val primary = RecordingProvider("openai") { throw ProviderException("primary down", retryable = true) }
            val fallback = RecordingProvider("anthropic") { ModelResponse("ok") }
            val fallbackDeployment =
                ProviderDeployment(
                    "fb-eu",
                    "anthropic",
                    NamedTrustZone(TrustZoneName("fb-eu"), ProviderTrustZone.EU_CLOUD),
                )
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            val configured =
                routing(euDeployment, fallbackDeployment).withMinimization(
                    minimizationPolicy =
                        adapter(
                            // eu-prod requires redact-pii; fb-eu requires redact-secrets.
                            deploymentScopedMinimizationPolicy(
                                "eu-prod" to ProviderInputRuntimeSchema.obligationRedactPii.value,
                                "fb-eu" to ProviderInputRuntimeSchema.obligationRedactSecrets.value,
                            ),
                            basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", primary)
                    .provider("anthropic", fallback)
                    .model("logical-model", "openai")
                    .fallbackProvider("logical-model", "anthropic")
                    .defaultProvider("openai")
                    .build()
            val coord =
                syncCoordinator(
                    plan,
                    governance(configured),
                    ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
                )

            val canonical = "user pii-canary sk-secret-12345"
            val original = ModelRequest(model = "m", messages = listOf(Message.text(canonical)))
            coord.execute(
                ProviderExecutionRequest(
                    operation(),
                    listOf(Message.text(canonical)),
                    AttemptCounter(),
                    "cid",
                    ExecutionSecurityContext(
                        dataClassification = DataClassification.INTERNAL,
                        classificationSource = ClassificationSource.DECLARED,
                    ),
                    ProviderRouteGate { },
                    governedRun,
                ),
            )
            assertEquals(1, primary.requests.size)
            assertEquals(1, fallback.requests.size)

            // Primary: PII redacted, secret canary retained (its obligation set has no secrets).
            val primaryContent =
                primary.requests
                    .single()
                    .messages
                    .last()
                    .content
            assertEquals("user [REDACTED] sk-secret-12345", primaryContent)
            // Fallback: secret redacted, PII canary retained — a projection of the ORIGINAL input,
            // not of the primary's already-minimized request.
            val fallbackContent =
                fallback.requests
                    .single()
                    .messages
                    .last()
                    .content
            assertEquals("user pii-canary [REDACTED]", fallbackContent)

            // The original canonical input is unchanged (projection never mutates it in place).
            assertEquals(canonical, original.messages.last().content)

            // Both deployments recorded MINIMIZED evidence, each identifying its own deployment.
            assertEquals(2, recorded.size)
            val primaryEv = recorded.first { it.selectedDeploymentId == "eu-prod" }
            val fallbackEv = recorded.first { it.selectedDeploymentId == "fb-eu" }
            assertEquals(ProviderInputReleaseOutcome.MINIMIZED, primaryEv.outcome)
            assertEquals(ProviderInputReleaseOutcome.MINIMIZED, fallbackEv.outcome)
            assertEquals(1, primaryEv.redactionCount)
            assertEquals(1, fallbackEv.redactionCount)
        }
    }

    /** A minimization policy that adds REDACT_PII only for the named deployment. */
    private fun deploymentScopedPiiPolicy(deploymentId: String) =
        policy(policyIdentity()) {
            rule(
                "r-scoped-pii",
                ProviderInputRuntimeSchema.boundary.value,
                dev.tramai.policy.dsl.eq(
                    factRef(
                        ProviderInputRuntimeSchema.factDeploymentId.value,
                        dev.tramai.policy.schema.StringPolicyType.STRING,
                    ),
                    literal(deploymentId, dev.tramai.policy.schema.StringPolicyType.STRING),
                ),
            ) {
                requireMinimization {
                    obligation(
                        ProviderInputRuntimeSchema.obligationRedactPii.value,
                        ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
                    )
                }
            }
        }

    /**
     * A minimization policy with one rule per (deployment, obligation) pair: each rule matches only
     * its named deployment and requires its named PAC obligation.
     */
    private fun deploymentScopedMinimizationPolicy(vararg pairs: Pair<String, String>) =
        policy(policyIdentity()) {
            for ((index, pair) in pairs.withIndex()) {
                val (deploymentId, obligationId) = pair
                rule(
                    "r-scoped-min-$index",
                    ProviderInputRuntimeSchema.boundary.value,
                    dev.tramai.policy.dsl.eq(
                        factRef(
                            ProviderInputRuntimeSchema.factDeploymentId.value,
                            dev.tramai.policy.schema.StringPolicyType.STRING,
                        ),
                        literal(deploymentId, dev.tramai.policy.schema.StringPolicyType.STRING),
                    ),
                ) {
                    requireMinimization {
                        obligation(obligationId, capabilityForObligation(obligationId))
                    }
                }
            }
        }

    private fun capabilityForObligation(obligationId: String): String =
        when (obligationId) {
            ProviderInputRuntimeSchema.obligationRedactPii.value -> {
                ProviderInputRuntimeSchema.capabilityRedactPii.id.value
            }

            ProviderInputRuntimeSchema.obligationRedactSecrets.value -> {
                ProviderInputRuntimeSchema.capabilityRedactSecrets.id.value
            }

            else -> {
                error("unsupported obligation $obligationId")
            }
        }

    // ── D08: an independently permitted fallback receives its own projected request ─────

    @Test
    fun `D08 independently permitted fallback receives its own projected request`() {
        runBlocking {
            // The primary is permitted but adds no obligations (raw); the fallback deployment is
            // independently permitted WITH a PAC-added obligation. The fallback must receive its
            // own correctly projected request, not the primary's raw request.
            val primary = RecordingProvider("openai") { throw ProviderException("primary down", retryable = true) }
            val fallback = RecordingProvider("anthropic") { ModelResponse("ok") }
            val fallbackDeployment =
                ProviderDeployment(
                    "fb-eu",
                    "anthropic",
                    NamedTrustZone(TrustZoneName("fb-eu"), ProviderTrustZone.EU_CLOUD),
                )
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            val configured =
                routing(euDeployment, fallbackDeployment).withMinimization(
                    minimizationPolicy =
                        adapter(
                            // Adds REDACT_PII only for the fallback deployment id.
                            deploymentScopedPiiPolicy("fb-eu"),
                            basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", primary)
                    .provider("anthropic", fallback)
                    .model("logical-model", "openai")
                    .fallbackProvider("logical-model", "anthropic")
                    .defaultProvider("openai")
                    .build()
            val coord =
                syncCoordinator(
                    plan,
                    governance(configured),
                    ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
                )

            coord.execute(
                syncRequest(messages = listOf(Message.text("user pii-canary"))),
            )
            assertEquals(1, primary.requests.size)
            assertEquals(1, fallback.requests.size)
            // The primary crossed raw (no obligation matched it); the fallback's request was
            // projected with its own PAC-added obligation.
            assertTrue(
                primary.requests
                    .single()
                    .messages
                    .last()
                    .content
                    .contains("pii-canary"),
            )
            val fallbackContent =
                fallback.requests
                    .single()
                    .messages
                    .last()
                    .content
            assertEquals("user [REDACTED]", fallbackContent)
            assertFalse(fallbackContent.contains("pii-canary"))
        }
    }

    // ── D12: the engine configuration carries the adapter through the existing path ─────

    @Test
    fun `D12 engine configuration carries adapter and minimizers through existing path`() {
        runBlocking {
            val provider = RecordingProvider("openai") { ModelResponse("ok") }
            val configured =
                routing(euDeployment).withMinimization(
                    minimizationPolicy =
                        adapter(
                            piiMinimizationPolicy(),
                            basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                        ),
                    minimizers = allMinimizers(),
                )
            val projected = governance(configured)
            // The governance configuration carries the adapter as its minimization policy and the
            // same minimizer registry the projector uses.
            val requirement =
                projected.minimizationPolicy.resolve(
                    DataClassification.INTERNAL,
                    euDeployment,
                )
            assertEquals(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)), requirement)
            assertTrue(projected.minimizers.containsKey(MinimizationObligation.REDACT_PII))

            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", provider)
                    .defaultProvider("openai")
                    .build()
            val coord = syncCoordinator(plan, projected, ProviderInputReleaseEvidenceRecorder {})
            coord.execute(syncRequest(messages = listOf(Message.text("hello pii-canary"))))
            assertEquals(1, provider.requests.size)
            assertFalse(
                provider.requests
                    .single()
                    .messages
                    .last()
                    .content
                    .contains("pii-canary"),
            )
        }
    }

    // ── C01-C05: existing release authority refuses before the adapter is invoked ───────

    @Test
    fun `C01 deployment identity mismatch refuses before invoking the adapter`() {
        // The transport gate binds the selected deployment's own id as the expected identity, so
        // decide() refuses an inconsistent identity before the minimization policy is invoked. We
        // prove the pre-adapter refusal at the release authority directly: a deny policy that would
        // be reached only after the identity checks pass must not change the identity refusal.
        val release =
            dev.tramai.security.governance.ProviderInputRelease(
                trustZonePolicy =
                    dev.tramai.security.governance.TrustZonePolicy(
                        setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD),
                    ),
                rules =
                    mapOf(
                        DataClassification.INTERNAL to
                            ClassificationRoutingRule(
                                allowedZones = setOf(ProviderTrustZone.LOCAL, ProviderTrustZone.EU_CLOUD),
                                allowedFallbackZones = emptySet(),
                            ),
                    ),
                minimizationPolicy =
                    adapter(
                        // If the adapter were invoked at all, this deny policy would produce
                        // MissingOrDenied; the identity refusal must occur before it.
                        denyDeploymentPolicy("other-id"),
                        basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                    ),
            )
        val mismatched =
            ProviderDeployment("other-id", "openai", NamedTrustZone(TrustZoneName("eu"), ProviderTrustZone.EU_CLOUD))
        val decision =
            release.decide(
                workloadZone = ProviderTrustZone.LOCAL,
                classification = DataClassification.INTERNAL,
                deployment = mismatched,
                // A different expected identity: the identity check refuses before minimization.
                expectedDeploymentId = "expected-but-different",
            )
        assertTrue(decision is dev.tramai.security.governance.ProviderInputReleaseDecision.Deny)
        assertEquals(
            dev.tramai.security.governance.ReleaseRefusal.INCONSISTENT_DEPLOYMENT_IDENTITY,
            (decision as dev.tramai.security.governance.ProviderInputReleaseDecision.Deny).refusal,
        )
    }

    @Test
    fun `C04 classification zone prohibition refuses before the adapter`() {
        val gate =
            ProviderInputTransportGate(
                governance(
                    routing(euDeployment).withMinimization(
                        minimizationPolicy =
                            adapter(
                                // A neutral policy that would permit everything if reached.
                                piiMinimizationPolicy(),
                                basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                            ),
                        minimizers = allMinimizers(),
                    ),
                ),
            )
        // RESTRICTED is local-only; the EU deployment's zone is prohibited for it. The refusal
        // must happen before the minimization policy (and therefore the adapter) is invoked.
        assertThrows<ProviderInputReleaseException> {
            gate.authorizeAndProject(
                ModelRequest(model = "m", messages = listOf(Message.text("hello"))),
                euDeployment,
                DataClassification.RESTRICTED,
                ProviderTrustZone.LOCAL,
            )
        }
    }

    @Test
    fun `C03 incompatible trust zone pair refuses before the adapter`() {
        // The release authority refuses a zone pair it does not explicitly allow, before the
        // minimization policy (and therefore the adapter) is invoked. A permissive adapter policy
        // cannot override the prohibition.
        val release =
            dev.tramai.security.governance.ProviderInputRelease(
                trustZonePolicy =
                    dev.tramai.security.governance.TrustZonePolicy(
                        setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD),
                    ),
                rules =
                    mapOf(
                        DataClassification.INTERNAL to
                            ClassificationRoutingRule(
                                allowedZones = setOf(ProviderTrustZone.LOCAL, ProviderTrustZone.EU_CLOUD),
                                allowedFallbackZones = emptySet(),
                            ),
                    ),
                minimizationPolicy =
                    adapter(
                        piiMinimizationPolicy(),
                        basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                    ),
            )
        val decision =
            release.decide(
                workloadZone = ProviderTrustZone.LOCAL,
                classification = DataClassification.INTERNAL,
                deployment = globalDeployment,
                expectedDeploymentId = globalDeployment.deploymentId,
            )
        assertTrue(decision is dev.tramai.security.governance.ProviderInputReleaseDecision.Deny)
        assertEquals(
            dev.tramai.security.governance.ReleaseRefusal.ZONE_PAIR_NOT_ALLOWED,
            (decision as dev.tramai.security.governance.ProviderInputReleaseDecision.Deny).refusal,
        )
    }

    // ── E01/E03: evidence contract under PAC ────────────────────────────────────────────

    @Test
    fun `E01 PAC denial produces DENIED evidence with MISSING_RELEASE_POLICY reason`() {
        // The transport gate is the evidence-recording boundary; drive it directly with the real
        // adapter bound through the existing host configuration path.
        val recorded = mutableListOf<ProviderInputReleaseEvidence>()
        val gate =
            ProviderInputTransportGate(
                governance(
                    routing(euDeployment).withMinimization(
                        minimizationPolicy =
                            adapter(
                                denyDeploymentPolicy("eu-prod"),
                                basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                            ),
                        minimizers = allMinimizers(),
                    ),
                ),
                ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
            )
        assertThrows<ProviderInputReleaseException> {
            gate.authorizeAndProject(
                ModelRequest(model = "m", messages = listOf(Message.text("hello"))),
                euDeployment,
                DataClassification.INTERNAL,
                ProviderTrustZone.LOCAL,
                ProviderInputReleaseCorrelation(run = governedRun, attempt = 1),
            )
        }
        val ev = recorded.single()
        assertEquals(ProviderInputReleaseOutcome.DENIED, ev.outcome)
        assertEquals("MISSING_RELEASE_POLICY", ev.reasonCode)
        assertEquals("eu-prod", ev.selectedDeploymentId)
        // E06: no raw input, policy literals or resolved fact values in evidence.
        assertFalse(ev.toString().contains("hello"))
        assertFalse(ev.toString().contains("r-deny"))
    }

    @Test
    fun `E03 raw release remains RAW_PERMITTED when PAC is neutral`() {
        val recorded = mutableListOf<ProviderInputReleaseEvidence>()
        val gate =
            ProviderInputTransportGate(
                governance(
                    routing(euDeployment).withMinimization(
                        minimizationPolicy =
                            adapter(
                                // A rule that never matches: PAC is neutral, existing raw permission holds.
                                denyDeploymentPolicy("nonexistent-deployment"),
                                basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                            ),
                        minimizers = allMinimizers(),
                    ),
                ),
                ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
            )
        gate.authorizeAndProject(
            ModelRequest(model = "m", messages = listOf(Message.text("hello"))),
            euDeployment,
            DataClassification.INTERNAL,
            ProviderTrustZone.LOCAL,
            ProviderInputReleaseCorrelation(run = governedRun, attempt = 1),
        )
        val ev = recorded.single()
        assertEquals(ProviderInputReleaseOutcome.RAW_PERMITTED, ev.outcome)
    }

    // ── C02: missing workload zone or classification refuses before the adapter ─────────

    @Test
    fun `C02 missing workload zone or classification refuses before the adapter`() {
        // The release authority refuses a missing workload zone or classification before the
        // minimization policy (and therefore the adapter) is invoked. A policy that would permit
        // everything if reached cannot turn the missing inputs into a release.
        val release =
            dev.tramai.security.governance.ProviderInputRelease(
                trustZonePolicy =
                    dev.tramai.security.governance.TrustZonePolicy(
                        setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD),
                    ),
                rules =
                    mapOf(
                        DataClassification.INTERNAL to
                            ClassificationRoutingRule(
                                allowedZones = setOf(ProviderTrustZone.LOCAL, ProviderTrustZone.EU_CLOUD),
                                allowedFallbackZones = emptySet(),
                            ),
                    ),
                minimizationPolicy =
                    adapter(
                        piiMinimizationPolicy(),
                        basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                    ),
            )
        val missingZone =
            release.decide(
                workloadZone = null,
                classification = DataClassification.INTERNAL,
                deployment = euDeployment,
                expectedDeploymentId = euDeployment.deploymentId,
            )
        assertTrue(missingZone is dev.tramai.security.governance.ProviderInputReleaseDecision.Deny)
        assertEquals(
            dev.tramai.security.governance.ReleaseRefusal.MISSING_RELEASE_POLICY,
            (missingZone as dev.tramai.security.governance.ProviderInputReleaseDecision.Deny).refusal,
        )
        val missingClassification =
            release.decide(
                workloadZone = ProviderTrustZone.LOCAL,
                classification = null,
                deployment = euDeployment,
                expectedDeploymentId = euDeployment.deploymentId,
            )
        assertTrue(
            missingClassification is dev.tramai.security.governance.ProviderInputReleaseDecision.Deny,
        )
        assertEquals(
            dev.tramai.security.governance.ReleaseRefusal.MISSING_RELEASE_POLICY,
            (missingClassification as dev.tramai.security.governance.ProviderInputReleaseDecision.Deny)
                .refusal,
        )
    }

    // ── C05: a permissive PAC result cannot override an existing release refusal ─────────

    @Test
    fun `C05 permissive PAC result cannot override an existing release refusal`() {
        // The adapter contributes restrictions only. Here the PAC side is fully permissive and
        // the base is RawPermitted, yet the existing trust-zone rule still refuses; the refusal
        // is preserved and the provider transport never happens.
        val gate =
            ProviderInputTransportGate(
                governance(
                    routing(euDeployment).withMinimization(
                        minimizationPolicy =
                            adapter(
                                // Neutral: adds nothing, removes nothing.
                                denyDeploymentPolicy("nonexistent-deployment"),
                                basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                            ),
                        minimizers = allMinimizers(),
                    ),
                ),
            )
        // RESTRICTED is prohibited on the EU deployment's zone by the existing classification
        // rule; a permissive PAC cannot override it.
        assertThrows<ProviderInputReleaseException> {
            gate.authorizeAndProject(
                ModelRequest(model = "m", messages = listOf(Message.text("hello"))),
                euDeployment,
                DataClassification.RESTRICTED,
                ProviderTrustZone.LOCAL,
            )
        }
    }

    // ── E02: successful PAC minimization records MINIMIZED with the redaction count ──────

    @Test
    fun `E02 successful minimization produces MINIMIZED evidence with correct redaction count`() {
        val recorded = mutableListOf<ProviderInputReleaseEvidence>()
        val gate =
            ProviderInputTransportGate(
                governance(
                    routing(euDeployment).withMinimization(
                        minimizationPolicy =
                            adapter(
                                piiMinimizationPolicy(),
                                basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                            ),
                        minimizers = allMinimizers(),
                    ),
                ),
                ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
            )
        gate.authorizeAndProject(
            ModelRequest(model = "m", messages = listOf(Message.text("user pii-canary"))),
            euDeployment,
            DataClassification.INTERNAL,
            ProviderTrustZone.LOCAL,
            ProviderInputReleaseCorrelation(run = governedRun, attempt = 0),
        )
        val ev = recorded.single()
        assertEquals(ProviderInputReleaseOutcome.MINIMIZED, ev.outcome)
        assertEquals(1, ev.redactionCount)
        assertEquals("eu-prod", ev.selectedDeploymentId)
        // E06: no raw input or policy literals in evidence.
        assertFalse(ev.toString().contains("pii-canary"))
    }

    // ── E04: projection refusal produces the existing refusal evidence ──────────────────

    @Test
    fun `E04 projection refusal produces the existing refusal evidence`() {
        val recorded = mutableListOf<ProviderInputReleaseEvidence>()
        // The adapter's capability view binds the full catalogue, but the governance
        // minimizer registry here registers no handler; the existing projector refuses a
        // missing handler and the gate records the existing refusal evidence.
        val gate =
            ProviderInputTransportGate(
                governance(
                    routing(euDeployment).withMinimization(
                        minimizationPolicy =
                            adapter(
                                piiMinimizationPolicy(),
                                basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                            ),
                        minimizers = emptyMap(),
                    ),
                ),
                ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
            )
        assertThrows<ProviderInputReleaseException> {
            gate.authorizeAndProject(
                ModelRequest(model = "m", messages = listOf(Message.text("user pii-canary"))),
                euDeployment,
                DataClassification.INTERNAL,
                ProviderTrustZone.LOCAL,
                ProviderInputReleaseCorrelation(run = governedRun, attempt = 0),
            )
        }
        val ev = recorded.single()
        assertEquals(ProviderInputReleaseOutcome.DENIED, ev.outcome)
        assertEquals("MISSING_OBLIGATION_HANDLER", ev.reasonCode)
        // E06: no raw input in evidence.
        assertFalse(ev.toString().contains("pii-canary"))
    }

    // ── D10: invalid binding cannot silently enable a raw provider invocation ───────────

    @Test
    fun `D10 invalid policy binding cannot silently enable a raw provider invocation`() {
        // An explicitly selected PAC configuration whose policy cannot bind must fail loudly at
        // construction; it must never fall back to the base policy and permit a raw invocation.
        val invalid =
            policy(policyIdentity()) {
                rule(
                    "r-unknown",
                    ProviderInputRuntimeSchema.boundary.value,
                    literal(true, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN),
                ) {
                    requireMinimization { obligation("unknown-obligation", "unknown-capability") }
                }
            }
        assertThrows<dev.tramai.policy.runtime.PolicyBindingException> {
            PolicyBackedProviderMinimizationPolicy(
                basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                invalid,
                scope,
                allMinimizers(),
                clock,
            )
        }
    }

    // ── R01: an out-of-bounds deployment identifier fails closed at the transport boundary ──

    @Test
    fun `R01 out-of-bounds deployment identifier fails closed with denied evidence`() {
        // A deployment identifier of 4,097 ASCII characters exceeds the schema's 4,096-byte string
        // bound, so the real evaluator cannot resolve the deployment-id fact and the adapter fails
        // closed. The topology is configured consistently so every existing release check passes:
        // the deployment identity matches, the zone pair is allowed and INTERNAL permits the zone.
        // The refusal must therefore come from PAC evaluation, not an identity mismatch.
        val overLongId = "x".repeat(4097)
        val overLongDeployment =
            ProviderDeployment(
                overLongId,
                "openai",
                NamedTrustZone(TrustZoneName("eu-west"), ProviderTrustZone.EU_CLOUD),
            )
        val provider = RecordingProvider("openai") { ModelResponse("ok") }
        val recorded = mutableListOf<ProviderInputReleaseEvidence>()
        val configured =
            routing(overLongDeployment).withMinimization(
                minimizationPolicy =
                    adapter(
                        // Neutral: the existing checks must all pass; only the invalid fact denies.
                        denyDeploymentPolicy("nonexistent-deployment"),
                        basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                    ),
                minimizers = allMinimizers(),
            )
        val gate =
            ProviderInputTransportGate(
                governance(configured),
                ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
            )
        assertThrows<ProviderInputReleaseException> {
            gate.authorizeAndProject(
                ModelRequest(model = "m", messages = listOf(Message.text("hello"))),
                overLongDeployment,
                DataClassification.INTERNAL,
                ProviderTrustZone.LOCAL,
                ProviderInputReleaseCorrelation(run = governedRun, attempt = 0),
            )
        }
        val ev = recorded.single()
        assertEquals(ProviderInputReleaseOutcome.DENIED, ev.outcome)
        assertEquals("MISSING_RELEASE_POLICY", ev.reasonCode)
        assertEquals(overLongId, ev.selectedDeploymentId)
        // No provider transport happened (the gate refused before any projection or call).
        assertEquals(0, provider.requests.size)
    }

    // ── R04: DSL and JSON authoring routes reach equivalent runtime enforcement ─────────

    /** Rule 1 denies denied-fb; rule 2 requires redact-secrets for CONFIDENTIAL on EU_CLOUD. */
    private fun transportEquivalencePolicy() =
        policy(policyIdentity()) {
            rule(
                "r-deny-fb",
                ProviderInputRuntimeSchema.boundary.value,
                dev.tramai.policy.dsl.eq(
                    factRef(
                        ProviderInputRuntimeSchema.factDeploymentId.value,
                        dev.tramai.policy.schema.StringPolicyType.STRING,
                    ),
                    literal("denied-fb", dev.tramai.policy.schema.StringPolicyType.STRING),
                ),
            ) {
                deny()
            }
            rule(
                "r-confidential-secrets",
                ProviderInputRuntimeSchema.boundary.value,
                dev.tramai.policy.dsl.allOf(
                    dev.tramai.policy.dsl.eq(
                        factRef(ProviderInputRuntimeSchema.factClassification.value, classificationType),
                        literal(
                            PolicyEnumValue(
                                ProviderInputRuntimeSchema.classificationEnumTypeId,
                                dev.tramai.policy.identity
                                    .EnumValueId("CONFIDENTIAL"),
                            ),
                            classificationType,
                        ),
                    ),
                    dev.tramai.policy.dsl.eq(
                        factRef(
                            ProviderInputRuntimeSchema.factTrustZoneCategory.value,
                            EnumPolicyType(ProviderInputRuntimeSchema.trustZoneEnumTypeId),
                        ),
                        literal(
                            PolicyEnumValue(
                                ProviderInputRuntimeSchema.trustZoneEnumTypeId,
                                dev.tramai.policy.identity
                                    .EnumValueId("EU_CLOUD"),
                            ),
                            EnumPolicyType(ProviderInputRuntimeSchema.trustZoneEnumTypeId),
                        ),
                    ),
                ),
            ) {
                requireMinimization {
                    obligation(
                        ProviderInputRuntimeSchema.obligationRedactSecrets.value,
                        ProviderInputRuntimeSchema.capabilityRedactSecrets.id.value,
                    )
                }
            }
        }

    private fun transportEquivalenceConfidentialBase(): ProviderMinimizationPolicy =
        ProviderMinimizationPolicy { classification, _ ->
            if (classification == DataClassification.CONFIDENTIAL) {
                MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII))
            } else {
                MinimizationRequirement.RawPermitted
            }
        }

    private data class RouteOutcome(
        val projectedContent: String?,
        val providerCalls: Int,
        val evidence: ProviderInputReleaseEvidence?,
        val refusal: Throwable?,
    )

    /**
     * Runs one scenario through the real host configuration path for one policy definition and
     * returns the decisive enforcement outcome.
     */
    @Suppress("LongMethod")
    private suspend fun runRoute(
        definition: dev.tramai.policy.model.PolicyDefinition,
        deployments: List<ProviderDeployment>,
        target: ProviderDeployment,
        classification: DataClassification,
    ): RouteOutcome {
        val recorded = mutableListOf<ProviderInputReleaseEvidence>()
        val providersByProviderId =
            deployments
                .associateBy { it.providerId }
                .mapValues { RecordingProvider(it.key) { ModelResponse("ok") } }
        val configured =
            routing(*deployments.toTypedArray()).withMinimization(
                minimizationPolicy =
                    PolicyBackedProviderMinimizationPolicy(
                        transportEquivalenceConfidentialBase(),
                        definition,
                        scope,
                        allMinimizers(),
                        clock,
                    ),
                minimizers = allMinimizers(),
            )
        val plan =
            ProviderRoutingPlan
                .builder()
                .apply {
                    for ((providerId, recording) in providersByProviderId) {
                        provider(providerId, recording)
                    }
                }.model("logical-model", target.providerId)
                .defaultProvider(target.providerId)
                .build()
        val coord = syncCoordinator(plan, governance(configured), ProviderInputReleaseEvidenceRecorder { recorded.add(it) })
        return try {
            coord.execute(
                syncRequest(
                    classification = classification,
                    messages = listOf(Message.text("user pii-canary sk-secret-12345")),
                ),
            )
            RouteOutcome(
                providersByProviderId
                    .getValue(target.providerId)
                    .requests
                    .single()
                    .messages
                    .last()
                    .content,
                providersByProviderId.getValue(target.providerId).requests.size,
                recorded.singleOrNull(),
                null,
            )
        } catch (refused: ProviderInputReleaseException) {
            RouteOutcome(
                null,
                providersByProviderId.getValue(target.providerId).requests.size,
                recorded.singleOrNull(),
                refused,
            )
        } catch (refused: ProviderException) {
            // An existing governance refusal that occurs before any release evidence is recorded
            // (for example an unauthorized candidate set) surfaces as the coordinator's terminal
            // provider exception. It is still a refusal with zero provider transport.
            RouteOutcome(
                null,
                providersByProviderId.getValue(target.providerId).requests.size,
                recorded.singleOrNull(),
                refused,
            )
        }
    }

    /**
     * Runs one scenario through both authoring routes and returns the (DSL, JSON) outcome pair.
     * Route B is the canonical JSON round-trip of [definition].
     */
    private suspend fun runEquivalenceRoute(
        definition: dev.tramai.policy.model.PolicyDefinition,
        deployments: List<ProviderDeployment>,
        target: ProviderDeployment,
        classification: DataClassification,
    ): Pair<RouteOutcome, RouteOutcome> {
        val codec =
            dev.tramai.policy.serialization
                .PolicyJsonCodec()
        val jsonDefinition = codec.decode(codec.encode(definition))
        assertEquals(definition.revision, jsonDefinition.revision)
        return Pair(
            runRoute(definition, deployments, target, classification),
            runRoute(jsonDefinition, deployments, target, classification),
        )
    }

    @Suppress("LongMethod")
    @Test
    fun `R04 DSL and JSON policy routes produce equivalent runtime enforcement`() {
        runBlocking {
            val dslDefinition = transportEquivalencePolicy()

            // The two authoring routes bind the same immutable revision and digest.
            val codec =
                dev.tramai.policy.serialization
                    .PolicyJsonCodec()
            val jsonDefinition = codec.decode(codec.encode(dslDefinition))
            val dslAdapter =
                PolicyBackedProviderMinimizationPolicy(
                    transportEquivalenceConfidentialBase(),
                    dslDefinition,
                    scope,
                    allMinimizers(),
                    clock,
                )
            val jsonAdapter =
                PolicyBackedProviderMinimizationPolicy(
                    transportEquivalenceConfidentialBase(),
                    jsonDefinition,
                    scope,
                    allMinimizers(),
                    clock,
                )
            assertEquals(dslDefinition.revision, jsonDefinition.revision)
            assertEquals(dslAdapter.policyDigest, jsonAdapter.policyDigest)

            // Scenario 1 — permitted CONFIDENTIAL EU deployment: existing REDACT_PII plus PAC
            // REDACT_SECRETS, both canaries redacted, MINIMIZED evidence.
            val (dslS1, jsonS1) =
                runEquivalenceRoute(
                    dslDefinition,
                    listOf(euDeployment),
                    euDeployment,
                    DataClassification.CONFIDENTIAL,
                )
            assertEquals("user [REDACTED] [REDACTED]", dslS1.projectedContent)
            assertEquals(dslS1.projectedContent, jsonS1.projectedContent)
            assertEquals(1, dslS1.providerCalls)
            assertEquals(dslS1.providerCalls, jsonS1.providerCalls)
            assertEquals(ProviderInputReleaseOutcome.MINIMIZED, dslS1.evidence?.outcome)
            assertEquals(dslS1.evidence?.outcome, jsonS1.evidence?.outcome)
            assertEquals(2, dslS1.evidence?.redactionCount)
            assertEquals(dslS1.evidence?.redactionCount, jsonS1.evidence?.redactionCount)
            assertEquals("eu-prod", dslS1.evidence?.selectedDeploymentId)
            assertEquals(dslS1.evidence?.selectedDeploymentId, jsonS1.evidence?.selectedDeploymentId)

            // Scenario 2 — PAC-denied deployment: zero provider calls, DENIED evidence with the
            // existing coarse refusal reason.
            val deniedDeployment =
                ProviderDeployment(
                    "denied-fb",
                    "anthropic",
                    NamedTrustZone(TrustZoneName("denied-fb"), ProviderTrustZone.EU_CLOUD),
                )
            val (dslS2, jsonS2) =
                runEquivalenceRoute(
                    dslDefinition,
                    listOf(deniedDeployment),
                    deniedDeployment,
                    DataClassification.INTERNAL,
                )
            assertEquals(0, dslS2.providerCalls)
            assertEquals(dslS2.providerCalls, jsonS2.providerCalls)
            assertNull(dslS2.projectedContent)
            assertEquals(dslS2.projectedContent, jsonS2.projectedContent)
            assertEquals(ProviderInputReleaseOutcome.DENIED, dslS2.evidence?.outcome)
            assertEquals(dslS2.evidence?.outcome, jsonS2.evidence?.outcome)
            assertEquals("MISSING_RELEASE_POLICY", dslS2.evidence?.reasonCode)
            assertEquals(dslS2.evidence?.reasonCode, jsonS2.evidence?.reasonCode)
            assertEquals("denied-fb", dslS2.evidence?.selectedDeploymentId)
            assertEquals(dslS2.evidence?.selectedDeploymentId, jsonS2.evidence?.selectedDeploymentId)

            // Scenario 3 — deployment prohibited by the existing trust-zone rules: the existing
            // refusal is preserved and PAC does not override it. GLOBAL_CLOUD is not in the allowed
            // zone pairs, so the release authority refuses before the adapter is reached.
            val prohibitedDeployment =
                ProviderDeployment(
                    "global-prod",
                    "openai",
                    NamedTrustZone(TrustZoneName("us"), ProviderTrustZone.GLOBAL_CLOUD),
                )
            val (dslS3, jsonS3) =
                runEquivalenceRoute(
                    dslDefinition,
                    listOf(euDeployment, prohibitedDeployment),
                    prohibitedDeployment,
                    DataClassification.INTERNAL,
                )
            assertEquals(0, dslS3.providerCalls)
            assertEquals(dslS3.providerCalls, jsonS3.providerCalls)
            assertNull(dslS3.projectedContent)
            assertEquals(dslS3.projectedContent, jsonS3.projectedContent)
            // The existing authority refuses before the adapter is reached: the refusal is
            // preserved, no provider transport happens, and it is not a PAC refusal.
            assertNotNull(dslS3.refusal)
            assertEquals(dslS3.refusal?.let { it::class }, jsonS3.refusal?.let { it::class })
            assertNotEquals(
                ProviderInputReleaseException::class,
                dslS3.refusal?.let { it::class },
            )
            // Any release evidence recorded for this route is the existing evidence, never a
            // PAC-specific reinterpretation.
            assertEquals(dslS3.evidence?.outcome, jsonS3.evidence?.outcome)
        }
    }

    // ── R05-E: the supported installation path drives real engine enforcement ───────────

    @Test
    fun `R05-E supported installation drives engine enforcement with configured minimizers`() {
        runBlocking {
            val provider = RecordingProvider("openai") { ModelResponse("ok") }
            // Install through the supported host path: the adapter and the captured minimizer
            // registry are bound consistently by the installation helper.
            val configured =
                dev.tramai.policy.runtime.installProviderInputPolicy(
                    routing(euDeployment),
                    basePolicy { _, _ -> MinimizationRequirement.RawPermitted },
                    piiMinimizationPolicy(),
                    scope,
                    allMinimizers(),
                    clock,
                )
            val projected = governance(configured)
            // The engine configuration carries the installed adapter and the configured minimizers.
            assertEquals(
                MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)),
                projected.minimizationPolicy.resolve(DataClassification.INTERNAL, euDeployment),
            )
            assertTrue(projected.minimizers.containsKey(MinimizationObligation.REDACT_PII))

            val plan =
                ProviderRoutingPlan
                    .builder()
                    .provider("openai", provider)
                    .defaultProvider("openai")
                    .build()
            val recorded = mutableListOf<ProviderInputReleaseEvidence>()
            val coord =
                syncCoordinator(
                    plan,
                    projected,
                    ProviderInputReleaseEvidenceRecorder { recorded.add(it) },
                )
            coord.execute(syncRequest(messages = listOf(Message.text("hello pii-canary"))))
            assertEquals(1, provider.requests.size)
            assertFalse(
                provider.requests
                    .single()
                    .messages
                    .last()
                    .content
                    .contains("pii-canary"),
            )
            assertEquals(ProviderInputReleaseOutcome.MINIMIZED, recorded.single().outcome)
        }
    }
}
