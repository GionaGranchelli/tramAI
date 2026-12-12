package dev.tramai.policy.contract

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.ObligationId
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
import dev.tramai.policy.internal.canonical.PolicyScalarSemantics
import dev.tramai.policy.internal.resource.PolicyResourceAccounting
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger

class PolicyCanonicalizationContractTest {
    @Test
    fun `direct canonicalization rejects an expanded shared graph before recursive encoding`() {
        var expression: dev.tramai.policy.expression.PolicyExpression<Boolean> =
            Literal(true, BooleanPolicyType.BOOLEAN)
        repeat(16) { expression = And(listOf(expression, expression)) }
        val definition =
            policy(
                schema().identity,
                listOf(PolicyRule(RuleId("bounded"), BoundaryId("provider"), expression, emptyList())),
            )
        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(definition) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { PolicyCanonicalization.policyArtifactBytes(definition) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `decimal policy equality and digest are numeric while structural equality preserves scale`() {
        val schema = schema()
        val oneScale = decimalPolicy(schema.identity, BigDecimal("1.0"))
        val twoScales = decimalPolicy(schema.identity, BigDecimal("1.00"))

        assertThat(Literal(BigDecimal("1.0"), DecimalPolicyType.DECIMAL))
            .isNotEqualTo(Literal(BigDecimal("1.00"), DecimalPolicyType.DECIMAL))
        assertThat(
            PolicyScalarSemantics.semanticallyEqual(
                BigDecimal("1.0"),
                BigDecimal("1.00"),
                DecimalPolicyType.DECIMAL,
            ),
        ).isTrue()
        assertThat(PolicyCanonicalization.policyContentBytes(oneScale)).isEqualTo(
            PolicyCanonicalization.policyContentBytes(twoScales),
        )
        assertThat(PolicyCanonicalization.policyDigest(oneScale)).isEqualTo(
            PolicyCanonicalization.policyDigest(twoScales),
        )
    }

    @Test
    fun `schema factory computes a non-self-referential content digest`() {
        val schema = schema()
        val sameSchema = schema()
        val tighter = schema(PolicyScalarBounds(maxStringUtf8Bytes = 2048))

        assertThat(PolicyCanonicalization.schemaDigest(schema)).isEqualTo(schema.identity.contentDigest)
        assertThat(schema.identity.contentDigest).isEqualTo(sameSchema.identity.contentDigest)
        assertThat(schema.identity.contentDigest).isNotEqualTo(tighter.identity.contentDigest)
        assertThat(PolicyCanonicalization.schemaArtifactBytes(schema).toString(Charsets.UTF_8))
            .contains(schema.identity.contentDigest.value)
    }

    @Test
    fun `canonical rule ordering is stable while Boolean operand order is preserved`() {
        val schema = schema()
        val first =
            PolicyRule(RuleId("a"), BoundaryId("provider"), Literal(true, BooleanPolicyType.BOOLEAN), emptyList())
        val second =
            PolicyRule(RuleId("b"), BoundaryId("provider"), Literal(false, BooleanPolicyType.BOOLEAN), emptyList())
        val forward = policy(schema.identity, listOf(first, second))
        val reverse = policy(schema.identity, listOf(second, first))

        assertThat(PolicyCanonicalization.policyDigest(forward)).isEqualTo(PolicyCanonicalization.policyDigest(reverse))

        val ordered =
            policy(
                schema.identity,
                listOf(
                    PolicyRule(
                        RuleId("a"),
                        BoundaryId("provider"),
                        And(
                            listOf(
                                Literal(false, BooleanPolicyType.BOOLEAN),
                                Literal(true, BooleanPolicyType.BOOLEAN),
                            ),
                        ),
                        emptyList(),
                    ),
                ),
            )
        val reordered =
            policy(
                schema.identity,
                listOf(
                    PolicyRule(
                        RuleId("a"),
                        BoundaryId("provider"),
                        And(
                            listOf(
                                Literal(true, BooleanPolicyType.BOOLEAN),
                                Literal(false, BooleanPolicyType.BOOLEAN),
                            ),
                        ),
                        emptyList(),
                    ),
                ),
            )
        assertThat(PolicyCanonicalization.policyDigest(ordered))
            .isNotEqualTo(PolicyCanonicalization.policyDigest(reordered))
    }

    @Test
    fun `decimal raw and normalized bounds include negative scale and canonical zero`() {
        assertThat(PolicyCanonicalization.normalizedDecimal(BigDecimal(BigInteger.ONE, -1024)).scale())
            .isEqualTo(-1024)
        assertThat(PolicyCanonicalization.normalizedDecimal(BigDecimal(BigInteger.ZERO, 1024)))
            .isEqualTo(BigDecimal.ZERO)
        assertThat(PolicyCanonicalization.normalizedDecimal(BigDecimal(BigInteger.ZERO, -1024)))
            .isEqualTo(BigDecimal.ZERO)
        assertThatThrownBy {
            PolicyCanonicalization.normalizedDecimal(BigDecimal(BigInteger.valueOf(100), -1024))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `host decimal bounds preserve normalized values through revalidation`() {
        assertThatThrownBy {
            PolicyScalarBounds(maxRawDecimalAbsScale = 1, maxCanonicalDecimalAbsScale = 2)
        }.isInstanceOf(IllegalArgumentException::class.java)

        val bounds = PolicyScalarBounds(maxRawDecimalAbsScale = 3, maxCanonicalDecimalAbsScale = 2)
        for (value in listOf(BigDecimal("1.00"), BigDecimal("100"), BigDecimal("0.000"), BigDecimal("0.01"))) {
            val normalized = PolicyCanonicalization.normalizedDecimal(value, bounds)
            assertThat(PolicyCanonicalization.normalizedDecimal(normalized, bounds)).isEqualTo(normalized)
        }
        assertThatThrownBy {
            PolicyCanonicalization.normalizedDecimal(BigDecimal("1000"), bounds)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(PolicyCanonicalization.normalizedDecimal(BigDecimal("100"), bounds).scale()).isEqualTo(-2)
    }

    @Test
    fun `unpaired string surrogate is rejected as a policy scalar`() {
        assertThatThrownBy {
            PolicyCanonicalization.scalarValue("invalid\uD800", StringPolicyType.STRING)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `fifty thousand expanded occurrences fit within the four mebibyte artifact cap`() {
        val schema = schema()
        val leaf = Literal(true, BooleanPolicyType.BOOLEAN)
        val definition =
            policy(
                schema.identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        And(List(PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES - 1) { leaf }),
                        emptyList(),
                    ),
                ),
            )

        PolicyResourceAccounting.validateDefinitionStructure(definition)
        val artifactSize = PolicyCanonicalization.policyArtifactBytes(definition).size

        assertThat(artifactSize).isEqualTo(2_900_358)
        assertThat(artifactSize).isLessThanOrEqualTo(PolicyResourceLimits.MAX_ARTIFACT_BYTES)
        assertThat(artifactSize).isGreaterThan(1_048_576)
    }

    @Test
    fun `oversized constraint collections are refused before artifact encoding`() {
        val definition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        Literal(true, BooleanPolicyType.BOOLEAN),
                        List(PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES) { Deny },
                    ),
                ),
            )

        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(definition) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Expanded occurrence limit exceeded")
    }

    @Test
    fun `obligation metadata counts toward the aggregate artifact scalar budget`() {
        val identifier = "x".repeat(PolicyResourceLimits.MAX_IDENTIFIER_UTF8_BYTES)
        val obligations =
            List(20_000) { index ->
                ObligationSpec(ObligationId(identifier), CapabilityRef(CapabilityId(identifier)), emptyMap())
            }
        val definition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        Literal(true, BooleanPolicyType.BOOLEAN),
                        listOf(RequireMinimization(obligations)),
                    ),
                ),
            )

        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(definition) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Aggregate scalar content exceeds artifact limit")
    }

    private fun schema(bounds: PolicyScalarBounds = PolicyScalarBounds.DEFAULT) =
        PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(
                listOf(BoundaryId("provider")),
                emptyList(),
                emptyList(),
                emptyList(),
                bounds,
            ),
        )

    private fun decimalPolicy(
        schemaIdentity: PolicySchemaIdentity,
        value: BigDecimal,
    ): PolicyDefinition =
        policy(
            schemaIdentity,
            listOf(
                PolicyRule(
                    RuleId("rule"),
                    BoundaryId("provider"),
                    Equal(
                        Literal(value, DecimalPolicyType.DECIMAL),
                        Literal(BigDecimal("1"), DecimalPolicyType.DECIMAL),
                    ),
                    emptyList(),
                ),
            ),
        )

    private fun policy(
        schemaIdentity: PolicySchemaIdentity,
        rules: List<PolicyRule>,
    ) = PolicyDefinition(
        PolicyId("policy"),
        PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
        PolicyRevision("1"),
        schemaIdentity,
        rules,
    )
}
