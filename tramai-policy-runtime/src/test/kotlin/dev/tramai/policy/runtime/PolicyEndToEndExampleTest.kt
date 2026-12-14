package dev.tramai.policy.runtime

import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.dsl.PolicyIdentityRef
import dev.tramai.policy.dsl.allOf
import dev.tramai.policy.dsl.eq
import dev.tramai.policy.dsl.factRef
import dev.tramai.policy.dsl.inSet
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.serialization.PolicyJsonCodec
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
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * End-to-end acceptance workload: the same policy authored through the production Kotlin DSL and
 * through canonical JSON encoding/decoding must produce equivalent enforcement behaviour for the
 * same trusted runtime inputs, bound to the exact same immutable policy revision and digest.
 *
 * The workload policy:
 * - Rule 1: DENY a specific deployment using `provider.deployment-id`.
 * - Rule 2: for CONFIDENTIAL classification and EU_CLOUD trust-zone category, require
 *   `redact-secrets`.
 * - Rule 3: add `minimize-to-policy` under an independently matching condition (PUBLIC
 *   classification).
 *
 * The base policy explicitly requires REDACT_PII for the confidential scenario.
 */
class PolicyEndToEndExampleTest {
    private val scope = PolicyScopeRef(ScopeNamespace("example"), ScopeId("governed-provider-input"))
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC)

    private val classificationType = EnumPolicyType(ProviderInputRuntimeSchema.classificationEnumTypeId)
    private val trustZoneType = EnumPolicyType(ProviderInputRuntimeSchema.trustZoneEnumTypeId)
    private val stringType = StringPolicyType.STRING

    private fun classification(name: String): PolicyEnumValue =
        PolicyEnumValue(ProviderInputRuntimeSchema.classificationEnumTypeId, EnumValueId(name))

    private fun trustZone(name: String): PolicyEnumValue =
        PolicyEnumValue(ProviderInputRuntimeSchema.trustZoneEnumTypeId, EnumValueId(name))

    private fun policyIdentity(revision: String = "1") =
        PolicyIdentityRef(
            id = "pac-end-to-end",
            scopeNamespace = scope.namespace.value,
            scopeId = scope.id.value,
            revision = revision,
            schemaIdentity = ProviderInputRuntimeSchema.identity,
        )

    private fun workloadPolicy(revision: String = "1") =
        policy(policyIdentity(revision)) {
            // Rule 1: deny one specific deployment by its authoritative deployment id.
            rule(
                "deny-deployment",
                ProviderInputRuntimeSchema.boundary.value,
                eq(
                    factRef(ProviderInputRuntimeSchema.factDeploymentId.value, stringType),
                    literal("denied-eu", stringType),
                ),
            ) {
                deny()
            }
            // Rule 2: CONFIDENTIAL on EU_CLOUD requires redact-secrets.
            rule(
                "confidential-eu-secrets",
                ProviderInputRuntimeSchema.boundary.value,
                allOf(
                    eq(
                        factRef(ProviderInputRuntimeSchema.factClassification.value, classificationType),
                        literal(classification("CONFIDENTIAL"), classificationType),
                    ),
                    eq(
                        factRef(ProviderInputRuntimeSchema.factTrustZoneCategory.value, trustZoneType),
                        literal(trustZone("EU_CLOUD"), trustZoneType),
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
            // Rule 3: an independently matching condition adds another supported obligation.
            rule(
                "public-minimize",
                ProviderInputRuntimeSchema.boundary.value,
                eq(
                    factRef(ProviderInputRuntimeSchema.factClassification.value, classificationType),
                    literal(classification("PUBLIC"), classificationType),
                ),
            ) {
                requireMinimization {
                    obligation(
                        ProviderInputRuntimeSchema.obligationMinimizeToPolicy.value,
                        ProviderInputRuntimeSchema.capabilityMinimizeToPolicy.id.value,
                    )
                }
            }
        }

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

    private val euDeployment =
        ProviderDeployment("eu-prod", "openai", NamedTrustZone(TrustZoneName("eu-west"), ProviderTrustZone.EU_CLOUD))
    private val deniedDeployment =
        ProviderDeployment(
            "denied-eu",
            "openai",
            NamedTrustZone(TrustZoneName("eu-denied"), ProviderTrustZone.EU_CLOUD),
        )
    private val localDeployment =
        ProviderDeployment("local-prod", "ollama", NamedTrustZone(TrustZoneName("local"), ProviderTrustZone.LOCAL))

    /** Base policy: explicitly requires REDACT_PII for the confidential scenario. */
    private val basePolicy =
        ProviderMinimizationPolicy { classification, _ ->
            if (classification == DataClassification.CONFIDENTIAL) {
                MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_PII))
            } else {
                MinimizationRequirement.RawPermitted
            }
        }

    private fun adapterFor(definition: dev.tramai.policy.model.PolicyDefinition) =
        PolicyBackedProviderMinimizationPolicy(basePolicy, definition, scope, allMinimizers(), clock)

    // The DSL-authored policy binds to one immutable revision and digest.
    @Test
    fun `dsl policy binds to one immutable revision and digest`() {
        val adapterInstance = adapterFor(workloadPolicy("1"))
        assertEquals("1", workloadPolicy("1").revision.value)
        val digest = adapterInstance.policyDigest.value
        assertEquals("sha256:", digest.take(7))
        // Re-binding the same definition yields the same digest: the digest is content identity.
        assertEquals(digest, adapterFor(workloadPolicy("1")).policyDigest.value)
        // A different revision is a different bound policy.
        assertNotEquals(digest, adapterFor(workloadPolicy("2")).policyDigest.value)
    }

    // DSL authoring route: enforcement behaviour for the same trusted runtime inputs.
    @Test
    fun `dsl route enforces the workload policy`() {
        val adapterInstance = adapterFor(workloadPolicy("1"))

        // Permitted EU deployment, CONFIDENTIAL: existing REDACT_PII retained, PAC REDACT_SECRETS added.
        val confidential =
            adapterInstance.resolve(DataClassification.CONFIDENTIAL, euDeployment)
        assertEquals(
            MinimizationRequirement.Required(
                setOf(MinimizationObligation.REDACT_PII, MinimizationObligation.REDACT_SECRETS),
            ),
            confidential,
        )

        // Explicitly denied deployment: no release, coarse refusal.
        val denied = adapterInstance.resolve(DataClassification.INTERNAL, deniedDeployment)
        assertEquals(MinimizationRequirement.MissingOrDenied, denied)

        // Independently matching condition: PUBLIC adds minimize-to-policy over raw permission.
        val publicResult = adapterInstance.resolve(DataClassification.PUBLIC, localDeployment)
        assertEquals(
            MinimizationRequirement.Required(setOf(MinimizationObligation.MINIMIZE_TO_POLICY)),
            publicResult,
        )

        // A deployment prohibited by existing trust-zone rules is refused by the release authority
        // before the adapter is reached; the adapter itself never overrides that prohibition. This
        // is proven at the release boundary in the engine integration tests (C03/C04).
    }

    // JSON authoring route: encode, decode, revalidate through the same construction path.
    @Test
    fun `json route round-trips and revalidates through the same construction path`() {
        val codec = PolicyJsonCodec()
        val dslDefinition = workloadPolicy("1")
        val encoded = codec.encode(dslDefinition)
        val decoded = codec.decode(encoded)

        // The decoded definition is an unvalidated model; it must pass through the same adapter
        // validation path as any other source.
        val decodedAdapter = adapterFor(decoded)
        val dslAdapter = adapterFor(dslDefinition)

        // The exact same immutable policy revision and digest is used within each bound instance.
        assertEquals(dslAdapter.policyDigest, decodedAdapter.policyDigest)
        assertEquals(dslDefinition.revision, decoded.revision)

        // Both authoring routes produce equivalent enforcement behaviour for the same inputs.
        for (
        (classification, deployment) in
        listOf(
            DataClassification.CONFIDENTIAL to euDeployment,
            DataClassification.INTERNAL to deniedDeployment,
            DataClassification.PUBLIC to localDeployment,
            DataClassification.INTERNAL to euDeployment,
        )
        ) {
            assertEquals(
                dslAdapter.resolve(classification, deployment),
                decodedAdapter.resolve(classification, deployment),
                "route equivalence for $classification at ${deployment.deploymentId}",
            )
        }
    }

    // The JSON route rejects a policy that the fixed schema cannot bind (unknown fact).
    @Test
    fun `json route cannot fabricate an unavailable fact`() {
        // A definition referencing a fact outside the fixed schema fails validation at binding,
        // whether it arrived through the DSL or through decode.
        val codec = PolicyJsonCodec()
        val forged =
            dev.tramai.policy.model.PolicyDefinition(
                dev.tramai.policy.identity
                    .PolicyId("pac-end-to-end"),
                scope,
                dev.tramai.policy.identity
                    .PolicyRevision("1"),
                ProviderInputRuntimeSchema.identity,
                listOf(
                    dev.tramai.policy.model.PolicyRule(
                        dev.tramai.policy.identity
                            .RuleId("forged"),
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
        // Encoding a forged definition is possible (the codec does not validate), but decoding and
        // binding it must fail: the trusted schema does not declare that fact.
        val encoded = codec.encode(forged)
        val decoded = codec.decode(encoded)
        org.junit.jupiter.api
            .assertThrows<PolicyBindingException> { adapterFor(decoded) }
    }

    // IN_SET membership over the classification enum is an exact enum-pair match.
    @Test
    fun `classification membership uses exact enum pair equality`() {
        val membershipPolicy =
            policy(policyIdentity("1")) {
                rule(
                    "confidential-or-restricted",
                    ProviderInputRuntimeSchema.boundary.value,
                    inSet(
                        factRef(ProviderInputRuntimeSchema.factClassification.value, classificationType),
                        listOf(
                            dev.tramai.policy.expression
                                .Literal(classification("CONFIDENTIAL"), classificationType),
                            dev.tramai.policy.expression
                                .Literal(classification("RESTRICTED"), classificationType),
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
        val adapterInstance = adapterFor(membershipPolicy)
        // CONFIDENTIAL matches the base policy's explicit REDACT_PII requirement, so the PAC
        // obligation unions with it.
        assertEquals(
            MinimizationRequirement.Required(
                setOf(MinimizationObligation.REDACT_PII, MinimizationObligation.REDACT_SECRETS),
            ),
            adapterInstance.resolve(DataClassification.CONFIDENTIAL, euDeployment),
        )
        // RESTRICTED has no base requirement, so only the PAC obligation applies.
        assertEquals(
            MinimizationRequirement.Required(setOf(MinimizationObligation.REDACT_SECRETS)),
            adapterInstance.resolve(DataClassification.RESTRICTED, euDeployment),
        )
        // PUBLIC is not a member: the rule does not match, base raw permission holds.
        assertEquals(
            MinimizationRequirement.RawPermitted,
            adapterInstance.resolve(DataClassification.PUBLIC, localDeployment),
        )
    }
}
