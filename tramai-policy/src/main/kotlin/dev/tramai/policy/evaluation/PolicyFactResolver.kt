package dev.tramai.policy.evaluation

import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.PolicyFactDescriptor
import java.time.Instant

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
 * timestamp checks. Every unresolved dependency records a content-safe diagnostic attributed to the
 * active rule and the exact fact path, and yields [ObservationResolution.Unresolved], so the caller
 * can never mistake an unresolved fact for a value. An authoritative absence (`FactObservation.Absent`
 * for an optional fact) resolves to [ObservationResolution.Absent] and is distinct from omission.
 */
internal class PolicyFactResolver {
    /**
     * Resolves a scalar operand, or null when the operand is undecidable (a diagnostic was recorded).
     * The [path] is the structural expression path the diagnostic is attributed to.
     */
    fun resolve(
        expression: PolicyExpression<*>,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): Any? =
        when (expression) {
            is Literal<*> -> {
                expression.value
            }

            is FactRef<*> -> {
                val descriptor = context.factDescriptors[expression.id]
                when (val resolution = resolveObservation(expression.id, context, path, diagnostics)) {
                    is ObservationResolution.Present -> {
                        resolution.value
                    }

                    is ObservationResolution.Absent -> {
                        // A value reference to an absent fact (omitted or explicitly absent) cannot
                        // resolve to a value; record a diagnostic so the condition is indeterminate.
                        // IsPresent uses resolveObservation directly and is unaffected.
                        unresolved(
                            diagnostics,
                            context,
                            expression.id,
                            path,
                            if (descriptor?.optional == true) {
                                FactResolutionCode.OPTIONAL_VALUE_ABSENT
                            } else {
                                FactResolutionCode.MISSING_REQUIRED_FACT
                            },
                        )
                    }

                    is ObservationResolution.Unresolved -> {
                        null
                    }
                }
            }

            else -> {
                null
            }
        }

    /**
     * Resolves one fact reference to its observation outcome. [ruleId] attributes the diagnostic and
     * [path] is the exact structural expression path of the fact reference.
     */
    fun resolveObservation(
        factId: FactId,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): ObservationResolution {
        val descriptor = context.factDescriptors[factId]
        val observation = context.snapshot.entries[factId]
        return when {
            // Validation already rejected unknown facts; treat as undecidable defensively.
            descriptor == null -> {
                unresolved(diagnostics, context, factId, path, FactResolutionCode.INVALID_FACT_VALUE)
            }

            observation == null -> {
                // An omitted optional fact is authoritative absence, not an evaluation failure: it
                // resolves to Absent so IsPresent is false and value references stay indeterminate
                // only when the value is actually required. A required omission is a diagnostic.
                if (descriptor.optional) {
                    ObservationResolution.Absent
                } else {
                    unresolved(
                        diagnostics,
                        context,
                        factId,
                        path,
                        FactResolutionCode.MISSING_REQUIRED_FACT,
                    )
                }
            }

            !provenanceAuthorized(factId, descriptor, observation, context) -> {
                unresolved(diagnostics, context, factId, path, FactResolutionCode.UNAUTHORIZED_PROVENANCE)
            }

            isFutureDated(observation, context) -> {
                unresolved(diagnostics, context, factId, path, FactResolutionCode.INVALID_FACT_TIMESTAMP)
            }

            !freshnessSatisfied(descriptor, observation, context) -> {
                unresolved(diagnostics, context, factId, path, FactResolutionCode.STALE_FACT)
            }

            observation is FactObservation.Absent && !descriptor.optional -> {
                unresolved(diagnostics, context, factId, path, FactResolutionCode.INVALID_FACT_VALUE)
            }

            observation is FactObservation.Absent -> {
                ObservationResolution.Absent
            }

            observation is FactObservation.Present &&
                (
                    observation.factValue.type != descriptor.type ||
                        !observation.factValue.type.accepts(observation.factValue.value)
                ) -> {
                unresolved(diagnostics, context, factId, path, FactResolutionCode.INVALID_FACT_VALUE)
            }

            observation is FactObservation.Present -> {
                ObservationResolution.Present(observation.factValue.value)
            }

            else -> {
                ObservationResolution.Unresolved
            }
        }
    }

    /** A future-dated observation is rejected safely, without instant arithmetic overflow. */
    private fun isFutureDated(
        observation: FactObservation,
        context: EvaluationContext,
    ): Boolean = observation.observedAt.isAfter(context.snapshot.evaluationTime)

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
        path: String,
        code: FactResolutionCode,
    ): ObservationResolution {
        diagnostics +=
            EvaluationDiagnostic(
                code,
                // The evaluator always sets the active rule before evaluating a condition, so a
                // diagnostic always attributes to a concrete rule; the invariant is asserted.
                requireNotNull(context.ruleIdFor(factId)) { "diagnostic raised outside rule evaluation" },
                path,
            )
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
                // observedAt.plus(maxAge) is total on Instant (never overflows), so extreme
                // timestamps are handled safely and deterministically.
                val expiry = observation.observedAt.plus(freshness.maxAge)
                !context.snapshot.evaluationTime.isAfter(expiry)
            }
        }
}
