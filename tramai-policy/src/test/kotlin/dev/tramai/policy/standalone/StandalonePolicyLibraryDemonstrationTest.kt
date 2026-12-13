package dev.tramai.policy.standalone

import dev.tramai.policy.dsl.ObligationBuilder
import dev.tramai.policy.dsl.allOf
import dev.tramai.policy.dsl.boolean
import dev.tramai.policy.dsl.compare
import dev.tramai.policy.dsl.eq
import dev.tramai.policy.dsl.factRef
import dev.tramai.policy.dsl.literal
import dev.tramai.policy.dsl.not
import dev.tramai.policy.dsl.policy
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.ResolvedDeny
import dev.tramai.policy.evaluation.ResolvedRequireMinimization
import dev.tramai.policy.evaluation.TrustedPolicyEvaluator
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.SchemaId
import dev.tramai.policy.identity.SchemaRevision
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.ObligationParameterDescriptor
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import dev.tramai.policy.serialization.PolicyJsonCodec
import dev.tramai.policy.validation.PolicyValidationResult
import dev.tramai.policy.validation.TrustedCapabilityView
import dev.tramai.policy.validation.TrustedSchemaPolicyValidator
import dev.tramai.policy.validation.TrustedSchemaResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Instant

/**
 * The standalone Policy-as-Code library demonstration.
 *
 * This is the end-to-end story of the library working as a whole, using only the policy module's
 * own production components (the module is deliberately dependency-isolated): author a policy with
 * the Kotlin DSL, validate it against a trusted host schema, evaluate it against a trusted fact
 * snapshot for an exact target, and round-trip it through the experimental codec. The scenario is
 * a provider-input minimization decision: a high-sensitivity classification at a production
 * boundary must be denied or minimized before release.
 *
 * A standalone pass demonstrates the library's behavior; it is not runtime enforcement evidence.
 */
class StandalonePolicyLibraryDemonstrationTest {
    private val providerBoundary = BoundaryId("provider")
    private val scope = PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme"))
    private val target = EvaluationTarget(scope, providerBoundary)
    private val observedAt = Instant.parse("2026-06-01T12:00:00Z")
    private val evaluationTime = Instant.parse("2026-06-01T12:00:05Z")

    // The trusted host schema: what facts may be read, with what provenance and operators.
    private val sensitivityFact =
        PolicyFactDescriptor(
            FactId("workload.sensitivity"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("classification-ledger")), false, FreshnessRequirement.None),
            listOf(providerBoundary),
            listOf(
                PolicyOperator.EQUAL,
                PolicyOperator.GREATER_THAN,
                PolicyOperator.LESS_THAN,
                PolicyOperator.LESS_THAN_OR_EQUAL,
            ),
        )
    private val regionFact =
        PolicyFactDescriptor(
            FactId("deployment.region"),
            StringPolicyType.STRING,
            FactTrustRequirements(listOf(FactSourceId("deployment-registry")), false, FreshnessRequirement.None),
            listOf(providerBoundary),
            listOf(PolicyOperator.EQUAL),
        )
    private val redactionObligation =
        ObligationDescriptor(
            ObligationId("redact-pii"),
            CapabilityRef(CapabilityId("pii-redaction")),
            listOf(providerBoundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
        )

    private fun trustedSchema(): PolicySchema =
        PolicySchemaFactory.create(
            SchemaId("provider-input-schema"),
            SchemaRevision("v3"),
            PolicySchemaContent(
                listOf(providerBoundary),
                listOf(sensitivityFact, regionFact),
                emptyList(),
                listOf(redactionObligation),
                PolicyScalarBounds.DEFAULT,
            ),
        )

    /**
     * Authors the production policy with the DSL: a sensitivity above the threshold at the
     * production boundary is denied; otherwise it is permitted with a required PII-redaction
     * obligation. The DSL emits an unvalidated definition; validation is a separate, explicit step.
     */
    private fun authoredPolicy(schemaIdentity: PolicySchemaIdentity): PolicyDefinition =
        policy(
            dev.tramai.policy.dsl
                .PolicyIdentityRef("provider-input-gate", "tenant", "acme", "v3", schemaIdentity),
        ) {
            rule(
                "deny-high-sensitivity",
                "provider",
                compare(
                    PolicyOperator.GREATER_THAN,
                    factRef("workload.sensitivity", IntegerPolicyType.INTEGER),
                    literal(BigInteger.valueOf(7), IntegerPolicyType.INTEGER),
                ),
            ) {
                deny()
            }
            rule(
                "minimize-otherwise",
                "provider",
                allOf(
                    compare(
                        PolicyOperator.LESS_THAN_OR_EQUAL,
                        factRef("workload.sensitivity", IntegerPolicyType.INTEGER),
                        literal(BigInteger.valueOf(7), IntegerPolicyType.INTEGER),
                    ),
                    not(
                        eq(
                            factRef("deployment.region", StringPolicyType.STRING),
                            literal("restricted", StringPolicyType.STRING),
                        ),
                    ),
                ),
            ) {
                requireMinimization {
                    obligation("redact-pii", "pii-redaction") {
                        argument("field", literal("national_id", StringPolicyType.STRING))
                    }
                }
            }
        }

    private fun validate(
        schema: PolicySchema,
        definition: PolicyDefinition,
    ): PolicyValidationResult {
        val resolver = TrustedSchemaResolver { schema }
        return TrustedSchemaPolicyValidator().validate(definition, resolver, TrustedCapabilityView { _, _ -> true })
    }

    private fun snapshot(
        schema: PolicySchema,
        sensitivity: Int,
        region: String,
    ): TrustedFactSnapshot =
        TrustedFactSnapshot.fromAuthenticatedHost(
            schema.identity,
            target,
            evaluationTime,
            mapOf(
                FactId("workload.sensitivity") to
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(sensitivity.toLong())),
                        FactSourceId("classification-ledger"),
                        observedAt,
                    ),
                FactId("deployment.region") to
                    FactObservation.Present(
                        PolicyFactValue(StringPolicyType.STRING, region),
                        FactSourceId("deployment-registry"),
                        observedAt,
                    ),
            ),
        ) { _, _ -> true }

    @Test
    fun `the full standalone pipeline authorizes a low-sensitivity non-restricted release with minimization`() {
        val schema = trustedSchema()
        val definition = authoredPolicy(schema.identity)

        // 1. Validate the DSL-authored definition against the trusted schema.
        val validation = validate(schema, definition)
        assertThat(validation).isInstanceOf(PolicyValidationResult.Valid::class.java)
        val validated = (validation as PolicyValidationResult.Valid).policy

        // 2. Evaluate against a trusted snapshot: sensitivity 3, region "us-east".
        val result =
            TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, sensitivity = 3, region = "us-east"))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved

        // The deny rule does not match (3 <= 7); the minimization rule matches.
        assertThat(resolved.matchedRuleIds.map { it.value }).containsExactly("minimize-otherwise")
        assertThat(resolved.constraints).hasSize(1)
        val minimization = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        val obligation = minimization.obligations.single()
        assertThat(obligation.id).isEqualTo(ObligationId("redact-pii"))
        assertThat(obligation.capability).isEqualTo(CapabilityRef(CapabilityId("pii-redaction")))
        assertThat(obligation.parameters[ParameterId("field")]?.value).isEqualTo("national_id")
    }

    @Test
    fun `the full standalone pipeline denies a high-sensitivity release`() {
        val schema = trustedSchema()
        val definition = authoredPolicy(schema.identity)
        val validated = (validate(schema, definition) as PolicyValidationResult.Valid).policy

        // sensitivity 9 exceeds the threshold: the deny rule matches.
        val result =
            TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, sensitivity = 9, region = "us-east"))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds.map { it.value }).containsExactly("deny-high-sensitivity")
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    @Test
    fun `the full standalone pipeline treats an unauthorized provenance as indeterminate, never a grant`() {
        val schema = trustedSchema()
        val definition = authoredPolicy(schema.identity)
        val validated = (validate(schema, definition) as PolicyValidationResult.Valid).policy

        // A snapshot whose host authenticates nothing: the source labels are claims, not evidence.
        val unauthenticated =
            TrustedFactSnapshot(
                schema.identity,
                target,
                evaluationTime,
                mapOf(
                    FactId("workload.sensitivity") to
                        FactObservation.Present(
                            PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(3)),
                            FactSourceId("classification-ledger"),
                            observedAt,
                        ),
                    FactId("deployment.region") to
                        FactObservation.Present(
                            PolicyFactValue(StringPolicyType.STRING, "us-east"),
                            FactSourceId("deployment-registry"),
                            observedAt,
                        ),
                ),
            )
        val result = TrustedPolicyEvaluator().evaluate(validated, target, unauthenticated)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    @Test
    fun `the full standalone pipeline round-trips the authored policy through the codec and re-validates`() {
        val schema = trustedSchema()
        val definition = authoredPolicy(schema.identity)

        // 3. Encode with the codec, decode back, and confirm the decoded definition is identical and
        // still validates — decoding never authorizes, so validation must run again on the decoded form.
        val codec = PolicyJsonCodec()
        val bytes = codec.encode(definition)
        val decoded = codec.decode(bytes)
        assertThat(decoded).isEqualTo(definition)

        val reValidation = validate(schema, decoded)
        assertThat(reValidation).isInstanceOf(PolicyValidationResult.Valid::class.java)

        // The re-validated decoded policy evaluates identically to the original.
        val originalResult =
            TrustedPolicyEvaluator().evaluate(
                (validate(schema, definition) as PolicyValidationResult.Valid).policy,
                target,
                snapshot(schema, 3, "us-east"),
            )
        val decodedResult =
            TrustedPolicyEvaluator().evaluate(
                (reValidation as PolicyValidationResult.Valid).policy,
                target,
                snapshot(schema, 3, "us-east"),
            )
        assertThat(describe(originalResult)).isEqualTo(describe(decodedResult))
    }

    private fun describe(result: PolicyEvaluationResult): String =
        when (result) {
            is PolicyEvaluationResult.Resolved -> {
                "Resolved(matched=${result.matchedRuleIds.map { it.value }}, constraints=${result.constraints.size})"
            }

            is PolicyEvaluationResult.Indeterminate -> {
                "Indeterminate(${result.diagnostics.size})"
            }

            is PolicyEvaluationResult.Failed -> {
                "Failed(${result.code.name})"
            }
        }
}
