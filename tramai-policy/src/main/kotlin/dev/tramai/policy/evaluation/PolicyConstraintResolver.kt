package dev.tramai.policy.evaluation

import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.internal.canonical.compareByUtf8
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.PolicyType

/**
 * Resolves the constraints of matched rules into their resolved forms. Deny resolves directly; a
 * minimization requirement resolves each obligation's declarative arguments in canonical parameter
 * order. An obligation is never silently discarded: a literal argument always resolves, a
 * fact-reference argument the trusted snapshot cannot decide records a diagnostic through the fact
 * resolver, and a compound Boolean argument is evaluated through the condition evaluator. Any
 * undecidable argument records a diagnostic, which makes the whole evaluation indeterminate rather
 * than dropping the mandatory obligation.
 */
internal class PolicyConstraintResolver(
    private val facts: PolicyFactResolver,
    private val conditions: PolicyConditionEvaluator,
) {
    fun resolve(
        constraints: List<PolicyConstraint>,
        context: EvaluationContext,
        out: ArrayList<ResolvedPolicyConstraint>,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ) {
        for (constraint in constraints) {
            when (constraint) {
                Deny -> {
                    out += ResolvedDeny
                }

                is RequireMinimization -> {
                    // Resolve every obligation argument first; an undecidable argument records a
                    // diagnostic and suppresses emission so a mandatory obligation is never silently
                    // dropped into a resolved constraint. Resolved obligations are emitted in
                    // canonical order — UTF-8 identifier order with the full typed canonical order
                    // key as a tie-breaker — via the single ResolvedConstraintOrdering authority, so
                    // evaluation output is declaration-order independent and equal-identifier
                    // obligations are deterministically ordered by their full canonical form.
                    val resolved =
                        ResolvedConstraintOrdering.sortObligations(
                            constraint.obligations.map {
                                resolveObligation(it, context, "obligations[${it.id.value}]", diagnostics)
                            },
                        )
                    if (diagnostics.isEmpty()) {
                        out += ResolvedRequireMinimization(resolved)
                    }
                }
            }
        }
    }

    /**
     * Resolves one obligation, preserving its arguments in canonical UTF-8 parameter order — the
     * same canonical ordering authority used by obligations and constraint signatures — so the
     * resolved parameter map is declaration-order independent. Every argument is resolved; an
     * undecidable argument records a diagnostic (attributed to the active rule) and resolves to
     * null, so the caller suppresses emission and the mandatory obligation is never silently
     * dropped into a resolved constraint.
     */
    private fun resolveObligation(
        obligation: ObligationSpec,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): ResolvedObligation {
        val parameters = ArrayList<Pair<ParameterId, ResolvedPolicyValue>>()
        for ((parameterId, argument) in obligation.arguments.toSortedMap(compareByUtf8 { it.value })) {
            val type = inferType(argument)
            val argumentPath = "$path.${parameterId.value}"
            val value = resolveArgument(argument, context, argumentPath, diagnostics)
            if (value != null && type != null) {
                parameters += (parameterId to ResolvedPolicyValue(type, value))
            }
        }
        return ResolvedObligation(obligation.id, obligation.capability, parameters.toMap())
    }

    /**
     * Resolves one obligation argument. A literal always resolves. A fact reference resolves through
     * the fact resolver, which records a diagnostic when the fact is undecidable. A compound Boolean
     * argument is evaluated through the condition evaluator (strong Kleene); an indeterminate outcome
     * leaves the argument unresolved and the condition evaluator has already recorded a diagnostic.
     */
    private fun resolveArgument(
        argument: PolicyExpression<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): Any? =
        when (argument) {
            is Literal<*> -> {
                argument.value
            }

            is FactRef<*> -> {
                facts.resolve(argument, context, path, diagnostics)
            }

            // Compound Boolean argument: evaluate it under strong Kleene so it is never silently
            // dropped; an indeterminate outcome leaves the argument unresolved.
            else -> {
                when (conditions.evaluate(argument, context, path, diagnostics)) {
                    PolicyTruthValue.TRUE -> true
                    PolicyTruthValue.FALSE -> false
                    PolicyTruthValue.INDETERMINATE -> null
                }
            }
        }

    private fun inferType(expression: PolicyExpression<*>): PolicyType<*>? =
        when (expression) {
            is Literal<*> -> expression.type

            is FactRef<*> -> expression.type

            // Every compound Boolean expression (NOT/AND/OR/comparison/IsPresent) has Boolean type, so
            // a compound obligation argument resolves to a complete typed Boolean parameter.
            else -> dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN
        }
}
