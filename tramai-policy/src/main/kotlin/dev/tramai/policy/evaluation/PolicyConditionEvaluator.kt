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
import dev.tramai.policy.schema.PolicyOperator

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
            is Equal<*> -> compare(expression.left, expression.right, context, path, diagnostics)
            is NotEqual<*> -> negate(compare(expression.left, expression.right, context, path, diagnostics))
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
            is ObservationResolution.Present -> {
                truthOf(resolution.value)
            }

            // A direct Boolean value read of an explicitly-absent optional fact is an unresolved
            // dependency, not a silent false: record OPTIONAL_VALUE_ABSENT so the condition is
            // indeterminate with an attributable diagnostic. IsPresent reads the absence directly and
            // is unaffected. An omitted optional fact already records MISSING_FACT in the resolver.
            is ObservationResolution.Absent -> {
                diagnostics +=
                    EvaluationDiagnostic(
                        FactResolutionCode.OPTIONAL_VALUE_ABSENT,
                        requireNotNull(context.ruleIdFor()) { "diagnostic raised outside rule evaluation" },
                        path,
                    )
                PolicyTruthValue.INDETERMINATE
            }

            is ObservationResolution.Unresolved -> {
                PolicyTruthValue.INDETERMINATE
            }
        }

    private fun evaluateAnd(
        and: And,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        // Left-to-right short-circuiting under strong Kleene: operands are evaluated in stored order
        // into a local diagnostic accumulator; a FALSE operand decides the conjunction FALSE
        // immediately and the remaining operands are not visited, so their diagnostics are never
        // collected and the accumulated diagnostics are discarded. INDETERMINATE does not decide, so
        // evaluation continues; when no operand decides, the accumulated diagnostics are retained and
        // the conjunction is indeterminate, otherwise it is true.
        val accumulated = ArrayList<EvaluationDiagnostic>()
        var sawIndeterminate = false
        and.expressions.forEachIndexed { index, operand ->
            when (evaluate(operand, context, "$path.expressions[$index]", accumulated)) {
                PolicyTruthValue.FALSE -> {
                    return PolicyTruthValue.FALSE
                }

                PolicyTruthValue.INDETERMINATE -> {
                    sawIndeterminate = true
                }

                PolicyTruthValue.TRUE -> {}
            }
        }
        diagnostics += accumulated
        return if (sawIndeterminate) PolicyTruthValue.INDETERMINATE else PolicyTruthValue.TRUE
    }

    private fun evaluateOr(
        or: Or,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        // Left-to-right short-circuiting under strong Kleene: a TRUE operand decides the disjunction
        // TRUE immediately and the remaining operands are not visited, so the accumulated diagnostics
        // are discarded. INDETERMINATE does not decide, so evaluation continues; when no operand
        // decides, the accumulated diagnostics are retained and the disjunction is indeterminate,
        // otherwise it is false.
        val accumulated = ArrayList<EvaluationDiagnostic>()
        var sawIndeterminate = false
        or.expressions.forEachIndexed { index, operand ->
            when (evaluate(operand, context, "$path.expressions[$index]", accumulated)) {
                PolicyTruthValue.TRUE -> {
                    return PolicyTruthValue.TRUE
                }

                PolicyTruthValue.INDETERMINATE -> {
                    sawIndeterminate = true
                }

                PolicyTruthValue.FALSE -> {}
            }
        }
        diagnostics += accumulated
        return if (sawIndeterminate) PolicyTruthValue.INDETERMINATE else PolicyTruthValue.FALSE
    }

    private fun negate(value: PolicyTruthValue): PolicyTruthValue =
        when (value) {
            PolicyTruthValue.TRUE -> PolicyTruthValue.FALSE
            PolicyTruthValue.FALSE -> PolicyTruthValue.TRUE
            PolicyTruthValue.INDETERMINATE -> PolicyTruthValue.INDETERMINATE
        }

    private fun compare(
        left: PolicyExpression<*>,
        right: PolicyExpression<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        val leftValue = resolveOperand(left, context, "$path.left", diagnostics)
        val rightValue = if (leftValue != null) resolveOperand(right, context, "$path.right", diagnostics) else null
        return if (leftValue == null || rightValue == null) {
            PolicyTruthValue.INDETERMINATE
        } else if (scalarEquals(leftValue, rightValue)) {
            PolicyTruthValue.TRUE
        } else {
            PolicyTruthValue.FALSE
        }
    }

    /**
     * Resolves one comparison operand to a scalar value. A literal or fact reference resolves through
     * the fact resolver; a compound Boolean operand (NOT/AND/OR/comparison) is evaluated under strong
     * Kleene and its boolean outcome becomes the operand value, so a compound operand is never
     * silently treated as undecidable.
     */
    private fun resolveOperand(
        expression: PolicyExpression<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): Any? =
        when (expression) {
            is Literal<*>, is FactRef<*> -> {
                facts.resolve(expression, context, path, diagnostics)
            }

            else -> {
                when (evaluate(expression, context, path, diagnostics)) {
                    PolicyTruthValue.TRUE -> true
                    PolicyTruthValue.FALSE -> false
                    PolicyTruthValue.INDETERMINATE -> null
                }
            }
        }

    private fun compareOrdered(
        comparison: OrderedComparison<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        val leftValue = facts.resolve(comparison.left, context, "$path.left", diagnostics)
        val rightValue =
            if (leftValue != null) {
                facts.resolve(comparison.right, context, "$path.right", diagnostics)
            } else {
                null
            }
        val ordering =
            if (leftValue == null || rightValue == null) {
                null
            } else {
                PolicyScalarOrdering.compareTo(leftValue, rightValue)
            }
        val match = ordering?.let { matchesOrdering(comparison.operator, it) }
        return when (match) {
            true -> PolicyTruthValue.TRUE
            false -> PolicyTruthValue.FALSE
            null -> PolicyTruthValue.INDETERMINATE
        }
    }

    private fun evaluateInSet(
        inSet: InSet<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): PolicyTruthValue {
        // The subject may be a compound Boolean expression; resolveOperand evaluates it under strong
        // Kleene so a compound subject is never silently treated as undecidable.
        val subject = resolveOperand(inSet.value, context, "$path.value", diagnostics)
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
}
