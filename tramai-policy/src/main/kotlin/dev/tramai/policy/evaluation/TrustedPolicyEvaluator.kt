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
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.validation.ValidatedPolicy

/**
 * The concrete [PolicyEvaluator] for PAC-2D.
 *
 * It evaluates one [ValidatedPolicy] against one exact [EvaluationTarget] and its
 * schema/target-bound [TrustedFactSnapshot]. Evaluation is deterministic and total: every fact
 * reference resolves against the trusted snapshot with explicit provenance, freshness and timestamp
 * checks; a rule whose condition cannot be decided yields [PolicyTruthValue.INDETERMINATE] and the
 * whole evaluation returns [PolicyEvaluationResult.Indeterminate] with content-safe diagnostics.
 * Matched rules contribute resolved constraints; an empty resolved set is neutral, never a grant.
 *
 * The evaluator never evaluates a policy that was not produced by successful validation, and it
 * refuses target, scope, boundary or schema mismatches as [PolicyEvaluationResult.Failed]. Fact
 * resolution lives in [PolicyFactResolver]; condition and constraint evaluation live in
 * [PolicyConditionEvaluator].
 */
public class TrustedPolicyEvaluator : PolicyEvaluator {
    override fun evaluate(
        policy: ValidatedPolicy,
        target: EvaluationTarget,
        snapshot: TrustedFactSnapshot,
    ): PolicyEvaluationResult {
        val failure = preflightFailure(policy, target, snapshot)
        if (failure != null) {
            return PolicyEvaluationResult.Failed(failure)
        }

        val definition = policy.definition
        val context =
            EvaluationContext(
                definition,
                policy.schema,
                snapshot,
                target.boundary,
                policy.schema.facts.associateBy { it.id },
            )
        val facts = PolicyFactResolver()
        val conditions = PolicyConditionEvaluator(facts)
        val constraintResolver = PolicyConstraintResolver(facts)

        val diagnostics = ArrayList<EvaluationDiagnostic>()
        val matchedRuleIds = ArrayList<RuleId>()
        val constraints = ArrayList<ResolvedPolicyConstraint>()
        for (rule in definition.rules) {
            // Only rules at the target boundary apply; another boundary's rules and their facts are
            // never evaluated (EV15), so an unrelated rule cannot influence this target's result.
            if (rule.boundary != target.boundary) {
                continue
            }
            val outcome = conditions.evaluate(rule.condition, context, diagnostics)
            if (outcome == PolicyTruthValue.TRUE) {
                matchedRuleIds += rule.id
                constraintResolver.resolve(rule.constraints, context, constraints, diagnostics)
            }
        }

        return if (diagnostics.isNotEmpty()) {
            PolicyEvaluationResult.Indeterminate(diagnostics.sortedWith(DIAGNOSTIC_ORDER))
        } else {
            PolicyEvaluationResult.Resolved(constraints, matchedRuleIds)
        }
    }

    /** The target, scope, boundary and schema agreement checks; null when evaluation may proceed. */
    private fun preflightFailure(
        policy: ValidatedPolicy,
        target: EvaluationTarget,
        snapshot: TrustedFactSnapshot,
    ): EvaluationFailureCode? =
        when {
            snapshot.target != target -> EvaluationFailureCode.TARGET_MISMATCH
            policy.definition.scope != target.scope -> EvaluationFailureCode.SCOPE_MISMATCH
            snapshot.schemaIdentity != policy.schema.identity -> EvaluationFailureCode.SNAPSHOT_SCHEMA_MISMATCH
            target.boundary !in policy.schema.supportedBoundaries -> EvaluationFailureCode.UNKNOWN_BOUNDARY
            else -> null
        }

    private companion object {
        /** Deterministic diagnostic ordering. */
        val DIAGNOSTIC_ORDER: Comparator<EvaluationDiagnostic> =
            Comparator { left, right ->
                compareValuesBy(
                    left,
                    right,
                    { it.code.name },
                    { it.ruleId.value },
                    { it.factPath },
                )
            }
    }
}

/** Shared evaluation context: the definition, trusted schema, snapshot, boundary and fact descriptors. */
internal class EvaluationContext(
    val definition: PolicyDefinition,
    val schema: PolicySchema,
    val snapshot: TrustedFactSnapshot,
    val boundary: BoundaryId,
    val factDescriptors: Map<FactId, PolicyFactDescriptor<*>>,
) {
    fun ruleIdFor(factId: FactId): RuleId? = definition.rules.firstOrNull { mentionsFact(it.condition, factId) }?.id
}

/** True when [factId] occurs anywhere in [expression]. */
internal fun mentionsFact(
    expression: PolicyExpression<*>,
    factId: FactId,
): Boolean =
    when (expression) {
        is FactRef<*> -> expression.id == factId
        is Equal<*> -> mentionsFact(expression.left, factId) || mentionsFact(expression.right, factId)
        is NotEqual<*> -> mentionsFact(expression.left, factId) || mentionsFact(expression.right, factId)
        is OrderedComparison<*> -> mentionsFact(expression.left, factId) || mentionsFact(expression.right, factId)
        is InSet<*> -> mentionsFact(expression.value, factId)
        is And -> expression.expressions.any { mentionsFact(it, factId) }
        is Or -> expression.expressions.any { mentionsFact(it, factId) }
        is Not -> mentionsFact(expression.expression, factId)
        is IsPresent<*> -> expression.fact.id == factId
        is Literal<*> -> false
    }
