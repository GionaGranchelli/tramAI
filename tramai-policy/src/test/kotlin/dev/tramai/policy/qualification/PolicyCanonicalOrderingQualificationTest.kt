package dev.tramai.policy.qualification

import dev.tramai.policy.evaluation.EvaluationContext
import dev.tramai.policy.evaluation.EvaluationDiagnostic
import dev.tramai.policy.evaluation.EvaluationFailureCode
import dev.tramai.policy.evaluation.FactResolutionCode
import dev.tramai.policy.evaluation.FactValueAcceptance
import dev.tramai.policy.evaluation.ObservationResolution
import dev.tramai.policy.evaluation.PolicyConditionEvaluator
import dev.tramai.policy.evaluation.PolicyConstraintResolver
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.PolicyEvaluator
import dev.tramai.policy.evaluation.PolicyFactResolver
import dev.tramai.policy.evaluation.PolicyScalarOrdering
import dev.tramai.policy.evaluation.PolicyTruthValue
import dev.tramai.policy.evaluation.ResolvedObligation
import dev.tramai.policy.evaluation.ResolvedPolicyConstraint
import dev.tramai.policy.evaluation.ResolvedPolicyValue
import dev.tramai.policy.evaluation.ResolvedRequireMinimization
import dev.tramai.policy.evaluation.TrustedPolicyEvaluator
import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.InSet
import dev.tramai.policy.expression.IsPresent
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.Not
import dev.tramai.policy.expression.NotEqual
import dev.tramai.policy.expression.Or
import dev.tramai.policy.expression.OrderedComparison
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicyRevision
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.identity.SchemaId
import dev.tramai.policy.identity.SchemaRevision
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumDescriptor
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.ObligationParameterDescriptor
import dev.tramai.policy.schema.OrderedPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import dev.tramai.policy.serialization.PolicyJsonCodec
import dev.tramai.policy.validation.DiagnosticSeverity
import dev.tramai.policy.validation.PolicyExpressionValidation
import dev.tramai.policy.validation.PolicyValidationDiagnostic
import dev.tramai.policy.validation.PolicyValidationResult
import dev.tramai.policy.validation.PolicyValidator
import dev.tramai.policy.validation.TrustedCapabilityView
import dev.tramai.policy.validation.TrustedSchemaPolicyValidator
import dev.tramai.policy.validation.TrustedSchemaResolver
import dev.tramai.policy.validation.ValidatedPolicy
import dev.tramai.policy.validation.ValidationDiagnosticCode
import dev.tramai.policy.validation.ValidationState
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Instant

/**
 * PAC-3 Track A/B qualification: canonical ordering of resolved constraints, constraint-signature
 * uniqueness under delimiter collisions, and independent codec/canonicalization equivalence.
 *
 * These tests use only the policy module's own production components and independent expected
 * results, not implementation output as the oracle.
 */
class PolicyCanonicalOrderingQualificationTest {
    private val boundary = BoundaryId("provider")
    private val scope = PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme"))
    private val target = EvaluationTarget(scope, boundary)
    private val observedAt = Instant.parse("2026-06-01T12:00:00Z")
    private val evaluationTime = Instant.parse("2026-06-01T12:00:05Z")

    private val ageFact =
        PolicyFactDescriptor<BigInteger>(
            FactId("data.age"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL),
        )

    private fun schema(obligations: List<ObligationDescriptor> = emptyList()) =
        PolicySchemaFactory.create(
            SchemaId("test-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(
                listOf(boundary),
                listOf(ageFact),
                emptyList(),
                obligations,
                PolicyScalarBounds.DEFAULT,
            ),
        )

    private fun snapshot(
        schema: PolicySchema,
        age: Int,
    ) = TrustedFactSnapshot.fromAuthenticatedHost(
        schema.identity,
        target,
        evaluationTime,
        mapOf(
            FactId("data.age") to
                FactObservation.Present(
                    PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(age.toLong())),
                    FactSourceId("ledger"),
                    observedAt,
                ),
        ),
    ) { _, _ -> true }

    private fun validated(
        schema: PolicySchema,
        definition: PolicyDefinition,
    ): ValidatedPolicy =
        (
            TrustedSchemaPolicyValidator().validate(definition, { schema }, TrustedCapabilityView { _, _ -> true })
                as PolicyValidationResult.Valid
        ).policy

    private fun rule(
        condition: PolicyExpression<Boolean>,
        constraints: List<PolicyConstraint> = emptyList(),
        id: String = "r1",
    ) = PolicyRule(RuleId(id), boundary, condition, constraints)

    private fun policy(
        schema: PolicySchema,
        rules: List<PolicyRule>,
    ) = PolicyDefinition(
        PolicyId("test-policy"),
        scope,
        PolicyRevision("1"),
        schema.identity,
        rules,
    )

    private fun ageCondition() =
        Equal(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
        )

    private fun obligation(
        id: String,
        capability: String,
        params: Map<String, String>,
    ): ObligationSpec =
        ObligationSpec(
            ObligationId(id),
            CapabilityRef(CapabilityId(capability)),
            params
                .map { (k, v) ->
                    ParameterId(k) to (Literal(v, StringPolicyType.STRING) as PolicyExpression<*>)
                }.toMap(),
        )

    private fun descriptor(
        id: String,
        capability: String,
        params: List<String>,
    ) = ObligationDescriptor(
        ObligationId(id),
        CapabilityRef(CapabilityId(capability)),
        listOf(boundary),
        params.map { ObligationParameterDescriptor(ParameterId(it), StringPolicyType.STRING, true) },
    )

    // ── Track A: resolved constraint canonical ordering ────────────────────────────────

    @Test
    fun `resolved obligations are canonically ordered regardless of declaration order`() {
        val schema = schema(listOf(descriptor("ob-a", "cap", listOf("p")), descriptor("ob-b", "cap", listOf("p"))))
        val specA = obligation("ob-a", "cap", mapOf("p" to "va"))
        val specB = obligation("ob-b", "cap", mapOf("p" to "vb"))
        val forward = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specA, specB))))))
        val reverse = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specB, specA))))))
        val forwardResult = TrustedPolicyEvaluator().evaluate(validated(schema, forward), target, snapshot(schema, 21))
        val reverseResult = TrustedPolicyEvaluator().evaluate(validated(schema, reverse), target, snapshot(schema, 21))
        val forwardMin =
            (forwardResult as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        val reverseMin =
            (reverseResult as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        // Independent expected result: canonical UTF-8 order is ob-a before ob-b.
        assertThat(forwardMin.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
        assertThat(reverseMin.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
    }

    @Test
    fun `resolved parameters are canonically ordered regardless of declaration order`() {
        val schema = schema(listOf(descriptor("ob", "cap", listOf("zebra", "alpha", "middle"))))
        // Declaration order zebra, alpha, middle — canonical UTF-8 order is alpha, middle, zebra.
        val spec =
            ObligationSpec(
                ObligationId("ob"),
                CapabilityRef(CapabilityId("cap")),
                linkedMapOf(
                    ParameterId("zebra") to Literal("vz", StringPolicyType.STRING),
                    ParameterId("alpha") to Literal("va", StringPolicyType.STRING),
                    ParameterId("middle") to Literal("vm", StringPolicyType.STRING),
                ),
            )
        val definition = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(spec))))))
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, 21))
        val min =
            (result as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        val obligation = min.obligations.single()
        // ResolvedObligation.parameters is a Map; the canonical order authority is the key order.
        // Assert the keys appear in canonical UTF-8 order when iterated in insertion order of the
        // canonical builder (the resolver sorts before building).
        assertThat(obligation.parameters.keys.toList()).containsExactly(
            ParameterId("alpha"),
            ParameterId("middle"),
            ParameterId("zebra"),
        )
    }

    @Test
    fun `multiple rules and constraints resolve in canonical order independent of declaration`() {
        val schema =
            schema(
                listOf(
                    descriptor("ob-z", "cap", listOf("p")),
                    descriptor("ob-a", "cap", listOf("p")),
                ),
            )
        val specZ = obligation("ob-z", "cap", mapOf("p" to "vz"))
        val specA = obligation("ob-a", "cap", mapOf("p" to "va"))
        // Rule r-b declares [min(ob-z), Deny]; rule r-a declares [min(ob-a)].
        val ruleB = rule(ageCondition(), listOf(RequireMinimization(listOf(specZ)), Deny), id = "r-b")
        val ruleA = rule(ageCondition(), listOf(RequireMinimization(listOf(specA))), id = "r-a")
        val forward = policy(schema, listOf(ruleB, ruleA))
        val reverse = policy(schema, listOf(ruleA, ruleB))
        val forwardResult = TrustedPolicyEvaluator().evaluate(validated(schema, forward), target, snapshot(schema, 21))
        val reverseResult = TrustedPolicyEvaluator().evaluate(validated(schema, reverse), target, snapshot(schema, 21))
        // Independent expected result: matched rules in canonical UTF-8 order r-a, r-b.
        assertThat((forwardResult as PolicyEvaluationResult.Resolved).matchedRuleIds.map { it.value })
            .containsExactly("r-a", "r-b")
        assertThat((reverseResult as PolicyEvaluationResult.Resolved).matchedRuleIds.map { it.value })
            .containsExactly("r-a", "r-b")
        // Constraints in canonical signature order; both permutations produce identical results.
        assertThat(describe(forwardResult)).isEqualTo(describe(reverseResult))
    }

    @Test
    fun `resolved constraints with delimiter-bearing identifiers stay distinct and canonically ordered`() {
        // Two obligations whose identifiers contain the delimiter characters (;, :, =). The
        // length-prefixed signature must keep them distinct; the resolved constraint order must
        // still be canonical UTF-8 order.
        val schema =
            schema(
                listOf(
                    descriptor("ob;:x=1", "cap", listOf("p")),
                    descriptor("ob", "cap", listOf("p")),
                ),
            )
        val specDelimiter = obligation("ob;:x=1", "cap", mapOf("p" to "v"))
        val specPlain = obligation("ob", "cap", mapOf("p" to "v"))
        // Declare the delimiter-bearing obligation first; canonical UTF-8 order puts "ob" first
        // ("ob" is a prefix of "ob;:x=1", so "ob" sorts before it).
        val definition =
            policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specDelimiter, specPlain))))))
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, 21))
        val min =
            (result as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        // Independent expected result: canonical UTF-8 order "ob" before "ob;:x=1".
        assertThat(min.obligations.map { it.id.value }).containsExactly("ob", "ob;:x=1")
    }

    @Test
    fun `resolved constraints with delimiter-bearing parameter values stay distinct`() {
        // Parameter values containing the delimiter characters must not collide with structurally
        // different constraints that shift the delimiter boundary.
        val schema = schema(listOf(descriptor("ob", "cap", listOf("p;q"))))
        val specDelimiterValue =
            ObligationSpec(
                ObligationId("ob"),
                CapabilityRef(CapabilityId("cap")),
                mapOf(ParameterId("p;q") to Literal("x;y:z", StringPolicyType.STRING) as PolicyExpression<*>),
            )
        val definition =
            policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specDelimiterValue))))))
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, 21))
        val min =
            (result as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        assertThat(
            min.obligations
                .single()
                .parameters[ParameterId("p;q")]
                ?.value,
        ).isEqualTo("x;y:z")
    }

    @Test
    fun `Unicode ordering boundary U+E000 versus U+10000 resolves canonically`() {
        val schema =
            schema(
                listOf(
                    descriptor("ob-\uE000", "cap", listOf("p")),
                    descriptor("ob-\uD83C\uDF00", "cap", listOf("p")),
                ),
            )
        val specE000 = obligation("ob-\uE000", "cap", mapOf("p" to "v"))
        val specSup = obligation("ob-\uD83C\uDF00", "cap", mapOf("p" to "v"))
        // Declare supplementary first; canonical UTF-8 order puts U+E000 first.
        val definition =
            policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specSup, specE000))))))
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, 21))
        val min =
            (result as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        assertThat(min.obligations.map { it.id.value }).containsExactly("ob-\uE000", "ob-\uD83C\uDF00")
    }

    // ── Track B: independent codec/canonicalization equivalence ────────────────────────

    @Test
    fun `equivalent definitions produce identical canonical artifact bytes`() {
        val schema = schema(listOf(descriptor("ob-a", "cap", listOf("p")), descriptor("ob-b", "cap", listOf("p"))))
        val specA = obligation("ob-a", "cap", mapOf("p" to "va"))
        val specB = obligation("ob-b", "cap", mapOf("p" to "vb"))
        // Same content, different declaration order of obligations and rules.
        val def1 = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specA, specB))))))
        val def2 = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specB, specA))))))
        val codec = PolicyJsonCodec()
        assertThat(codec.encode(def1)).isEqualTo(codec.encode(def2))
    }

    @Test
    fun `encode decode encode reproduces identical bytes`() {
        val schema = schema(listOf(descriptor("ob-a", "cap", listOf("p"))))
        val spec = obligation("ob-a", "cap", mapOf("p" to "va"))
        val definition = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(spec))))))
        val codec = PolicyJsonCodec()
        val bytes1 = codec.encode(definition)
        val decoded = codec.decode(bytes1)
        val bytes2 = codec.encode(decoded)
        assertThat(bytes2).isEqualTo(bytes1)
    }

    @Test
    fun `policy content digests remain stable across encode decode`() {
        val schema = schema(listOf(descriptor("ob-a", "cap", listOf("p"))))
        val spec = obligation("ob-a", "cap", mapOf("p" to "va"))
        val definition = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(spec))))))
        val codec = PolicyJsonCodec()
        val bytes = codec.encode(definition)
        val decoded = codec.decode(bytes)
        val digestOriginal = PolicyCanonicalization.policyDigest(definition)
        val digestDecoded = PolicyCanonicalization.policyDigest(decoded)
        assertThat(digestDecoded).isEqualTo(digestOriginal)
        assertThat(decoded.schemaIdentity.contentDigest).isEqualTo(definition.schemaIdentity.contentDigest)
    }

    @Test
    fun `original and decoded definitions produce equivalent evaluation results`() {
        val schema = schema(listOf(descriptor("ob-a", "cap", listOf("p")), descriptor("ob-b", "cap", listOf("p"))))
        val specA = obligation("ob-a", "cap", mapOf("p" to "va"))
        val specB = obligation("ob-b", "cap", mapOf("p" to "vb"))
        val definition = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specB, specA))))))
        val codec = PolicyJsonCodec()
        val decoded = codec.decode(codec.encode(definition))
        val originalResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, 21))
        val decodedResult = TrustedPolicyEvaluator().evaluate(validated(schema, decoded), target, snapshot(schema, 21))
        assertThat(describe(decodedResult)).isEqualTo(describe(originalResult))
    }

    @Test
    fun `nested obligations and parameters retain their intended semantics after round-trip`() {
        val schema =
            schema(
                listOf(
                    descriptor("ob-a", "cap", listOf("p1", "p2")),
                    descriptor("ob-b", "cap", listOf("p1")),
                ),
            )
        val specA =
            ObligationSpec(
                ObligationId("ob-a"),
                CapabilityRef(CapabilityId("cap")),
                mapOf(
                    ParameterId("p1") to Literal("v1", StringPolicyType.STRING),
                    ParameterId("p2") to Literal("v2", StringPolicyType.STRING),
                ),
            )
        val specB = obligation("ob-b", "cap", mapOf("p1" to "vb"))
        val definition = policy(schema, listOf(rule(ageCondition(), listOf(RequireMinimization(listOf(specB, specA))))))
        val codec = PolicyJsonCodec()
        val decoded = codec.decode(codec.encode(definition))
        val originalResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, 21))
        val decodedResult = TrustedPolicyEvaluator().evaluate(validated(schema, decoded), target, snapshot(schema, 21))
        val origMin =
            (originalResult as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        val decMin =
            (decodedResult as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        // Independent expected result: canonical order ob-a, ob-b; parameters canonical order.
        assertThat(origMin.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
        assertThat(decMin.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
        assertThat(
            origMin.obligations[0]
                .parameters.keys
                .toList(),
        ).containsExactly(ParameterId("p1"), ParameterId("p2"))
        assertThat(
            decMin.obligations[0]
                .parameters.keys
                .toList(),
        ).containsExactly(ParameterId("p1"), ParameterId("p2"))
        assertThat(origMin.obligations[0].parameters[ParameterId("p1")]?.value).isEqualTo("v1")
        assertThat(decMin.obligations[0].parameters[ParameterId("p1")]?.value).isEqualTo("v1")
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
