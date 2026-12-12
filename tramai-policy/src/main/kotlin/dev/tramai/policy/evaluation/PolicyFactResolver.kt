package dev.tramai.policy.evaluation

import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.PolicyFactDescriptor

/** The outcome of resolving one fact reference against the trusted snapshot. */
internal sealed interface ObservationResolution {
    class Present(
        val value: Any,
    ) : ObservationResolution

    data object Absent : ObservationResolution

    data object Unresolved : ObservationResolution
}

/**
 * Resolves fact references against the trusted snapshot with explicit provenance, freshness and
 * timestamp checks. Every unresolved dependency records a content-safe diagnostic and yields
 * [ObservationResolution.Unresolved], so the caller can never mistake an unresolved fact for a
 * value.
 */
internal class PolicyFactResolver {
    /** Resolves a scalar operand, or null when the operand is undecidable (a diagnostic was recorded). */
    fun resolve(
        expression: PolicyExpression<*>,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): Any? =
        when (expression) {
            is Literal<*> -> {
                expression.value
            }

            is FactRef<*> -> {
                when (val resolution = resolveObservation(expression.id, context, diagnostics)) {
                    is ObservationResolution.Present -> resolution.value
                    else -> null
                }
            }

            else -> {
                null
            }
        }

    fun resolveObservation(
        factId: FactId,
        context: EvaluationContext,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): ObservationResolution {
        val descriptor = context.factDescriptors[factId]
        val observation = context.snapshot.entries[factId]
        return when {
            // Validation already rejected unknown facts; treat as undecidable defensively.
            descriptor == null -> {
                unresolved(diagnostics, context, factId, FactResolutionCode.INVALID_FACT_VALUE)
            }

            observation == null -> {
                unresolved(
                    diagnostics,
                    context,
                    factId,
                    if (descriptor.optional) {
                        FactResolutionCode.OPTIONAL_VALUE_ABSENT
                    } else {
                        FactResolutionCode.MISSING_REQUIRED_FACT
                    },
                )
            }

            !provenanceAuthorized(factId, descriptor, observation, context) -> {
                unresolved(diagnostics, context, factId, FactResolutionCode.UNAUTHORIZED_PROVENANCE)
            }

            !freshnessSatisfied(descriptor, observation, context) -> {
                unresolved(diagnostics, context, factId, FactResolutionCode.STALE_FACT)
            }

            observation is FactObservation.Absent && !descriptor.optional -> {
                unresolved(diagnostics, context, factId, FactResolutionCode.INVALID_FACT_VALUE)
            }

            observation is FactObservation.Absent -> {
                ObservationResolution.Absent
            }

            observation is FactObservation.Present &&
                (
                    observation.factValue.type != descriptor.type ||
                        !observation.factValue.type.accepts(observation.factValue.value)
                ) -> {
                unresolved(diagnostics, context, factId, FactResolutionCode.INVALID_FACT_VALUE)
            }

            observation is FactObservation.Present -> {
                ObservationResolution.Present(observation.factValue.value)
            }

            else -> {
                ObservationResolution.Unresolved
            }
        }
    }

    private fun provenanceAuthorized(
        factId: FactId,
        descriptor: PolicyFactDescriptor<*>,
        observation: FactObservation,
        context: EvaluationContext,
    ): Boolean = context.snapshot.isSourceAuthenticated(factId) && observation.source in descriptor.acceptedSources

    private fun unresolved(
        diagnostics: ArrayList<EvaluationDiagnostic>,
        context: EvaluationContext,
        factId: FactId,
        code: FactResolutionCode,
    ): ObservationResolution {
        val ruleId: RuleId? = context.ruleIdFor(factId)
        diagnostics += EvaluationDiagnostic(code, ruleId ?: RuleId("policy"), factId.value)
        return ObservationResolution.Unresolved
    }

    private fun freshnessSatisfied(
        descriptor: PolicyFactDescriptor<*>,
        observation: FactObservation,
        context: EvaluationContext,
    ): Boolean =
        when (val freshness = descriptor.freshness) {
            FreshnessRequirement.None -> {
                true
            }

            is FreshnessRequirement.MaximumAge -> {
                // Fresh while evaluation time has not passed the observation's expiry instant.
                !context.snapshot.evaluationTime.isAfter(observation.observedAt.plus(freshness.maxAge))
            }
        }
}
