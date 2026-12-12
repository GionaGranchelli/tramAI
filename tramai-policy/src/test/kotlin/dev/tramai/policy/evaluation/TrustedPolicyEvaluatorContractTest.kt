package dev.tramai.policy.evaluation

import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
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
import dev.tramai.policy.validation.PolicyValidationResult
import dev.tramai.policy.validation.TrustedCapabilityView
import dev.tramai.policy.validation.TrustedSchemaPolicyValidator
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

class TrustedPolicyEvaluatorContractTest {
    private val boundary = BoundaryId("provider")
    private val scope = PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme"))
    private val target = EvaluationTarget(scope, boundary)
    private val observedAt = Instant.parse("2026-01-01T00:00:00Z")
    private val evaluationTime = Instant.parse("2026-01-01T00:00:10Z")

    private val ageFact =
        PolicyFactDescriptor(
            FactId("data.age"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL, PolicyOperator.LESS_THAN, PolicyOperator.GREATER_THAN),
        )
    private val redactionObligation =
        ObligationDescriptor(
            ObligationId("redact"),
            CapabilityRef(CapabilityId("redaction")),
            listOf(boundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
        )

    private fun schema(): PolicySchema =
        PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(
                listOf(boundary),
                listOf(ageFact),
                emptyList(),
                listOf(redactionObligation),
                PolicyScalarBounds.DEFAULT,
            ),
        )

    private fun policy(
        schema: PolicySchema,
        condition: PolicyExpression<Boolean>,
        constraints: List<PolicyConstraint> = listOf(Deny),
    ): PolicyDefinition =
        PolicyDefinition(
            PolicyId("policy"),
            scope,
            PolicyRevision("1"),
            schema.identity,
            listOf(PolicyRule(RuleId("r1"), boundary, condition, constraints)),
        )

    private fun validated(
        schema: PolicySchema,
        condition: PolicyExpression<Boolean>,
        constraints: List<PolicyConstraint> = listOf(Deny),
    ) = TrustedSchemaPolicyValidator()
        .validate(policy(schema, condition, constraints), { schema }, TrustedCapabilityView { _, _ -> true })
        .let { result ->
            assertThat(result).isInstanceOf(PolicyValidationResult.Valid::class.java)
            (result as PolicyValidationResult.Valid).policy
        }

    private fun snapshot(
        entries: Map<FactId, FactObservation>,
        schemaIdentity: dev.tramai.policy.identity.PolicySchemaIdentity = schema().identity,
        evaluationTime: Instant = this.evaluationTime,
    ) = TrustedFactSnapshot.fromAuthenticatedHost(
        schemaIdentity,
        target,
        evaluationTime,
        entries,
    ) { _, _ -> true }

    private fun presentAge(value: Long) =
        mapOf(
            FactId("data.age") to
                FactObservation.Present(
                    PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(value)),
                    FactSourceId("ledger"),
                    observedAt,
                ),
        )

    private val ageOver18 =
        Equal(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
        )

    @Test
    fun `a matched rule yields its resolved constraints and rule id`() {
        val schema = schema()
        val policy = validated(schema, ageOver18)
        val result = TrustedPolicyEvaluator().evaluate(policy, target, snapshot(presentAge(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).containsExactly(RuleId("r1"))
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    @Test
    fun `a rule whose condition is false contributes no constraint and is neutral`() {
        val schema = schema()
        val policy = validated(schema, ageOver18)
        // data.age is 30, not 21: the condition is false, the rule does not match.
        val result = TrustedPolicyEvaluator().evaluate(policy, target, snapshot(presentAge(30)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `a missing required fact makes the evaluation indeterminate with a diagnostic`() {
        val schema = schema()
        val policy = validated(schema, ageOver18)
        val result = TrustedPolicyEvaluator().evaluate(policy, target, snapshot(emptyMap()))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val diagnostics = (result as PolicyEvaluationResult.Indeterminate).diagnostics
        assertThat(diagnostics.map { it.code }).contains(FactResolutionCode.MISSING_REQUIRED_FACT)
        assertThat(diagnostics.map { it.ruleId }).contains(RuleId("r1"))
    }

    @Test
    fun `an unauthenticated fact source makes the evaluation indeterminate`() {
        val schema = schema()
        val policy = validated(schema, ageOver18)
        // A snapshot whose host authenticates nothing: the ledger source is not trusted.
        val snap =
            TrustedFactSnapshot(
                schema.identity,
                target,
                evaluationTime,
                presentAge(21),
            )
        val result = TrustedPolicyEvaluator().evaluate(policy, target, snap)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.UNAUTHORIZED_PROVENANCE)
    }

    @Test
    fun `a stale fact beyond its maximum age makes the evaluation indeterminate`() {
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
        val policy = validated(staleSchema, ageOver18)
        // observedAt is 10s before evaluationTime, exceeding the 5s maximum age.
        val result = TrustedPolicyEvaluator().evaluate(policy, target, snapshot(presentAge(21), staleSchema.identity))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        assertThat((result as PolicyEvaluationResult.Indeterminate).diagnostics.map { it.code })
            .contains(FactResolutionCode.STALE_FACT)
    }

    @Test
    fun `a target mismatch fails before fact resolution`() {
        val schema = schema()
        val policy = validated(schema, ageOver18)
        val wrongTarget = EvaluationTarget(scope, BoundaryId("other"))
        val result = TrustedPolicyEvaluator().evaluate(policy, wrongTarget, snapshot(presentAge(21)))
        assertThat(result).isEqualTo(PolicyEvaluationResult.Failed(EvaluationFailureCode.TARGET_MISMATCH))
    }

    @Test
    fun `a snapshot bound to a different schema identity fails`() {
        val schema = schema()
        val policy = validated(schema, ageOver18)
        val otherSchema =
            PolicySchemaFactory.create(
                SchemaId("other-schema"),
                SchemaRevision("v1"),
                PolicySchemaContent(
                    listOf(boundary),
                    listOf(ageFact),
                    emptyList(),
                    emptyList(),
                    PolicyScalarBounds.DEFAULT,
                ),
            )
        val snap =
            TrustedFactSnapshot.fromAuthenticatedHost(
                otherSchema.identity,
                target,
                evaluationTime,
                presentAge(21),
            ) { _, _ -> true }
        val result = TrustedPolicyEvaluator().evaluate(policy, target, snap)
        assertThat(result).isEqualTo(PolicyEvaluationResult.Failed(EvaluationFailureCode.SNAPSHOT_SCHEMA_MISMATCH))
    }

    @Test
    fun `a matched minimization obligation resolves its declarative arguments`() {
        val schema = schema()
        val obligation =
            ObligationSpec(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("ssn", StringPolicyType.STRING)),
            )
        val policy = validated(schema, ageOver18, listOf(RequireMinimization(listOf(obligation))))
        val result = TrustedPolicyEvaluator().evaluate(policy, target, snapshot(presentAge(21)))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        val minimization = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        val obligationResult = minimization.obligations.single()
        assertThat(obligationResult.id).isEqualTo(ObligationId("redact"))
        assertThat(obligationResult.parameters[ParameterId("field")]?.value).isEqualTo("ssn")
    }

    @Test
    fun `evaluation is deterministic for the same inputs`() {
        val schema = schema()
        val policy = validated(schema, ageOver18)
        val snap = snapshot(presentAge(21))
        val first = TrustedPolicyEvaluator().evaluate(policy, target, snap)
        val second = TrustedPolicyEvaluator().evaluate(policy, target, snap)
        assertThat(describe(first)).isEqualTo(describe(second))
    }

    /** A structural description of an evaluation result, since result variants are not data classes. */
    private fun describe(result: PolicyEvaluationResult): String =
        when (result) {
            is PolicyEvaluationResult.Resolved -> {
                "Resolved(matched=${result.matchedRuleIds.map { it.value }}, " +
                    "constraints=${result.constraints.map { describeConstraint(it) }})"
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
                "Minimization(${constraint.obligations.map {
                    "${it.id.value}:${it.capability.id.value}:${it.parameters.map { (p, v) ->
                        "${p.value}=${v.value}"
                    }}"
                }})"
            }
        }
}
