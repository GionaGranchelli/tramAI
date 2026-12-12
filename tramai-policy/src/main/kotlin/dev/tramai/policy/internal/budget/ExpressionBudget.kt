package dev.tramai.policy.internal.budget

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
import dev.tramai.policy.internal.collections.strictUtf8Length
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import java.math.BigDecimal
import java.math.BigInteger
import java.util.ArrayDeque

/**
 * Counts expanded expression occurrences, constraint and obligation structure, and aggregate
 * scalar content before any recursive canonical representation is built.
 */
internal fun checkExpressionBudget(rules: List<PolicyRule>) {
    require(rules.size <= PolicyResourceLimits.MAX_RULES) { "Policy rule limit exceeded" }
    val pending = ArrayDeque<Pair<PolicyExpression<*>, Int>>()
    val accounting = ExpansionAccounting()
    rules.forEach { rule ->
        pending.addLast(rule.condition to 1)
        chargeRuleConstraints(rule, pending, accounting)
    }
    while (pending.isNotEmpty()) {
        val (node, depth) = pending.removeLast()
        require(depth <= PolicyResourceLimits.MAX_EXPRESSION_DEPTH) { "Expression depth limit exceeded" }
        accounting.chargeOccurrence()
        if (node is Literal<*>) {
            accounting.chargeScalarBytes(scalarSize(node.value))
        }
        childrenOf(node).forEach { pending.addLast(it to depth + 1) }
    }
}

/** Charges each rule's constraints against the shared expansion budget. */
private fun chargeRuleConstraints(
    rule: PolicyRule,
    pending: ArrayDeque<Pair<PolicyExpression<*>, Int>>,
    accounting: ExpansionAccounting,
) {
    rule.constraints.forEach { constraint ->
        accounting.chargeOccurrence()
        if (constraint is RequireMinimization) {
            chargeMinimizationObligations(constraint, pending, accounting)
        }
    }
}

/** Charges each minimization obligation occurrence and metadata, then seeds its argument expressions. */
private fun chargeMinimizationObligations(
    constraint: RequireMinimization,
    pending: ArrayDeque<Pair<PolicyExpression<*>, Int>>,
    accounting: ExpansionAccounting,
) {
    constraint.obligations.forEach { obligation ->
        accounting.chargeOccurrence()
        accounting.chargeScalarBytes(obligationMetadataBytes(obligation))
        require(obligation.arguments.size <= PolicyResourceLimits.MAX_MEMBERSHIP_LITERALS) {
            "Obligation argument limit exceeded"
        }
        obligation.arguments.values.forEach { pending.addLast(it to 1) }
    }
}

/** Accumulates the expanded-occurrence and aggregate-scalar budgets during canonical preflight. */
private class ExpansionAccounting {
    private var occurrences = 0
    private var scalarBytes = 0L

    fun chargeOccurrence() {
        occurrences++
        require(occurrences <= PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES) {
            "Expanded occurrence limit exceeded"
        }
    }

    fun chargeScalarBytes(increment: Int) {
        scalarBytes += increment
        require(scalarBytes <= PolicyResourceLimits.MAX_ARTIFACT_BYTES) {
            "Aggregate scalar content exceeds artifact limit"
        }
    }
}

/** Declared obligation identifiers are scalar content: bound them in aggregate, not only per identifier. */
private fun obligationMetadataBytes(obligation: ObligationSpec): Int {
    var bytes = strictUtf8Length(obligation.id.value) + strictUtf8Length(obligation.capability.id.value)
    obligation.arguments.keys.forEach { bytes += strictUtf8Length(it.value) }
    return bytes
}

private fun childrenOf(node: PolicyExpression<*>): List<PolicyExpression<*>> =
    when (node) {
        is Literal<*>, is FactRef<*> -> {
            emptyList()
        }

        is Equal<*> -> {
            listOf(node.left, node.right)
        }

        is NotEqual<*> -> {
            listOf(node.left, node.right)
        }

        is OrderedComparison<*> -> {
            listOf(node.left, node.right)
        }

        is InSet<*> -> {
            require(node.members.size <= PolicyResourceLimits.MAX_MEMBERSHIP_LITERALS) {
                "Membership limit exceeded"
            }
            listOf(node.value) + node.members
        }

        is And -> {
            node.expressions
        }

        is Or -> {
            node.expressions
        }

        is Not -> {
            listOf(node.expression)
        }

        is IsPresent<*> -> {
            listOf(node.fact)
        }
    }

private fun scalarSize(value: Any): Int =
    when (value) {
        is String -> {
            require(value.length <= PolicyScalarBounds.HARD_MAX_STRING_UTF8_BYTES) { "String exceeds scalar limit" }
            strictUtf8Length(value)
        }

        is BigInteger -> {
            require(value.bitLength() <= PolicyScalarBounds.HARD_MAX_INTEGER_BITS) { "Integer exceeds scalar limit" }
            // Canonical encoding writes the unscaled digits, bounded by the integer bit limit.
            decimalDigitBound(value.bitLength().toLong())
        }

        is BigDecimal -> {
            require(value.precision() <= PolicyScalarBounds.HARD_MAX_DECIMAL_PRECISION) {
                "Decimal exceeds scalar limit"
            }
            require(kotlin.math.abs(value.scale().toLong()) <= PolicyScalarBounds.HARD_MAX_DECIMAL_ABS_SCALE) {
                "Decimal scale exceeds scalar limit"
            }
            // Canonical encoding writes the coefficient digits plus the scale integer.
            decimalDigitBound(value.precision().toLong()) + decimalDigitBound(kotlin.math.abs(value.scale().toLong()))
        }

        else -> {
            0
        }
    }

/**
 * Upper bound on the decimal digits needed to represent a nonnegative magnitude of at most [value],
 * derived from log10(2) without materializing the text. log10(2) < 1233/4096, so this over-approximates.
 */
private fun decimalDigitBound(value: Long): Int =
    if (value <= 0L) {
        1
    } else {
        ((value * DECIMAL_DIGITS_PER_TWO_NUMERATOR) / DECIMAL_DIGITS_PER_TWO_DENOMINATOR).toInt() + 1
    }

private const val DECIMAL_DIGITS_PER_TWO_NUMERATOR = 1233L
private const val DECIMAL_DIGITS_PER_TWO_DENOMINATOR = 4096L
