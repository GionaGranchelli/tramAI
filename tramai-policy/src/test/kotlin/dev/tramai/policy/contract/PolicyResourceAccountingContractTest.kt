package dev.tramai.policy.contract

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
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
import dev.tramai.policy.internal.resource.PolicyResourceAccounting
import dev.tramai.policy.internal.resource.PolicyResourceLimitCode
import dev.tramai.policy.internal.resource.PolicyResourceLimitException
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger

class PolicyResourceAccountingContractTest {
    @Test
    fun `preflight cost is exactly one hundred thousand at the inclusive boundary`() {
        val schema = schema()
        val comparisons =
            buildList {
                repeat(1239) { add(equal(BigDecimal("1"), BigDecimal("2"), DecimalPolicyType.DECIMAL)) }
                repeat(54) { add(equal("left", "right", StringPolicyType.STRING)) }
            }

        assertThat(preflight(comparisons, schema)).isEqualTo(100_000L)

        val over =
            comparisons +
                equal(BigInteger.ONE, BigInteger.TWO, dev.tramai.policy.schema.IntegerPolicyType.INTEGER)
        assertThatThrownBy { preflight(over, schema) }
            .isInstanceOf(PolicyResourceLimitException::class.java)
            .extracting("limitCode")
            .isEqualTo(PolicyResourceLimitCode.EVALUATION_COST)
    }

    @Test
    fun `missing facts and Boolean short circuit do not alter preflight cost`() {
        val descriptor =
            PolicyFactDescriptor(
                FactId("data.name"),
                StringPolicyType.STRING,
                FactTrustRequirements(
                    listOf(FactSourceId("ledger")),
                    optional = false,
                    freshness = FreshnessRequirement.None,
                ),
                listOf(BoundaryId("provider")),
                listOf(PolicyOperator.EQUAL),
            )
        val schema = schema(listOf(descriptor))
        val missingFactComparison =
            Equal(
                FactRef(FactId("data.name"), StringPolicyType.STRING),
                Literal("x", StringPolicyType.STRING),
            )
        val shortCircuitCondition = And(listOf(Literal(false, BooleanPolicyType.BOOLEAN), missingFactComparison))
        val nonShortCircuitCondition = And(listOf(Literal(true, BooleanPolicyType.BOOLEAN), missingFactComparison))

        assertThat(cost(shortCircuitCondition, schema)).isEqualTo(cost(nonShortCircuitCondition, schema))
    }

    @Test
    fun `obligation argument expressions are precharged even when the rule condition is false`() {
        val schema = schema()
        val argument =
            Equal(
                Literal(BigDecimal("1"), DecimalPolicyType.DECIMAL),
                Literal(BigDecimal("1.00"), DecimalPolicyType.DECIMAL),
            )
        val obligation =
            ObligationSpec(
                ObligationId("minimize"),
                CapabilityRef(CapabilityId("redact")),
                mapOf(ParameterId("required") to argument),
            )
        val constraints = listOf(RequireMinimization(listOf(obligation)))
        val falseRule =
            PolicyRule(RuleId("r"), BoundaryId("provider"), Literal(false, BooleanPolicyType.BOOLEAN), constraints)
        val trueRule =
            PolicyRule(RuleId("r"), BoundaryId("provider"), Literal(true, BooleanPolicyType.BOOLEAN), constraints)

        assertThat(PolicyResourceAccounting.preflightEvaluationCost(listOf(falseRule), schema))
            .isEqualTo(PolicyResourceAccounting.preflightEvaluationCost(listOf(trueRule), schema))
    }

    @Test
    fun `shared expression references and equivalent expanded trees have the same accounting and digest`() {
        val schema = schema()
        val repeated = Equal(Literal("x", StringPolicyType.STRING), Literal("x", StringPolicyType.STRING))
        val dagCondition = And(List(100) { repeated })
        val treeCondition =
            And(
                List(100) {
                    Equal(Literal("x", StringPolicyType.STRING), Literal("x", StringPolicyType.STRING))
                },
            )
        val dagPolicy = definition(schema.identity, dagCondition)
        val treePolicy = definition(schema.identity, treeCondition)

        assertThat(PolicyResourceAccounting.preflightEvaluationCost(dagPolicy.rules, schema))
            .isEqualTo(PolicyResourceAccounting.preflightEvaluationCost(treePolicy.rules, schema))
        assertThat(PolicyCanonicalization.policyDigest(dagPolicy))
            .isEqualTo(PolicyCanonicalization.policyDigest(treePolicy))
    }

    private fun <T : Any> equal(
        left: T,
        right: T,
        type: dev.tramai.policy.schema.PolicyType<T>,
    ): dev.tramai.policy.expression.PolicyExpression<Boolean> = Equal(Literal(left, type), Literal(right, type))

    private fun preflight(
        conditions: List<dev.tramai.policy.expression.PolicyExpression<Boolean>>,
        schema: PolicySchema,
    ): Long =
        PolicyResourceAccounting.preflightEvaluationCost(
            listOf(PolicyRule(RuleId("r"), BoundaryId("provider"), And(conditions), emptyList())),
            schema,
        )

    private fun cost(
        condition: dev.tramai.policy.expression.PolicyExpression<Boolean>,
        schema: PolicySchema,
    ) = PolicyResourceAccounting.preflightEvaluationCost(
        listOf(PolicyRule(RuleId("r"), BoundaryId("provider"), condition, emptyList())),
        schema,
    )

    private fun schema(facts: List<PolicyFactDescriptor<*>> = emptyList()): PolicySchema {
        val placeholder = ArtifactDigest("sha256:" + "0".repeat(64))
        return PolicySchema(
            PolicySchemaIdentity(SchemaId("schema"), SchemaRevision("v1"), placeholder),
            PolicySchemaContent(listOf(BoundaryId("provider")), facts, emptyList(), emptyList()),
        )
    }

    private fun definition(
        identity: PolicySchemaIdentity,
        condition: dev.tramai.policy.expression.PolicyExpression<Boolean>,
    ) = PolicyDefinition(
        PolicyId("policy"),
        PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
        PolicyRevision("1"),
        identity,
        listOf(PolicyRule(RuleId("r"), BoundaryId("provider"), condition, emptyList())),
    )
}
