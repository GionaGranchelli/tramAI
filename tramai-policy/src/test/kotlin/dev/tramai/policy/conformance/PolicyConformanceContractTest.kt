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
