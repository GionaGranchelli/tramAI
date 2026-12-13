package dev.tramai.policy.validation

import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.EnumValueId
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
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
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
import dev.tramai.policy.validation.ValidationDiagnosticCode.FACT_TYPE_MISMATCH
import dev.tramai.policy.validation.ValidationDiagnosticCode.MISSING_OBLIGATION_PARAMETER
import dev.tramai.policy.validation.ValidationDiagnosticCode.SCHEMA_DIGEST_MISMATCH
import dev.tramai.policy.validation.ValidationDiagnosticCode.SCHEMA_IDENTITY_MISMATCH
import dev.tramai.policy.validation.ValidationDiagnosticCode.SCHEMA_NOT_FOUND
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_BOUNDARY
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_ENUM_VALUE
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_FACT
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_OBLIGATION
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNSUPPORTED_CAPABILITY
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigInteger

class TrustedSchemaPolicyValidatorContractTest {
    private val boundary = BoundaryId("provider")
    private val ageFact =
        PolicyFactDescriptor(
            FactId("data.age"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL, PolicyOperator.LESS_THAN),
        )
    private val optionalNameFact =
        PolicyFactDescriptor(
            FactId("data.name"),
            StringPolicyType.STRING,
            FactTrustRequirements(listOf(FactSourceId("ledger")), true, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.IS_PRESENT),
        )
    private val riskEnum =
        EnumDescriptor(EnumTypeId("risk"), listOf(EnumValueId("low"), EnumValueId("high")))
    private val redactionObligation =
        ObligationDescriptor(
            ObligationId("redact"),
            CapabilityRef(CapabilityId("redaction")),
            listOf(boundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
        )

    private fun schema(
        facts: List<PolicyFactDescriptor<*>> = listOf(ageFact, optionalNameFact),
        enums: List<EnumDescriptor> = listOf(riskEnum),
        obligations: List<ObligationDescriptor> = listOf(redactionObligation),
    ): PolicySchema =
        PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(listOf(boundary), facts, enums, obligations, PolicyScalarBounds.DEFAULT),
        )

    private fun definition(
        schema: PolicySchema,
        rules: List<PolicyRule>,
        schemaIdentity: PolicySchemaIdentity = schema.identity,
    ) = PolicyDefinition(
        PolicyId("policy"),
        PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
        PolicyRevision("1"),
        schemaIdentity,
        rules,
    )

    private fun rule(
        condition: PolicyExpression<Boolean>,
        constraints: List<PolicyConstraint> = listOf(Deny),
        id: String = "r1",
    ) = PolicyRule(RuleId(id), boundary, condition, constraints)

    private val ageEquals21 =
        Equal(
            FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
            Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
        )

    private fun resolver(schema: PolicySchema?): TrustedSchemaResolver =
        TrustedSchemaResolver { identity -> if (schema?.identity == identity) schema else null }

    private val allCapabilities = TrustedCapabilityView { _, _ -> true }
    private val noCapabilities = TrustedCapabilityView { _, _ -> false }

    private fun validate(
        schema: PolicySchema,
        rules: List<PolicyRule>,
        schemaIdentity: PolicySchemaIdentity = schema.identity,
        caps: TrustedCapabilityView = allCapabilities,
    ): PolicyValidationResult =
        TrustedSchemaPolicyValidator()
            .validate(definition(schema, rules, schemaIdentity), resolver(schema), caps)

    private fun codes(result: PolicyValidationResult): List<dev.tramai.policy.validation.ValidationDiagnosticCode> =
        (result as PolicyValidationResult.Invalid).diagnostics.map { it.code }

    private fun minimization(vararg obligations: ObligationSpec): PolicyRule =
        rule(ageEquals21, listOf(RequireMinimization(obligations.toList())))

    @Test
    fun `a well formed policy validates against its trusted schema`() {
        val schema = schema()
        val result = validate(schema, listOf(rule(ageEquals21)))
        assertThat(result).isInstanceOf(PolicyValidationResult.Valid::class.java)
        val validated = (result as PolicyValidationResult.Valid).policy
        assertThat(validated.policyDigest).isEqualTo(PolicyCanonicalization.policyDigest(validated.definition))
        assertThat(validated.schema).isEqualTo(schema)
    }

    @Test
    fun `an unresolvable schema identity yields SCHEMA_NOT_FOUND and nothing else`() {
        val schema = schema()
        val result =
            TrustedSchemaPolicyValidator()
                .validate(definition(schema, listOf(rule(ageEquals21))), resolver(null), allCapabilities)
        assertThat(result).isInstanceOf(PolicyValidationResult.Invalid::class.java)
        assertThat(codes(result)).containsExactly(SCHEMA_NOT_FOUND)
    }

    @Test
    fun `a declared schema content digest that differs from the resolved schema yields mismatch`() {
        val schema = schema()
        val wrongDigest = ArtifactDigest("sha256:" + "0".repeat(64))
        val wrongIdentity = PolicySchemaIdentity(schema.identity.id, schema.identity.revision, wrongDigest)
        // A resolver that hands back the schema regardless of the requested identity lets the
        // validator's own identity and digest checks fire.
        val result =
            TrustedSchemaPolicyValidator()
                .validate(
                    definition(schema, listOf(rule(ageEquals21)), wrongIdentity),
                    TrustedSchemaResolver { schema },
                    allCapabilities,
                )
        assertThat(codes(result)).contains(SCHEMA_DIGEST_MISMATCH, SCHEMA_IDENTITY_MISMATCH)
    }

    @Test
    fun `an unknown fact reference yields UNKNOWN_FACT`() {
        val schema = schema()
        val condition =
            Equal(
                FactRef(FactId("data.missing"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.ONE, IntegerPolicyType.INTEGER),
            )
        assertThat(codes(validate(schema, listOf(rule(condition))))).contains(UNKNOWN_FACT)
    }

    @Test
    fun `a fact reference whose type disagrees with the schema yields FACT_TYPE_MISMATCH`() {
        val schema = schema()
        // data.age is INTEGER; reference it as STRING.
        val condition =
            Equal(FactRef(FactId("data.age"), StringPolicyType.STRING), Literal("21", StringPolicyType.STRING))
        assertThat(codes(validate(schema, listOf(rule(condition))))).contains(FACT_TYPE_MISMATCH)
    }

    @Test
    fun `a rule at an unsupported boundary yields UNKNOWN_BOUNDARY`() {
        val schema = schema()
        val policyRule = PolicyRule(RuleId("r1"), BoundaryId("other"), ageEquals21, listOf(Deny))
        assertThat(codes(validate(schema, listOf(policyRule)))).contains(UNKNOWN_BOUNDARY)
    }

    @Test
    fun `the model itself rejects duplicate rule identifiers before validation`() {
        // PolicyDefinition enforces unique rule identifiers in its constructor, so a duplicate-id
        // definition is unconstructable; the validator's DUPLICATE_RULE_ID check is defense in
        // depth for that already-guaranteed invariant.
        val schema = schema()
        assertThatThrownBy {
            definition(schema, listOf(rule(ageEquals21), rule(ageEquals21, id = "r1")))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `an unknown enum member yields UNKNOWN_ENUM_VALUE`() {
        val schema = schema()
        val unknownEnum =
            Literal(
                PolicyEnumValue(EnumTypeId("risk"), EnumValueId("critical")),
                EnumPolicyType(EnumTypeId("risk")),
            )
        val condition = Equal(unknownEnum, unknownEnum)
        assertThat(codes(validate(schema, listOf(rule(condition))))).contains(UNKNOWN_ENUM_VALUE)
    }

    @Test
    fun `an unknown obligation yields UNKNOWN_OBLIGATION`() {
        val schema = schema()
        val obligation =
            ObligationSpec(ObligationId("unknown"), CapabilityRef(CapabilityId("redaction")), emptyMap())
        assertThat(codes(validate(schema, listOf(minimization(obligation))))).contains(UNKNOWN_OBLIGATION)
    }

    @Test
    fun `an obligation capability the host does not support yields UNSUPPORTED_CAPABILITY`() {
        val schema = schema()
        val obligation =
            ObligationSpec(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("ssn", StringPolicyType.STRING)),
            )
        val result = validate(schema, listOf(minimization(obligation)), caps = noCapabilities)
        assertThat(codes(result)).contains(UNSUPPORTED_CAPABILITY)
    }

    @Test
    fun `a missing required obligation parameter yields MISSING_OBLIGATION_PARAMETER`() {
        val schema = schema()
        // redact requires a 'field' parameter; supply none.
        val obligation = ObligationSpec(ObligationId("redact"), CapabilityRef(CapabilityId("redaction")), emptyMap())
        assertThat(codes(validate(schema, listOf(minimization(obligation))))).contains(MISSING_OBLIGATION_PARAMETER)
    }

    @Test
    fun `a valid policy with a satisfied obligation validates`() {
        val schema = schema()
        val obligation =
            ObligationSpec(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redaction")),
                mapOf(ParameterId("field") to Literal("ssn", StringPolicyType.STRING)),
            )
        assertThat(validate(schema, listOf(minimization(obligation))))
            .isInstanceOf(PolicyValidationResult.Valid::class.java)
    }

    @Test
    fun `diagnostics are deterministic and content safe`() {
        val schema = schema()
        val condition =
            Equal(
                FactRef(FactId("data.missing"), IntegerPolicyType.INTEGER),
                Literal(BigInteger.ONE, IntegerPolicyType.INTEGER),
            )
        val rules = listOf(rule(condition))
        val first = validate(schema, rules)
        val second = validate(schema, rules)
        assertThat((first as PolicyValidationResult.Invalid).diagnostics)
            .isEqualTo((second as PolicyValidationResult.Invalid).diagnostics)
        assertThat(first.diagnostics.all { it.severity == DiagnosticSeverity.ERROR }).isTrue()
    }
}
