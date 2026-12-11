package dev.tramai.policy.evaluation

import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.internal.collections.immutableList
import dev.tramai.policy.internal.collections.immutableMap
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.validation.ValidatedPolicy
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

enum class PolicyTruthValue {
    TRUE,
    FALSE,
    INDETERMINATE,
}

enum class FactResolutionCode {
    OPTIONAL_VALUE_ABSENT,
    MISSING_FACT,
    MISSING_REQUIRED_FACT,
    INVALID_FACT_VALUE,
    UNAUTHORIZED_PROVENANCE,
    STALE_FACT,
    INVALID_FACT_TIMESTAMP,
}

enum class EvaluationFailureCode {
    TARGET_MISMATCH,
    SCOPE_MISMATCH,
    UNKNOWN_BOUNDARY,
    SNAPSHOT_SCHEMA_MISMATCH,
    EVALUATION_LIMIT,
    INVALID_VALIDATED_POLICY,
}

data class EvaluationDiagnostic(
    val code: FactResolutionCode,
    val ruleId: RuleId,
    val factPath: String,
)

/** Exact immutable scalar resolved from a trusted fact or policy literal. */
class ResolvedPolicyValue(
    val type: PolicyType<*>,
    val value: Any,
) {
    init {
        require(type.accepts(value)) { "Resolved value does not match policy type" }
        require(isImmutableScalar(value)) { "Resolved values must be immutable policy scalars" }
    }

    private fun isImmutableScalar(candidate: Any): Boolean =
        candidate is Boolean || candidate.javaClass == String::class.java ||
            candidate.javaClass == BigInteger::class.java || candidate.javaClass == BigDecimal::class.java ||
            candidate is Instant || candidate is Duration || candidate is PolicyEnumValue
}

sealed interface ResolvedPolicyConstraint

data object ResolvedDeny : ResolvedPolicyConstraint

class ResolvedObligation(
    val id: ObligationId,
    val capability: CapabilityRef,
    parameters: Map<ParameterId, ResolvedPolicyValue>,
) {
    val parameters: Map<ParameterId, ResolvedPolicyValue> =
        immutableMap(
            parameters,
            ParameterId::class.java,
            ResolvedPolicyValue::class.java,
            "ResolvedObligation.parameters",
        )
}

class ResolvedRequireMinimization(
    obligations: Collection<ResolvedObligation>,
) : ResolvedPolicyConstraint {
    val obligations: List<ResolvedObligation> =
        immutableList(obligations, ResolvedObligation::class.java, "ResolvedRequireMinimization.obligations")
}

/** All three result variants are complete outcomes; indeterminate and failed variants carry no partial constraints. */
sealed interface PolicyEvaluationResult {
    class Resolved(
        constraints: Collection<ResolvedPolicyConstraint>,
        matchedRuleIds: Collection<RuleId>,
    ) : PolicyEvaluationResult {
        val constraints: List<ResolvedPolicyConstraint> =
            immutableList(
                constraints,
                ResolvedPolicyConstraint::class.java,
                "PolicyEvaluationResult.Resolved.constraints",
            )
        val matchedRuleIds: List<RuleId> =
            immutableList(matchedRuleIds, RuleId::class.java, "PolicyEvaluationResult.Resolved.matchedRuleIds")
    }

    class Indeterminate(
        diagnostics: Collection<EvaluationDiagnostic>,
    ) : PolicyEvaluationResult {
        val diagnostics: List<EvaluationDiagnostic> =
            immutableList(
                diagnostics,
                EvaluationDiagnostic::class.java,
                "PolicyEvaluationResult.Indeterminate.diagnostics",
            )

        init {
            require(this.diagnostics.isNotEmpty()) { "Indeterminate evaluation requires at least one diagnostic" }
        }
    }

    data class Failed(
        val code: EvaluationFailureCode,
    ) : PolicyEvaluationResult
}

/** Evaluates one validated policy against one exact target and its schema/target-bound trusted snapshot. */
fun interface PolicyEvaluator {
    fun evaluate(
        policy: ValidatedPolicy,
        target: EvaluationTarget,
        snapshot: TrustedFactSnapshot,
    ): PolicyEvaluationResult
}
