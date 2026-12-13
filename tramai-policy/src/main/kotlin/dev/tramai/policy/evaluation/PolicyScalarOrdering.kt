package dev.tramai.policy.evaluation

import dev.tramai.policy.internal.canonical.PolicyScalarSemantics
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/** Policy-semantic equality for two resolved scalars of a shared type. */
internal fun scalarEquals(
    left: Any,
    right: Any,
): Boolean {
    val type =
        when {
            left is BigInteger && right is BigInteger -> IntegerPolicyType.INTEGER
            left is BigDecimal && right is BigDecimal -> DecimalPolicyType.DECIMAL
            else -> return left == right
        }
    return PolicyScalarSemantics.semanticallyEqual(left, right, type)
}

/** Exact scalar ordering for the ordered policy types; null when the operands are not comparably typed. */
internal object PolicyScalarOrdering {
    fun compareTo(
        left: Any,
        right: Any,
    ): Int? =
        when {
            left is BigInteger && right is BigInteger -> {
                left.compareTo(right)
            }

            left is BigDecimal && right is BigDecimal -> {
                PolicyScalarSemantics.compareOrdered(left, right, DecimalPolicyType.DECIMAL)
            }

            left is Instant && right is Instant -> {
                left.compareTo(right)
            }

            left is Duration && right is Duration -> {
                left.compareTo(right)
            }

            else -> {
                null
            }
        }
}

/** Applies the ordered-comparison operator to a resolved ordering; null when the operator is not ordered. */
internal fun matchesOrdering(
    operator: dev.tramai.policy.schema.PolicyOperator,
    ordering: Int,
): Boolean? =
    when (operator) {
        dev.tramai.policy.schema.PolicyOperator.LESS_THAN -> ordering < 0
        dev.tramai.policy.schema.PolicyOperator.LESS_THAN_OR_EQUAL -> ordering <= 0
        dev.tramai.policy.schema.PolicyOperator.GREATER_THAN -> ordering > 0
        dev.tramai.policy.schema.PolicyOperator.GREATER_THAN_OR_EQUAL -> ordering >= 0
        else -> null
    }

/** Maps a resolved scalar to its truth value; a non-Boolean value is indeterminate. */
internal fun truthOf(value: Any): PolicyTruthValue =
    when (value) {
        true -> PolicyTruthValue.TRUE
        false -> PolicyTruthValue.FALSE
        else -> PolicyTruthValue.INDETERMINATE
    }
