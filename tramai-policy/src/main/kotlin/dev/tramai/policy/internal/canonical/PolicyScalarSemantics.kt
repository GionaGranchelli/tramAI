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

internal object PolicyScalarSemantics {
    fun semanticallyEqual(
        left: Any,
        right: Any,
        type: PolicyType<*>,
    ): Boolean =
        if (type == DecimalPolicyType.DECIMAL) {
            (left as BigDecimal).compareTo(right as BigDecimal) == 0
        } else {
            left == right
        }

    fun compareOrdered(
        left: Any,
        right: Any,
        type: PolicyType<*>,
    ): Int =
        when (type) {
            IntegerPolicyType.INTEGER -> {
                (left as BigInteger).compareTo(right as BigInteger)
            }

            DecimalPolicyType.DECIMAL -> {
                PolicyCanonicalization
                    .normalizedDecimal(
                        left as BigDecimal,
                    ).compareTo(PolicyCanonicalization.normalizedDecimal(right as BigDecimal))
            }

            InstantPolicyType.INSTANT -> {
                (left as Instant).compareTo(right as Instant)
            }

            DurationPolicyType.DURATION -> {
                (left as Duration).compareTo(right as Duration)
            }

            else -> {
                throw IllegalArgumentException("Policy type $type has no ordered comparison")
            }
        }
}
