package dev.tramai.policy.internal.canonical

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
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.internal.budget.checkExpressionBudget
import dev.tramai.policy.internal.budget.checkSchemaBudget
import dev.tramai.policy.internal.collections.strictUtf8Length
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

internal object PolicyCanonicalization {
    private const val SCHEMA_DOMAIN = "tramai-policy-schema-v1\u0000"
    private const val POLICY_DOMAIN = "tramai-policy-artifact-v1\u0000"

    fun normalizedDecimal(
        value: BigDecimal,
        bounds: PolicyScalarBounds = PolicyScalarBounds.DEFAULT,
    ): BigDecimal {
        require(value.javaClass == BigDecimal::class.java) { "Decimal values must be exact BigDecimal instances" }
        require(value.precision() <= bounds.maxDecimalPrecision) { "Decimal precision exceeds schema bounds" }
        require(kotlin.math.abs(value.scale().toLong()) <= bounds.maxRawDecimalAbsScale.toLong()) {
            "Raw decimal scale exceeds schema bounds"
        }
        val normalized = if (value.signum() == 0) BigDecimal.ZERO else value.stripTrailingZeros()
        require(normalized.precision() <= bounds.maxDecimalPrecision) {
            "Canonical decimal precision exceeds schema bounds"
        }
        require(kotlin.math.abs(normalized.scale().toLong()) <= bounds.maxCanonicalDecimalAbsScale.toLong()) {
            "Canonical decimal scale exceeds schema bounds"
        }
        return normalized
    }

    fun schemaContentBytes(schema: PolicySchema): ByteArray {
        checkSchemaBudget(schema)
        val canonicalValue = schemaValue(schema, includeDigest = false)
        return encodeCanonicalJson(canonicalValue)
    }

    fun schemaDigest(schema: PolicySchema): ArtifactDigest {
        val content = schemaContentBytes(schema)
        return ArtifactDigest(sha256Digest(SCHEMA_DOMAIN, content))
    }

    fun schemaArtifactBytes(schema: PolicySchema): ByteArray {
        checkSchemaBudget(schema)
        val canonicalValue = schemaValue(schema, includeDigest = true)
        return encodeCanonicalJson(canonicalValue)
    }

    fun policyContentBytes(definition: PolicyDefinition): ByteArray {
        checkExpressionBudget(definition.rules)
        val canonicalValue = policyValue(definition, includeDigest = false)
        return encodeCanonicalJson(canonicalValue)
    }

    fun policyDigest(definition: PolicyDefinition): ArtifactDigest =
        ArtifactDigest(sha256Digest(POLICY_DOMAIN, policyContentBytes(definition)))

    fun policyArtifactBytes(definition: PolicyDefinition): ByteArray {
        checkExpressionBudget(definition.rules)
        val canonicalValue = policyValue(definition, includeDigest = true)
        return encodeCanonicalJson(canonicalValue)
    }

    fun scalarValue(
        value: Any,
        type: PolicyType<*>,
        bounds: PolicyScalarBounds = PolicyScalarBounds.DEFAULT,
    ): CanonicalJsonValue =
        when (type) {
            BooleanPolicyType.BOOLEAN -> {
                canonicalBoolean(value as Boolean)
            }

            IntegerPolicyType.INTEGER -> {
                val integer = value as BigInteger
                require(integer.abs().bitLength() <= bounds.maxIntegerBits) {
                    "Integer magnitude exceeds schema bounds"
                }
                CanonicalJsonValue.Integer(integer.toString())
            }

            DecimalPolicyType.DECIMAL -> {
                decimalValue(normalizedDecimal(value as BigDecimal, bounds))
            }

            StringPolicyType.STRING -> {
                val string = value as String
                require(strictUtf8Length(string) <= bounds.maxStringUtf8Bytes) {
                    "String length exceeds schema bounds"
                }
                canonicalText(string)
            }

            InstantPolicyType.INSTANT -> {
                instantValue(value as Instant)
            }

            DurationPolicyType.DURATION -> {
                durationValue(value as Duration)
            }

            is EnumPolicyType -> {
                enumValue(value as PolicyEnumValue)
            }
        }

    fun scalarType(type: PolicyType<*>): CanonicalJsonValue = typeValue(type)
}
