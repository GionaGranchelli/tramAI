package dev.tramai.policy.evaluation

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
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyType
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/**
 * Evaluates one policy condition tree to a three-valued truth value and resolves the constraints of
 * matched rules. Condition evaluation is total: an undecidable fact yields [PolicyTruthValue.
 * INDETERMINATE] and records a diagnostic through [PolicyFactResolver], so a short-circuit can never
 * hide an unresolved dependency.
 */
internal class PolicyConditionEvaluator(
    private val facts: PolicyFactResolver,
) {
    fun evaluate(
        expression: PolicyExpression<*>,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue =
        when (expression) {
            is Literal<*> -> {
                truthOf(expression.value)
            }

            is FactRef<*> -> {
                resolveBooleanFact(expression, context, diagnostics)
            }

            is Equal<*> -> {
                compare(expression.left, expression.right, context, diagnostics) { a, b -> a == b }
            }

            is NotEqual<*> -> {
                negate(compare(expression.left, expression.right, context, diagnostics) { a, b -> a == b })
            }

            is OrderedComparison<*> -> {
                compareOrdered(expression, context, diagnostics)
            }

            is InSet<*> -> {
                evaluateInSet(expression, context, diagnostics)
            }

            is And -> {
                evaluateAnd(expression, context, diagnostics)
            }

            is Or -> {
                evaluateOr(expression, context, diagnostics)
            }

            is Not -> {
                negate(evaluate(expression.expression, context, diagnostics))
            }

            is IsPresent<*> -> {
                evaluateIsPresent(expression, context, diagnostics)
            }
        }

    private fun resolveBooleanFact(
        factRef: FactRef<*>,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue =
        when (val resolution = facts.resolveObservation(factRef.id, context, diagnostics)) {
            is ObservationResolution.Present -> truthOf(resolution.value)
            else -> PolicyTruthValue.INDETERMINATE
        }

    private fun evaluateAnd(
        and: And,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        var result = PolicyTruthValue.TRUE
        for (operand in and.expressions) {
            val value = evaluate(operand, context, diagnostics)
            if (value == PolicyTruthValue.FALSE) {
                return PolicyTruthValue.FALSE
            }
            if (value == PolicyTruthValue.INDETERMINATE) {
                result = PolicyTruthValue.INDETERMINATE
            }
        }
        return result
    }

    private fun evaluateOr(
        or: Or,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        var result = PolicyTruthValue.FALSE
        for (operand in or.expressions) {
            val value = evaluate(operand, context, diagnostics)
            if (value == PolicyTruthValue.TRUE) {
                return PolicyTruthValue.TRUE
            }
            if (value == PolicyTruthValue.INDETERMINATE) {
                result = PolicyTruthValue.INDETERMINATE
            }
        }
        return result
    }

    private fun negate(value: PolicyTruthValue): PolicyTruthValue =
        when (value) {
            PolicyTruthValue.TRUE -> PolicyTruthValue.FALSE
            PolicyTruthValue.FALSE -> PolicyTruthValue.TRUE
            PolicyTruthValue.INDETERMINATE -> PolicyTruthValue.INDETERMINATE
        }

    private fun truthOf(value: Any): PolicyTruthValue =
        when (value) {
            true -> PolicyTruthValue.TRUE
            false -> PolicyTruthValue.FALSE
            else -> PolicyTruthValue.INDETERMINATE
        }

    private inline fun compare(
        left: PolicyExpression<*>,
        right: PolicyExpression<*>,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
        crossinline predicate: (Any, Any) -> Boolean,
    ): PolicyTruthValue {
        val leftValue = facts.resolve(left, context, diagnostics)
        val rightValue = if (leftValue == null) null else facts.resolve(right, context, diagnostics)
        return if (leftValue == null || rightValue == null) {
            PolicyTruthValue.INDETERMINATE
        } else if (predicate(leftValue, rightValue)) {
            PolicyTruthValue.TRUE
        } else {
            PolicyTruthValue.FALSE
        }
    }

    private fun compareOrdered(
        comparison: OrderedComparison<*>,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        val leftValue = facts.resolve(comparison.left, context, diagnostics)
        val rightValue = if (leftValue == null) null else facts.resolve(comparison.right, context, diagnostics)
        val ordering =
            if (leftValue == null || rightValue == null) {
                null
            } else {
                PolicyScalarOrdering.compareTo(leftValue, rightValue)
            }
        val matches =
            if (ordering == null) {
                null
            } else {
                when (comparison.operator) {
                    PolicyOperator.LESS_THAN -> ordering < 0
                    PolicyOperator.LESS_THAN_OR_EQUAL -> ordering <= 0
                    PolicyOperator.GREATER_THAN -> ordering > 0
                    PolicyOperator.GREATER_THAN_OR_EQUAL -> ordering >= 0
                    else -> null
                }
            }
        return when {
            matches == null -> PolicyTruthValue.INDETERMINATE
            matches -> PolicyTruthValue.TRUE
            else -> PolicyTruthValue.FALSE
        }
    }

    private fun evaluateInSet(
        inSet: InSet<*>,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        val subject = facts.resolve(inSet.value, context, diagnostics)
        if (subject == null) {
            return PolicyTruthValue.INDETERMINATE
        }
        val memberValues = inSet.members.map { facts.resolve(it, context, diagnostics) }
        return when {
            memberValues.any { it == null } -> PolicyTruthValue.INDETERMINATE
            memberValues.any { it == subject } -> PolicyTruthValue.TRUE
            else -> PolicyTruthValue.FALSE
        }
    }

    private fun evaluateIsPresent(
        isPresent: IsPresent<*>,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue =
        when (facts.resolveObservation(isPresent.fact.id, context, diagnostics)) {
            is ObservationResolution.Present -> PolicyTruthValue.TRUE
            is ObservationResolution.Absent -> PolicyTruthValue.FALSE
            is ObservationResolution.Unresolved -> PolicyTruthValue.INDETERMINATE
        }
}

/** Exact scalar ordering for the ordered policy types; null when the operands are not comparably typed. */
internal object PolicyScalarOrdering {
    fun compareTo(
        left: Any,
        right: Any,
    ): Int? =
        when {
            left is BigInteger && right is BigInteger -> left.compareTo(right)
            left is BigDecimal && right is BigDecimal -> left.compareTo(right)
            left is Instant && right is Instant -> left.compareTo(right)
            left is Duration && right is Duration -> left.compareTo(right)
            else -> null
        }
}
