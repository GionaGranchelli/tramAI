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
import dev.tramai.policy.internal.canonical.PolicyScalarSemantics
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyOperator
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/**
 * Evaluates one policy condition tree to a three-valued truth value under strong Kleene logic.
 *
 * Evaluation is total and deterministic. A fact reference that the trusted snapshot cannot decide
 * yields [PolicyTruthValue.INDETERMINATE] and records a diagnostic attributed directly to the rule
 * under evaluation and to the exact structural expression path; the rule is therefore never decided.
 * Equality, inequality, membership and ordered comparison reuse [PolicyScalarSemantics] so decimal
 * equality is value equality (`1.0 == 1.00`) and ordering is exact scalar ordering.
 *
 * Strong-Kleene dominance is honoured: within a conjunction any false operand decides FALSE and
 * within a disjunction any true operand decides TRUE, and once a conjunction is dominated by FALSE
 * (or a disjunction by TRUE) the remaining operands are not evaluated, so their diagnostics are not
 * collected. Evaluation failures elsewhere remain absorbing: any undecidable operand still makes the
 * whole condition indeterminate.
 */
internal class PolicyConditionEvaluator(
    private val facts: PolicyFactResolver,
) {
    fun evaluate(
        expression: PolicyExpression<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue =
        when (expression) {
            is Literal<*> -> truthOf(expression.value)
            is FactRef<*> -> resolveBooleanFact(expression, context, path, diagnostics)
            is Equal<*> -> compare(expression.left, expression.right, context, path, diagnostics, EQUALITY)
            is NotEqual<*> -> negate(compare(expression.left, expression.right, context, path, diagnostics, EQUALITY))
            is OrderedComparison<*> -> compareOrdered(expression, context, path, diagnostics)
            is InSet<*> -> evaluateInSet(expression, context, path, diagnostics)
            is And -> evaluateAnd(expression, context, path, diagnostics)
            is Or -> evaluateOr(expression, context, path, diagnostics)
            is Not -> negate(evaluate(expression.expression, context, "$path.expression", diagnostics))
            is IsPresent<*> -> evaluateIsPresent(expression, context, path, diagnostics)
        }

    private fun resolveBooleanFact(
        factRef: FactRef<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue =
        when (val resolution = facts.resolveObservation(factRef.id, context, path, diagnostics)) {
            is ObservationResolution.Present -> truthOf(resolution.value)
            else -> PolicyTruthValue.INDETERMINATE
        }

    private fun evaluateAnd(
        and: And,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        var result = PolicyTruthValue.TRUE
        and.expressions.forEachIndexed { index, operand ->
            // Strong Kleene: a false operand dominates and decides the conjunction; stop so the
            // dominated operands contribute no diagnostics.
            val value = evaluate(operand, context, "$path.expressions[$index]", diagnostics)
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
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        var result = PolicyTruthValue.FALSE
        or.expressions.forEachIndexed { index, operand ->
            // Strong Kleene: a true operand dominates and decides the disjunction; stop so the
            // dominated operands contribute no diagnostics.
            val value = evaluate(operand, context, "$path.expressions[$index]", diagnostics)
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
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
        equality: (Any, Any) -> Boolean,
    ): PolicyTruthValue {
        val leftValue = facts.resolve(left, context, "$path.left", diagnostics)
        val rightValue = if (leftValue != null) facts.resolve(right, context, "$path.right", diagnostics) else null
        return if (leftValue == null || rightValue == null) {
            PolicyTruthValue.INDETERMINATE
        } else if (equality(leftValue, rightValue)) {
            PolicyTruthValue.TRUE
        } else {
            PolicyTruthValue.FALSE
        }
    }

    private fun compareOrdered(
        comparison: OrderedComparison<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        val leftValue = facts.resolve(comparison.left, context, "$path.left", diagnostics)
        val rightValue = if (leftValue != null) facts.resolve(comparison.right, context, "$path.right", diagnostics) else null
        if (leftValue == null || rightValue == null) {
            return PolicyTruthValue.INDETERMINATE
        }
        val ordering = PolicyScalarOrdering.compareTo(leftValue, rightValue)
        val matches =
            when (comparison.operator) {
                PolicyOperator.LESS_THAN -> ordering?.let { it < 0 }
                PolicyOperator.LESS_THAN_OR_EQUAL -> ordering?.let { it <= 0 }
                PolicyOperator.GREATER_THAN -> ordering?.let { it > 0 }
                PolicyOperator.GREATER_THAN_OR_EQUAL -> ordering?.let { it >= 0 }
                else -> null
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
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        val subject = facts.resolve(inSet.value, context, "$path.value", diagnostics)
        if (subject == null) {
            return PolicyTruthValue.INDETERMINATE
        }
        val memberValues = inSet.members.map { facts.resolve(it, context, "$path.members", diagnostics) }
        return when {
            memberValues.any { it == null } -> {
                PolicyTruthValue.INDETERMINATE
            }

            // Membership uses policy-semantic equality, so decimal members compare by value.
            memberValues.any { PolicyScalarSemantics.semanticallyEqual(subject, it!!, inSet.value.type) } -> {
                PolicyTruthValue.TRUE
            }

            else -> {
                PolicyTruthValue.FALSE
            }
        }
    }

    private fun evaluateIsPresent(
        isPresent: IsPresent<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue =
        when (facts.resolveObservation(isPresent.fact.id, context, path, diagnostics)) {
            is ObservationResolution.Present -> PolicyTruthValue.TRUE
            is ObservationResolution.Absent -> PolicyTruthValue.FALSE
            is ObservationResolution.Unresolved -> PolicyTruthValue.INDETERMINATE
        }

    private companion object {
        /** Equality and inequality reuse the canonical policy-semantic equality (decimal value equality). */
        val EQUALITY: (Any, Any) -> Boolean = { left, right -> scalarEquals(left, right) }
    }
}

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
