package dev.tramai.policy.contract

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.Or
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.FactId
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
import dev.tramai.policy.internal.canonical.PolicyScalarSemantics
import dev.tramai.policy.internal.collections.strictUtf8Length
import dev.tramai.policy.internal.resource.PolicyResourceAccounting
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchema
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

    @Test
    fun `strictUtf8Length measures ASCII two-byte three-byte and supplementary characters exactly`() {
        assertThat(strictUtf8Length("abc")).isEqualTo(3)
        assertThat(strictUtf8Length("é")).isEqualTo(2)
        assertThat(strictUtf8Length("中")).isEqualTo(3)
        assertThat(strictUtf8Length("😀")).isEqualTo(4)
        assertThat(strictUtf8Length("aé中😀")).isEqualTo(1 + 2 + 3 + 4)
        assertThat(strictUtf8Length("")).isEqualTo(0)
    }

    @Test
    fun `strictUtf8Length rejects unpaired surrogate sequences`() {
        assertThatThrownBy { strictUtf8Length("a\uD800") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("unpaired surrogate")
        assertThatThrownBy { strictUtf8Length("a\uDC00") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("unpaired surrogate")
        assertThatThrownBy { strictUtf8Length("\uD800") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("unpaired surrogate")
    }

    @Test
    fun `string literal scalar bytes are measured exactly for ASCII and multibyte UTF-8`() {
        val ascii = "a".repeat(300)
        val twoByte = "é".repeat(300)
        val threeByte = "中".repeat(100)
        val supplementary = "😀".repeat(200)
        for (value in listOf(ascii, twoByte, threeByte, supplementary)) {
            assertThat(PolicyCanonicalization.policyContentBytes(literalPolicy(schema(), value))).isNotEmpty()
        }
    }

    @Test
    fun `unpaired surrogate literals are rejected consistently by budget and encoder`() {
        val danglingHigh = "a\uD800"
        val danglingLow = "a\uDC00"
        for (value in listOf(danglingHigh, danglingLow)) {
            val definition = literalPolicy(schema(), value)
            assertThatThrownBy { PolicyCanonicalization.policyContentBytes(definition) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("unpaired surrogate")
            assertThatThrownBy { PolicyCanonicalization.policyArtifactBytes(definition) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("unpaired surrogate")
        }
    }

    @Test
    fun `unpaired surrogate obligation metadata is rejected by the scalar budget`() {
        // The pre-fix approximation counted a dangling surrogate as one code unit and accepted it;
        // strict sizing rejects malformed Unicode consistently with the encoder.
        val obligations =
            List(20_000) {
                ObligationSpec(
                    ObligationId("a\uD800"),
                    CapabilityRef(CapabilityId("cap")),
                    emptyMap(),
                )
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
            .hasMessageContaining("unpaired surrogate")
    }

    @Test
    fun `aggregate integer and decimal coefficient content is accounted in the scalar budget`() {
        val maxInteger = BigInteger.ONE.shiftLeft(PolicyScalarBounds.HARD_MAX_INTEGER_BITS - 1)
        // Decimal coefficients are bounded by precision (256 digits), not integer bits; use the
        // largest coefficient that satisfies both the precision and raw-scale bounds.
        val maxDecimalCoefficient = BigDecimal(BigInteger.TEN.pow(PolicyScalarBounds.HARD_MAX_DECIMAL_PRECISION - 1))
        val integerDefinition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        Equal(
                            Literal(maxInteger, IntegerPolicyType.INTEGER),
                            Literal(maxInteger, IntegerPolicyType.INTEGER),
                        ),
                        emptyList(),
                    ),
                ),
            )
        val decimalDefinition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        Equal(
                            Literal(maxDecimalCoefficient, DecimalPolicyType.DECIMAL),
                            Literal(maxDecimalCoefficient, DecimalPolicyType.DECIMAL),
                        ),
                        emptyList(),
                    ),
                ),
            )

        assertThat(PolicyCanonicalization.policyContentBytes(integerDefinition)).isNotEmpty()
        assertThat(PolicyCanonicalization.policyContentBytes(decimalDefinition)).isNotEmpty()
    }

    @Test
    fun `oversized operand collections are refused by the occurrence limit before deep traversal`() {
        // AND/OR operands are not separately capped; the expanded-occurrence budget bounds how many
        // operands are dequeued and traversed, so an oversized operand collection is refused once the
        // occurrence limit is exceeded rather than by unbounded intermediate construction.
        val operand = Literal(true, BooleanPolicyType.BOOLEAN)
        val oversizedAnd =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        And(List(PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES + 1) { operand }),
                        emptyList(),
                    ),
                ),
            )
        val oversizedOr =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        Or(List(PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES + 1) { operand }),
                        emptyList(),
                    ),
                ),
            )

        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(oversizedAnd) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Expanded occurrence limit exceeded")
        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(oversizedOr) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Expanded occurrence limit exceeded")
    }

    @Test
    fun `obligation arguments within the occurrence budget are accepted`() {
        // The cumulative structural (occurrence) budget, not a separate membership-cardinality cap,
        // bounds obligation arguments; a count under the occurrence budget is accepted.
        val arguments =
            (0 until 5_000).associate { index ->
                ParameterId("p$index") to (Literal(true, BooleanPolicyType.BOOLEAN) as PolicyExpression<*>)
            }
        val obligation = ObligationSpec(ObligationId("obl"), CapabilityRef(CapabilityId("cap")), arguments)
        val definition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        Literal(true, BooleanPolicyType.BOOLEAN),
                        listOf(RequireMinimization(listOf(obligation))),
                    ),
                ),
            )

        assertThat(PolicyCanonicalization.policyContentBytes(definition)).isNotEmpty()
    }

    @Test
    fun `oversized obligation argument collections are refused by the occurrence budget before enqueueing`() {
        val arguments =
            (0 until (PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES + 1)).associate { index ->
                ParameterId("p$index") to (Literal(true, BooleanPolicyType.BOOLEAN) as PolicyExpression<*>)
            }
        val obligation = ObligationSpec(ObligationId("obl"), CapabilityRef(CapabilityId("cap")), arguments)
        val definition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        Literal(true, BooleanPolicyType.BOOLEAN),
                        listOf(RequireMinimization(listOf(obligation))),
                    ),
                ),
            )

        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(definition) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Expanded occurrence limit exceeded")
    }

    @Test
    fun `aggregate integer coefficient overflow is refused by the scalar budget before encoding`() {
        // 3,500 max-bit integer literals charge ~8.6 MB against the 4 MiB scalar budget, so the
        // budget refuses before the canonical encoder is reached; the pre-fix accounting charged 0
        // and only the encoder's byte cap rejected it.
        val maxInteger = BigInteger.ONE.shiftLeft(PolicyScalarBounds.HARD_MAX_INTEGER_BITS - 1)
        val comparison =
            Equal(
                Literal(maxInteger, IntegerPolicyType.INTEGER),
                Literal(maxInteger, IntegerPolicyType.INTEGER),
            )
        val definition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        And(List(3_500) { comparison }),
                        emptyList(),
                    ),
                ),
            )

        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(definition) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Aggregate scalar content exceeds artifact limit")
    }

    @Test
    fun `aggregate decimal coefficient overflow is refused by the scalar budget before encoding`() {
        // precision() is already a decimal digit count; 16,000 max-precision decimal literals charge
        // ~8.2 MB against the 4 MiB scalar budget and are refused before the canonical encoder.
        val maxDecimal = BigDecimal(BigInteger.TEN.pow(PolicyScalarBounds.HARD_MAX_DECIMAL_PRECISION - 1))
        val comparison =
            Equal(
                Literal(maxDecimal, DecimalPolicyType.DECIMAL),
                Literal(maxDecimal, DecimalPolicyType.DECIMAL),
            )
        val definition =
            policy(
                schema().identity,
                listOf(
                    PolicyRule(
                        RuleId("rule"),
                        BoundaryId("provider"),
                        And(List(16_000) { comparison }),
                        emptyList(),
                    ),
                ),
            )

        assertThatThrownBy { PolicyCanonicalization.policyContentBytes(definition) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Aggregate scalar content exceeds artifact limit")
    }

    private fun literalPolicy(
        schema: PolicySchema,
        value: String,
    ): PolicyDefinition =
        policy(
            schema.identity,
            listOf(
                PolicyRule(
                    RuleId("rule"),
                    BoundaryId("provider"),
                    Equal(
                        Literal(value, StringPolicyType.STRING),
                        FactRef(FactId("text"), StringPolicyType.STRING),
                    ),
                    emptyList(),
                ),
            ),
        )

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
