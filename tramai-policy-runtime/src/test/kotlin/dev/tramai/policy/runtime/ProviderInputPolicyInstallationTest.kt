package dev.tramai.policy.runtime

import dev.tramai.core.identity.ConfigurationId
import dev.tramai.core.identity.ConfigurationVersion
import dev.tramai.core.identity.DeploymentId
import dev.tramai.core.identity.EnvironmentId
import dev.tramai.core.identity.WorkloadConfigurationIdentity
import dev.tramai.core.identity.WorkloadDeploymentIdentity
import dev.tramai.core.identity.WorkloadId
import dev.tramai.core.model.Message
import dev.tramai.core.model.ModelRequest
import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.dsl.PolicyIdentityRef
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.security.ClassificationRoutingRule
import dev.tramai.security.ProviderRoutingConfiguration
import dev.tramai.security.ProviderTrustZone
import dev.tramai.security.governance.MinimizationObligation
import dev.tramai.security.governance.MinimizationOutcome
import dev.tramai.security.governance.MinimizationRequirement
import dev.tramai.security.governance.ObligationMinimizer
import dev.tramai.security.governance.ProjectionRefusal
import dev.tramai.security.governance.ProviderDeployment
import dev.tramai.security.governance.ProviderInputProjectionResult
import dev.tramai.security.governance.ProviderInputProjector
import dev.tramai.security.governance.ProviderInputReleaseDecision
import dev.tramai.security.governance.ProviderMinimizationPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * R05 acceptance tests: the supported explicit installation path.
 *
 * These tests exercise the real [installProviderInputPolicy] against the real
 * [ProviderRoutingConfiguration] and the real projector, proving the installation binds the policy
 * and the captured minimizer registry consistently and refuses incomplete explicit configuration.
 */
class ProviderInputPolicyInstallationTest {
    private val scope = PolicyScopeRef(ScopeNamespace("test"), ScopeId("scope-1"))
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC)

    private val workloadIdentity =
        WorkloadDeploymentIdentity(
            WorkloadId("wl-1"),
            WorkloadConfigurationIdentity(ConfigurationId("cfg-1"), ConfigurationVersion("v1")),
            EnvironmentId("prod"),
            DeploymentId("dep-1"),
        )
    private val euDeployment =
        ProviderDeployment(
            "eu-prod",
            "openai",
            dev.tramai.security.governance.NamedTrustZone(
                dev.tramai.security.governance
                    .TrustZoneName("eu-west"),
                ProviderTrustZone.EU_CLOUD,
            ),
        )

    private fun governedRouting(): ProviderRoutingConfiguration =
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
                            allowedFallbackZones = emptySet(),
                        ),
                ),
        )

    private fun policyIdentity() =
        PolicyIdentityRef(
            id = "pac-install",
            scopeNamespace = scope.namespace.value,
            scopeId = scope.id.value,
            revision = "1",
            schemaIdentity = ProviderInputRuntimeSchema.identity,
        )

    private fun piiPolicy(): PolicyDefinition =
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

    private fun recordingMinimizer(marker: String): ObligationMinimizer =
        ObligationMinimizer { text ->
            val replaced = text.replace(marker, "[REDACTED]")
            MinimizationOutcome(replaced, if (replaced != text) 1 else 0, inspectionCompleted = true)
        }

    private val baseRaw: ProviderMinimizationPolicy =
        ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted }

    // R05-A: installation on a default (ungoverned) configuration fails; raw release is never
    // silently enabled.
    @Test
    fun `R05-A missing governed topology refuses installation`() {
        val defaultRouting = ProviderRoutingConfiguration()
        assertThrows(IllegalArgumentException::class.java) {
            installProviderInputPolicy(defaultRouting, baseRaw, piiPolicy(), scope, mapOf(), clock)
        }
        // The default configuration was not modified.
        assertEquals(false, defaultRouting.enabled)
        assertEquals(emptyMap<MinimizationObligation, ObligationMinimizer>(), defaultRouting.minimizers)
    }

    // R05-B: a policy requiring a handler that is not registered fails before configuration change.
    @Test
    fun `R05-B missing required handler refuses installation before modification`() {
        val routing = governedRouting()
        assertThrows(PolicyBindingException::class.java) {
            installProviderInputPolicy(
                routing,
                baseRaw,
                piiPolicy(),
                scope,
                // No REDACT_PII handler registered.
                mapOf(MinimizationObligation.REDACT_SECRETS to recordingMinimizer("sk")),
                clock,
            )
        }
        // The configuration was not partially modified.
        assertEquals(emptyMap<MinimizationObligation, ObligationMinimizer>(), routing.minimizers)
    }

    // R05-C: the captured registry is isolated from subsequent mutation of the caller's map.
    @Test
    fun `R05-C mutable registry is captured defensively`() {
        val registry =
            mutableMapOf(
                MinimizationObligation.REDACT_PII to recordingMinimizer("pii-canary"),
            )
        val routing = governedRouting()
        installProviderInputPolicy(routing, baseRaw, piiPolicy(), scope, registry, clock)

        // Mutate the caller-owned map after installation.
        registry.remove(MinimizationObligation.REDACT_PII)

        // The captured configuration still contains the handler.
        assertTrue(routing.minimizers.containsKey(MinimizationObligation.REDACT_PII))

        // The installed adapter still resolves the obligation from its captured binding.
        val adapter = routing.minimizationPolicy
        assertEquals(
            MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)),
            adapter.resolve(DataClassification.INTERNAL, euDeployment),
        )

        // Projection through the configured registry still succeeds.
        val projector = ProviderInputProjector(routing.minimizers)
        val decision =
            ProviderInputReleaseDecision.AllowWithMinimization(
                euDeployment.deploymentId,
                setOf(MinimizationObligation.REDACT_PII),
            )
        val result =
            projector.project(
                ModelRequest(model = "m", messages = listOf(Message.text("user pii-canary"))),
                euDeployment,
                decision,
            )
        assertTrue(result is ProviderInputProjectionResult.Projected)
        assertEquals(
            "user [REDACTED]",
            (result as ProviderInputProjectionResult.Projected)
                .providerBoundRequest.messages
                .last()
                .content,
        )
    }

    // R05-D: an unknown capability fails installation and leaves the configuration unmodified.
    @Test
    fun `R05-D unknown capability refuses installation without partial modification`() {
        val unknown =
            policy(policyIdentity()) {
                rule(
                    "r-unknown",
                    ProviderInputRuntimeSchema.boundary.value,
                    literal(true, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN),
                ) {
                    requireMinimization { obligation("unknown-obligation", "unknown-capability") }
                }
            }
        val routing = governedRouting()
        assertThrows(PolicyBindingException::class.java) {
            installProviderInputPolicy(
                routing,
                baseRaw,
                unknown,
                scope,
                mapOf(MinimizationObligation.REDACT_PII to recordingMinimizer("pii-canary")),
                clock,
            )
        }
        assertEquals(emptyMap<MinimizationObligation, ObligationMinimizer>(), routing.minimizers)
    }

    // The installation returns the same configured routing instance.
    @Test
    fun `installation returns the configured routing instance`() {
        val routing = governedRouting()
        val configured =
            installProviderInputPolicy(
                routing,
                baseRaw,
                piiPolicy(),
                scope,
                mapOf(MinimizationObligation.REDACT_PII to recordingMinimizer("pii-canary")),
                clock,
            )
        assertSame(routing, configured)
    }
}
