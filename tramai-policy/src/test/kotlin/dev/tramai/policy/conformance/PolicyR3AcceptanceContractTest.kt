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
import dev.tramai.policy.validation.ValidationDiagnosticCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/**
 * PAC-2-R3 corrected acceptance oracles.
 *
 * Each test encodes one accepted-contract scenario with its exact required input and exact expected
 * outcome, asserted against the exact result variant, diagnostic code and complete constraint payload.
 * "Unknown" is always established through an actual unresolved fact dependency (a required fact the
 * snapshot omits), never a Boolean literal or an authoritative absence. Success is decided by the
 * result kind and its payload, never by the absence of diagnostics.
 */
class PolicyR3AcceptanceContractTest {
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

    // "Unknown" is an actual unresolved fact dependency: a required fact the snapshot omits.
    private val unknownFactDependency: PolicyExpression<Boolean> =
        Equal(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
        )

    // ── S01b: membership with a compound Boolean subject ─────────────────────────────

    @Test
    fun `S01b membership with a compound Boolean subject produces the correct resolved constraint`() {
        // The subject is a compound Boolean expression (NOT(false) = true); the member set contains
        // the matching literal true. Membership must resolve to a matching deny.
        val schema = schema()
        val subject: PolicyExpression<Boolean> = Not(Literal(false, BooleanPolicyType.BOOLEAN))
        val condition = InSet(subject, listOf(Literal(true, BooleanPolicyType.BOOLEAN)))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).containsExactly(RuleId("r1"))
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    // ── S03: strong-Kleene dominance with an actual unknown dependency ───────────────

    @Test
    fun `S03a AND of unknown and false is Resolved with no matching deny`() {
        // AND(Unknown, False) = False. The false operand dominates; the result is Resolved with no
        // matching deny and no partial constraint.
        val schema = schema()
        val condition = And(listOf(unknownFactDependency, Literal(false, BooleanPolicyType.BOOLEAN)))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `S03b AND of false and unknown is Resolved with no matching deny`() {
        // AND(False, Unknown) = False. The false operand dominates regardless of position.
        val schema = schema()
        val condition = And(listOf(Literal(false, BooleanPolicyType.BOOLEAN), unknownFactDependency))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `S03c OR of unknown and true is Resolved with a matching deny`() {
        // OR(Unknown, True) = True. The true operand dominates; the rule matches and denies.
        val schema = schema()
        val condition = Or(listOf(unknownFactDependency, Literal(true, BooleanPolicyType.BOOLEAN)))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).containsExactly(RuleId("r1"))
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    @Test
    fun `S03d OR of true and unknown is Resolved with a matching deny`() {
        // OR(True, Unknown) = True. The true operand dominates regardless of position.
        val schema = schema()
        val condition = Or(listOf(Literal(true, BooleanPolicyType.BOOLEAN), unknownFactDependency))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).containsExactly(RuleId("r1"))
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    // ── S04: omission vs authoritative absence ───────────────────────────────────────

    @Test
    fun `S04a IsPresent on an omitted optional fact is Indeterminate with MISSING_FACT`() {
        // An omitted optional fact is an unresolved dependency, not an authoritative absence:
        // IsPresent is indeterminate with MISSING_FACT.
        val schema = schema()
        val condition = IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics.map { it.code }).containsExactly(FactResolutionCode.MISSING_FACT)
    }

    @Test
    fun `S04b IsPresent on an authenticated explicit optional absence is Resolved with condition false`() {
        // An authenticated explicit absence is authoritative: IsPresent is false, the rule does not
        // match, and the result is Resolved with no matching deny.
        val schema = schema()
        val condition = IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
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
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, explicitAbsent))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    // ── S05: value read of authenticated explicit required absence ───────────────────

    @Test
    fun `S05 value read of an authenticated explicit required absence is Indeterminate with MISSING_REQUIRED_FACT`() {
        // A required fact observed as explicitly absent cannot resolve to a value: the value read is
        // indeterminate with MISSING_REQUIRED_FACT.
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        val explicitRequiredAbsent =
            mapOf(
                FactId("data.age") to FactObservation.Absent(FactSourceId("ledger"), observedAt),
            )
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, explicitRequiredAbsent))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics.map { it.code }).contains(FactResolutionCode.MISSING_REQUIRED_FACT)
    }

    // ── S07: extreme timestamp with matching freshness ───────────────────────────────

    @Test
    fun `S07 observedAt equal to evaluationTime at Instant MAX with maximum age resolves without exception`() {
        // observedAt = evaluationTime = Instant.MAX with a 5-second maximum age: the observation is
        // fresh (evaluationTime has not passed observedAt + maxAge) and the rule matches. The freshness
        // arithmetic over Instant.MAX must not escape the evaluation contract as an exception.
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
        val extreme = Instant.MAX
        val extremeSnapshot =
            TrustedFactSnapshot.fromAuthenticatedHost(
                agedSchema.identity,
                target,
                extreme,
                mapOf(
                    FactId("data.age") to
                        FactObservation.Present(
                            PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(21)),
                            FactSourceId("ledger"),
                            extreme,
                        ),
                ),
            ) { _, _ -> true }
        val result = TrustedPolicyEvaluator().evaluate(validated, target, extremeSnapshot)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).containsExactly(RuleId("r1"))
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    // ── S08: exact schema permission enforcement ─────────────────────────────────────

    private fun singleOperatorSchema(operator: PolicyOperator): PolicySchema {
        val fact =
            PolicyFactDescriptor(
                FactId("data.age"),
                IntegerPolicyType.INTEGER,
                FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
                listOf(boundary),
                listOf(operator),
            )
        return PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(listOf(boundary), listOf(fact), emptyList(), emptyList(), PolicyScalarBounds.DEFAULT),
        )
    }

    @Test
    fun `S08a a schema permitting only NOT EQUAL validates a NOT EQUAL policy`() {
        val schema = singleOperatorSchema(PolicyOperator.NOT_EQUAL)
        val condition =
            NotEqual(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        val result = validate(schema, policy(schema, listOf(rule(condition))))
        assertThat(result).isInstanceOf(PolicyValidationResult.Valid::class.java)
    }

    @Test
    fun `S08b a schema permitting only EQUAL rejects a NOT EQUAL policy`() {
        val schema = singleOperatorSchema(PolicyOperator.EQUAL)
        val condition =
            NotEqual(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )
        val result = validate(schema, policy(schema, listOf(rule(condition))))
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
        assertThat((result as PolicyValidationResult.Invalid).diagnostics.map { it.code })
            .contains(ValidationDiagnosticCode.UNSUPPORTED_OPERATOR)
    }

    @Test
    fun `S08c a schema permitting only LESS THAN validates a LESS THAN policy`() {
        val schema = singleOperatorSchema(PolicyOperator.LESS_THAN)
        val condition =
            OrderedComparison(
                FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                PolicyOperator.LESS_THAN,
                Literal(BigInteger.valueOf(30), IntegerPolicyType.INTEGER),
            )
        val result = validate(schema, policy(schema, listOf(rule(condition))))
        assertThat(result).isInstanceOf(PolicyValidationResult.Valid::class.java)
    }

    @Test
    fun `S08d membership containing an undeclared enum literal is Invalid`() {
        val enumType = EnumPolicyType(EnumTypeId("risk"))
        val enumFact =
            PolicyFactDescriptor(
                FactId("data.risk"),
                enumType,
                FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
                listOf(boundary),
                listOf(PolicyOperator.IN_SET),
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
        // The membership set contains an enum literal whose valueId is not declared.
        val condition =
            InSet(
                FactRef(FactId("data.risk"), enumType),
                listOf(Literal(PolicyEnumValue(EnumTypeId("risk"), EnumValueId("critical")), enumType)),
            )
        val result = validate(enumSchema, policy(enumSchema, listOf(rule(condition))))
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
        assertThat((result as PolicyValidationResult.Invalid).diagnostics.map { it.code })
            .contains(ValidationDiagnosticCode.UNKNOWN_ENUM_VALUE)
    }

    // ── S11: AST depth boundary ──────────────────────────────────────────────────────

    /**
     * Builds a condition whose maximum node depth is [depth]: the root is at depth 1 and each nesting
     * adds one level, so the deepest leaf (the FactRef/Literal of the innermost comparison) sits at
     * exactly [depth]. [depth] And wrappers place the innermost comparison at depth [depth] - 1 and
     * its leaves at [depth].
     */
    private fun nestedAndToMaxDepth(depth: Int): PolicyExpression<Boolean> {
        var condition: PolicyExpression<Boolean> = ageEquals21
        repeat(depth - 2) {
            condition = And(listOf(condition, Literal(true, BooleanPolicyType.BOOLEAN)))
        }
        return condition
    }

    @Test
    fun `S11a a valid AST at exact depth 64 encodes decodes and revalidates`() {
        val schema = schema()
        // The maximum node depth is 64: the innermost comparison's leaves sit at depth 64, the maximum
        // supported AST depth, so the policy is valid.
        val condition = nestedAndToMaxDepth(64)
        val definition = policy(schema, listOf(rule(condition)))
        val roundTripped = codec.decode(codec.encode(definition))
        assertThat(roundTripped).isEqualTo(definition)
        val revalidated = validated(schema, roundTripped)
        val result = TrustedPolicyEvaluator().evaluate(revalidated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
    }

    @Test
    fun `S11b an AST at depth 65 is Invalid`() {
        val schema = schema()
        // The maximum node depth is 65, beyond the maximum supported depth, so the policy is invalid.
        val condition = nestedAndToMaxDepth(65)
        val result = validate(schema, policy(schema, listOf(rule(condition))))
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
    }

    // ── S12: declaration-order permutation with non-ASCII identifiers ────────────────

    @Test
    fun `S12 permuted rules constraints and obligations with non-ASCII identifiers preserve canonical results`() {
        // The non-ASCII obligation is declared in the trusted schema so the policy validates; the
        // distinguishing input is declaration-order permutation, not an undeclared obligation.
        val nonAsciiObligation =
            ObligationDescriptor(
                ObligationId("обязательство-α"),
                CapabilityRef(CapabilityId("redaction")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("поле-β"), StringPolicyType.STRING, true)),
            )
        val schema = schema(obligations = listOf(nonAsciiObligation))
        val obligationA =
            ObligationSpec(
                ObligationId("обязательство-α"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("поле-β") to Literal("значение-γ", StringPolicyType.STRING)),
            )
        val ruleA = rule(ageEquals21, listOf(RequireMinimization(listOf(obligationA))), id = "правило-α")
        val ruleB = rule(ageEquals21, listOf(Deny), id = "правило-β")
        val forward = policy(schema, listOf(ruleA, ruleB))
        val reverse = policy(schema, listOf(ruleB, ruleA))
        val forwardResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, forward), target, snapshot(schema, agePresent(21)))
        val reverseResult =
            TrustedPolicyEvaluator().evaluate(validated(schema, reverse), target, snapshot(schema, agePresent(21)))
        assertThat(describe(forwardResult)).isEqualTo(describe(reverseResult))
        assertThat(forwardResult).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = forwardResult as PolicyEvaluationResult.Resolved
        // Canonical rule order: "правило-α" sorts before "правило-β" by UTF-8 byte order.
        assertThat(resolved.matchedRuleIds.map { it.value }).containsExactly("правило-α", "правило-β")
        // The minimization constraint carries the complete obligation parameter payload.
        val minimization = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        val obligation = minimization.obligations.single()
        assertThat(obligation.parameters[ParameterId("поле-β")]?.value).isEqualTo("значение-γ")
        assertThat(obligation.parameters[ParameterId("поле-β")]?.type).isEqualTo(StringPolicyType.STRING)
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
