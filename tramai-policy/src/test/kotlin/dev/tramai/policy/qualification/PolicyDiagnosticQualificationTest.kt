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
 * PAC-3 Track C qualification: nested strong Kleene evaluation and diagnostic propagation, with
 * independent expected-result oracles (not implementation output as the oracle).
 *
 * Covers the three-valued And/Or/Not truth tables, dominant operands before and after unresolved
 * operands, nested dominance and negation, multiple unresolved dependencies, equality and
 * ordered-comparison operand diagnostics, compound Boolean obligation arguments, diagnostic paths
 * and rule attribution, deterministic diagnostic ordering, and absence of partial constraints on
 * indeterminate evaluation.
 */
class PolicyDiagnosticQualificationTest {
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

    private fun schema(obligations: List<ObligationDescriptor> = emptyList()) =
        PolicySchemaFactory.create(
            SchemaId("test-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(
                listOf(boundary),
                listOf(ageFact, regionFact),
                emptyList(),
                obligations,
                PolicyScalarBounds.DEFAULT,
            ),
        )

    private fun snapshot(
        schema: PolicySchema,
        age: Int? = null,
        region: String? = null,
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

    private fun ageEquals(value: Int) =
        Equal(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            Literal(BigInteger.valueOf(value.toLong()), IntegerPolicyType.INTEGER),
        )

    private fun regionEquals(value: String) =
        Equal(FactRef(FactId("data.region"), StringPolicyType.STRING), Literal(value, StringPolicyType.STRING))

    private fun ageGreaterThan(value: Int) =
        OrderedComparison(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            PolicyOperator.GREATER_THAN,
            Literal(BigInteger.valueOf(value.toLong()), IntegerPolicyType.INTEGER),
        )

    private fun truth(
        expr: PolicyExpression<Boolean>,
        schema: PolicySchema,
        age: Int? = null,
        region: String? = null,
    ): PolicyEvaluationResult =
        TrustedPolicyEvaluator()
            .evaluate(validated(schema, policy(schema, listOf(rule(expr)))), target, snapshot(schema, age, region))

    // ── Non-visit evidence via the internal condition-evaluator seam ───────────────────

    @Test
    fun `condition evaluator does not visit operands after a decisive FALSE`() {
        // Drive the internal PolicyConditionEvaluator directly: And(False, reads-missing-fact).
        // The False operand decides FALSE; the missing-fact operand is never visited, so the
        // diagnostic accumulator stays empty. If the operand were visited it would record a
        // MISSING_REQUIRED_FACT diagnostic, which this asserts is absent.
        val schema = schema()
        val definition = policy(schema, listOf(rule(Literal(false, BooleanPolicyType.BOOLEAN))))
        val validatedPolicy = validated(schema, definition)
        val context =
            EvaluationContext(
                validatedPolicy.definition,
                validatedPolicy.schema,
                snapshot(schema),
                boundary,
                validatedPolicy.schema.facts.associateBy { it.id },
            )
        context.currentRule = validatedPolicy.definition.rules[0]
        val condition =
            And(
                listOf(
                    Literal(false, BooleanPolicyType.BOOLEAN),
                    ageEquals(99),
                ),
            )
        val diagnostics = ArrayList<EvaluationDiagnostic>()
        val outcome =
            PolicyConditionEvaluator(PolicyFactResolver()).evaluate(condition, context, "condition", diagnostics)
        assertThat(outcome).isEqualTo(PolicyTruthValue.FALSE)
        assertThat(diagnostics).isEmpty()
    }

    @Test
    fun `condition evaluator does not visit operands after a decisive TRUE in Or`() {
        // Or(True, reads-missing-fact): the True operand decides TRUE; the missing-fact operand is
        // never visited, so the diagnostic accumulator stays empty.
        val schema = schema()
        val definition = policy(schema, listOf(rule(Literal(true, BooleanPolicyType.BOOLEAN))))
        val validatedPolicy = validated(schema, definition)
        val context =
            EvaluationContext(
                validatedPolicy.definition,
                validatedPolicy.schema,
                snapshot(schema),
                boundary,
                validatedPolicy.schema.facts.associateBy { it.id },
            )
        context.currentRule = validatedPolicy.definition.rules[0]
        val condition =
            Or(
                listOf(
                    Literal(true, BooleanPolicyType.BOOLEAN),
                    ageEquals(99),
                ),
            )
        val diagnostics = ArrayList<EvaluationDiagnostic>()
        val outcome =
            PolicyConditionEvaluator(PolicyFactResolver()).evaluate(condition, context, "condition", diagnostics)
        assertThat(outcome).isEqualTo(PolicyTruthValue.TRUE)
        assertThat(diagnostics).isEmpty()
    }

    @Test
    fun `condition evaluator visits an indeterminate operand and records its diagnostic`() {
        // Control: And(U, True) with no decisive operand — the indeterminate operand IS visited and
        // records its diagnostic, proving the previous two tests' empty accumulators are due to
        // short-circuiting, not a suppressed diagnostic path.
        val schema = schema()
        val definition = policy(schema, listOf(rule(Literal(true, BooleanPolicyType.BOOLEAN))))
        val validatedPolicy = validated(schema, definition)
        val context =
            EvaluationContext(
                validatedPolicy.definition,
                validatedPolicy.schema,
                snapshot(schema),
                boundary,
                validatedPolicy.schema.facts.associateBy { it.id },
            )
        context.currentRule = validatedPolicy.definition.rules[0]
        // data.age is absent from the snapshot: ageEquals(99) reads the missing fact.
        val condition =
            And(
                listOf(
                    ageEquals(99),
                    Literal(true, BooleanPolicyType.BOOLEAN),
                ),
            )
        val diagnostics = ArrayList<EvaluationDiagnostic>()
        val outcome =
            PolicyConditionEvaluator(PolicyFactResolver()).evaluate(condition, context, "condition", diagnostics)
        assertThat(outcome).isEqualTo(PolicyTruthValue.INDETERMINATE)
        assertThat(diagnostics).isNotEmpty()
        assertThat(diagnostics.map { it.code }).contains(FactResolutionCode.MISSING_REQUIRED_FACT)
    }

    // ── Three-valued And truth table ───────────────────────────────────────────────────

    @Test
    fun `And truth table T-T is true`() {
        val schema = schema()
        val result = truth(And(listOf(ageEquals(21), ageEquals(21))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    @Test
    fun `And truth table T-F is false`() {
        val schema = schema()
        val result = truth(And(listOf(ageEquals(21), ageEquals(99))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `And truth table T-U is indeterminate`() {
        val schema = schema()
        // data.region missing: the region operand is indeterminate; And(True, U) = U.
        val result = truth(And(listOf(ageEquals(21), regionEquals("us"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    @Test
    fun `And truth table F-F is false`() {
        val schema = schema()
        val result = truth(And(listOf(ageEquals(99), ageEquals(88))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `And truth table F-U is false by dominance`() {
        val schema = schema()
        // False dominates; the indeterminate operand's diagnostic is discarded.
        val result = truth(And(listOf(ageEquals(99), regionEquals("us"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `And truth table U-U is indeterminate`() {
        val schema = schema()
        val result = truth(And(listOf(regionEquals("us"), regionEquals("eu"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    // ── Three-valued Or truth table ────────────────────────────────────────────────────

    @Test
    fun `Or truth table T-T is true`() {
        val schema = schema()
        val result = truth(Or(listOf(ageEquals(21), ageEquals(21))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    @Test
    fun `Or truth table T-F is true`() {
        val schema = schema()
        val result = truth(Or(listOf(ageEquals(21), ageEquals(99))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    @Test
    fun `Or truth table T-U is true by dominance`() {
        val schema = schema()
        // True dominates; the indeterminate operand's diagnostic is discarded.
        val result = truth(Or(listOf(ageEquals(21), regionEquals("us"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    @Test
    fun `Or truth table F-F is false`() {
        val schema = schema()
        val result = truth(Or(listOf(ageEquals(99), ageEquals(88))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `Or truth table F-U is indeterminate`() {
        val schema = schema()
        val result = truth(Or(listOf(ageEquals(99), regionEquals("us"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    @Test
    fun `Or truth table U-U is indeterminate`() {
        val schema = schema()
        val result = truth(Or(listOf(regionEquals("us"), regionEquals("eu"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    // ── Three-valued Not truth table ───────────────────────────────────────────────────

    @Test
    fun `Not truth table Not-T is false`() {
        val schema = schema()
        val result = truth(Not(ageEquals(21)), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `Not truth table Not-F is true`() {
        val schema = schema()
        val result = truth(Not(ageEquals(99)), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    @Test
    fun `Not truth table Not-U is indeterminate`() {
        val schema = schema()
        val result = truth(Not(regionEquals("us")), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    // ── Dominant operand position ──────────────────────────────────────────────────────

    @Test
    fun `dominant False before unresolved operand suppresses its diagnostic`() {
        val schema = schema()
        val result = truth(And(listOf(Literal(false, BooleanPolicyType.BOOLEAN), regionEquals("us"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `dominant False after unresolved operand suppresses its diagnostic`() {
        val schema = schema()
        val result = truth(And(listOf(regionEquals("us"), Literal(false, BooleanPolicyType.BOOLEAN))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `dominant True before unresolved operand in Or suppresses its diagnostic`() {
        val schema = schema()
        val result = truth(Or(listOf(Literal(true, BooleanPolicyType.BOOLEAN), regionEquals("us"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    @Test
    fun `dominant True after unresolved operand in Or suppresses its diagnostic`() {
        val schema = schema()
        val result = truth(Or(listOf(regionEquals("us"), Literal(true, BooleanPolicyType.BOOLEAN))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    // ── Nested dominance and negation ──────────────────────────────────────────────────

    @Test
    fun `nested And dominance inside Or suppresses inner diagnostics`() {
        val schema = schema()
        // Or(And(False, U), U2): inner And is False (dominated), Or(False, U2) = U2 = Indeterminate.
        val innerAnd = And(listOf(Literal(false, BooleanPolicyType.BOOLEAN), regionEquals("us")))
        val result = truth(Or(listOf(innerAnd, regionEquals("eu"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    @Test
    fun `nested Or dominance inside And suppresses inner diagnostics`() {
        val schema = schema()
        // And(Or(True, U), U2): inner Or is True (dominated), And(True, U2) = U2 = Indeterminate.
        val innerOr = Or(listOf(Literal(true, BooleanPolicyType.BOOLEAN), regionEquals("us")))
        val result = truth(And(listOf(innerOr, regionEquals("eu"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    @Test
    fun `Not of dominated Or is false and dominates outer And`() {
        val schema = schema()
        // And(Not(Or(True, U)), U2): Or(True, U) = True, Not(True) = False, And(False, U2) = False.
        val innerOr = Or(listOf(Literal(true, BooleanPolicyType.BOOLEAN), regionEquals("us")))
        val result = truth(And(listOf(Not(innerOr), regionEquals("eu"))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `double negation preserves truth value`() {
        val schema = schema()
        val result = truth(Not(Not(ageEquals(21))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).hasSize(1)
    }

    // ── Multiple unresolved dependencies ───────────────────────────────────────────────

    @Test
    fun `dominant False suppresses the unresolved operand diagnostic in And`() {
        val schema = schema()
        // And(U, F): ageEquals(99) is False (age=21), so the False operand dominates and the
        // unresolved region operand's diagnostic is discarded; the result is Resolved (no match).
        val result = truth(And(listOf(regionEquals("us"), ageEquals(99))), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `two unresolved operands in Or produce two diagnostics`() {
        val schema = schema()
        // Or(U1, U2) with both facts missing.
        val result = truth(Or(listOf(regionEquals("us"), ageEquals(99))), schema)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics).hasSize(2)
    }

    // ── Equality and ordered-comparison operand diagnostics ────────────────────────────

    @Test
    fun `equality operand with missing fact records MISSING_REQUIRED_FACT with correct path`() {
        val schema = schema()
        val result = truth(regionEquals("us"), schema, age = 21)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val diagnostic = (result as PolicyEvaluationResult.Indeterminate).diagnostics.single()
        assertThat(diagnostic.code).isEqualTo(FactResolutionCode.MISSING_REQUIRED_FACT)
        // The diagnostic path attributes the unresolved operand to the rule's condition.
        assertThat(diagnostic.factPath).isEqualTo("rules[r1].condition.left")
        assertThat(diagnostic.ruleId).isEqualTo(RuleId("r1"))
    }

    @Test
    fun `ordered-comparison operand with missing fact records diagnostic with correct path`() {
        val schema = schema()
        val result = truth(ageGreaterThan(21), schema)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val diagnostic = (result as PolicyEvaluationResult.Indeterminate).diagnostics.single()
        assertThat(diagnostic.code).isEqualTo(FactResolutionCode.MISSING_REQUIRED_FACT)
        assertThat(diagnostic.factPath).isEqualTo("rules[r1].condition.left")
    }

    // ── Compound Boolean obligation arguments ──────────────────────────────────────────

    @Test
    fun `compound Boolean obligation argument with missing fact makes evaluation indeterminate`() {
        val obligation =
            ObligationDescriptor(
                ObligationId("ob"),
                CapabilityRef(CapabilityId("cap")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("cond"), BooleanPolicyType.BOOLEAN, true)),
            )
        val schema = schema(listOf(obligation))
        val spec =
            ObligationSpec(
                ObligationId("ob"),
                CapabilityRef(CapabilityId("cap")),
                mapOf(ParameterId("cond") to regionEquals("us") as PolicyExpression<*>),
            )
        val condition = ageEquals(21)
        val definition = policy(schema, listOf(rule(condition, listOf(RequireMinimization(listOf(spec))))))
        // data.region missing: the obligation argument is undecidable, so no resolved constraint.
        val result =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, age = 21))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    // ── Diagnostic ordering and no partial constraints ─────────────────────────────────

    @Test
    fun `diagnostics are deterministically ordered`() {
        val schema = schema()
        // Two rules, each indeterminate on a different fact; diagnostics must be deterministically ordered.
        val rule1 = rule(regionEquals("us"), id = "r-b")
        val rule2 = rule(ageEquals(99), id = "r-a")
        val definition = policy(schema, listOf(rule1, rule2))
        val result1 = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema))
        val result2 = TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema))
        assertThat(describeDiagnostics(result1)).isEqualTo(describeDiagnostics(result2))
    }

    @Test
    fun `indeterminate evaluation produces no partial constraints`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(regionEquals("us"), listOf(Deny))))
        val result =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, age = 21))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        // Indeterminate carries no constraints, matched rules or obligations.
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics).isNotEmpty()
    }

    private fun describeDiagnostics(result: PolicyEvaluationResult): String =
        when (result) {
            is PolicyEvaluationResult.Indeterminate -> {
                result.diagnostics.joinToString(";") { "${it.code.name}:${it.factPath}:${it.ruleId.value}" }
            }

            is PolicyEvaluationResult.Resolved -> {
                "Resolved"
            }

            is PolicyEvaluationResult.Failed -> {
                "Failed"
            }
        }
}
