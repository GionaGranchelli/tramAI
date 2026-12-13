package dev.tramai.policy.evaluation

import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import java.time.DateTimeException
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
     * Resolves one fact reference to its observation outcome, recording a diagnostic when the fact is
     * undecidable. [path] is the exact structural expression path of the fact reference. Validation
     * already rejected unknown facts; a null descriptor is undecidable. An omitted optional fact is
     * authoritative absence; an omitted required fact is a failure. Trust, timestamp and freshness
     * guards run before the observation is interpreted.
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
            descriptor == null -> {
                unresolved(diagnostics, context, path, FactResolutionCode.INVALID_FACT_VALUE)
            }

            observation == null -> {
                omittedFactResolution(descriptor, diagnostics, context, path)
            }

            else -> {
                val guardFailure = guardFailureCode(factId, descriptor, observation, context)
                if (guardFailure == null) {
                    interpretObservation(descriptor, observation, context, path, diagnostics)
                } else {
                    unresolved(diagnostics, context, path, guardFailure)
                }
            }
        }
    }

    /**
     * The resolution for an omitted fact. An omitted optional fact is an unresolved dependency
     * (MISSING_FACT), distinct from an authenticated explicit absence; an omitted required fact is
     * MISSING_REQUIRED_FACT.
     */
    private fun omittedFactResolution(
        descriptor: PolicyFactDescriptor<*>,
        diagnostics: ArrayList<EvaluationDiagnostic>,
        context: EvaluationContext,
        path: String,
    ): ObservationResolution =
        if (descriptor.optional) {
            unresolved(diagnostics, context, path, FactResolutionCode.MISSING_FACT)
        } else {
            unresolved(diagnostics, context, path, FactResolutionCode.MISSING_REQUIRED_FACT)
        }

    /** The trust, timestamp or freshness guard failure for one observation, or null when all pass. */
    private fun guardFailureCode(
        factId: FactId,
        descriptor: PolicyFactDescriptor<*>,
        observation: FactObservation,
        context: EvaluationContext,
    ): FactResolutionCode? =
        when {
            !provenanceAuthorized(factId, descriptor, observation, context) -> {
                FactResolutionCode.UNAUTHORIZED_PROVENANCE
            }

            isFutureDated(observation, context) -> {
                FactResolutionCode.INVALID_FACT_TIMESTAMP
            }

            !freshnessSatisfied(descriptor, observation, context) -> {
                FactResolutionCode.STALE_FACT
            }

            else -> {
                null
            }
        }

    /**
     * Interprets a guard-passing observation into its resolution outcome. A present fact value that is
     * wrong-typed, out of bounds or an undeclared enum member records a diagnostic and resolves to
     * Unresolved, so it is never silently accepted as a successful value.
     */
    private fun interpretObservation(
        descriptor: PolicyFactDescriptor<*>,
        observation: FactObservation,
        context: EvaluationContext,
        path: String,
        diagnostics: ArrayList<EvaluationDiagnostic>,
    ): ObservationResolution =
        when (observation) {
            is FactObservation.Absent -> {
                // An authenticated explicit absence of a required fact cannot resolve to a value:
                // MISSING_REQUIRED_FACT. An explicit absence of an optional fact is authoritative
                // absence (Absent), which IsPresent reads as false.
                if (descriptor.optional) {
                    ObservationResolution.Absent
                } else {
                    unresolved(diagnostics, context, path, FactResolutionCode.MISSING_REQUIRED_FACT)
                }
            }

            is FactObservation.Present -> {
                val value = observation.factValue
                if (value.type != descriptor.type ||
                    !value.type.accepts(value.value) ||
                    !FactValueAcceptance.accepted(descriptor, value, context)
                ) {
                    unresolved(diagnostics, context, path, FactResolutionCode.INVALID_FACT_VALUE)
                } else {
                    ObservationResolution.Present(value.value)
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
        path: String,
        code: FactResolutionCode,
    ): ObservationResolution {
        diagnostics +=
            EvaluationDiagnostic(
                code,
                // The evaluator always sets the active rule before evaluating a condition, so a
                // diagnostic always attributes to a concrete rule; the invariant is asserted.
                requireNotNull(context.ruleIdFor()) { "diagnostic raised outside rule evaluation" },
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
                // observedAt.plus(maxAge) can overflow near Instant.MAX/MIN, so the expiry is computed
                // with an overflow guard: an overflowing expiry means the observation is fresh for any
                // representable evaluation time.
                val expiry =
                    try {
                        observation.observedAt.plus(freshness.maxAge)
                    } catch (_: DateTimeException) {
                        return true
                    }
                !context.snapshot.evaluationTime.isAfter(expiry)
            }
        }
}
