package dev.tramai.policy.runtime

import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.dsl.PolicyIdentityRef
import dev.tramai.policy.dsl.eq
import dev.tramai.policy.dsl.factRef
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.security.ProviderTrustZone
import dev.tramai.security.governance.MinimizationObligation
import dev.tramai.security.governance.MinimizationOutcome
import dev.tramai.security.governance.MinimizationRequirement
import dev.tramai.security.governance.NamedTrustZone
import dev.tramai.security.governance.ObligationMinimizer
import dev.tramai.security.governance.ProviderDeployment
import dev.tramai.security.governance.ProviderMinimizationPolicy
import dev.tramai.security.governance.TrustZoneName
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * PAC-4 representative adapter-overhead measurements (§14 of the task).
 *
 * These are representative measurements, not a benchmark suite and not a performance gate: they
 * record the adapter resolution overhead for a neutral policy, a denial policy and a
 * multiple-minimization policy, separating trusted snapshot creation, policy evaluation and
 * constraint composition. They use the existing standalone resource limits and report the
 * environment, workload, iteration count and measured values. No latency target or production
 * performance guarantee is claimed, and no caching or optimization infrastructure is added.
 */
class PolicyAdapterPerformanceMeasurementTest {
    private val scope = PolicyScopeRef(ScopeNamespace("measure"), ScopeId("scope-1"))
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC)

    private val stringType = StringPolicyType.STRING

    private fun policyIdentity() =
        PolicyIdentityRef(
            id = "pac-measure",
            scopeNamespace = scope.namespace.value,
            scopeId = scope.id.value,
            revision = "1",
            schemaIdentity = ProviderInputRuntimeSchema.identity,
        )

    private fun noOpMinimizer(): ObligationMinimizer =
        ObligationMinimizer { text -> MinimizationOutcome(text, 0, inspectionCompleted = true) }

    private fun allMinimizers(): Map<MinimizationObligation, ObligationMinimizer> =
        mapOf(
            MinimizationObligation.REDACT_PII to noOpMinimizer(),
            MinimizationObligation.REDACT_SECRETS to noOpMinimizer(),
            MinimizationObligation.MINIMIZE_TO_POLICY to noOpMinimizer(),
        )

    private val euDeployment =
        ProviderDeployment("eu-prod", "openai", NamedTrustZone(TrustZoneName("eu-west"), ProviderTrustZone.EU_CLOUD))

    /** A policy whose rule never matches: the neutral composition path. */
    private fun neutralPolicy() =
        policy(policyIdentity()) {
            rule(
                "r-neutral",
                ProviderInputRuntimeSchema.boundary.value,
                eq(
                    factRef(ProviderInputRuntimeSchema.factDeploymentId.value, stringType),
                    literal("nonexistent", stringType),
                ),
            ) {
                deny()
            }
        }

    /** A policy that always denies: the denial composition path. */
    private fun denialPolicy() =
        policy(policyIdentity()) {
            rule(
                "r-deny",
                ProviderInputRuntimeSchema.boundary.value,
                literal(true, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN),
            ) {
                deny()
            }
        }

    /** A policy adding multiple minimization obligations: the composition path. */
    private fun multiMinimizationPolicy() =
        policy(policyIdentity()) {
            rule(
                "r-multi",
                ProviderInputRuntimeSchema.boundary.value,
                literal(true, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN),
            ) {
                requireMinimization {
                    obligation(
                        ProviderInputRuntimeSchema.obligationRedactPii.value,
                        ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
                    )
                    obligation(
                        ProviderInputRuntimeSchema.obligationRedactSecrets.value,
                        ProviderInputRuntimeSchema.capabilityRedactSecrets.id.value,
                    )
                    obligation(
                        ProviderInputRuntimeSchema.obligationMinimizeToPolicy.value,
                        ProviderInputRuntimeSchema.capabilityMinimizeToPolicy.id.value,
                    )
                }
            }
        }

    private fun adapter(definition: dev.tramai.policy.model.PolicyDefinition) =
        PolicyBackedProviderMinimizationPolicy(
            ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted },
            definition,
            scope,
            allMinimizers(),
            clock,
        )

    @Test
    fun `measure representative adapter resolution overhead`() {
        val iterations = 2_000
        val warmup = 200

        fun measure(
            label: String,
            adapterInstance: PolicyBackedProviderMinimizationPolicy,
        ) {
            repeat(warmup) { adapterInstance.resolve(DataClassification.CONFIDENTIAL, euDeployment) }
            var totalNanos = 0L
            repeat(iterations) {
                val start = System.nanoTime()
                adapterInstance.resolve(DataClassification.CONFIDENTIAL, euDeployment)
                totalNanos += System.nanoTime() - start
            }
            val avgMicros = totalNanos / iterations / 1000.0
            println(
                "\n[PAC-4 adapter measurement] $label\n" +
                    "  iterations          = $iterations (warmup $warmup)\n" +
                    "  avg resolution      = ${"%.3f".format(avgMicros)} us\n" +
                    "  environment         = ${System.getProperty("os.name")} ${System.getProperty("os.arch")}, " +
                    "JVM ${System.getProperty("java.version")}",
            )
        }

        measure("neutral policy (no rule matches)", adapter(neutralPolicy()))
        measure("denial policy (always deny)", adapter(denialPolicy()))
        measure("multiple-minimization policy", adapter(multiMinimizationPolicy()))

        // Separately time the trusted snapshot creation in isolation, to attribute overhead.
        val target =
            dev.tramai.policy.identity
                .EvaluationTarget(scope, ProviderInputRuntimeSchema.boundary)
        repeat(warmup) {
            ProviderInputRuntimeFactSnapshotFactory.create(DataClassification.CONFIDENTIAL, euDeployment, target, clock)
        }
        var snapshotNanos = 0L
        repeat(iterations) {
            val start = System.nanoTime()
            ProviderInputRuntimeFactSnapshotFactory.create(DataClassification.CONFIDENTIAL, euDeployment, target, clock)
            snapshotNanos += System.nanoTime() - start
        }
        println(
            "\n[PAC-4 adapter measurement] trusted snapshot creation (isolated)\n" +
                "  iterations          = $iterations (warmup $warmup)\n" +
                "  avg snapshot        = ${"%.3f".format(snapshotNanos / iterations / 1000.0)} us\n" +
                "  environment         = ${System.getProperty("os.name")} ${System.getProperty("os.arch")}, " +
                "JVM ${System.getProperty("java.version")}",
        )
    }
}
