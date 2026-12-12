package dev.tramai.policy.evaluation

import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.PolicyType

/**
 * Resolves the constraints of matched rules into their resolved forms. Deny resolves directly; a
 * minimization requirement resolves each obligation's declarative arguments. An obligation argument
 * that cannot be decided against the trusted snapshot records a diagnostic (through the fact
 * resolver) and drops the obligation, so an unresolved dependency can never masquerade as a
 * resolved constraint.
 */
internal class PolicyConstraintResolver(
    private val facts: PolicyFactResolver,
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
                    val obligations = constraint.obligations.mapNotNull { resolveObligation(it, context, diagnostics) }
                    out += ResolvedRequireMinimization(obligations)
                }
            }
        }
    }

    private fun resolveObligation(
        obligation: ObligationSpec,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): ResolvedObligation? {
        val parameters = ArrayList<Pair<ParameterId, ResolvedPolicyValue>>()
        var complete = true
        for ((parameterId, argument) in obligation.arguments) {
            // resolve records a diagnostic itself when a fact-ref argument is undecidable.
            val value = facts.resolve(argument, context, diagnostics)
            val type = inferType(argument)
            if (value == null || type == null) {
                complete = false
                break
            }
            parameters += (parameterId to ResolvedPolicyValue(type, value))
        }
        return if (complete) {
            ResolvedObligation(obligation.id, obligation.capability, parameters.toMap())
        } else {
            null
        }
    }

    private fun inferType(expression: PolicyExpression<*>): PolicyType<*>? =
        when (expression) {
            is Literal<*> -> expression.type
            is FactRef<*> -> expression.type
            else -> null
        }
}
