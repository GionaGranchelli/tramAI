package dev.tramai.policy.evaluation

import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.internal.canonical.compareByUtf8
import dev.tramai.policy.internal.resource.PolicyResourceAccounting
import dev.tramai.policy.internal.resource.PolicyResourceLimitException
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.validation.ValidatedPolicy

/**
 * The concrete [PolicyEvaluator] for PAC-2D.
 *
 * It evaluates one [ValidatedPolicy] against one exact [EvaluationTarget] and its
 * schema/target-bound [TrustedFactSnapshot]. Evaluation is deterministic and total: before any rule
 * is evaluated the deterministic evaluation-cost and snapshot-size protections run, then applicable
 * rules (those at the target boundary) are evaluated in canonical rule-ID order. A rule whose
 * condition cannot be decided yields [PolicyTruthValue.INDETERMINATE]; the whole evaluation then
 * returns [PolicyEvaluationResult.Indeterminate] with content-safe diagnostics and no partial
 * constraints. Matched rules contribute resolved constraints; an empty resolved set is neutral,
 * never a grant.
 *
 * The evaluator never evaluates a policy that was not produced by successful validation, and it
 * refuses target, scope, boundary or schema mismatches as [PolicyEvaluationResult.Failed]. Fact
 * resolution lives in [PolicyFactResolver]; condition evaluation lives in [PolicyConditionEvaluator];
 * constraint resolution lives in [PolicyConstraintResolver]. Diagnostics are attributed directly to
 * the rule under evaluation and to the exact structural expression path; unrelated rules are never
 * searched for attribution.
 */
public class TrustedPolicyEvaluator : PolicyEvaluator {
    override fun evaluate(
        policy: ValidatedPolicy,
        target: EvaluationTarget,
        snapshot: TrustedFactSnapshot,
    ): PolicyEvaluationResult {
        // Canonical rule-ID order makes evaluation, matched-rule ordering and constraint ordering
        // deterministic and independent of declaration order. Only rules at the target boundary apply.
        val applicableRules =
            policy.definition.rules
                .sortedWith(compareByUtf8 { it.id.value })
                .filter { it.boundary == target.boundary }
        // Agreement checks and the deterministic evaluation-cost / snapshot-size protections run
        // before any rule is evaluated.
        val failure =
            preflightFailure(policy, target, snapshot)
                ?: resourceFailure(applicableRules, policy.schema, snapshot)
        if (failure != null) {
            return PolicyEvaluationResult.Failed(failure)
        }

        val context =
            EvaluationContext(
                policy.definition,
                policy.schema,
                snapshot,
                target.boundary,
                policy.schema.facts.associateBy { it.id },
            )
        val facts = PolicyFactResolver()
        val conditions = PolicyConditionEvaluator(facts)
        val constraintResolver = PolicyConstraintResolver(facts, conditions)

        val diagnostics = ArrayList<EvaluationDiagnostic>()
        val matchedRuleIds = ArrayList<RuleId>()
        val constraints = ArrayList<ResolvedPolicyConstraint>()
        var anyIndeterminate = false
        for (rule in applicableRules) {
            // Attribute diagnostics directly to the rule under evaluation; never search unrelated
            // rules for attribution.
            context.currentRule = rule
            val outcome = conditions.evaluate(rule.condition, context, "rules[${rule.id.value}].condition", diagnostics)
            if (outcome == PolicyTruthValue.INDETERMINATE) {
                anyIndeterminate = true
            }
            if (outcome == PolicyTruthValue.TRUE) {
                matchedRuleIds += rule.id
                constraintResolver.resolve(rule.constraints, context, constraints, diagnostics)
            }
        }

        // Evaluation success is decided by the rule outcomes and the diagnostic set together: an
        // indeterminate rule outcome or any recorded diagnostic yields Indeterminate with no partial
        // constraints. Success is never inferred from an empty diagnostic collection alone.
        return if (anyIndeterminate || diagnostics.isNotEmpty()) {
            PolicyEvaluationResult.Indeterminate(diagnostics.sortedWith(DIAGNOSTIC_ORDER))
        } else {
            PolicyEvaluationResult.Resolved(canonicalConstraints(constraints), canonicalRuleIds(matchedRuleIds))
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

    /** The deterministic evaluation-cost and snapshot-size protections; null when within limits. */
    private fun resourceFailure(
        applicableRules: List<PolicyRule>,
        schema: PolicySchema,
        snapshot: TrustedFactSnapshot,
    ): EvaluationFailureCode? =
        try {
            PolicyResourceAccounting.preflightEvaluationCost(applicableRules, schema)
            PolicyResourceAccounting.validateSnapshotSize(snapshot, schema)
            null
        } catch (_: PolicyResourceLimitException) {
            EvaluationFailureCode.EVALUATION_LIMIT
        }

    /** Canonical constraint ordering: resolved constraints are sorted with the shared canonical ordering authority. */
    private fun canonicalConstraints(constraints: List<ResolvedPolicyConstraint>): List<ResolvedPolicyConstraint> =
        ResolvedConstraintOrdering.sort(constraints)

    /** Canonical rule ordering: matched rule IDs are sorted into a deterministic order. */
    private fun canonicalRuleIds(ruleIds: List<RuleId>): List<RuleId> = ruleIds.sortedWith(compareByUtf8 { it.value })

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

/**
 * Shared evaluation context: the definition, trusted schema, snapshot, boundary and fact descriptors.
 * [currentRule] is the rule whose condition is being evaluated; diagnostics are attributed to it.
 */
internal class EvaluationContext(
    val definition: PolicyDefinition,
    val schema: PolicySchema,
    val snapshot: TrustedFactSnapshot,
    val boundary: BoundaryId,
    val factDescriptors: Map<FactId, PolicyFactDescriptor<*>>,
) {
    val enumDescriptors: Map<dev.tramai.policy.identity.EnumTypeId, dev.tramai.policy.schema.EnumDescriptor> =
        schema.enums.associateBy { it.id }

    var currentRule: PolicyRule? = null

    /** Attributes a diagnostic to the rule under evaluation, never to an unrelated rule. */
    fun ruleIdFor(): RuleId? = currentRule?.id
}
