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
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import java.math.BigDecimal
import java.math.BigInteger
import java.util.ArrayDeque

/** Counts expanded occurrences before any recursive canonical representation is built. */
internal fun checkExpressionBudget(rules: List<PolicyRule>) {
    require(rules.size <= PolicyResourceLimits.MAX_RULES) { "Policy rule limit exceeded" }
    val pending = ArrayDeque<Pair<PolicyExpression<*>, Int>>()
    rules.forEach { rule ->
        pending.addLast(rule.condition to 1)
        obligationEntries(rule).forEach { pending.addLast(it to 1) }
    }
    var count = 0
    var literalBytes = 0L
    while (pending.isNotEmpty()) {
        val (node, depth) = pending.removeLast()
        require(depth <= PolicyResourceLimits.MAX_EXPRESSION_DEPTH) { "Expression depth limit exceeded" }
        count++
        require(count <= PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES) {
            "Expression occurrence limit exceeded"
        }
        if (node is Literal<*>) {
            literalBytes += scalarSize(node.value)
            require(literalBytes <= PolicyResourceLimits.MAX_ARTIFACT_BYTES) {
                "Literal content exceeds artifact limit"
            }
        }
        childrenOf(node).forEach { pending.addLast(it to depth + 1) }
    }
}

/** Expanded occurrences contributed by a rule's minimization obligation arguments. */
private fun obligationEntries(rule: PolicyRule): List<PolicyExpression<*>> =
    rule.constraints.filterIsInstance<RequireMinimization>().flatMap { constraint ->
        constraint.obligations.flatMap { obligation -> obligation.arguments.values }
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
            val size = value.toByteArray(Charsets.UTF_8).size
            require(size <= PolicyScalarBounds.HARD_MAX_STRING_UTF8_BYTES) { "String exceeds scalar limit" }
            size
        }

        is BigInteger -> {
            require(value.bitLength() <= PolicyScalarBounds.HARD_MAX_INTEGER_BITS) { "Integer exceeds scalar limit" }
            0
        }

        is BigDecimal -> {
            require(value.precision() <= PolicyScalarBounds.HARD_MAX_DECIMAL_PRECISION) {
                "Decimal exceeds scalar limit"
            }
            require(kotlin.math.abs(value.scale().toLong()) <= PolicyScalarBounds.HARD_MAX_DECIMAL_ABS_SCALE) {
                "Decimal scale exceeds scalar limit"
            }
            0
        }

        else -> {
            0
        }
    }
