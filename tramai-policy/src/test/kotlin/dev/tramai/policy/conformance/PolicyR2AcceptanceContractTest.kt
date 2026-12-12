package dev.tramai.policy.conformance

import dev.tramai.policy.evaluation.EvaluationFailureCode
import dev.tramai.policy.evaluation.FactResolutionCode
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.ResolvedDeny
import dev.tramai.policy.evaluation.ResolvedPolicyConstraint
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
import dev.tramai.policy.schema.EnumDescriptor
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.ObligationParameterDescriptor
import dev.tramai.policy.schema.PolicyEnumValue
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
import java.time.Duration
import java.time.Instant

/**
 * PAC-2-R2 test-first semantic closure.
 *
 * These are the behavioural acceptance tests for the PAC2-R01..R07 findings, written before any
 * production change. Each test encodes an accepted-contract outcome as an independent oracle and is
 * run against the current head to establish red/green evidence. They are deliberately independent of
 * the component contract tests: success is decided by the result kind and its exact payload, never by
 * the absence of diagnostics.
 */
class PolicyR2AcceptanceContractTest {
    private val boundary = BoundaryId("provider")
    private val scope = PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme"))
    private val target = EvaluationTarget(scope, boundary)
    private val observedAt = Instant.parse("2026-01-01T00:00:00Z")
    private val evaluationTime = Instant.parse("2026-01-01T00:00:10Z")
    private val codec = PolicyJsonCodec()

    private val ageFact =
        PolicyFactDescriptor(
            FactId("data.age"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL, PolicyOperator.NOT_EQUAL, PolicyOperator.LESS_THAN),
        )
    private val optionalNameFact =
        PolicyFactDescriptor(
            FactId("data.name"),
            StringPolicyType.STRING,
            FactTrustRequirements(listOf(FactSourceId("ledger")), true, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.IS_PRESENT, PolicyOperator.EQUAL),
        )
    private val redactionObligation =
        ObligationDescriptor(
            ObligationId("redact"),
            CapabilityRef(CapabilityId("redaction")),
            listOf(boundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
        )

    private fun schema(
        facts: List<PolicyFactDescriptor<*>> = listOf(ageFact, optionalNameFact),
        obligations: List<ObligationDescriptor> = listOf(redactionObligation),
    ): PolicySchema =
        PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(listOf(boundary), facts, emptyList(), obligations, PolicyScalarBounds.DEFAULT),
        )

    private fun policy(
        schema: PolicySchema,
        rules: List<PolicyRule>,
    ) = PolicyDefinition(
        PolicyId("policy"),
        scope,
        PolicyRevision("1"),
        schema.identity,
        rules,
    )

    private fun rule(
        condition: PolicyExpression<Boolean>,
        constraints: List<PolicyConstraint> = listOf(Deny),
        id: String = "r1",
    ) = PolicyRule(RuleId(id), boundary, condition, constraints)

    private fun validate(
        schema: PolicySchema,
        definition: PolicyDefinition,
        caps: TrustedCapabilityView = TrustedCapabilityView { _, _ -> true },
    ): PolicyValidationResult = TrustedSchemaPolicyValidator().validate(definition, { schema }, caps)

    private fun validated(
        schema: PolicySchema,
        definition: PolicyDefinition,
    ): ValidatedPolicy {
        val result = validate(schema, definition)
        assertThat(result).isInstanceOf(PolicyValidationResult.Valid::class.java)
        return (result as PolicyValidationResult.Valid).policy
    }

    private fun snapshot(
        schema: PolicySchema,
        entries: Map<FactId, FactObservation>,
        evaluationTime: Instant = this.evaluationTime,
    ) = TrustedFactSnapshot.fromAuthenticatedHost(schema.identity, target, evaluationTime, entries) { _, _ -> true }

    private fun agePresent(value: Long) =
        mapOf(
            FactId("data.age") to
                FactObservation.Present(
                    PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(value)),
                    FactSourceId("ledger"),
                    observedAt,
                ),
        )

    private val ageEquals21 =
        Equal(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
        )

    // ── Scenario 1: compound Boolean operands ─────────────────────────────────────────

    @Test
    fun `S01 compound boolean operand EQ NOT false true produces a matching deny`() {
        // EQ(NOT(false), true): NOT(false) is true, so the equality is true and the rule matches.
        val schema = schema()
        val condition =
            Equal(Not(Literal(false, BooleanPolicyType.BOOLEAN)), Literal(true, BooleanPolicyType.BOOLEAN))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).containsExactly(RuleId("r1"))
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    // ── Scenario 2: compound Boolean obligation arguments ─────────────────────────────

    @Test
    fun `S02 compound boolean obligation argument resolves to a complete typed parameter`() {
        // The obligation parameter is Boolean; the argument is a compound Boolean expression that
        // evaluates to true. The resolved parameter must be present and typed Boolean with value true.
        val schema = schema()
        val booleanObligation =
            ObligationDescriptor(
                ObligationId("flag"),
                CapabilityRef(CapabilityId("flagging")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("active"), BooleanPolicyType.BOOLEAN, true)),
            )
        val boolSchema = schema(obligations = listOf(booleanObligation))
        val argument: PolicyExpression<*> = Not(Literal(false, BooleanPolicyType.BOOLEAN))
        val obligation =
            ObligationSpec(
                ObligationId("flag"),
                CapabilityRef(CapabilityId("flagging")),
                mapOf(ParameterId("active") to argument),
            )
        val definition = policy(boolSchema, listOf(rule(ageEquals21, listOf(RequireMinimization(listOf(obligation))))))
        val validated = validated(boolSchema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(boolSchema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        val minimization = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        val resolvedObligation = minimization.obligations.single()
        val parameter = resolvedObligation.parameters[ParameterId("active")]
        assertThat(parameter).isNotNull
        assertThat(parameter!!.type).isEqualTo(BooleanPolicyType.BOOLEAN)
        assertThat(parameter.value).isEqualTo(true)
    }

    // ── Scenario 3: strong-Kleene dominance permutations ─────────────────────────────

    @Test
    fun `S03 strong Kleene dominance permutations produce determinate outcomes`() {
        val schema = schema()
        val t = Literal(true, BooleanPolicyType.BOOLEAN)
        val f = Literal(false, BooleanPolicyType.BOOLEAN)
        // AND(T, F) = F (false dominates).
        val andTF = validated(schema, policy(schema, listOf(rule(And(listOf(t, f))))))
        assertThat(TrustedPolicyEvaluator().evaluate(andTF, target, snapshot(schema, agePresent(21))))
            .isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat(
            (
                TrustedPolicyEvaluator().evaluate(
                    andTF,
                    target,
                    snapshot(schema, agePresent(21)),
                ) as PolicyEvaluationResult.Resolved
            ).matchedRuleIds,
        ).isEmpty()
        // OR(F, T) = T (true dominates).
        val orFT = validated(schema, policy(schema, listOf(rule(Or(listOf(f, t))))))
        val orFTResult = TrustedPolicyEvaluator().evaluate(orFT, target, snapshot(schema, agePresent(21)))
        assertThat(orFTResult).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((orFTResult as PolicyEvaluationResult.Resolved).matchedRuleIds).containsExactly(RuleId("r1"))
        // AND(T, T) = T.
        val andTT = validated(schema, policy(schema, listOf(rule(And(listOf(t, t))))))
        assertThat(
            (
                TrustedPolicyEvaluator().evaluate(
                    andTT,
                    target,
                    snapshot(schema, agePresent(21)),
                ) as PolicyEvaluationResult.Resolved
            ).matchedRuleIds,
        ).containsExactly(RuleId("r1"))
        // OR(F, F) = F.
        val orFF = validated(schema, policy(schema, listOf(rule(Or(listOf(f, f))))))
        assertThat(
            (
                TrustedPolicyEvaluator().evaluate(
                    orFF,
                    target,
                    snapshot(schema, agePresent(21)),
                ) as PolicyEvaluationResult.Resolved
            ).matchedRuleIds,
        ).isEmpty()
    }

    // ── Scenario 4: omitted optional vs authenticated absence ────────────────────────

    @Test
    fun `S04 omitted optional fact remains distinct from authenticated absence`() {
        val schema = schema()
        val condition = IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        // Omitted optional fact: IsPresent is false (authoritative absence), evaluation resolves.
        val omitted = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(omitted).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((omitted as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
        // Authenticated explicit absence: IsPresent is false, evaluation resolves.
        val explicitAbsent =
            mapOf(
                FactId("data.name") to FactObservation.Absent(FactSourceId("ledger"), observedAt),
                FactId("data.age") to
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(21)),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
            )
        val absent = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, explicitAbsent))
        assertThat(absent).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((absent as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    // ── Scenario 5: explicit required-fact absence ───────────────────────────────────

    @Test
    fun `S05 explicit required-fact absence produces MISSING_REQUIRED_FACT`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        // data.age is required and absent from the snapshot.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, emptyMap()))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.MISSING_REQUIRED_FACT)
    }

    // ── Scenario 6: wrong-type, oversized and undeclared enum fact values ────────────

    @Test
    fun `S06 wrong-type fact value yields a typed outcome not silent success`() {
        // data.age is INTEGER; supply a STRING value with a mismatched claimed type. The evaluator
        // must not silently succeed.
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        val wrongType =
            mapOf(
                FactId("data.age") to
                    FactObservation.Present(
                        PolicyFactValue(StringPolicyType.STRING, "not-an-integer"),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
            )
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, wrongType))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    @Test
    fun `S06b oversized fact value yields a typed outcome not silent success`() {
        // data.age has the default integer bounds; supply a value beyond the schema scalar bounds.
        val tightBounds = PolicyScalarBounds(maxIntegerBits = 8)
        val tightAge =
            PolicyFactDescriptor(
                FactId("data.age"),
                IntegerPolicyType.INTEGER,
                FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
                listOf(boundary),
                listOf(PolicyOperator.EQUAL),
                tightBounds,
            )
        val schema = schema(facts = listOf(tightAge))
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        val oversized =
            mapOf(
                FactId("data.age") to
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(1 shl 20)),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
            )
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, oversized))
        // An oversized fact value must not be silently accepted as a successful evaluation.
        assertThat(result).isNotInstanceOf(PolicyEvaluationResult.Resolved::class.java)
    }

    @Test
    fun `S06c undeclared enum fact value yields a typed outcome not silent success`() {
        val enumType = EnumPolicyType(EnumTypeId("risk"))
        val enumFact =
            PolicyFactDescriptor(
                FactId("data.risk"),
                enumType,
                FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
                listOf(boundary),
                listOf(PolicyOperator.EQUAL),
            )
        val enumSchema =
            PolicySchemaFactory.create(
                SchemaId("host-schema"),
                SchemaRevision("v1"),
                PolicySchemaContent(
                    listOf(boundary),
                    listOf(enumFact),
                    listOf(EnumDescriptor(EnumTypeId("risk"), listOf(EnumValueId("low"), EnumValueId("high")))),
                    emptyList(),
                    PolicyScalarBounds.DEFAULT,
                ),
            )
        val riskEqualsLow =
            Equal(
                FactRef(FactId("data.risk"), enumType),
                Literal(PolicyEnumValue(EnumTypeId("risk"), EnumValueId("low")), enumType),
            )
        val definition = policy(enumSchema, listOf(rule(riskEqualsLow)))
        val validated = validated(enumSchema, definition)
        val undeclaredEnum =
            mapOf(
                FactId("data.risk") to
                    FactObservation.Present(
                        PolicyFactValue(enumType, PolicyEnumValue(EnumTypeId("risk"), EnumValueId("critical"))),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
            )
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(enumSchema, undeclaredEnum))
        assertThat(result).isNotInstanceOf(PolicyEvaluationResult.Resolved::class.java)
    }

    // ── Scenario 7: extreme timestamp values ─────────────────────────────────────────

    @Test
    fun `S07 extreme timestamp values do not escape the evaluation contract as exceptions`() {
        val agedSchema =
            PolicySchemaFactory.create(
                SchemaId("host-schema"),
                SchemaRevision("v1"),
                PolicySchemaContent(
                    listOf(boundary),
                    listOf(
                        PolicyFactDescriptor(
                            FactId("data.age"),
                            IntegerPolicyType.INTEGER,
                            FactTrustRequirements(
                                listOf(FactSourceId("ledger")),
                                false,
                                FreshnessRequirement.MaximumAge(Duration.ofSeconds(5)),
                            ),
                            listOf(boundary),
                            listOf(PolicyOperator.EQUAL),
                        ),
                    ),
                    emptyList(),
                    emptyList(),
                    PolicyScalarBounds.DEFAULT,
                ),
            )
        val definition = policy(agedSchema, listOf(rule(ageEquals21)))
        val validated = validated(agedSchema, definition)
        // Extreme observedAt near Instant.MAX with a maximum age: freshness arithmetic must not throw.
        // Instant.MAX is the extreme representable observation time; freshness arithmetic over it must
        // not escape the evaluation contract as an exception.
        val extremeObservedAt = Instant.MAX
        val extremeSnapshot =
            TrustedFactSnapshot.fromAuthenticatedHost(
                agedSchema.identity,
                target,
                evaluationTime,
                mapOf(
                    FactId("data.age") to
                        FactObservation.Present(
                            PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(21)),
                            FactSourceId("ledger"),
                            extremeObservedAt,
                        ),
                ),
            ) { _, _ -> true }
        // The evaluation contract is total: a result of any kind, never an uncontrolled exception.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, extremeSnapshot)
        assertThat(result).isNotNull
        assertThat(result).isInstanceOfAny(
            PolicyEvaluationResult.Resolved::class.java,
            PolicyEvaluationResult.Indeterminate::class.java,
            PolicyEvaluationResult.Failed::class.java,
        )
    }

    // ── Scenario 8: exact schema permission enforcement ──────────────────────────────

    @Test
    fun `S08 each operator independently enforces its exact schema permission`() {
        // data.age permits EQUAL, NOT_EQUAL, LESS_THAN only.
        val schema = schema()
        // EQUAL is permitted and matches.
        val eqValidated = validated(schema, policy(schema, listOf(rule(ageEquals21))))
        assertThat(
            (
                TrustedPolicyEvaluator().evaluate(
                    eqValidated,
                    target,
                    snapshot(schema, agePresent(21)),
                ) as PolicyEvaluationResult.Resolved
            ).matchedRuleIds,
        ).containsExactly(RuleId("r1"))
        // NOT_EQUAL is permitted.
        val neq =
            NotEqual(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
            )
        val neqValidated = validated(schema, policy(schema, listOf(rule(neq))))
        assertThat(
            (
                TrustedPolicyEvaluator().evaluate(
                    neqValidated,
                    target,
                    snapshot(schema, agePresent(21)),
                ) as PolicyEvaluationResult.Resolved
            ).matchedRuleIds,
        ).containsExactly(RuleId("r1"))
        // LESS_THAN is permitted.
        val lt =
            OrderedComparison(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                PolicyOperator.LESS_THAN,
                Literal(BigInteger.valueOf(30), IntegerPolicyType.INTEGER),
            )
        val ltValidated = validated(schema, policy(schema, listOf(rule(lt))))
        assertThat(
            (
                TrustedPolicyEvaluator().evaluate(
                    ltValidated,
                    target,
                    snapshot(schema, agePresent(21)),
                ) as PolicyEvaluationResult.Resolved
            ).matchedRuleIds,
        ).containsExactly(RuleId("r1"))
        // GREATER_THAN is NOT permitted for data.age: validation must reject it.
        val gt =
            OrderedComparison(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                PolicyOperator.GREATER_THAN,
                Literal(BigInteger.valueOf(10), IntegerPolicyType.INTEGER),
            )
        val gtResult = validate(schema, policy(schema, listOf(rule(gt))))
        assertThat(gtResult).isInstanceOf(PolicyValidationResult.Invalid::class.java)
        // IS_PRESENT is NOT permitted for data.age: validation must reject it.
        val isPresentResult =
            validate(
                schema,
                policy(schema, listOf(rule(IsPresent(FactRef(FactId("data.age"), IntegerPolicyType.INTEGER))))),
            )
        assertThat(isPresentResult).isInstanceOf(PolicyValidationResult.Invalid::class.java)
    }

    // ── Scenario 9: matched deny followed by indeterminate ───────────────────────────

    @Test
    fun `S09 matched deny followed by indeterminate yields Indeterminate without partial constraints`() {
        val schema = schema()
        val r1 = rule(ageEquals21, listOf(Deny), id = "r1")
        // r2 references data.name with EQUAL; data.name permits EQUAL, so it validates, but the
        // snapshot omits data.name (optional) making the value reference indeterminate.
        val r2 =
            rule(
                Equal(FactRef(FactId("data.name"), StringPolicyType.STRING), Literal("x", StringPolicyType.STRING)),
                listOf(Deny),
                id = "r2",
            )
        val definition = policy(schema, listOf(r1, r2))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        // No partial constraints are carried by an indeterminate result.
        assertThat(indeterminate.diagnostics).isNotEmpty()
    }

    // ── Scenario 10: evaluation cost above the limit via the public evaluator ─────────

    @Test
    fun `S10 evaluation cost above the approved limit fails through the public evaluator`() {
        // Build a policy whose expanded evaluation cost exceeds MAX_EVALUATION_COST (100,000). Each
        // integer comparison charges 1 + (maxIntegerBits + 31) / 32 per node; 900 comparisons of the
        // default 4096-bit integer bound exceed the limit while staying under the occurrence cap.
        val schema = schema()
        val comparisons =
            (0 until 900).map {
                Equal(
                    FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                    Literal(BigInteger.valueOf(it.toLong()), IntegerPolicyType.INTEGER),
                )
            }
        val condition = And(comparisons)
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        // The cost limit must surface as a controlled failure through the public evaluator.
        assertThat(result).isEqualTo(PolicyEvaluationResult.Failed(EvaluationFailureCode.EVALUATION_LIMIT))
    }

    // ── Scenario 11: AST depth and scalar bounds survive encode/decode/revalidate ────

    @Test
    fun `S11 valid policy at supported depth and bounds survives encode decode and revalidation`() {
        val schema = schema()
        // A condition at a supported AST depth (within MAX_EXPRESSION_DEPTH) with in-bounds literals.
        var nested: PolicyExpression<Boolean> = ageEquals21
        repeat(20) {
            nested = And(listOf(nested, Literal(true, BooleanPolicyType.BOOLEAN)))
        }
        val definition = policy(schema, listOf(rule(nested)))
        val roundTripped = codec.decode(codec.encode(definition))
        assertThat(roundTripped).isEqualTo(definition)
        // The round-tripped definition must revalidate and evaluate identically.
        val revalidated = validated(schema, roundTripped)
        val before =
            TrustedPolicyEvaluator().evaluate(validated(schema, definition), target, snapshot(schema, agePresent(21)))
        val after = TrustedPolicyEvaluator().evaluate(revalidated, target, snapshot(schema, agePresent(21)))
        assertThat(describe(before)).isEqualTo(describe(after))
        assertThat(before).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
    }

    // ── Scenario 12: declaration-order permutations preserve canonical results ───────

    @Test
    fun `S12 declaration-order permutations preserve complete canonical evaluation results`() {
        val schema = schema()
        val r1 = rule(ageEquals21, listOf(Deny), id = "ra")
        val r2 =
            rule(
                Equal(
                    FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                    Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
                ),
                listOf(
                    RequireMinimization(
                        listOf(
                            ObligationSpec(
                                ObligationId("redact"),
                                CapabilityRef(CapabilityId("redaction")),
                                mapOf(ParameterId("field") to Literal("national_id", StringPolicyType.STRING)),
                            ),
                        ),
                    ),
                ),
                id = "rb",
            )
        val forward = policy(schema, listOf(r1, r2))
        val reverse = policy(schema, listOf(r2, r1))
        val forwardResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, forward), target, snapshot(schema, agePresent(21)))
        val reverseResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, reverse), target, snapshot(schema, agePresent(21)))
        assertThat(describe(forwardResult)).isEqualTo(describe(reverseResult))
        assertThat(forwardResult).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((forwardResult as PolicyEvaluationResult.Resolved).matchedRuleIds)
            .containsExactly(RuleId("ra"), RuleId("rb"))
    }

    // ── Scenario 13: standalone round-trip compares complete payload ─────────────────

    @Test
    fun `S13 standalone round-trip compares complete constraints parameters matched ids and digests`() {
        val schema = schema()
        val obligation =
            ObligationSpec(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("national_id", StringPolicyType.STRING)),
            )
        val definition =
            policy(
                schema,
                listOf(
                    rule(ageEquals21, listOf(RequireMinimization(listOf(obligation))), id = "min"),
                ),
            )
        val validated = validated(schema, definition)
        val roundTripped = codec.decode(codec.encode(definition))
        val afterValidated = validated(schema, roundTripped)
        val snap = snapshot(schema, agePresent(21))
        val before = TrustedPolicyEvaluator().evaluate(validated, target, snap)
        val after = TrustedPolicyEvaluator().evaluate(afterValidated, target, snap)
        // Complete comparison: matched ids, constraints, obligation parameters and policy digests.
        assertThat(describe(before)).isEqualTo(describe(after))
        assertThat(validated.policyDigest).isEqualTo(afterValidated.policyDigest)
        val resolvedBefore = before as PolicyEvaluationResult.Resolved
        val minimization = resolvedBefore.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        val obligationResolved = minimization.obligations.single()
        assertThat(obligationResolved.parameters[ParameterId("field")]?.value).isEqualTo("national_id")
        assertThat(obligationResolved.parameters[ParameterId("field")]?.type).isEqualTo(StringPolicyType.STRING)
    }

    /** A structural description of an evaluation result, since result variants are not data classes. */
    private fun describe(result: PolicyEvaluationResult): String =
        when (result) {
            is PolicyEvaluationResult.Resolved -> {
                "Resolved(matched=${result.matchedRuleIds.map { it.value }}, " +
                    "constraints=${result.constraints.map(::describeConstraint)})"
            }

            is PolicyEvaluationResult.Indeterminate -> {
                "Indeterminate(${result.diagnostics.map { "${it.code.name}:${it.ruleId.value}:${it.factPath}" }})"
            }

            is PolicyEvaluationResult.Failed -> {
                "Failed(${result.code.name})"
            }
        }

    private fun describeConstraint(constraint: ResolvedPolicyConstraint): String =
        when (constraint) {
            ResolvedDeny -> {
                "Deny"
            }

            is ResolvedRequireMinimization -> {
                "Minimization(${constraint.obligations.map { o -> obligationSignature(o) }})"
            }
        }

    private fun obligationSignature(o: dev.tramai.policy.evaluation.ResolvedObligation): String {
        val parameters =
            o.parameters.entries
                .sortedBy { it.key.value }
                .joinToString(",") { "${it.key.value}=${it.value.value}" }
        return "${o.id.value}:${o.capability.id.value}:$parameters"
    }
}
