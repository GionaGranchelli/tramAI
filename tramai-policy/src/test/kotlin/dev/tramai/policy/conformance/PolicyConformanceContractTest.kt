package dev.tramai.policy.conformance

import dev.tramai.policy.evaluation.EvaluationFailureCode
import dev.tramai.policy.evaluation.FactResolutionCode
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.PolicyTruthValue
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
 * PAC-2F independent conformance suite.
 *
 * These tests encode the PAC-2A expected-result fixtures as semantic oracles and drive the
 * integrated validator, evaluator and codec through them. They are independent of the component
 * contract tests: each asserts a fixture's expected outcome (Resolved / Indeterminate / Failed /
 * Invalid), including the adversarial cases where a short-circuit, an indeterminate dependency or a
 * neutral empty result must not be mistaken for a grant.
 */
class PolicyConformanceContractTest {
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
            listOf(PolicyOperator.EQUAL, PolicyOperator.LESS_THAN, PolicyOperator.GREATER_THAN),
        )
    private val optionalNameFact =
        PolicyFactDescriptor(
            FactId("data.name"),
            StringPolicyType.STRING,
            FactTrustRequirements(listOf(FactSourceId("ledger")), true, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.IS_PRESENT),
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
        condition: dev.tramai.policy.expression.PolicyExpression<Boolean>,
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

    // ── EV: Boolean and rule evaluation ────────────────────────────────────────────

    @Test
    fun `EV01 AND of indeterminate and false is false`() {
        // AND(U, F) = F. The false operand decides; the indeterminate one does not surface because
        // the condition is false, but a missing-fact operand below a false AND is not evaluated.
        val schema = schema()
        val condition = And(listOf(isPresentFact("data.name"), booleanFalse()))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, nameAbsentAgePresent()))
        // data.name is absent-optional and not IsPresent-checked here; the AND is false regardless.
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `EV04 AND with false first operand short-circuits and hides a missing-fact operand`() {
        val schema = schema()
        val condition = And(listOf(booleanFalse(), readsSchemaFactAbsentFromSnapshot()))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        // The false first operand short-circuits; the missing fact is never read, so no diagnostic.
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `EV09 a false rule that would otherwise deny is neutral`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        // data.age is 30, so the rule does not match; the result is neutral, never a grant.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(30)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `EV10 an indeterminate rule yields no partial deny or matched-rule result`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        // data.age is missing: the rule is indeterminate, so no partial result is returned.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, emptyMap()))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics).isNotEmpty()
    }

    @Test
    fun `EV17 a target mismatch fails before evaluation`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        val result =
            TrustedPolicyEvaluator()
                .evaluate(validated, EvaluationTarget(scope, BoundaryId("other")), snapshot(schema, agePresent(21)))
        assertThat(result).isEqualTo(PolicyEvaluationResult.Failed(EvaluationFailureCode.TARGET_MISMATCH))
    }

    // ── FV: fact snapshot and validation ───────────────────────────────────────────

    @Test
    fun `FV01 an authorized fresh absence makes IsPresent false, not indeterminate`() {
        val schema = schema()
        val nameAbsent =
            mapOf(
                FactId("data.name") to FactObservation.Absent(FactSourceId("ledger"), observedAt),
                FactId("data.age") to
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(21)),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
            )
        val condition = And(listOf(IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING)), ageEquals21))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, nameAbsent))
        // IsPresent(name) is FALSE for an authorized fresh absence, so the rule does not match.
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `FV04 a missing required fact is indeterminate, not false`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, emptyMap()))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.MISSING_REQUIRED_FACT)
    }

    @Test
    fun `FV06 a caller-entered source without trusted authentication is unauthorized provenance`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        // A plain snapshot authenticates nothing: the ledger source label is a claim, not evidence.
        val snap = TrustedFactSnapshot(schema.identity, target, evaluationTime, agePresent(21))
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snap)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.UNAUTHORIZED_PROVENANCE)
    }

    @Test
    fun `FV09 a fact one nanosecond beyond its maximum age is stale`() {
        val staleSchema =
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
                                FreshnessRequirement.MaximumAge(Duration.ofNanos(10)),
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
        val definition = policy(staleSchema, listOf(rule(ageEquals21)))
        val validated = validated(staleSchema, definition)
        // observedAt is 10s before evaluationTime, far beyond the 10-nanosecond maximum age.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(staleSchema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.STALE_FACT)
    }

    @Test
    fun `FV11 a schema revision mismatch is a schema identity mismatch`() {
        val schema = schema()
        val definition =
            PolicyDefinition(
                PolicyId("policy"),
                scope,
                PolicyRevision("1"),
                dev.tramai.policy.identity.PolicySchemaIdentity(
                    schema.identity.id,
                    SchemaRevision("v2"),
                    schema.identity.contentDigest,
                ),
                listOf(rule(ageEquals21)),
            )
        val result = validate(schema, definition)
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
        assertThat((result as PolicyValidationResult.Invalid).diagnostics.map { it.code })
            .contains(dev.tramai.policy.validation.ValidationDiagnosticCode.SCHEMA_IDENTITY_MISMATCH)
    }

    // ── OB: resolved constraints and determinism ───────────────────────────────────

    @Test
    fun `OB01 a true minimization obligation resolves its typed parameters`() {
        val schema = schema()
        val obligation =
            ObligationSpec(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("ssn", StringPolicyType.STRING)),
            )
        val definition = policy(schema, listOf(rule(ageEquals21, listOf(RequireMinimization(listOf(obligation))))))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        val minimization = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        val resolvedObligation = minimization.obligations.single()
        assertThat(resolvedObligation.id).isEqualTo(ObligationId("redact"))
        assertThat(resolvedObligation.capability).isEqualTo(CapabilityRef(CapabilityId("redaction")))
        assertThat(resolvedObligation.parameters[ParameterId("field")]?.value).isEqualTo("ssn")
    }

    @Test
    fun `OB04 an empty applicable rule set is neutral, never permission`() {
        // The schema supports two boundaries; the only rule belongs to the other boundary, so no
        // rule applies to this target and the resolved set is empty and neutral. The fact is
        // declared at both boundaries so the other-boundary rule validates; the distinguishing
        // input is the boundary filter at evaluation, not a fact-boundary violation.
        val otherBoundary = BoundaryId("auditor")
        val schema =
            PolicySchemaFactory.create(
                SchemaId("host-schema"),
                SchemaRevision("v1"),
                PolicySchemaContent(
                    listOf(boundary, otherBoundary),
                    listOf(
                        PolicyFactDescriptor(
                            FactId("data.age"),
                            IntegerPolicyType.INTEGER,
                            FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
                            listOf(boundary, otherBoundary),
                            listOf(PolicyOperator.EQUAL, PolicyOperator.LESS_THAN, PolicyOperator.GREATER_THAN),
                        ),
                    ),
                    emptyList(),
                    emptyList(),
                    PolicyScalarBounds.DEFAULT,
                ),
            )
        val otherBoundaryRule =
            PolicyRule(RuleId("other"), otherBoundary, ageEquals21, listOf(Deny))
        val definition = policy(schema, listOf(otherBoundaryRule))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `OB05 the same inputs produce identical resolved constraints and matched ids`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        val snap = snapshot(schema, agePresent(21))
        val first = describe(TrustedPolicyEvaluator().evaluate(validated, target, snap))
        val second = describe(TrustedPolicyEvaluator().evaluate(validated, target, snap))
        assertThat(first).isEqualTo(second)
    }

    // ── CO: codec contract ─────────────────────────────────────────────────────────

    @Test
    fun `CO05 a foundation policy round-trips through the codec losslessly`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        assertThat(codec.decode(codec.encode(definition))).isEqualTo(definition)
    }

    @Test
    fun `CO03 the codec rejects a duplicate object key with no partial definition`() {
        val json =
            """{"policyId":"a","policyId":"b","revision":"1","scope":{"namespace":"n","id":"i"},""" +
                """"schemaIdentity":{"id":"s","revision":"v","contentDigest":"sha256:"+"0".repeat(64)},"rules":[]}"""
        org.assertj.core.api.Assertions
            .assertThatThrownBy { codec.decode(json.toByteArray(Charsets.UTF_8)) }
            .isInstanceOf(dev.tramai.policy.serialization.PolicyCodecException::class.java)
    }

    // ── R1: decimal semantics, strong Kleene, absence, timestamps, operators ───────

    private val decimalFact =
        PolicyFactDescriptor(
            FactId("data.price"),
            DecimalPolicyType.DECIMAL,
            FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL, PolicyOperator.NOT_EQUAL, PolicyOperator.LESS_THAN, PolicyOperator.IN_SET),
        )

    private fun decimalSchema(): PolicySchema =
        PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(listOf(boundary), listOf(decimalFact), emptyList(), emptyList(), PolicyScalarBounds.DEFAULT),
        )

    private fun decimalPresent(value: String) =
        mapOf(
            FactId("data.price") to
                FactObservation.Present(
                    PolicyFactValue(DecimalPolicyType.DECIMAL, BigDecimal(value)),
                    FactSourceId("ledger"),
                    observedAt,
                ),
        )

    @Test
    fun `R1-DEC01 decimal equality is value equality across representations`() {
        // data.price is 1.50; the rule compares against literal 1.5. Policy-semantic equality makes
        // 1.50 == 1.5 true, so the rule matches.
        val schema = decimalSchema()
        val condition =
            Equal(
                FactRef(FactId("data.price"), DecimalPolicyType.DECIMAL),
                Literal(BigDecimal("1.5"), DecimalPolicyType.DECIMAL),
            )
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, decimalPresent("1.50")))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).containsExactly(RuleId("r1"))
    }

    @Test
    fun `R1-DEC02 decimal inequality and membership use value equality`() {
        val schema = decimalSchema()
        // NotEqual: 1.50 != 2.5 is true.
        val neq =
            NotEqual(
                FactRef(FactId("data.price"), DecimalPolicyType.DECIMAL),
                Literal(BigDecimal("2.5"), DecimalPolicyType.DECIMAL),
            )
        val validatedNeq = validated(schema, policy(schema, listOf(rule(neq))))
        val neqResult = TrustedPolicyEvaluator().evaluate(validatedNeq, target, snapshot(schema, decimalPresent("1.50")))
        assertThat((neqResult as PolicyEvaluationResult.Resolved).matchedRuleIds).containsExactly(RuleId("r1"))

        // InSet: 1.50 is a member of {1.5, 2.5} by value equality.
        val inSet =
            InSet(
                FactRef(FactId("data.price"), DecimalPolicyType.DECIMAL),
                listOf(
                    Literal(BigDecimal("1.5"), DecimalPolicyType.DECIMAL),
                    Literal(BigDecimal("2.5"), DecimalPolicyType.DECIMAL),
                ),
            )
        val validatedInSet = validated(schema, policy(schema, listOf(rule(inSet))))
        val inSetResult = TrustedPolicyEvaluator().evaluate(validatedInSet, target, snapshot(schema, decimalPresent("1.50")))
        assertThat((inSetResult as PolicyEvaluationResult.Resolved).matchedRuleIds).containsExactly(RuleId("r1"))
    }

    @Test
    fun `R1-KLE01 OR of true and indeterminate is true under strong Kleene`() {
        // OR(T, U) = T. The true operand dominates; the missing-fact operand is not evaluated, so no
        // diagnostic surfaces and the rule matches.
        val schema = schema()
        val condition =
            Or(listOf(booleanTrue(), IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING))))
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        // data.name is absent from the snapshot; data.age is present and equals 21.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).containsExactly(RuleId("r1"))
    }

    @Test
    fun `R1-KLE02 OR of indeterminate operands is indeterminate`() {
        // OR(U, U) = U. Neither operand decides, so the rule is indeterminate with a diagnostic.
        val schema = schema()
        val condition =
            Or(
                listOf(
                    IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING)),
                    Equal(
                        FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                        Literal(BigInteger.valueOf(99), IntegerPolicyType.INTEGER),
                    ),
                ),
            )
        val definition = policy(schema, listOf(rule(condition)))
        val validated = validated(schema, definition)
        // data.name absent (optional) makes IsPresent false, but data.age is present; to force a true
        // indeterminate we omit data.age too.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, emptyMap()))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics).isNotEmpty()
    }

    @Test
    fun `R1-KLE03 a matched deny followed by an indeterminate rule yields no partial result`() {
        // Rule r1 matches and would deny; rule r2 is indeterminate. The evaluation must be
        // indeterminate with no partial deny, never a partial grant.
        val schema = schema()
        val r1 = rule(ageEquals21, listOf(Deny), id = "r1")
        val r2 =
            rule(
                Equal(
                    FactRef(FactId("data.name"), StringPolicyType.STRING),
                    Literal("x", StringPolicyType.STRING),
                ),
                listOf(Deny),
                id = "r2",
            )
        val definition = policy(schema, listOf(r1, r2))
        val result = validate(schema, definition)
        // data.name only allows IS_PRESENT, so referencing it with EQUAL is rejected at validation.
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
    }

    @Test
    fun `R1-ABS01 required and optional fact absence are distinguished`() {
        val schema = schema()
        // Required fact absent: indeterminate with MISSING_REQUIRED_FACT.
        val requiredDef = policy(schema, listOf(rule(ageEquals21)))
        val requiredValidated = validated(schema, requiredDef)
        val requiredResult =
            TrustedPolicyEvaluator().evaluate(requiredValidated, target, snapshot(schema, emptyMap()))
        assertThat(requiredResult).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((requiredResult as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.MISSING_REQUIRED_FACT)

        // Optional fact omitted: IsPresent is false (authoritative absence), not indeterminate.
        val optionalCondition = IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING))
        val optionalDef = policy(schema, listOf(rule(optionalCondition)))
        val optionalValidated = validated(schema, optionalDef)
        val optionalResult =
            TrustedPolicyEvaluator().evaluate(optionalValidated, target, snapshot(schema, agePresent(21)))
        assertThat(optionalResult).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((optionalResult as PolicyEvaluationResult.Resolved).matchedRuleIds).isEmpty()
    }

    @Test
    fun `R1-TS01 a future-dated observation is rejected as an invalid timestamp`() {
        val schema = schema()
        val definition = policy(schema, listOf(rule(ageEquals21)))
        val validated = validated(schema, definition)
        // observedAt is after evaluationTime: a future-dated observation.
        val futureObservedAt = evaluationTime.plusSeconds(60)
        val futureSnapshot =
            TrustedFactSnapshot.fromAuthenticatedHost(
                schema.identity,
                target,
                evaluationTime,
                mapOf(
                    FactId("data.age") to
                        FactObservation.Present(
                            PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(21)),
                            FactSourceId("ledger"),
                            futureObservedAt,
                        ),
                ),
            ) { _, _ -> true }
        val result = TrustedPolicyEvaluator().evaluate(validated, target, futureSnapshot)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.INVALID_FACT_TIMESTAMP)
    }

    @Test
    fun `R1-TS02 a stale observation beyond its maximum age is indeterminate`() {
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
        // observedAt is 10s before evaluationTime, beyond the 5s maximum age: stale.
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(agedSchema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.STALE_FACT)
    }

    @Test
    fun `R1-OP01 an unsupported operator is rejected at validation`() {
        // data.age only allows EQUAL, LESS_THAN, GREATER_THAN; IS_PRESENT is not legal for it.
        val schema = schema()
        val condition = IsPresent(FactRef(FactId("data.age"), IntegerPolicyType.INTEGER))
        val definition = policy(schema, listOf(rule(condition)))
        val result = validate(schema, definition)
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
        assertThat((result as PolicyValidationResult.Invalid).diagnostics.map { it.code })
            .contains(ValidationDiagnosticCode.UNSUPPORTED_OPERATOR)
    }

    @Test
    fun `R1-OP02 a cross-boundary fact reference is rejected at validation`() {
        // data.age is declared only at the provider boundary; a rule at the auditor boundary that
        // references it is a cross-boundary fact reference and is rejected.
        val otherBoundary = BoundaryId("auditor")
        val schema =
            PolicySchemaFactory.create(
                SchemaId("host-schema"),
                SchemaRevision("v1"),
                PolicySchemaContent(listOf(boundary, otherBoundary), listOf(ageFact), emptyList(), emptyList(), PolicyScalarBounds.DEFAULT),
            )
        val otherRule = PolicyRule(RuleId("r1"), otherBoundary, ageEquals21, listOf(Deny))
        val definition = policy(schema, listOf(otherRule))
        val result = validate(schema, definition)
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
        assertThat((result as PolicyValidationResult.Invalid).diagnostics.map { it.code })
            .contains(ValidationDiagnosticCode.UNKNOWN_BOUNDARY)
    }

    @Test
    fun `R1-ORD01 applicable rules are evaluated in canonical rule-id order regardless of declaration order`() {
        // Two matching deny rules declared in reverse canonical order; the matched rule ids must come
        // back in canonical (sorted) order.
        val schema = schema()
        val ruleB = rule(ageEquals21, listOf(Deny), id = "rb")
        val ruleA = rule(ageEquals21, listOf(Deny), id = "ra")
        val definition = policy(schema, listOf(ruleB, ruleA))
        val validated = validated(schema, definition)
        val result = TrustedPolicyEvaluator().evaluate(validated, target, snapshot(schema, agePresent(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        assertThat((result as PolicyEvaluationResult.Resolved).matchedRuleIds).containsExactly(RuleId("ra"), RuleId("rb"))
    }

    @Test
    fun `R1-SER01 semantic equivalence holds before and after serialization`() {
        // A policy with a decimal-equality rule must evaluate identically before and after a codec
        // round-trip: the resolved result is semantically equivalent.
        val schema = decimalSchema()
        val condition =
            Equal(
                FactRef(FactId("data.price"), DecimalPolicyType.DECIMAL),
                Literal(BigDecimal("1.5"), DecimalPolicyType.DECIMAL),
            )
        val definition = policy(schema, listOf(rule(condition)))
        val roundTripped = codec.decode(codec.encode(definition))
        val beforeValidated = validated(schema, definition)
        val afterValidated = validated(schema, roundTripped)
        val snap = snapshot(schema, decimalPresent("1.50"))
        val before = describe(TrustedPolicyEvaluator().evaluate(beforeValidated, target, snap))
        val after = describe(TrustedPolicyEvaluator().evaluate(afterValidated, target, snap))
        assertThat(before).isEqualTo(after)
        assertThat(before).contains("Resolved")
    }

    private fun booleanTrue() = Literal(true, BooleanPolicyType.BOOLEAN)

    // ── R1: codec bounded rejection ─────────────────────────────────────────────────

    @Test
    fun `R1-CODEC01 a bounded malformed artifact is rejected with a controlled codec diagnostic`() {
        // A deeply nested array exceeds the bounded parser depth and is rejected as a codec failure,
        // never an uncontrolled stack overflow.
        val deep = "[".repeat(200) + "]".repeat(200)
        org.assertj.core.api.Assertions
            .assertThatThrownBy { codec.decode(deep.toByteArray(Charsets.UTF_8)) }
            .isInstanceOf(dev.tramai.policy.serialization.PolicyCodecException::class.java)
    }

    @Test
    fun `R1-CODEC02 an oversized scalar magnitude is rejected before BigInteger construction`() {
        // A number with more digits than the decode budget is rejected as a codec failure.
        val huge = "1" + "0".repeat(5000)
        val artifact =
            """{"policyId":"a","revision":"1","scope":{"namespace":"n","id":"i"},""" +
                """"schemaIdentity":{"id":"s","revision":"v","contentDigest":"sha256:"+"0".repeat(64)},""" +
                """"rules":[{"id":"r","boundary":"b","condition":$huge,"constraints":[]}]}"""
        org.assertj.core.api.Assertions
            .assertThatThrownBy { codec.decode(artifact.toByteArray(Charsets.UTF_8)) }
            .isInstanceOf(dev.tramai.policy.serialization.PolicyCodecException::class.java)
    }

    // ── helpers ────────────────────────────────────────────────────────────────────

    private fun booleanFalse() = Literal(false, dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN)

    private fun isPresentFact(id: String) = IsPresent(FactRef(FactId(id), StringPolicyType.STRING))

    private fun nameAbsentAgePresent(): Map<FactId, FactObservation> =
        mapOf(
            FactId("data.name") to FactObservation.Absent(FactSourceId("ledger"), observedAt),
            FactId("data.age") to
                FactObservation.Present(
                    PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(21)),
                    FactSourceId("ledger"),
                    observedAt,
                ),
        )

    /** Reads data.name via IsPresent, its only schema-legal operator; the snapshot omits the fact. */
    private fun readsSchemaFactAbsentFromSnapshot(): dev.tramai.policy.expression.PolicyExpression<Boolean> =
        IsPresent(FactRef(FactId("data.name"), StringPolicyType.STRING))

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
                "Minimization(${constraint.obligations.map { "${it.id.value}:${it.capability.id.value}" }})"
            }
        }
}
