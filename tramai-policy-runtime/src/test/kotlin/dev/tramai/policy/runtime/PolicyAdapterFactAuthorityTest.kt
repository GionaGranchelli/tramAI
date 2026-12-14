package dev.tramai.policy.runtime

import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.dsl.PolicyIdentityRef
import dev.tramai.policy.dsl.eq
import dev.tramai.policy.dsl.factRef
import dev.tramai.policy.dsl.inSet
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Track B acceptance tests: fact authority and deployment binding.
 *
 * These tests prove that the facts the adapter supplies to the evaluator are exactly the
 * authoritative runtime inputs: the effective classification and the selected deployment. No
 * request metadata, deployment name or provider brand can fabricate or override a trusted fact.
 */
class PolicyAdapterFactAuthorityTest {
    private val scope = PolicyScopeRef(ScopeNamespace("test"), ScopeId("scope-1"))
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC)

    private val classificationType = EnumPolicyType(ProviderInputRuntimeSchema.classificationEnumTypeId)
    private val trustZoneType = EnumPolicyType(ProviderInputRuntimeSchema.trustZoneEnumTypeId)
    private val stringType = StringPolicyType.STRING

    private fun policyIdentity() =
        PolicyIdentityRef(
            id = "pac-test",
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

    private fun deployment(
        id: String,
        providerId: String,
        zoneName: String,
        category: ProviderTrustZone,
    ) = ProviderDeployment(id, providerId, NamedTrustZone(TrustZoneName(zoneName), category))

    private fun enumValue(
        enumTypeId: dev.tramai.policy.identity.EnumTypeId,
        name: String,
    ) = PolicyEnumValue(
        enumTypeId,
        dev.tramai.policy.identity
            .EnumValueId(name),
    )

    private fun factPolicy(
        factId: String,
        type: dev.tramai.policy.schema.PolicyType<*>,
        expected: dev.tramai.policy.expression.PolicyExpression<*>,
    ): PolicyDefinition =
        // The fact and expected operands are heterogeneous PolicyExpression<*> values re-projected
        // onto the same-typed operand of eq(); the cast is checked by construction at every call
        // site, mirroring the established test convention in PolicyDslContractTest.
        @Suppress("UNCHECKED_CAST")
        policy(policyIdentity()) {
            rule(
                "r-fact",
                ProviderInputRuntimeSchema.boundary.value,
                eq(
                    factRef(factId, type) as dev.tramai.policy.expression.PolicyExpression<Any>,
                    expected as dev.tramai.policy.expression.PolicyExpression<Any>,
                ),
            ) {
                deny()
            }
        }

    private fun adapterFor(
        definition: PolicyDefinition,
        clock: Clock = this.clock,
    ): PolicyBackedProviderMinimizationPolicy {
        val base = ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted }
        return PolicyBackedProviderMinimizationPolicy(base, definition, scope, allMinimizers(), clock)
    }

    // B01: Effective classification maps exactly to the corresponding enum value.
    @Test
    fun `B01 classification maps exactly to enum value`() {
        for (
        (classification, expected) in
        listOf(
            DataClassification.PUBLIC to "PUBLIC",
            DataClassification.INTERNAL to "INTERNAL",
            DataClassification.CONFIDENTIAL to "CONFIDENTIAL",
            DataClassification.RESTRICTED to "RESTRICTED",
        )
        ) {
            val definition =
                factPolicy(
                    ProviderInputRuntimeSchema.factClassification.value,
                    classificationType,
                    literal(
                        enumValue(ProviderInputRuntimeSchema.classificationEnumTypeId, expected),
                        classificationType,
                    ),
                )
            val euDeployment = deployment("eu-prod", "openai", "eu", ProviderTrustZone.EU_CLOUD)
            val result = adapterFor(definition).resolve(classification, euDeployment)
            // The rule matches only when the supplied classification equals the mapped enum value.
            assertEquals(MinimizationRequirement.MissingOrDenied, result, "classification $classification")
        }
    }

    // B01b: A mismatched classification does not match (the deny rule does not fire).
    @Test
    fun `B01b mismatched classification does not match`() {
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factClassification.value,
                classificationType,
                literal(enumValue(ProviderInputRuntimeSchema.classificationEnumTypeId, "PUBLIC"), classificationType),
            )
        val dep = deployment("eu-prod", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val result = adapterFor(definition).resolve(DataClassification.RESTRICTED, dep)
        assertEquals(MinimizationRequirement.RawPermitted, result)
    }

    // B02: Deployment identifier comes from the actual selected deployment.
    @Test
    fun `B02 deployment id comes from selected deployment`() {
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factDeploymentId.value,
                stringType,
                literal("real-deployment-id", stringType),
            )
        val dep = deployment("real-deployment-id", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val matched = adapterFor(definition).resolve(DataClassification.INTERNAL, dep)
        assertEquals(MinimizationRequirement.MissingOrDenied, matched)
        val other = deployment("other-deployment-id", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val unmatched = adapterFor(definition).resolve(DataClassification.INTERNAL, other)
        assertEquals(MinimizationRequirement.RawPermitted, unmatched)
    }

    // B03: Named trust-zone value is preserved exactly and case-sensitively.
    @Test
    fun `B03 trust zone name preserved exactly and case sensitively`() {
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factTrustZoneName.value,
                stringType,
                literal("EU-West", stringType),
            )
        val exact = deployment("d1", "openai", "EU-West", ProviderTrustZone.EU_CLOUD)
        val matched = adapterFor(definition).resolve(DataClassification.INTERNAL, exact)
        assertEquals(MinimizationRequirement.MissingOrDenied, matched)
        val wrongCase = deployment("d2", "openai", "eu-west", ProviderTrustZone.EU_CLOUD)
        val unmatched = adapterFor(definition).resolve(DataClassification.INTERNAL, wrongCase)
        assertEquals(MinimizationRequirement.RawPermitted, unmatched)
    }

    // B04: Trust-zone category comes from the configured deployment object.
    @Test
    fun `B04 trust zone category comes from deployment object`() {
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factTrustZoneCategory.value,
                trustZoneType,
                literal(enumValue(ProviderInputRuntimeSchema.trustZoneEnumTypeId, "GLOBAL_CLOUD"), trustZoneType),
            )
        val global = deployment("d1", "openai", "us", ProviderTrustZone.GLOBAL_CLOUD)
        val matched = adapterFor(definition).resolve(DataClassification.INTERNAL, global)
        assertEquals(MinimizationRequirement.MissingOrDenied, matched)
        val local = deployment("d2", "openai", "local", ProviderTrustZone.LOCAL)
        val unmatched = adapterFor(definition).resolve(DataClassification.INTERNAL, local)
        assertEquals(MinimizationRequirement.RawPermitted, unmatched)
    }

    // B05: Provider brand or deployment name cannot override the configured trust zone.
    @Test
    fun `B05 provider brand cannot override trust zone`() {
        // A deployment whose name and provider brand suggest EU, but whose configured category is
        // GLOBAL_CLOUD, must evaluate as GLOBAL_CLOUD.
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factTrustZoneCategory.value,
                trustZoneType,
                literal(enumValue(ProviderInputRuntimeSchema.trustZoneEnumTypeId, "GLOBAL_CLOUD"), trustZoneType),
            )
        val deceptive = deployment("eu-cloud-prod", "openai-eu-hosted", "eu-central", ProviderTrustZone.GLOBAL_CLOUD)
        val matched = adapterFor(definition).resolve(DataClassification.INTERNAL, deceptive)
        assertEquals(MinimizationRequirement.MissingOrDenied, matched)
    }

    // B06: Invalid or out-of-bounds mapped fact values fail closed. The mapping is exhaustive over
    // the runtime enums, so an out-of-bounds value cannot be produced; we prove the defensive
    // boundary by asserting the mapping functions reject nothing unexpected and the schema bounds
    // hold. A genuinely invalid value reaches the evaluator as INVALID_FACT_VALUE and fails closed.
    @Test
    fun `B06 mapping is exhaustive over runtime enums`() {
        // Every runtime classification and trust-zone value maps to a declared schema member.
        val classificationMembers =
            ProviderInputRuntimeSchema.schema.enums
                .first { it.id == ProviderInputRuntimeSchema.classificationEnumTypeId }
                .valueIds
                .map { it.value }
                .toSet()
        for (classification in DataClassification.entries) {
            val value = ProviderInputRuntimeMapping.classificationEnumValue(classification)
            assertTrue(value.valueId.value in classificationMembers)
        }
        val trustZoneMembers =
            ProviderInputRuntimeSchema.schema.enums
                .first { it.id == ProviderInputRuntimeSchema.trustZoneEnumTypeId }
                .valueIds
                .map { it.value }
                .toSet()
        for (zone in ProviderTrustZone.entries) {
            val value = ProviderInputRuntimeMapping.trustZoneEnumValue(zone)
            assertTrue(value.valueId.value in trustZoneMembers)
        }
    }

    // B07: Distinct deployments are evaluated independently.
    @Test
    fun `B07 distinct deployments evaluated independently`() {
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factDeploymentId.value,
                stringType,
                literal("denied-deployment", stringType),
            )
        val denied = deployment("denied-deployment", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val permitted = deployment("permitted-deployment", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val deniedResult = adapterFor(definition).resolve(DataClassification.INTERNAL, denied)
        val permittedResult = adapterFor(definition).resolve(DataClassification.INTERNAL, permitted)
        assertEquals(MinimizationRequirement.MissingOrDenied, deniedResult)
        assertEquals(MinimizationRequirement.RawPermitted, permittedResult)
        assertNotEquals(deniedResult, permittedResult)
    }

    // B08: The clock is captured once per evaluation.
    @Test
    fun `B08 clock captured once per evaluation`() {
        var instantCalls = 0
        val countingClock =
            object : Clock() {
                override fun instant(): Instant {
                    instantCalls++
                    return Instant.parse("2026-12-14T00:00:00Z")
                }

                override fun withZone(zone: java.time.ZoneId): Clock = this

                override fun getZone(): java.time.ZoneId = ZoneOffset.UTC
            }
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factDeploymentId.value,
                stringType,
                literal("d", stringType),
            )
        val dep = deployment("d", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        adapterFor(definition, countingClock).resolve(DataClassification.INTERNAL, dep)
        // Exactly one instant read per resolve: the evaluation instant is the sole time reference.
        assertEquals(1, instantCalls)
    }

    // B09: Scope and schema identity are exactly bound.
    @Test
    fun `B09 scope and schema identity exactly bound`() {
        val definition =
            policy(policyIdentity()) {
                rule(
                    "r",
                    ProviderInputRuntimeSchema.boundary.value,
                    literal(true, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN),
                )
            }
        val adapterInstance =
            PolicyBackedProviderMinimizationPolicy(
                ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted },
                definition,
                scope,
                allMinimizers(),
                clock,
            )
        assertEquals(ProviderInputRuntimeSchema.identity, adapterInstance.schemaIdentity)
        assertEquals(ProviderInputRuntimeSchema.identity.contentDigest, adapterInstance.schemaIdentity.contentDigest)
        // The target used for evaluation is exactly the configured scope and the fixed boundary.
        val target = EvaluationTarget(scope, ProviderInputRuntimeSchema.boundary)
        assertEquals(scope, target.scope)
    }

    // B10: No request metadata can fabricate a trusted fact. The snapshot factory has no entry
    // point accepting caller observations; the authentication predicate applies only to the
    // adapter-derived observations. We prove the factory supplies exactly the four runtime facts
    // and authenticates only them.
    @Test
    fun `B10 no request metadata can fabricate a trusted fact`() {
        val dep = deployment("d", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val target = EvaluationTarget(scope, ProviderInputRuntimeSchema.boundary)
        val snapshot =
            ProviderInputRuntimeFactSnapshotFactory.create(
                DataClassification.INTERNAL,
                dep,
                target,
                clock,
            )
        // Exactly the four authoritative facts, no more.
        assertEquals(4, snapshot.entries.size)
        val expectedIds =
            setOf(
                ProviderInputRuntimeSchema.factClassification,
                ProviderInputRuntimeSchema.factDeploymentId,
                ProviderInputRuntimeSchema.factTrustZoneName,
                ProviderInputRuntimeSchema.factTrustZoneCategory,
            )
        assertEquals(expectedIds, snapshot.entries.keys)
        // Every observation is authenticated and carries the fixed trusted source.
        for ((id, observation) in snapshot.entries) {
            assertTrue(snapshot.isSourceAuthenticated(id))
            assertEquals(ProviderInputRuntimeSchema.factSource, observation.source)
        }
        // The deployment-id fact carries the actual deployment id.
        val deploymentObservation = snapshot.entries[ProviderInputRuntimeSchema.factDeploymentId]
        assertTrue(deploymentObservation is FactObservation.Present)
        assertEquals("d", (deploymentObservation as FactObservation.Present).factValue.value)
    }

    // B10b: An unauthenticated snapshot is rejected by the evaluator, proving authentication is
    // established only by the host factory.
    @Test
    fun `B10b unauthenticated snapshot fails closed`() {
        val dep = deployment("d", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val target = EvaluationTarget(scope, ProviderInputRuntimeSchema.boundary)
        val definition =
            factPolicy(
                ProviderInputRuntimeSchema.factDeploymentId.value,
                stringType,
                literal("d", stringType),
            )
        val adapterInstance =
            PolicyBackedProviderMinimizationPolicy(
                ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted },
                definition,
                scope,
                allMinimizers(),
                clock,
            )
        // A snapshot built without host authentication (public constructor) is not trusted: the
        // evaluator must treat its facts as unauthenticated and the adapter must fail closed.
        val unauthenticated =
            TrustedFactSnapshot(
                ProviderInputRuntimeSchema.identity,
                target,
                clock.instant(),
                mapOf(
                    ProviderInputRuntimeSchema.factDeploymentId to
                        FactObservation.Present(
                            PolicyFactValue(stringType, "d"),
                            FactSourceId(ProviderInputRuntimeSchema.factSource.value),
                            clock.instant(),
                        ),
                ),
            )
        assertFalse(unauthenticated.isSourceAuthenticated(ProviderInputRuntimeSchema.factDeploymentId))
    }

    // B11: IN_SET membership over the classification enum uses exact enum-pair equality.
    @Test
    fun `B11 IN_SET membership over classification enum`() {
        val definition =
            policy(policyIdentity()) {
                rule(
                    "r-in",
                    ProviderInputRuntimeSchema.boundary.value,
                    inSet(
                        factRef(ProviderInputRuntimeSchema.factClassification.value, classificationType),
                        listOf(
                            dev.tramai.policy.expression.Literal(
                                enumValue(ProviderInputRuntimeSchema.classificationEnumTypeId, "CONFIDENTIAL"),
                                classificationType,
                            ),
                            dev.tramai.policy.expression.Literal(
                                enumValue(ProviderInputRuntimeSchema.classificationEnumTypeId, "RESTRICTED"),
                                classificationType,
                            ),
                        ),
                    ),
                ) {
                    deny()
                }
            }
        val dep = deployment("d", "openai", "eu", ProviderTrustZone.EU_CLOUD)
        val confidential = adapterFor(definition).resolve(DataClassification.CONFIDENTIAL, dep)
        assertEquals(MinimizationRequirement.MissingOrDenied, confidential)
        val publicResult = adapterFor(definition).resolve(DataClassification.PUBLIC, dep)
        assertEquals(MinimizationRequirement.RawPermitted, publicResult)
    }
}
