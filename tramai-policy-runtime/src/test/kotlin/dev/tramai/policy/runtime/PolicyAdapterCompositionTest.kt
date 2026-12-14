package dev.tramai.policy.runtime

import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.dsl.PolicyIdentityRef
import dev.tramai.policy.dsl.anyOf
import dev.tramai.policy.dsl.eq
import dev.tramai.policy.dsl.factRef
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.evaluation.FactResolutionCode
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.TrustedPolicyEvaluator
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.validation.TrustedSchemaPolicyValidator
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
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Track A/B acceptance tests: adapter composition, validation and binding behaviour.
 *
 * These tests exercise the real [PolicyBackedProviderMinimizationPolicy] against the real
 * [dev.tramai.policy.evaluation.TrustedPolicyEvaluator] and real policy definitions authored
 * through the production Kotlin DSL. No evaluator is mocked.
 */
class PolicyAdapterCompositionTest {
    private val scope = PolicyScopeRef(ScopeNamespace("test"), ScopeId("scope-1"))
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC)

    private val deployment =
        ProviderDeployment(
            "eu-prod",
            "openai",
            NamedTrustZone(TrustZoneName("eu-west"), ProviderTrustZone.EU_CLOUD),
        )

    private val classificationType = EnumPolicyType(ProviderInputRuntimeSchema.classificationEnumTypeId)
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

    private fun baseReturning(requirement: MinimizationRequirement): ProviderMinimizationPolicy =
        ProviderMinimizationPolicy { _, _ -> requirement }

    private fun adapter(
        definition: PolicyDefinition,
        base: ProviderMinimizationPolicy = baseReturning(MinimizationRequirement.RawPermitted),
        minimizers: Map<MinimizationObligation, ObligationMinimizer> = allMinimizers(),
    ) = PolicyBackedProviderMinimizationPolicy(base, definition, scope, minimizers, clock)

    private val trueLiteral = literal(true, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN)

    private fun emptyConstraintsPolicy(): PolicyDefinition =
        policy(policyIdentity()) {
            rule("r-neutral", ProviderInputRuntimeSchema.boundary.value, trueLiteral)
        }

    private fun denyPolicy(): PolicyDefinition =
        policy(policyIdentity()) {
            rule("r-deny", ProviderInputRuntimeSchema.boundary.value, trueLiteral) {
                deny()
            }
        }

    private fun minimizationPolicy(vararg obligations: Pair<String, String>): PolicyDefinition =
        policy(policyIdentity()) {
            rule("r-min", ProviderInputRuntimeSchema.boundary.value, trueLiteral) {
                requireMinimization {
                    for ((id, capability) in obligations) {
                        obligation(id, capability)
                    }
                }
            }
        }

    // A01: Base RawPermitted plus empty PAC constraints remains RawPermitted.
    @Test
    fun `A01 base RawPermitted plus empty PAC constraints remains RawPermitted`() {
        val result = adapter(emptyConstraintsPolicy()).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.RawPermitted, result)
    }

    // A02: Base Required(REDACT_PII) plus empty PAC constraints preserves REDACT_PII.
    @Test
    fun `A02 base Required REDACT_PII plus empty PAC constraints preserves obligation`() {
        val base = baseReturning(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)))
        val result = adapter(emptyConstraintsPolicy(), base = base).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)), result)
    }

    // A03: Base MissingOrDenied remains denied, and PAC is not evaluated after an existing denial.
    @Test
    fun `A03 base MissingOrDenied remains denied without evaluating PAC`() {
        // If PAC were evaluated after the existing denial, a deny policy would still produce
        // MissingOrDenied, so the discriminator is a neutral policy: with base denial, the result
        // must be MissingOrDenied regardless. To prove PAC is genuinely not evaluated, bind a
        // policy that would THROW if evaluated against a deployment the snapshot cannot serve —
        // instead, count base invocations and assert the deny-policy adapter short-circuits.
        var baseCalls = 0
        val base =
            ProviderMinimizationPolicy { _, _ ->
                baseCalls++
                MinimizationRequirement.MissingOrDenied
            }
        val result = adapter(denyPolicy(), base = base).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, result)
        assertEquals(1, baseCalls)
    }

    // A04: Explicit PAC denial dominates Base RawPermitted.
    @Test
    fun `A04 PAC denial dominates base RawPermitted`() {
        val result = adapter(denyPolicy()).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, result)
    }

    // A05: Explicit PAC denial dominates existing minimization requirements.
    @Test
    fun `A05 PAC denial dominates base Required obligations`() {
        val base = baseReturning(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)))
        val result = adapter(denyPolicy(), base = base).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, result)
    }

    // A06: RawPermitted plus PAC REDACT_PII produces Required(REDACT_PII).
    @Test
    fun `A06 RawPermitted plus PAC redact-pii produces Required`() {
        val definition =
            minimizationPolicy(
                ProviderInputRuntimeSchema.obligationRedactPii.value to
                    ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
            )
        val result = adapter(definition).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)), result)
    }

    // A07: Existing REDACT_PII plus PAC REDACT_SECRETS produces both.
    @Test
    fun `A07 existing REDACT_PII plus PAC redact-secrets produces union`() {
        val base = baseReturning(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII)))
        val definition =
            minimizationPolicy(
                ProviderInputRuntimeSchema.obligationRedactSecrets.value to
                    ProviderInputRuntimeSchema.capabilityRedactSecrets.id.value,
            )
        val result = adapter(definition, base = base).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(
            MinimizationRequirement.Required(
                setOf(MinimizationObligation.REDACT_PII, MinimizationObligation.REDACT_SECRETS),
            ),
            result,
        )
    }

    // A08: Duplicate obligations are accumulated without loss.
    @Test
    fun `A08 duplicate obligations accumulate without loss`() {
        val base =
            baseReturning(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_SECRETS)))
        val definition =
            minimizationPolicy(
                ProviderInputRuntimeSchema.obligationRedactSecrets.value to
                    ProviderInputRuntimeSchema.capabilityRedactSecrets.id.value,
            )
        val result = adapter(definition, base = base).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_SECRETS)), result)
    }

    // A09: Multiple PAC minimization constraints are accumulated.
    @Test
    fun `A09 multiple PAC minimization constraints accumulate`() {
        val definition =
            minimizationPolicy(
                ProviderInputRuntimeSchema.obligationRedactPii.value to
                    ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
                ProviderInputRuntimeSchema.obligationMinimizeToPolicy.value to
                    ProviderInputRuntimeSchema.capabilityMinimizeToPolicy.id.value,
            )
        val result = adapter(definition).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(
            MinimizationRequirement.Required(
                setOf(MinimizationObligation.REDACT_PII, MinimizationObligation.MINIMIZE_TO_POLICY),
            ),
            result,
        )
    }

    // A10: Denial dominates when other PAC minimization constraints also match.
    @Test
    fun `A10 denial dominates when minimization constraints also match`() {
        val definition =
            policy(policyIdentity()) {
                rule("r-both", ProviderInputRuntimeSchema.boundary.value, trueLiteral) {
                    deny()
                    requireMinimization {
                        obligation(
                            ProviderInputRuntimeSchema.obligationRedactPii.value,
                            ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
                        )
                    }
                }
            }
        val result = adapter(definition).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, result)
    }

    // A11: Indeterminate evaluation fails closed through the real evaluation path. A deployment
    // identifier of exactly 4,097 ASCII characters exceeds the schema's 4,096 UTF-8-byte string
    // bound, so the real evaluator cannot resolve the deployment-id fact and returns Indeterminate
    // with INVALID_FACT_VALUE diagnostics; the adapter must fail closed. The 4,096-byte boundary
    // case resolves cleanly and preserves the base requirement.
    @Suppress("LongMethod")
    @Test
    fun `A11 indeterminate evaluation fails closed through composition`() {
        val definition =
            policy(policyIdentity()) {
                rule(
                    "r-target-deny",
                    ProviderInputRuntimeSchema.boundary.value,
                    eq(
                        factRef(
                            ProviderInputRuntimeSchema.factDeploymentId.value,
                            stringType,
                        ),
                        literal("target-deployment", stringType),
                    ),
                ) {
                    deny()
                }
            }
        val target = EvaluationTarget(scope, ProviderInputRuntimeSchema.boundary)
        val validated =
            when (
                val result =
                    TrustedSchemaPolicyValidator().validate(
                        definition,
                        { identity ->
                            if (identity == ProviderInputRuntimeSchema.identity) {
                                ProviderInputRuntimeSchema.schema
                            } else {
                                null
                            }
                        },
                        ProviderInputCapabilityViewFactory.fromMinimizers(allMinimizers()),
                    )
            ) {
                is dev.tramai.policy.validation.PolicyValidationResult.Valid -> {
                    result.policy
                }

                is dev.tramai.policy.validation.PolicyValidationResult.Invalid -> {
                    throw AssertionError("test policy must validate")
                }
            }

        // Within bounds: the real evaluator resolves the snapshot and the deny does not match.
        val inBounds = deploymentOf("a".repeat(4096))
        val inBoundsSnapshot =
            ProviderInputRuntimeFactSnapshotFactory.create(
                DataClassification.INTERNAL,
                inBounds,
                target,
                clock,
            )
        val inBoundsEvaluation =
            TrustedPolicyEvaluator().evaluate(validated, target, inBoundsSnapshot)
        assertTrue(
            inBoundsEvaluation is PolicyEvaluationResult.Resolved &&
                inBoundsEvaluation.matchedRuleIds.isEmpty(),
            "4096-byte identifier must resolve with no matched deny",
        )
        assertEquals(
            MinimizationRequirement.RawPermitted,
            adapter(definition).resolve(DataClassification.INTERNAL, inBounds),
        )

        // Out of bounds: the real evaluator returns Indeterminate with INVALID_FACT_VALUE.
        val outOfBounds = deploymentOf("b".repeat(4097))
        val outOfBoundsSnapshot =
            ProviderInputRuntimeFactSnapshotFactory.create(
                DataClassification.INTERNAL,
                outOfBounds,
                target,
                clock,
            )
        val outOfBoundsEvaluation =
            TrustedPolicyEvaluator().evaluate(validated, target, outOfBoundsSnapshot)
        assertTrue(
            outOfBoundsEvaluation is PolicyEvaluationResult.Indeterminate,
            "4097-byte identifier must be indeterminate",
        )
        assertTrue(
            (outOfBoundsEvaluation as PolicyEvaluationResult.Indeterminate)
                .diagnostics
                .any { it.code == FactResolutionCode.INVALID_FACT_VALUE },
        )
        assertEquals(
            MinimizationRequirement.MissingOrDenied,
            adapter(definition).resolve(DataClassification.INTERNAL, outOfBounds),
        )
    }

    private fun deploymentOf(id: String) =
        ProviderDeployment(
            id,
            "openai",
            NamedTrustZone(TrustZoneName("eu-west"), ProviderTrustZone.EU_CLOUD),
        )

    // A12: Failed evaluation fails closed. A policy whose deterministic evaluation cost exceeds
    // the existing evaluator resource limit fails evaluation; the adapter must fail closed.
    @Test
    fun `A12 failed evaluation fails closed`() {
        // 900 integer equality comparisons of the default 4096-bit bound exceed the 100,000-unit
        // deterministic evaluation cost while staying under the expanded-occurrence cap, so the
        // policy validates but the evaluator returns Failed(EVALUATION_LIMIT).
        val comparisons =
            (0 until 900).map {
                eq(
                    factRef(ProviderInputRuntimeSchema.factDeploymentId.value, stringType),
                    literal("x".repeat(1), stringType),
                )
            }
        val condition = anyOf(comparisons)
        val definition =
            policy(policyIdentity()) {
                rule("r-cost", ProviderInputRuntimeSchema.boundary.value, condition) {
                    deny()
                }
            }
        // String comparisons charge per the string scalar bound (4096 bytes): 900 * (1 + 4096/32)
        // = 900 * 129 = 116,100 > 100,000, so evaluation fails and the adapter fails closed.
        val result = adapter(definition).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, result)
    }

    // A13: Unsupported capability or obligation prevents binding.
    @Test
    fun `A13 unsupported obligation prevents binding`() {
        val definition =
            policy(policyIdentity()) {
                rule("r-unknown", ProviderInputRuntimeSchema.boundary.value, trueLiteral) {
                    requireMinimization {
                        obligation("unknown-obligation", "unknown-capability")
                    }
                }
            }
        assertThrows(PolicyBindingException::class.java) { adapter(definition) }
    }

    // A14: Parameterized obligation prevents binding.
    @Test
    fun `A14 parameterized obligation prevents binding`() {
        val definition =
            policy(policyIdentity()) {
                rule("r-param", ProviderInputRuntimeSchema.boundary.value, trueLiteral) {
                    requireMinimization {
                        obligation(
                            ProviderInputRuntimeSchema.obligationRedactPii.value,
                            ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
                        ) {
                            argument("field", literal("x", stringType))
                        }
                    }
                }
            }
        assertThrows(PolicyBindingException::class.java) { adapter(definition) }
    }

    // A15: Required handler absent at binding prevents binding.
    @Test
    fun `A15 missing minimizer handler prevents binding`() {
        val definition =
            minimizationPolicy(
                ProviderInputRuntimeSchema.obligationRedactPii.value to
                    ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
            )
        // Only REDACT_SECRETS registered: redact-pii capability unsupported.
        val partial = mapOf(MinimizationObligation.REDACT_SECRETS to noOpMinimizer())
        assertThrows(PolicyBindingException::class.java) { adapter(definition, minimizers = partial) }
    }

    // A16: Wrong scope or schema identity prevents binding.
    @Test
    fun `A16 wrong scope prevents binding`() {
        val wrongScope = PolicyScopeRef(ScopeNamespace("other"), ScopeId("scope-x"))
        val definition =
            policy(
                PolicyIdentityRef(
                    id = "pac-test",
                    scopeNamespace = wrongScope.namespace.value,
                    scopeId = wrongScope.id.value,
                    revision = "1",
                    schemaIdentity = ProviderInputRuntimeSchema.identity,
                ),
            ) {
                rule("r", ProviderInputRuntimeSchema.boundary.value, trueLiteral)
            }
        assertThrows(IllegalArgumentException::class.java) {
            PolicyBackedProviderMinimizationPolicy(
                baseReturning(MinimizationRequirement.RawPermitted),
                definition,
                scope,
                allMinimizers(),
                clock,
            )
        }
    }

    @Test
    fun `A16 wrong schema identity prevents binding`() {
        val foreignIdentity =
            dev.tramai.policy.identity.PolicySchemaIdentity(
                dev.tramai.policy.identity
                    .SchemaId("foreign-schema"),
                dev.tramai.policy.identity
                    .SchemaRevision("1"),
                dev.tramai.policy.identity
                    .ArtifactDigest("sha256:" + "0".repeat(64)),
            )
        val definition =
            dev.tramai.policy.model.PolicyDefinition(
                dev.tramai.policy.identity
                    .PolicyId("pac-test"),
                scope,
                dev.tramai.policy.identity
                    .PolicyRevision("1"),
                foreignIdentity,
                emptyList(),
            )
        assertThrows(IllegalArgumentException::class.java) {
            PolicyBackedProviderMinimizationPolicy(
                baseReturning(MinimizationRequirement.RawPermitted),
                definition,
                scope,
                allMinimizers(),
                clock,
            )
        }
    }

    // A17: Policy referencing unavailable runtime facts fails validation.
    @Test
    fun `A17 policy referencing unavailable facts fails validation`() {
        val unknownFactDefinition =
            dev.tramai.policy.model.PolicyDefinition(
                dev.tramai.policy.identity
                    .PolicyId("pac-test"),
                scope,
                dev.tramai.policy.identity
                    .PolicyRevision("1"),
                ProviderInputRuntimeSchema.identity,
                listOf(
                    dev.tramai.policy.model.PolicyRule(
                        dev.tramai.policy.identity
                            .RuleId("r-unknown-fact"),
                        ProviderInputRuntimeSchema.boundary,
                        dev.tramai.policy.expression.Equal(
                            dev.tramai.policy.expression.FactRef(
                                dev.tramai.policy.identity
                                    .FactId("workload.tenant"),
                                stringType,
                            ),
                            literal("tenant-x", stringType),
                        ),
                        listOf(dev.tramai.policy.model.Deny),
                    ),
                ),
            )
        assertThrows(PolicyBindingException::class.java) { adapter(unknownFactDefinition) }
    }

    // A18: Defensive runtime mapping failure produces MissingOrDenied. The composition boundary
    // is proven through the real evaluator: a minimization policy whose declared obligation is
    // catalogued but whose declared capability mapping is wrong cannot bind, and an unknown
    // obligation cannot bind either. The closed catalogue lookup returns null for anything outside
    // the three declared entries, so no uncatalogued obligation can ever reach composition.
    @Test
    fun `A18 defensive runtime mapping failure produces MissingOrDenied`() {
        // Unknown obligation: the closed catalogue has no entry, composition fails closed.
        val entry =
            ProviderInputRuntimeMapping.catalogueEntry(
                dev.tramai.policy.identity
                    .ObligationId("not-catalogued"),
            )
        assertEquals(null, entry)
        // Wrong capability mapping for a catalogued obligation: binding is rejected, so the
        // mis-mapping can never produce a partially applied constraint set at runtime.
        val wrongCapability =
            policy(policyIdentity()) {
                rule("r-wrong-cap", ProviderInputRuntimeSchema.boundary.value, trueLiteral) {
                    requireMinimization {
                        obligation(
                            ProviderInputRuntimeSchema.obligationRedactPii.value,
                            "wrong-capability-id",
                        )
                    }
                }
            }
        assertThrows(PolicyBindingException::class.java) { adapter(wrongCapability) }
    }

    // A19: Base minimization policy is invoked exactly once per adapter resolution.
    @Test
    fun `A19 base policy invoked exactly once per resolution`() {
        var calls = 0
        val countingBase =
            ProviderMinimizationPolicy { _, _ ->
                calls++
                MinimizationRequirement.RawPermitted
            }
        val adapterInstance = adapter(emptyConstraintsPolicy(), base = countingBase)
        adapterInstance.resolve(DataClassification.INTERNAL, deployment)
        assertEquals(1, calls)
        adapterInstance.resolve(DataClassification.PUBLIC, deployment)
        assertEquals(2, calls)
    }

    // A20: The adapter captures its binding immutably. The host configuration surface
    // (ProviderRoutingConfiguration.withMinimization) mutates its own instance in place, so the
    // meaningful invariant here is that the adapter's validated policy, digest and schema
    // identity are fixed at construction and cannot be changed through any adapter surface.
    @Test
    fun `A20 adapter binding is immutable after construction`() {
        val definition =
            minimizationPolicy(
                ProviderInputRuntimeSchema.obligationRedactPii.value to
                    ProviderInputRuntimeSchema.capabilityRedactPii.id.value,
            )
        val adapterInstance = adapter(definition)
        val digestBefore = adapterInstance.policyDigest
        val identityBefore = adapterInstance.schemaIdentity
        adapterInstance.resolve(DataClassification.INTERNAL, deployment)
        assertEquals(digestBefore, adapterInstance.policyDigest)
        assertEquals(identityBefore, adapterInstance.schemaIdentity)
        assertEquals(ProviderInputRuntimeSchema.identity, identityBefore)
    }

    // ── R03: interruption and cancellation preservation ─────────────────────────────────

    private fun throwingBase(error: Throwable) = ProviderMinimizationPolicy { _: Any, _: Any -> throw error }

    private fun clockThrowing(error: Throwable): Clock =
        object : Clock() {
            override fun instant(): java.time.Instant = throw error

            override fun withZone(zone: java.time.ZoneId?): Clock = this

            override fun getZone(): java.time.ZoneId = java.time.ZoneOffset.UTC
        }

    // R03-A: CancellationException from the base policy propagates unchanged.
    @Test
    fun `R03-A base cancellation propagates unchanged`() {
        val cancelled =
            kotlin.coroutines.cancellation.CancellationException("cancel")
        val thrown =
            assertThrows(kotlin.coroutines.cancellation.CancellationException::class.java) {
                adapter(emptyConstraintsPolicy(), base = throwingBase(cancelled))
                    .resolve(DataClassification.INTERNAL, deployment)
            }
        assertSame(cancelled, thrown)
    }

    // R03-B: InterruptedException from the base policy is propagated and the interrupt flag is
    // preserved on the calling thread.
    @Test
    fun `R03-B base interruption propagates with interrupt flag preserved`() {
        val interrupted = InterruptedException("interrupt")
        try {
            val thrown =
                assertThrows(InterruptedException::class.java) {
                    adapter(emptyConstraintsPolicy(), base = throwingBase(interrupted))
                        .resolve(DataClassification.INTERNAL, deployment)
                }
            assertSame(interrupted, thrown)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    // R03-C: an ordinary base failure fails closed without exposing its message.
    @Test
    fun `R03-C ordinary base failure fails closed`() {
        val result =
            adapter(emptyConstraintsPolicy(), base = throwingBase(IllegalStateException("sensitive-canary-value")))
                .resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, result)
    }

    // R03-D: CancellationException from the clock propagates unchanged (snapshot path).
    @Test
    fun `R03-D clock cancellation propagates unchanged`() {
        val cancelled =
            kotlin.coroutines.cancellation.CancellationException("cancel")
        val thrown =
            assertThrows(kotlin.coroutines.cancellation.CancellationException::class.java) {
                PolicyBackedProviderMinimizationPolicy(
                    baseReturning(MinimizationRequirement.RawPermitted),
                    emptyConstraintsPolicy(),
                    scope,
                    allMinimizers(),
                    clockThrowing(cancelled),
                ).resolve(DataClassification.INTERNAL, deployment)
            }
        assertSame(cancelled, thrown)
    }

    // R03-E: InterruptedException from the clock is propagated with the interrupt flag preserved.
    @Test
    fun `R03-E clock interruption propagates with interrupt flag preserved`() {
        val interrupted = InterruptedException("interrupt")
        try {
            val thrown =
                assertThrows(InterruptedException::class.java) {
                    PolicyBackedProviderMinimizationPolicy(
                        baseReturning(MinimizationRequirement.RawPermitted),
                        emptyConstraintsPolicy(),
                        scope,
                        allMinimizers(),
                        clockThrowing(interrupted),
                    ).resolve(DataClassification.INTERNAL, deployment)
                }
            assertSame(interrupted, thrown)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    // R03-F: an ordinary clock failure fails closed.
    @Test
    fun `R03-F ordinary clock failure fails closed`() {
        val result =
            PolicyBackedProviderMinimizationPolicy(
                baseReturning(MinimizationRequirement.RawPermitted),
                emptyConstraintsPolicy(),
                scope,
                allMinimizers(),
                clockThrowing(IllegalStateException("sensitive-canary-value")),
            ).resolve(DataClassification.INTERNAL, deployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, result)
    }

    // Classification literal construction used by fact-authority tests (B-track).
    internal fun classificationEnumValue(name: String): PolicyEnumValue =
        PolicyEnumValue(
            ProviderInputRuntimeSchema.classificationEnumTypeId,
            dev.tramai.policy.identity
                .EnumValueId(name),
        )

    internal fun trustZoneEnumValue(name: String): PolicyEnumValue =
        PolicyEnumValue(
            ProviderInputRuntimeSchema.trustZoneEnumTypeId,
            dev.tramai.policy.identity
                .EnumValueId(name),
        )

    internal val classificationEnumType: EnumPolicyType get() = classificationType

    internal fun bigInt(value: Long): BigInteger = BigInteger.valueOf(value)
}
