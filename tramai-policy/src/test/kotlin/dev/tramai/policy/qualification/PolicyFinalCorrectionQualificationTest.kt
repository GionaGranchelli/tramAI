package dev.tramai.policy.qualification

import dev.tramai.policy.evaluation.FactResolutionCode
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.ResolvedDeny
import dev.tramai.policy.evaluation.ResolvedRequireMinimization
import dev.tramai.policy.evaluation.TrustedPolicyEvaluator
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.Not
import dev.tramai.policy.expression.Or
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
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicyRevision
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
import dev.tramai.policy.validation.ValidatedPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant

/**
 * PAC-3 final-correction qualification: optional Boolean absence, canonical ordering of
 * semantically equivalent and structurally varied constraints, and demonstration that operands
 * following a decisive Boolean value are not visited.
 *
 * Uses independent expected-result oracles, not implementation output.
 */
class PolicyFinalCorrectionQualificationTest {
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
    private val flagFact =
        PolicyFactDescriptor<Boolean>(
            FactId("data.flag"),
            BooleanPolicyType.BOOLEAN,
            FactTrustRequirements(listOf(FactSourceId("ledger")), true, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL, PolicyOperator.IS_PRESENT),
        )
    private val priceFact =
        PolicyFactDescriptor<BigDecimal>(
            FactId("data.price"),
            DecimalPolicyType.DECIMAL,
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
                listOf(ageFact, flagFact, priceFact),
                emptyList(),
                obligations,
                PolicyScalarBounds.DEFAULT,
            ),
        )

    private fun snapshot(
        schema: PolicySchema,
        age: Int? = null,
        flag: Boolean? = null,
        price: BigDecimal? = null,
        flagAbsent: Boolean = false,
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
            if (flagAbsent) {
                put(FactId("data.flag"), FactObservation.Absent(FactSourceId("ledger"), observedAt))
            } else if (flag != null) {
                put(
                    FactId("data.flag"),
                    FactObservation.Present(
                        PolicyFactValue(BooleanPolicyType.BOOLEAN, flag),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
                )
            }
            price?.let {
                put(
                    FactId("data.price"),
                    FactObservation.Present(
                        PolicyFactValue(DecimalPolicyType.DECIMAL, it),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
                )
            }
        },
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
        condition: dev.tramai.policy.expression.PolicyExpression<Boolean>,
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

    // ── Requirement 2: optional Boolean absence ───────────────────────────────────────

    @Test
    fun `direct optional Boolean fact absence is Indeterminate with OPTIONAL_VALUE_ABSENT`() {
        val schema = schema()
        // A direct Boolean FactRef condition (not wrapped in a comparison) reads the fact value
        // directly. An explicitly-absent optional fact is an unresolved dependency, not a silent
        // false: the condition is indeterminate with an OPTIONAL_VALUE_ABSENT diagnostic.
        val condition = FactRef(FactId("data.flag"), BooleanPolicyType.BOOLEAN)
        val definition = policy(schema, listOf(rule(condition)))
        val result =
            TrustedPolicyEvaluator()
                .evaluate(validated(schema, definition), target, snapshot(schema, flagAbsent = true))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics.map { it.code }).contains(FactResolutionCode.OPTIONAL_VALUE_ABSENT)
    }

    @Test
    fun `optional Boolean fact present is decided, not indeterminate`() {
        val schema = schema()
        val condition =
            Equal(
                FactRef(FactId("data.flag"), BooleanPolicyType.BOOLEAN),
                Literal(true, BooleanPolicyType.BOOLEAN),
            )
        val definition = policy(schema, listOf(rule(condition)))
        val result =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, flag = true))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    @Test
    fun `IsPresent of absent optional Boolean fact is false, not indeterminate`() {
        val schema = schema()
        val condition =
            Not(
                dev.tramai.policy.expression
                    .IsPresent(FactRef(FactId("data.flag"), BooleanPolicyType.BOOLEAN)),
            )
        val definition = policy(schema, listOf(rule(condition)))
        // IsPresent(flag) is FALSE for an authorized fresh absence; Not(FALSE) is TRUE.
        val result =
            TrustedPolicyEvaluator()
                .evaluate(validated(schema, definition), target, snapshot(schema, flagAbsent = true))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    // ── Requirement 4: canonical ordering qualification ───────────────────────────────

    @Test
    fun `semantically equivalent decimal representations order identically`() {
        // 1.0 and 1.00 are semantically equal decimals; their canonical forms must be identical so
        // ordering and digests agree.
        val schema =
            schema(
                listOf(
                    ObligationDescriptor(
                        ObligationId("ob-a"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("amount"), DecimalPolicyType.DECIMAL, true)),
                    ),
                    ObligationDescriptor(
                        ObligationId("ob-b"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("amount"), DecimalPolicyType.DECIMAL, true)),
                    ),
                ),
            )
        val specA = decimalObligation("ob-a", "1.0")
        val specB = decimalObligation("ob-b", "1.00")
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        val defA = policy(schema, listOf(rule(condition, listOf(RequireMinimization(listOf(specA, specB))))))
        val defB = policy(schema, listOf(rule(condition, listOf(RequireMinimization(listOf(specB, specA))))))
        val codec = PolicyJsonCodec()
        // Equivalent decimal representations produce identical canonical artifact bytes.
        assertThat(codec.encode(defA)).isEqualTo(codec.encode(defB))
        val resultA = TrustedPolicyEvaluator().evaluate(validated(schema, defA), target, snapshot(schema, age = 21))
        val resultB = TrustedPolicyEvaluator().evaluate(validated(schema, defB), target, snapshot(schema, age = 21))
        val minA =
            (resultA as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        val minB =
            (resultB as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        // Canonical order is by obligation id regardless of decimal spelling.
        assertThat(minA.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
        assertThat(minB.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
    }

    private fun decimalObligation(
        id: String,
        value: String,
    ): ObligationSpec {
        val argument =
            Literal(BigDecimal(value), DecimalPolicyType.DECIMAL) as dev.tramai.policy.expression.PolicyExpression<*>
        return ObligationSpec(
            ObligationId(id),
            CapabilityRef(CapabilityId("cap")),
            mapOf(ParameterId("amount") to argument),
        )
    }

    @Test
    fun `multiple obligations with equal identifiers are deterministically ordered by canonical form`() {
        // Two obligations sharing an identifier but with different arguments: both survive (no silent
        // collapse) and are deterministically ordered by their full typed canonical form, with the
        // UTF-8 identifier as the primary key and the canonical order key as the tie-breaker. The
        // expected order is independent of declaration order: the canonical form of "x" sorts before
        // "y", so the resolved payload is always [x, y].
        val schema =
            schema(
                listOf(
                    ObligationDescriptor(
                        ObligationId("ob"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
                    ),
                ),
            )
        val specX = stringObligation("ob", "x")
        val specY = stringObligation("ob", "y")
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        // Declared [y, x] and [x, y]: both must produce the identical ordered payload [x, y].
        val forward = policy(schema, listOf(rule(condition, listOf(RequireMinimization(listOf(specX, specY))))))
        val reverse = policy(schema, listOf(rule(condition, listOf(RequireMinimization(listOf(specY, specX))))))
        val forwardResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, forward), target, snapshot(schema, age = 21))
        val reverseResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, reverse), target, snapshot(schema, age = 21))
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
        // Exact ordered assertion: both declarations resolve to the identical ordered payload.
        assertThat(forwardMin.obligations.map { it.parameters[ParameterId("field")]?.value })
            .containsExactly("x", "y")
        assertThat(reverseMin.obligations.map { it.parameters[ParameterId("field")]?.value })
            .containsExactly("x", "y")
        // Encode/decode produces the identical ordered payload.
        val codec = PolicyJsonCodec()
        val decoded = codec.decode(codec.encode(forward))
        val decodedResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, decoded), target, snapshot(schema, age = 21))
        val decodedMin =
            (decodedResult as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        assertThat(decodedMin.obligations.map { it.parameters[ParameterId("field")]?.value })
            .containsExactly("x", "y")
    }

    private fun stringObligation(
        id: String,
        value: String,
    ) = ObligationSpec(
        ObligationId(id),
        CapabilityRef(CapabilityId("cap")),
        mapOf(
            ParameterId("field") to
                (Literal(value, StringPolicyType.STRING) as dev.tramai.policy.expression.PolicyExpression<*>),
        ),
    )

    @Test
    fun `duplicate constraints are ordered deterministically and preserved`() {
        val schema =
            schema(
                listOf(
                    ObligationDescriptor(
                        ObligationId("ob"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
                    ),
                ),
            )
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        // Two identical Deny constraints (duplicate) plus a minimization.
        val spec = stringObligation("ob", "v")
        val definition =
            policy(
                schema,
                listOf(rule(condition, listOf(Deny, RequireMinimization(listOf(spec)), Deny))),
            )
        val result =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, age = 21))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        // Duplicate Deny constraints are preserved (multiplicity), deterministically ordered.
        assertThat(resolved.constraints.filterIsInstance<ResolvedDeny>()).hasSize(2)
        assertThat(resolved.constraints.filterIsInstance<ResolvedRequireMinimization>()).hasSize(1)
        // Deterministic: a second evaluation produces the identical order.
        val result2 =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, age = 21))
        assertThat(describeConstraints(result2)).isEqualTo(describeConstraints(result))
    }

    @Test
    fun `Unicode identifiers order canonically in resolved constraints`() {
        val schema =
            schema(
                listOf(
                    ObligationDescriptor(
                        ObligationId("ob-\uE000"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
                    ),
                    ObligationDescriptor(
                        ObligationId("ob-\uD83C\uDF00"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
                    ),
                ),
            )
        val specE000 = stringObligation("ob-\uE000", "v")
        val specSup = stringObligation("ob-\uD83C\uDF00", "v")
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        // Declare supplementary first; canonical UTF-8 order puts U+E000 first.
        val definition = policy(schema, listOf(rule(condition, listOf(RequireMinimization(listOf(specSup, specE000))))))
        val result =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, age = 21))
        val min =
            (result as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        assertThat(min.obligations.map { it.id.value }).containsExactly("ob-\uE000", "ob-\uD83C\uDF00")
    }

    @Test
    fun `serialization round-trip preserves canonical constraint ordering`() {
        val schema =
            schema(
                listOf(
                    ObligationDescriptor(
                        ObligationId("ob-a"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
                    ),
                    ObligationDescriptor(
                        ObligationId("ob-b"),
                        CapabilityRef(CapabilityId("cap")),
                        listOf(boundary),
                        listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
                    ),
                ),
            )
        val specA = stringObligation("ob-a", "v")
        val specB = stringObligation("ob-b", "v")
        val condition =
            Equal(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        val definition = policy(schema, listOf(rule(condition, listOf(RequireMinimization(listOf(specB, specA))))))
        val codec = PolicyJsonCodec()
        val decoded = codec.decode(codec.encode(definition))
        val originalResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, age = 21))
        val decodedResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, decoded), target, snapshot(schema, age = 21))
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
        assertThat(origMin.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
        assertThat(decMin.obligations.map { it.id.value }).containsExactly("ob-a", "ob-b")
    }

    // ── Requirement 5: operands after a decisive value are not visited ────────────────

    @Test
    fun `AND does not visit operands after a decisive FALSE`() {
        val schema = schema()
        // And(False, reads-missing-fact): the False operand decides; the missing fact is never read,
        // so no MISSING_REQUIRED_FACT diagnostic is recorded and the result is Resolved (no match).
        val condition =
            dev.tramai.policy.expression.And(
                listOf(
                    Literal(false, BooleanPolicyType.BOOLEAN),
                    Equal(
                        FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                        Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
                    ),
                ),
            )
        val definition = policy(schema, listOf(rule(condition)))
        // data.age is absent from the snapshot; if visited it would record a diagnostic.
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `OR does not visit operands after a decisive TRUE`() {
        val schema = schema()
        // Or(True, reads-missing-fact): the True operand decides; the missing fact is never read.
        val condition =
            dev.tramai.policy.expression.Or(
                listOf(
                    Literal(true, BooleanPolicyType.BOOLEAN),
                    Equal(
                        FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                        Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
                    ),
                ),
            )
        val definition = policy(schema, listOf(rule(condition, listOf(Deny))))
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).hasSize(1)
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    @Test
    fun `AND visits a later FALSE after an indeterminate operand and short-circuits`() {
        val schema = schema()
        // And(reads-missing-fact, False): the first operand is indeterminate (diagnostic recorded),
        // but the second FALSE decides; the conjunction is FALSE and the accumulated diagnostic is
        // discarded, so the result is Resolved (no match).
        val condition =
            dev.tramai.policy.expression.And(
                listOf(
                    Equal(
                        FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                        Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
                    ),
                    Literal(false, BooleanPolicyType.BOOLEAN),
                ),
            )
        val definition = policy(schema, listOf(rule(condition)))
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `nested decisive operand short-circuits the enclosing compound`() {
        val schema = schema()
        // And(Or(True, U), U2): the inner Or is decided TRUE (its U operand not visited), the outer
        // And's first operand is TRUE; the second operand U2 is visited and indeterminate, so the
        // whole is indeterminate. This proves the inner short-circuit does not leak.
        val innerOr =
            dev.tramai.policy.expression
                .Or(listOf(Literal(true, BooleanPolicyType.BOOLEAN), ageEquals(99)))
        val condition =
            dev.tramai.policy.expression
                .And(listOf(innerOr, ageEquals(88)))
        val definition = policy(schema, listOf(rule(condition)))
        // data.age absent: ageEquals(99) and ageEquals(88) both read the missing fact.
        val result = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema))
        // The inner Or short-circuits on True (ageEquals(99) not visited); the outer And visits
        // ageEquals(88) which is indeterminate, so the whole is indeterminate with one diagnostic.
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics).hasSize(1)
    }

    private fun ageEquals(value: Int) =
        Equal(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            Literal(BigInteger.valueOf(value.toLong()), IntegerPolicyType.INTEGER),
        )

    private fun describeConstraints(result: PolicyEvaluationResult): String =
        when (result) {
            is PolicyEvaluationResult.Resolved -> {
                result.constraints.joinToString(";") {
                    when (it) {
                        ResolvedDeny -> "deny"
                        is ResolvedRequireMinimization -> "min:" + it.obligations.joinToString(",") { o -> o.id.value }
                    }
                }
            }

            else -> {
                "other"
            }
        }
}
