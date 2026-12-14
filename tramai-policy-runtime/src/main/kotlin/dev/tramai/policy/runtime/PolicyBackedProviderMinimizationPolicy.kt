package dev.tramai.policy.runtime

import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.ResolvedDeny
import dev.tramai.policy.evaluation.ResolvedObligation
import dev.tramai.policy.evaluation.ResolvedPolicyConstraint
import dev.tramai.policy.evaluation.ResolvedRequireMinimization
import dev.tramai.policy.evaluation.TrustedPolicyEvaluator
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.validation.PolicyValidationResult
import dev.tramai.policy.validation.TrustedSchemaPolicyValidator
import dev.tramai.security.governance.MinimizationObligation
import dev.tramai.security.governance.MinimizationRequirement
import dev.tramai.security.governance.ObligationMinimizer
import dev.tramai.security.governance.ProviderDeployment
import dev.tramai.security.governance.ProviderMinimizationPolicy
import java.time.Clock

/**
 * The concrete additive [ProviderMinimizationPolicy] wrapper for the experimental PAC-4
 * provider-input runtime integration.
 *
 * This adapter contributes restrictions only. It never grants authority, never replaces the
 * existing minimization policy, never calls a provider and never transforms request content.
 * The existing release authority, projector and transport gate remain the final authorities.
 *
 * The adapter is bound at construction time to exactly one:
 * - policy scope ([PolicyScopeRef]),
 * - provider-input boundary ([ProviderInputRuntimeSchema.boundary]),
 * - trusted schema identity ([ProviderInputRuntimeSchema.identity]),
 * - immutable policy revision and digest (via [ValidatedPolicy]).
 *
 * Every call to [resolve] performs the following algorithm:
 *
 * 1. Invoke the base minimization policy exactly once. If it returns [MissingOrDenied], return
 *    that immediately; PAC is never evaluated after an existing denial.
 * 2. Capture the current trusted time from the configured [Clock] exactly once.
 * 3. Build the schema/target-bound trusted fact snapshot from the supplied authoritative runtime
 *    arguments only.
 * 4. Evaluate the bound validated policy with the existing [TrustedPolicyEvaluator].
 * 5. Compose the result per the exhaustive composition table (see [compose]).
 * 6. Return only the existing [MinimizationRequirement]; the existing enforcement path decides.
 *
 * Any unexpected ordinary failure fails closed as [MissingOrDenied]. Cancellation and interruption
 * are never swallowed. No exception message, raw fact, policy literal or resolved parameter
 * content is ever exposed through a diagnostic channel.
 */
class PolicyBackedProviderMinimizationPolicy(
    private val base: ProviderMinimizationPolicy,
    definition: PolicyDefinition,
    scope: PolicyScopeRef,
    minimizers: Map<MinimizationObligation, ObligationMinimizer>,
    private val clock: Clock,
) : ProviderMinimizationPolicy {
    private val target: EvaluationTarget = EvaluationTarget(scope, ProviderInputRuntimeSchema.boundary)

    // Defensive immutable snapshot of the caller's minimizer registry: subsequent mutation of the
    // caller's original map can never change the captured binding. The trusted capability view is
    // derived from this captured registry, so capability support can never disagree with what the
    // configuration the host installed can actually fulfil.
    private val capturedMinimizers: Map<MinimizationObligation, ObligationMinimizer> =
        java.util.Collections.unmodifiableMap(minimizers.toMap())

    private val validatedPolicy: dev.tramai.policy.validation.ValidatedPolicy

    private val capabilityView = ProviderInputCapabilityViewFactory.fromMinimizers(capturedMinimizers)

    /**
     * The defensive immutable minimizer registry captured at construction. The supported
     * installation path ([installProviderInputPolicy]) installs exactly this registry into the
     * existing routing configuration, so the capability view and the projector registry cannot
     * diverge.
     */
    val minimizerRegistry: Map<MinimizationObligation, ObligationMinimizer>
        get() = capturedMinimizers

    private val evaluator = TrustedPolicyEvaluator()

    init {
        // Reject a policy whose scope differs from the explicitly configured scope before any
        // validation or evaluation can occur.
        require(definition.scope == scope) {
            "PolicyBackedProviderMinimizationPolicy: policy scope does not match the configured scope"
        }
        // Reject a policy whose schema identity differs from the fixed adapter-owned schema.
        require(definition.schemaIdentity == ProviderInputRuntimeSchema.identity) {
            "PolicyBackedProviderMinimizationPolicy: policy schema identity does not match the adapter schema"
        }
        val result =
            TrustedSchemaPolicyValidator().validate(
                definition,
                { identity ->
                    if (identity == ProviderInputRuntimeSchema.identity) ProviderInputRuntimeSchema.schema else null
                },
                capabilityView,
            )
        validatedPolicy =
            when (result) {
                is PolicyValidationResult.Valid -> {
                    result.policy
                }

                is PolicyValidationResult.Invalid -> {
                    throw PolicyBindingException(
                        "PolicyBackedProviderMinimizationPolicy: policy validation failed with " +
                            "${result.diagnostics.size} diagnostic(s)",
                    )
                }
            }
    }

    /** The immutable validated policy digest bound to this adapter instance. */
    val policyDigest: dev.tramai.policy.identity.ArtifactDigest
        get() = validatedPolicy.policyDigest

    /** The exact schema identity bound to this adapter instance. */
    val schemaIdentity: dev.tramai.policy.identity.PolicySchemaIdentity
        get() = ProviderInputRuntimeSchema.identity

    @Suppress("ReturnCount")
    override fun resolve(
        classification: DataClassification,
        deployment: ProviderDeployment,
    ): MinimizationRequirement {
        // Step 1: preserve existing authority. Invoke the base policy exactly once; an existing
        // denial short-circuits and PAC is never evaluated after it.
        val baseResult =
            try {
                base.resolve(classification, deployment)
            } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
                throw cancelled
            } catch (interrupted: InterruptedException) {
                // Interruption is never swallowed: preserve the interrupt flag and propagate.
                Thread.currentThread().interrupt()
                throw interrupted
            } catch (_: Exception) {
                return MinimizationRequirement.MissingOrDenied
            }
        if (baseResult === MinimizationRequirement.MissingOrDenied) {
            return MinimizationRequirement.MissingOrDenied
        }

        // Steps 2-4: build snapshot, evaluate, compose. Any ordinary failure fails closed.
        return try {
            val snapshot =
                ProviderInputRuntimeFactSnapshotFactory.create(
                    classification = classification,
                    deployment = deployment,
                    target = target,
                    clock = clock,
                )
            val evaluation = evaluator.evaluate(validatedPolicy, target, snapshot)
            compose(baseResult, evaluation)
        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
            throw cancelled
        } catch (interrupted: InterruptedException) {
            // Interruption is never swallowed: preserve the interrupt flag and propagate.
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (_: Exception) {
            MinimizationRequirement.MissingOrDenied
        }
    }

    /**
     * The exhaustive composition table. [base] is the existing minimization requirement;
     * [evaluation] is the PAC result. The final [Required] set is never empty.
     */
    private fun compose(
        base: MinimizationRequirement,
        evaluation: PolicyEvaluationResult,
    ): MinimizationRequirement =
        when (evaluation) {
            is PolicyEvaluationResult.Failed -> MinimizationRequirement.MissingOrDenied
            is PolicyEvaluationResult.Indeterminate -> MinimizationRequirement.MissingOrDenied
            is PolicyEvaluationResult.Resolved -> composeResolved(base, evaluation.constraints)
        }

    @Suppress("ReturnCount")
    private fun composeResolved(
        base: MinimizationRequirement,
        constraints: List<ResolvedPolicyConstraint>,
    ): MinimizationRequirement {
        if (constraints.isEmpty()) {
            // Empty PAC result is neutral, never a grant. Preserve the existing requirement.
            return base
        }
        val mapped = mapConstraints(constraints)
        // An unsupported obligation or capability fails closed; it is never partially applied.
        if (mapped.unsupported) {
            return MinimizationRequirement.MissingOrDenied
        }
        // Denial dominates everything, including any other matched constraints.
        if (mapped.denySeen) {
            return MinimizationRequirement.MissingOrDenied
        }
        return unionWithBase(base, mapped.obligations)
    }

    /** The mapped result of one resolved constraint set: denial flag, obligations, unsupported flag. */
    private class MappedConstraints(
        val denySeen: Boolean,
        val obligations: Set<MinimizationObligation>,
        val unsupported: Boolean,
    )

    /** Maps every resolved constraint through the closed catalogue, failing closed on any unsupported entry. */
    @Suppress("NestedBlockDepth")
    private fun mapConstraints(constraints: List<ResolvedPolicyConstraint>): MappedConstraints {
        var denySeen = false
        val obligations = linkedSetOf<MinimizationObligation>()
        var unsupported = false
        for (constraint in constraints) {
            when (constraint) {
                is ResolvedDeny -> {
                    denySeen = true
                }

                is ResolvedRequireMinimization -> {
                    for (obligation in constraint.obligations) {
                        val runtime = mapObligation(obligation)
                        if (runtime == null) {
                            unsupported = true
                        } else {
                            obligations += runtime
                        }
                    }
                }
            }
        }
        return MappedConstraints(denySeen, obligations.toSet(), unsupported)
    }

    /** Unions the mapped PAC obligations with the existing requirement; the final set is never empty. */
    private fun unionWithBase(
        base: MinimizationRequirement,
        obligations: Set<MinimizationObligation>,
    ): MinimizationRequirement =
        when (base) {
            is MinimizationRequirement.RawPermitted -> {
                if (obligations.isEmpty()) {
                    MinimizationRequirement.RawPermitted
                } else {
                    MinimizationRequirement.Required(obligations)
                }
            }

            is MinimizationRequirement.Required -> {
                val union = base.obligations.toMutableSet()
                union += obligations
                // The final Required set must never be empty; base is nonempty by contract.
                MinimizationRequirement.Required(union)
            }

            is MinimizationRequirement.MissingOrDenied -> {
                MinimizationRequirement.MissingOrDenied
            }
        }

    /**
     * Defensive runtime mapping of a resolved PAC obligation to the existing runtime obligation.
     * Returns null when the obligation, capability or parameter map is unsupported, so the caller
     * can fail closed.
     */
    @Suppress("ReturnCount")
    private fun mapObligation(obligation: ResolvedObligation): MinimizationObligation? {
        val entry = ProviderInputRuntimeMapping.catalogueEntry(obligation.id) ?: return null
        if (obligation.capability != entry.capability) return null
        if (obligation.parameters.isNotEmpty()) return null
        return entry.obligation
    }
}

/**
 * Thrown when an explicit policy binding is invalid. This follows the repository's established
 * safe construction-failure convention: invalid explicit activation must not silently fall back
 * to the base policy.
 */
class PolicyBindingException(
    message: String,
) : IllegalArgumentException(message)
