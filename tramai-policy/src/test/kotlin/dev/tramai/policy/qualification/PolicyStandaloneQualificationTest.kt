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
import dev.tramai.policy.evaluation.ResolvedDeny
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
 * PAC-3 standalone qualification: executable independent acceptance tests closing the two
 * mandatory blockers recorded at PAC-2 merge.
 *
 * Blocker 1: Short-circuit diagnostic semantics qualified only at oracle level.
 * Blocker 2: Nested canonical ordering qualified only for U+E000/U+10000 identifiers.
 *
 * These tests use only the policy module's own production components (dependency-isolated) and
 * prove qualification through executable acceptance criteria, not oracle-driven patterns.
 */
class PolicyStandaloneQualificationTest {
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
            listOf(PolicyOperator.EQUAL, PolicyOperator.GREATER_THAN, PolicyOperator.LESS_THAN),
        )
    private val regionFact =
        PolicyFactDescriptor<String>(
            FactId("data.region"),
            StringPolicyType.STRING,
            FactTrustRequirements(listOf(FactSourceId("registry")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL),
        )
    private val sensitivityFact =
        PolicyFactDescriptor<BigInteger>(
            FactId("workload.sensitivity"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("classification")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(
                PolicyOperator.EQUAL,
                PolicyOperator.GREATER_THAN,
                PolicyOperator.LESS_THAN,
                PolicyOperator.LESS_THAN_OR_EQUAL,
            ),
        )

    private fun schema(
        facts: List<PolicyFactDescriptor<*>> = listOf(ageFact, regionFact, sensitivityFact),
        obligations: List<ObligationDescriptor> = emptyList(),
    ) = PolicySchemaFactory.create(
        SchemaId("test-schema"),
        SchemaRevision("v1"),
        PolicySchemaContent(listOf(boundary), facts, emptyList(), obligations, PolicyScalarBounds.DEFAULT),
    )

    private fun snapshot(
        schema: PolicySchema,
        age: Int? = null,
        region: String? = null,
        sensitivity: Int? = null,
    ) = TrustedFactSnapshot.fromAuthenticatedHost(
        schema.identity,
        target,
        evaluationTime,
        buildMap {
            age?.let {
                put(
                    FactId("data.age"),
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(it.toLong())),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
                )
            }
            region?.let {
                put(
                    FactId("data.region"),
                    FactObservation.Present(
                        PolicyFactValue(StringPolicyType.STRING, it),
                        FactSourceId("registry"),
                        observedAt,
                    ),
                )
            }
            sensitivity?.let {
                put(
                    FactId("workload.sensitivity"),
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(it.toLong())),
                        FactSourceId("classification"),
                        observedAt,
                    ),
                )
            }
        },
    ) { _, _ -> true }

    private fun validate(
        schema: PolicySchema,
        definition: PolicyDefinition,
    ) = TrustedSchemaPolicyValidator().validate(definition, { schema }, TrustedCapabilityView { _, _ -> true })

    private fun validated(
        schema: PolicySchema,
        definition: PolicyDefinition,
    ): ValidatedPolicy = (validate(schema, definition) as PolicyValidationResult.Valid).policy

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

    // ─────────────────────────────────────────────────────────────────────────────────────
    // BLOCKER 1: Short-circuit diagnostic semantics — nested propagation qualification
    // ─────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `nested And with dominating False at depth 2 suppresses all dominated diagnostics`() {
        val schema = schema()
        val unknown1 =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
            )
        val unknown2 =
            Equal(
                FactRef(FactId("data.region"), StringPolicyType.STRING),
                Literal("nonexistent", StringPolicyType.STRING),
            )
        val innerAnd = And(listOf(unknown1, Literal(false, BooleanPolicyType.BOOLEAN)))
        val outerAnd = And(listOf(innerAnd, unknown2))
        val definition = policy(schema, listOf(rule(outerAnd)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `nested Or with dominating True at depth 3 suppresses all dominated diagnostics`() {
        val schema = schema()
        val unknown1 =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
            )
        val unknown2 =
            Equal(
                FactRef(FactId("data.region"), StringPolicyType.STRING),
                Literal("nonexistent", StringPolicyType.STRING),
            )
        val unknown3 =
            Equal(
                FactRef(FactId("workload.sensitivity"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(88), IntegerPolicyType.INTEGER),
            )
        val innerOr = Or(listOf(unknown1, Literal(true, BooleanPolicyType.BOOLEAN)))
        val middleOr = Or(listOf(innerOr, unknown2))
        val outerOr = Or(listOf(middleOr, unknown3))
        val definition = policy(schema, listOf(rule(outerOr, listOf(Deny))))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds.map { it.value }).containsExactly("r1")
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    @Test
    fun `mixed And-Or nesting preserves diagnostic completeness when no operand decides`() {
        val schema = schema()
        val u1 =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
            )
        val u2 =
            Equal(
                FactRef(FactId("data.region"), StringPolicyType.STRING),
                Literal("nonexistent", StringPolicyType.STRING),
            )
        val u3 =
            Equal(
                FactRef(FactId("workload.sensitivity"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(88), IntegerPolicyType.INTEGER),
            )
        val u4 =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(77), IntegerPolicyType.INTEGER),
            )
        val innerOr1 = Or(listOf(u1, u2))
        val innerOr2 = Or(listOf(u3, u4))
        val condition = And(listOf(innerOr1, innerOr2))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics).isNotEmpty()
        assertThat(indeterminate.diagnostics.map { it.code }).containsOnly(FactResolutionCode.MISSING_REQUIRED_FACT)
    }

    @Test
    fun `Not nesting with dominating literal inside preserves root result correctness`() {
        // And(Not(Or(True, Unknown)), Unknown2) — Or(True, Unknown) = True, Not(True) = False.
        // The outer And dominates with False, suppressing Unknown2's diagnostic.
        val schema = schema()
        val unknown =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
            )
        val innerOr = Or(listOf(Literal(true, BooleanPolicyType.BOOLEAN), unknown))
        val notInner = Not(innerOr)
        val unknown2 =
            Equal(
                FactRef(FactId("data.region"), StringPolicyType.STRING),
                Literal("nonexistent", StringPolicyType.STRING),
            )
        val condition = And(listOf(notInner, unknown2))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // BLOCKER 2: Nested canonical ordering — multiple obligations qualification
    // ─────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `multiple obligations in single RequireMinimization preserve canonical UTF-8 order`() {
        val obligationUe000 =
            ObligationDescriptor(
                ObligationId("obligation-\uE000"),
                CapabilityRef(CapabilityId("redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val obligationSupplementary =
            ObligationDescriptor(
                ObligationId("obligation-\uD83C\uDF00"),
                CapabilityRef(CapabilityId("redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val schema = schema(obligations = listOf(obligationUe000, obligationSupplementary))
        val specUe000 =
            ObligationSpec(
                ObligationId("obligation-\uE000"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("value-\uE000", StringPolicyType.STRING)),
            )
        val specSupplementary =
            ObligationSpec(
                ObligationId("obligation-\uD83C\uDF00"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("value-\uD83C\uDF00", StringPolicyType.STRING)),
            )
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        val constraint = RequireMinimization(listOf(specUe000, specSupplementary))
        val definition = policy(schema, listOf(rule(condition, listOf(constraint))))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, age = 21))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        val minimization = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        assertThat(minimization.obligations.map { it.id.value })
            .containsExactly("obligation-\uE000", "obligation-\uD83C\uDF00")
    }

    @Test
    fun `multiple constraints with multiple obligations each preserve canonical order independently`() {
        val obligationA =
            ObligationDescriptor(
                ObligationId("obligation-\uE000-a"),
                CapabilityRef(CapabilityId("redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val obligationB =
            ObligationDescriptor(
                ObligationId("obligation-\uD83C\uDF00-b"),
                CapabilityRef(CapabilityId("redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val schema = schema(obligations = listOf(obligationA, obligationB))
        val specA =
            ObligationSpec(
                ObligationId("obligation-\uE000-a"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("value-a", StringPolicyType.STRING)),
            )
        val specB =
            ObligationSpec(
                ObligationId("obligation-\uD83C\uDF00-b"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("value-b", StringPolicyType.STRING)),
            )
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        val constraint1 = RequireMinimization(listOf(specB, specA))
        val constraint2 = RequireMinimization(listOf(specA, specB))
        val definition = policy(schema, listOf(rule(condition, listOf(constraint1, constraint2))))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, age = 21))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        val minimizations = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>()
        assertThat(minimizations).hasSize(2)
        minimizations.forEach { m ->
            assertThat(m.obligations.map { it.id.value })
                .containsExactly("obligation-\uE000-a", "obligation-\uD83C\uDF00-b")
        }
    }

    @Test
    fun `codec round-trip preserves canonical ordering of nested constraints and obligations`() {
        val obligationUe000 =
            ObligationDescriptor(
                ObligationId("obligation-\uE000"),
                CapabilityRef(CapabilityId("redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val obligationSupplementary =
            ObligationDescriptor(
                ObligationId("obligation-\uD83C\uDF00"),
                CapabilityRef(CapabilityId("redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val schema = schema(obligations = listOf(obligationUe000, obligationSupplementary))
        val specUe000 =
            ObligationSpec(
                ObligationId("obligation-\uE000"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("value-\uE000", StringPolicyType.STRING)),
            )
        val specSupplementary =
            ObligationSpec(
                ObligationId("obligation-\uD83C\uDF00"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("value-\uD83C\uDF00", StringPolicyType.STRING)),
            )
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        val constraint = RequireMinimization(listOf(specSupplementary, specUe000))
        val definition = policy(schema, listOf(rule(condition, listOf(constraint))))
        val validated = validated(schema, definition)
        val originalResult = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, age = 21))
        val codec = PolicyJsonCodec()
        val bytes = codec.encode(definition)
        val decoded = codec.decode(bytes)
        // The decoded definition is in canonical order; the original is in declaration order.
        // Structural equality is order-sensitive for lists, so a permuted declaration is a
        // different definition (only the canonical digest is shared). The qualification
        // invariants are: canonical bytes round-trip, decoded re-encodes to identical bytes,
        // the canonical content digest is stable, and evaluation results are equivalent.
        assertThat(codec.encode(decoded)).isEqualTo(bytes)
        assertThat(decoded.schemaIdentity.contentDigest).isEqualTo(definition.schemaIdentity.contentDigest)
        val reValidated = validated(schema, decoded)
        val decodedResult = TrustedPolicyEvaluator().evaluate(reValidated, target, snapshot(schema, age = 21))
        assertThat(describe(originalResult)).isEqualTo(describe(decodedResult))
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
        assertThat(origMin.obligations.map { it.id.value }).isEqualTo(decMin.obligations.map { it.id.value })
        assertThat(origMin.obligations.map { it.id.value })
            .containsExactly("obligation-\uE000", "obligation-\uD83C\uDF00")
    }

    // ─────────────────────────────────────────────────────────────────────────────────────
    // Real end-to-end workload: provider-input minimization with multiple obligations
    // ─────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `real end-to-end workload with multiple obligations and short-circuit nesting`() {
        val piiObligation =
            ObligationDescriptor(
                ObligationId("redact-pii"),
                CapabilityRef(CapabilityId("pii-redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val secretObligation =
            ObligationDescriptor(
                ObligationId("redact-secret"),
                CapabilityRef(CapabilityId("secret-redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
            )
        val schema = schema(obligations = listOf(piiObligation, secretObligation))
        val sensitivityCheck =
            OrderedComparison(
                FactRef(FactId("workload.sensitivity"), IntegerPolicyType.INTEGER),
                PolicyOperator.LESS_THAN_OR_EQUAL,
                Literal(BigInteger.valueOf(7), IntegerPolicyType.INTEGER),
            )
        val regionCheck =
            Not(
                Equal(
                    FactRef(FactId("data.region"), StringPolicyType.STRING),
                    Literal("restricted", StringPolicyType.STRING),
                ),
            )
        val condition = And(listOf(sensitivityCheck, regionCheck))
        val piiSpec =
            ObligationSpec(
                ObligationId("redact-pii"),
                CapabilityRef(CapabilityId("pii-redaction")),
                mapOf(ParameterId("field") to Literal("national_id", StringPolicyType.STRING)),
            )
        val secretSpec =
            ObligationSpec(
                ObligationId("redact-secret"),
                CapabilityRef(CapabilityId("secret-redaction")),
                mapOf(ParameterId("field") to Literal("api_key", StringPolicyType.STRING)),
            )
        val minimization = RequireMinimization(listOf(secretSpec, piiSpec))
        val definition = policy(schema, listOf(rule(condition, listOf(minimization))))
        val validated = validated(schema, definition)
        val result =
            TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, sensitivity = 3, region = "us-east"))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).hasSize(1)
        val resolvedMin = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        assertThat(resolvedMin.obligations.map { it.id.value }).containsExactly("redact-pii", "redact-secret")
        assertThat(resolvedMin.obligations[0].parameters[ParameterId("field")]?.value).isEqualTo("national_id")
        assertThat(resolvedMin.obligations[1].parameters[ParameterId("field")]?.value).isEqualTo("api_key")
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
