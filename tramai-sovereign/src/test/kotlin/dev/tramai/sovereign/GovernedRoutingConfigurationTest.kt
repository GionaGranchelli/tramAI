@file:OptIn(dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi::class)

package dev.tramai.sovereign

import dev.tramai.core.annotations.AiService
import dev.tramai.core.annotations.Operation
import dev.tramai.core.annotations.User
import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.GovernedRunScope
import dev.tramai.core.identity.RunId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.model.ClassifiedDocument
import dev.tramai.core.model.Message
import dev.tramai.core.model.ModelRequest
import dev.tramai.core.model.ModelResponse
import dev.tramai.core.model.RegisteredModel
import dev.tramai.core.policy.ClassificationSource
import dev.tramai.core.policy.DataClassification
import dev.tramai.core.policy.RiskLevel
import dev.tramai.core.provider.ModelProvider
import dev.tramai.security.ClassificationRoutingRule
import dev.tramai.security.ProviderRoutingConfiguration
import dev.tramai.security.ProviderTrustZone
import dev.tramai.security.audit.InMemoryAuditStore
import dev.tramai.security.governance.MinimizationObligation
import dev.tramai.security.governance.MinimizationOutcome
import dev.tramai.security.governance.MinimizationRequirement
import dev.tramai.security.governance.NamedTrustZone
import dev.tramai.security.governance.ObligationMinimizer
import dev.tramai.security.governance.ProjectionRefusal
import dev.tramai.security.governance.ProviderDeployment
import dev.tramai.security.governance.ProviderInputProjectionResult
import dev.tramai.security.governance.ProviderInputProjector
import dev.tramai.security.governance.ProviderInputRelease
import dev.tramai.security.governance.ProviderInputReleaseDecision
import dev.tramai.security.governance.ProviderMinimizationPolicy
import dev.tramai.security.governance.ReleaseRefusal
import dev.tramai.security.governance.TrustZoneName
import dev.tramai.security.governance.TrustZonePolicy
import dev.tramai.security.model.InMemoryModelRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test

class GovernedRoutingConfigurationTest {
    @AiService
    interface GovernedDocumentService {
        @Operation(model = "eu-model")
        @User("{document}")
        suspend fun summarize(document: ClassifiedDocument<String>): String
    }

    private class CapturingProvider(
        private val id: String,
    ) : ModelProvider {
        val callCount = AtomicInteger(0)
        val capturedRequests = CopyOnWriteArrayList<ModelRequest>()

        override suspend fun complete(request: ModelRequest): ModelResponse {
            callCount.incrementAndGet()
            capturedRequests += request
            return ModelResponse(content = "ok:${request.model}")
        }

        override fun providerId(): String = id
    }

    private val workloadIdentity =
        WorkloadDeploymentIdentity(
            workloadId = WorkloadId("sovereign-billing-service"),
            configuration =
                WorkloadConfigurationIdentity(
                    id = ConfigurationId("billing-config"),
                    version = ConfigurationVersion("2026.12"),
                ),
            environmentId = EnvironmentId("eu-prod"),
            deploymentId = DeploymentId("eu-west-node-1"),
        )

    private val governedRun =
        GovernedRunIdentity(
            deployment = workloadIdentity,
            runId = RunId("run-governed-routing-1"),
        )

    private val euDeployment =
        ProviderDeployment(
            deploymentId = "eu-openai-prod-1",
            providerId = "eu-openai",
            trustZone = NamedTrustZone(TrustZoneName("eu-west"), ProviderTrustZone.EU_CLOUD),
        )

    private val piiCanary = "alice.confidential@corp.example"
    private val secretCanary = "sk-sovereign-canary-9988"

    private val piiMinimizer =
        ObligationMinimizer { text ->
            val replaced = text.replace(piiCanary, "[REDACTED_PII]")
            MinimizationOutcome(
                minimizedText = replaced,
                redactionCount = if (replaced != text) 1 else 0,
                inspectionCompleted = true,
            )
        }

    private val secretMinimizer =
        ObligationMinimizer { text ->
            val replaced = text.replace(secretCanary, "[REDACTED_SECRET]")
            MinimizationOutcome(
                minimizedText = replaced,
                redactionCount = if (replaced != text) 1 else 0,
                inspectionCompleted = true,
            )
        }

    private fun euProfile(
        allowedTools: Set<String> = setOf("invoice-lookup"),
        allowedPermissions: Set<String> = setOf("invoices:read"),
    ) = SovereignProfileConfiguration(
        allowedModels = setOf("eu-model"),
        allowedProviders = setOf("eu-openai"),
        allowedTools = allowedTools,
        allowedPermissions = allowedPermissions,
        providerZones = mapOf("eu-openai" to ProviderTrustZone.EU_CLOUD),
    )

    private fun governedAuthority(
        minimizationPolicy: ProviderMinimizationPolicy =
            ProviderMinimizationPolicy { classification, deployment ->
                if (classification == DataClassification.CONFIDENTIAL && deployment == euDeployment) {
                    MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII))
                } else {
                    MinimizationRequirement.MissingOrDenied
                }
            },
        minimizers: Map<MinimizationObligation, ObligationMinimizer> =
            mapOf(MinimizationObligation.REDACT_PII to piiMinimizer),
        enabled: Boolean = true,
        providerZones: Map<String, ProviderTrustZone> = mapOf("eu-openai" to ProviderTrustZone.EU_CLOUD),
        rules: Map<DataClassification, ClassificationRoutingRule> = ProviderRoutingConfiguration.sovereignDefaults(),
    ): ProviderRoutingConfiguration =
        ProviderRoutingConfiguration(
            providerZones = providerZones,
            rules = rules,
            enabled = enabled,
            workloadZones = mapOf(workloadIdentity to ProviderTrustZone.LOCAL),
            providerDeployments = mapOf("eu-openai" to euDeployment),
            allowedZonePairs = setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD),
        ).withMinimization(
            minimizationPolicy = minimizationPolicy,
            minimizers = minimizers,
        )

    private fun buildSovereignRuntime(
        profile: SovereignProfileConfiguration,
        provider: ModelProvider,
    ): SovereignTramai {
        val registry =
            InMemoryModelRegistry
                .builder()
                .register(
                    RegisteredModel(
                        registryEntryId = "reg-eu-model",
                        providerId = "eu-openai",
                        modelName = "eu-model",
                        revision = "1.0",
                    ),
                ).build()
        return SovereignTramai
            .builder()
            .profile(profile)
            .modelRegistry(registry)
            .auditStore(InMemoryAuditStore())
            .provider(provider, name = "eu-openai", default = true)
            .model("eu-model", "eu-openai")
            .build()
    }

    @Test
    fun `missing authority preserves fail-closed governed routing defaults`() {
        val profile = euProfile()
        assertThat(profile.governedRouting).isNull()

        val policyConfig = profile.toPolicyConfiguration()
        val routing = policyConfig.providerRouting

        assertThat(routing.enabled).isTrue()
        assertThat(routing.providerZones).isEqualTo(mapOf("eu-openai" to ProviderTrustZone.EU_CLOUD))
        assertThat(routing.rules).isEqualTo(ProviderRoutingConfiguration.sovereignDefaults())
        assertThat(routing.workloadZones).isEmpty()
        assertThat(routing.providerDeployments).isEmpty()
        assertThat(routing.allowedZonePairs).isEmpty()
        assertThat(routing.minimizers).isEmpty()
        assertThat(routing.minimizationPolicy.resolve(DataClassification.CONFIDENTIAL, euDeployment))
            .isEqualTo(MinimizationRequirement.MissingOrDenied)

        val release =
            ProviderInputRelease(
                trustZonePolicy = TrustZonePolicy(setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD)),
                rules = routing.rules,
                minimizationPolicy = routing.minimizationPolicy,
            )
        val decision =
            release.decide(
                workloadZone = ProviderTrustZone.LOCAL,
                classification = DataClassification.CONFIDENTIAL,
                deployment = euDeployment,
                expectedDeploymentId = euDeployment.deploymentId,
            )
        assertThat(decision).isEqualTo(
            ProviderInputReleaseDecision.Deny(
                deploymentId = euDeployment.deploymentId,
                refusal = ReleaseRefusal.MISSING_RELEASE_POLICY,
            ),
        )
    }

    @Test
    fun `configured deployment cannot contradict provider zone`() {
        val profile =
            SovereignProfileConfiguration(
                allowedModels = setOf("model"),
                allowedProviders = setOf("provider"),
                providerZones = mapOf("provider" to ProviderTrustZone.GLOBAL_CLOUD),
            )
        profile.governedRouting =
            ProviderRoutingConfiguration(
                providerDeployments =
                    mapOf(
                        "provider" to
                            ProviderDeployment(
                                deploymentId = "deployment",
                                providerId = "provider",
                                trustZone = NamedTrustZone(TrustZoneName("local"), ProviderTrustZone.LOCAL),
                            ),
                    ),
            )
        assertThatThrownBy { profile.toPolicyConfiguration() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("configured provider trust zone")
    }

    @Test
    fun `valid governed deployment propagates topology, policy, and minimizers`() {
        val authority = governedAuthority()
        val profile = euProfile()
        profile.governedRouting = authority

        assertThat(profile.governedRouting).isSameAs(authority)

        val routing = profile.toPolicyConfiguration().providerRouting

        assertThat(routing.workloadZones).isEqualTo(mapOf(workloadIdentity to ProviderTrustZone.LOCAL))
        assertThat(routing.providerDeployments).isEqualTo(mapOf("eu-openai" to euDeployment))
        assertThat(routing.allowedZonePairs).isEqualTo(setOf(ProviderTrustZone.LOCAL to ProviderTrustZone.EU_CLOUD))
        assertThat(routing.minimizationPolicy.resolve(DataClassification.CONFIDENTIAL, euDeployment))
            .isEqualTo(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)))
        assertThat(routing.minimizers).containsKey(MinimizationObligation.REDACT_PII)

        val release =
            ProviderInputRelease(
                trustZonePolicy = TrustZonePolicy(routing.allowedZonePairs),
                rules = routing.rules,
                minimizationPolicy = routing.minimizationPolicy,
            )
        val allowedDecision =
            release.decide(
                workloadZone = routing.workloadZones.getValue(workloadIdentity),
                classification = DataClassification.CONFIDENTIAL,
                deployment = routing.providerDeployments.getValue("eu-openai"),
                expectedDeploymentId = euDeployment.deploymentId,
            )
        assertThat(allowedDecision).isEqualTo(
            ProviderInputReleaseDecision.AllowWithMinimization(
                deploymentId = euDeployment.deploymentId,
                obligations = setOf(MinimizationObligation.REDACT_PII),
            ),
        )
        assertThat(
            release.refusalFor(
                workloadZone = ProviderTrustZone.LOCAL,
                classification = DataClassification.INTERNAL,
                providerZone = ProviderTrustZone.GLOBAL_CLOUD,
            ),
        ).isEqualTo(ReleaseRefusal.ZONE_PAIR_NOT_ALLOWED)
    }

    @Test
    fun `propagated minimizer projects sensitive input without mutating canonical request`() {
        val profile = euProfile()
        profile.governedRouting = governedAuthority()
        val routing = profile.toPolicyConfiguration().providerRouting

        val canonicalRequest =
            ModelRequest(
                model = "eu-model",
                messages = listOf(Message.text("Account owner: $piiCanary")),
            )
        val projection =
            ProviderInputProjector(routing.minimizers).project(
                canonicalInput = canonicalRequest,
                selectedDeployment = euDeployment,
                decision =
                    ProviderInputReleaseDecision.AllowWithMinimization(
                        deploymentId = euDeployment.deploymentId,
                        obligations = setOf(MinimizationObligation.REDACT_PII),
                    ),
            )
        assertThat(projection).isInstanceOf(ProviderInputProjectionResult.Projected::class.java)
        val projected = projection as ProviderInputProjectionResult.Projected
        assertThat(
            projected.providerBoundRequest.messages
                .single()
                .content,
        ).isEqualTo("Account owner: [REDACTED_PII]")
        assertThat(projected.providerBoundRequest.toString()).doesNotContain(piiCanary)
        assertThat(projected.metadata.appliedObligations).containsExactly(MinimizationObligation.REDACT_PII)
        assertThat(projected.metadata.redactionCount).isEqualTo(1)
        assertThat(canonicalRequest.messages.single().content).contains(piiCanary)
    }

    @Test
    fun `registered minimizers are defensively snapshotted during sovereign conversion`() {
        val mutableMinimizers =
            mutableMapOf<MinimizationObligation, ObligationMinimizer>(
                MinimizationObligation.REDACT_PII to piiMinimizer,
            )
        val profile = euProfile()
        profile.governedRouting = governedAuthority(minimizers = mutableMinimizers)

        val routing = profile.toPolicyConfiguration().providerRouting
        mutableMinimizers.clear()

        assertThat(routing.minimizers).containsKey(MinimizationObligation.REDACT_PII)
        val projection =
            ProviderInputProjector(routing.minimizers).project(
                canonicalInput =
                    ModelRequest(
                        model = "eu-model",
                        messages = listOf(Message.text("Contact $piiCanary")),
                    ),
                selectedDeployment = euDeployment,
                decision =
                    ProviderInputReleaseDecision.AllowWithMinimization(
                        deploymentId = euDeployment.deploymentId,
                        obligations = setOf(MinimizationObligation.REDACT_PII),
                    ),
            )
        assertThat(projection).isInstanceOf(ProviderInputProjectionResult.Projected::class.java)
        val projected = projection as ProviderInputProjectionResult.Projected
        assertThat(
            projected.providerBoundRequest.messages
                .single()
                .content,
        ).isEqualTo("Contact [REDACTED_PII]")
    }

    @Test
    fun `sovereign runtime projects confidential input with propagated minimizer before provider invocation`() {
        val profile = euProfile()
        profile.governedRouting = governedAuthority()
        val provider = CapturingProvider("eu-openai")

        buildSovereignRuntime(profile, provider).use { tramai ->
            val service = tramai.create<GovernedDocumentService>()
            val document =
                ClassifiedDocument(
                    payload = "Customer email: $piiCanary",
                    classification = DataClassification.CONFIDENTIAL,
                    source = ClassificationSource.DECLARED,
                )

            val response =
                runBlocking {
                    withContext(GovernedRunScope(governedRun)) {
                        service.summarize(document)
                    }
                }

            assertThat(response).isEqualTo("ok:eu-model")
            assertThat(provider.callCount.get()).isEqualTo(1)
            val sent = provider.capturedRequests.single()
            assertThat(sent.messages.joinToString("\n") { it.content }).contains("[REDACTED_PII]")
            assertThat(sent.messages.joinToString("\n") { it.content }).doesNotContain(piiCanary)
        }
    }

    @Test
    fun `missing required minimizer fails closed before provider invocation`() {
        val requireSecretsPolicy =
            ProviderMinimizationPolicy { classification, deployment ->
                if (classification == DataClassification.CONFIDENTIAL && deployment == euDeployment) {
                    MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_SECRETS))
                } else {
                    MinimizationRequirement.MissingOrDenied
                }
            }
        val profile = euProfile()
        profile.governedRouting =
            governedAuthority(
                minimizationPolicy = requireSecretsPolicy,
                minimizers = mapOf(MinimizationObligation.REDACT_PII to piiMinimizer),
            )

        val routing = profile.toPolicyConfiguration().providerRouting
        val directProjection =
            ProviderInputProjector(routing.minimizers).project(
                canonicalInput =
                    ModelRequest(
                        model = "eu-model",
                        messages = listOf(Message.text("Token $secretCanary")),
                    ),
                selectedDeployment = euDeployment,
                decision =
                    ProviderInputReleaseDecision.AllowWithMinimization(
                        deploymentId = euDeployment.deploymentId,
                        obligations = setOf(MinimizationObligation.REDACT_SECRETS),
                    ),
            )
        assertThat(directProjection).isEqualTo(
            ProviderInputProjectionResult.Refused(
                deploymentId = euDeployment.deploymentId,
                reason = ProjectionRefusal.MISSING_OBLIGATION_HANDLER,
            ),
        )

        val provider = CapturingProvider("eu-openai")
        buildSovereignRuntime(profile, provider).use { tramai ->
            val service = tramai.create<GovernedDocumentService>()
            val document =
                ClassifiedDocument(
                    payload = "Bearer token: $secretCanary",
                    classification = DataClassification.CONFIDENTIAL,
                    source = ClassificationSource.DECLARED,
                )

            assertThatThrownBy {
                runBlocking {
                    withContext(GovernedRunScope(governedRun)) {
                        service.summarize(document)
                    }
                }
            }.hasMessageContaining("MISSING_OBLIGATION_HANDLER")

            assertThat(provider.callCount.get()).isZero()
            assertThat(provider.capturedRequests).isEmpty()
        }
    }

    private fun profileWithWeakenedGovernedAuthority(): SovereignProfileConfiguration {
        val allZones =
            setOf(
                ProviderTrustZone.LOCAL,
                ProviderTrustZone.EU_CLOUD,
                ProviderTrustZone.GLOBAL_CLOUD,
            )
        val weakenedRules =
            DataClassification.entries.associateWith {
                ClassificationRoutingRule(allowedZones = allZones, allowedFallbackZones = allZones)
            }
        val permissivePolicy =
            ProviderMinimizationPolicy { _, _ ->
                MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_SECRETS))
            }
        val profile =
            euProfile(
                allowedTools = setOf("invoice-lookup"),
                allowedPermissions = setOf("invoices:read"),
            )
        profile.governedRouting =
            governedAuthority(
                minimizationPolicy = permissivePolicy,
                minimizers = mapOf(MinimizationObligation.REDACT_SECRETS to secretMinimizer),
                enabled = false,
                providerZones =
                    mapOf(
                        "eu-openai" to ProviderTrustZone.LOCAL,
                        "rogue-provider" to ProviderTrustZone.LOCAL,
                    ),
                rules = weakenedRules,
            )
        return profile
    }

    @Test
    fun `sovereign routing restrictions and policy defaults remain authoritative over governed authority`() {
        val profile = profileWithWeakenedGovernedAuthority()
        val policyConfig = profile.toPolicyConfiguration()
        val routing = policyConfig.providerRouting

        assertThat(routing.enabled).isTrue()
        assertThat(routing.providerZones).isEqualTo(mapOf("eu-openai" to ProviderTrustZone.EU_CLOUD))
        assertThat(routing.rules).isEqualTo(ProviderRoutingConfiguration.sovereignDefaults())
        assertThat(policyConfig.allowedModels).containsExactly("eu-model")
        assertThat(policyConfig.allowedProviders).containsExactly("eu-openai")
        assertThat(policyConfig.allowedFallbackProviders).isEmpty()
        assertThat(policyConfig.allowedTools).containsExactly("invoice-lookup")
        assertThat(policyConfig.allowedPermissions).containsExactly("invoices:read")
        assertThat(policyConfig.allowLegacyToolsWithoutSecurityMetadata).isFalse()
        assertThat(policyConfig.requireApprovalForRiskLevel).containsExactlyInAnyOrder(
            RiskLevel.HIGH,
            RiskLevel.CRITICAL,
        )

        val release =
            ProviderInputRelease(
                trustZonePolicy = TrustZonePolicy(routing.allowedZonePairs),
                rules = routing.rules,
                minimizationPolicy = routing.minimizationPolicy,
            )
        val restrictedDecision =
            release.decide(
                workloadZone = ProviderTrustZone.LOCAL,
                classification = DataClassification.RESTRICTED,
                deployment = euDeployment,
                expectedDeploymentId = euDeployment.deploymentId,
            )
        assertThat(restrictedDecision).isEqualTo(
            ProviderInputReleaseDecision.Deny(
                deploymentId = euDeployment.deploymentId,
                refusal = ReleaseRefusal.CLASSIFICATION_ZONE_NOT_PERMITTED,
            ),
        )
    }

    @Test
    fun `sovereign runtime refuses restricted classification on cloud despite weakened governed authority`() {
        val profile = profileWithWeakenedGovernedAuthority()
        val provider = CapturingProvider("eu-openai")

        buildSovereignRuntime(profile, provider).use { tramai ->
            val service = tramai.create<GovernedDocumentService>()
            val restrictedDoc =
                ClassifiedDocument(
                    payload = "Restricted secret: $secretCanary",
                    classification = DataClassification.RESTRICTED,
                    source = ClassificationSource.DECLARED,
                )

            assertThatThrownBy {
                runBlocking {
                    withContext(GovernedRunScope(governedRun)) {
                        service.summarize(restrictedDoc)
                    }
                }
            }.isInstanceOf(RuntimeException::class.java)

            assertThat(provider.callCount.get()).isZero()
            assertThat(provider.capturedRequests).isEmpty()
        }
    }
}
