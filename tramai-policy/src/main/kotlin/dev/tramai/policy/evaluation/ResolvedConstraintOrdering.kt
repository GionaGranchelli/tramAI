package dev.tramai.policy.evaluation

import dev.tramai.policy.internal.canonical.CanonicalJsonValue
import dev.tramai.policy.internal.canonical.CanonicalOrderKey
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.internal.canonical.canonicalArray
import dev.tramai.policy.internal.canonical.canonicalObject
import dev.tramai.policy.internal.canonical.canonicalOrderKey
import dev.tramai.policy.internal.canonical.canonicalText
import dev.tramai.policy.internal.canonical.compareByUtf8
import dev.tramai.policy.internal.canonical.compareUtf8
import dev.tramai.policy.internal.canonical.sortCanonicalValues
import dev.tramai.policy.internal.canonical.typeValue

/**
 * Canonical ordering for resolved constraints, built from the same typed canonicalization the
 * artifact encoder uses. The order key is the canonical JSON bytes of the constraint's typed
 * canonical form (obligation id, capability id, and the parameter map in canonical UTF-8 parameter
 * order with each typed value canonicalized), compared with [CanonicalOrderKey]. This is the single
 * canonical ordering authority: it is identical to the canonical artifact ordering, handles
 * semantically equivalent decimal representations and Unicode identifiers, and is collision-free by
 * construction because the key is derived from canonical JSON bytes rather than a delimiter scheme.
 */
internal object ResolvedConstraintOrdering {
    fun orderKey(constraint: ResolvedPolicyConstraint): CanonicalOrderKey = canonicalOrderKey(valueOf(constraint))

    fun sort(constraints: List<ResolvedPolicyConstraint>): List<ResolvedPolicyConstraint> =
        constraints.sortedWith(compareBy { orderKey(it) })

    /**
     * Canonical ordering for resolved obligations: sorted by UTF-8 obligation identifier, with the
     * full typed canonical order key (capability id and the canonicalized parameter map) as a
     * tie-breaker for obligations that share an identifier. This is the single obligation ordering
     * authority reused by the constraint resolver, so resolved obligations are declaration-order
     * independent and equal-identifier obligations are deterministically ordered by their full
     * canonical form.
     */
    fun sortObligations(obligations: List<ResolvedObligation>): List<ResolvedObligation> =
        obligations.sortedWith(
            Comparator { left, right ->
                val byId = compareUtf8(left.id.value, right.id.value)
                if (byId != 0) {
                    byId
                } else {
                    canonicalOrderKey(obligationValue(left)).compareTo(canonicalOrderKey(obligationValue(right)))
                }
            },
        )

    private fun valueOf(constraint: ResolvedPolicyConstraint): CanonicalJsonValue =
        when (constraint) {
            ResolvedDeny -> {
                canonicalObject("kind" to canonicalText("DENY"))
            }

            is ResolvedRequireMinimization -> {
                canonicalObject(
                    "kind" to canonicalText("REQUIRE_MINIMIZATION"),
                    "obligations" to
                        canonicalArray(sortCanonicalValues(constraint.obligations.map(::obligationValue))),
                )
            }
        }

    private fun obligationValue(obligation: ResolvedObligation): CanonicalJsonValue =
        canonicalObject(
            "id" to canonicalText(obligation.id.value),
            "capabilityId" to canonicalText(obligation.capability.id.value),
            "parameters" to
                canonicalArray(
                    obligation.parameters.entries
                        .sortedWith(compareByUtf8 { it.key.value })
                        .map { (id, value) ->
                            canonicalObject(
                                "parameterId" to canonicalText(id.value),
                                "type" to typeValue(value.type),
                                "value" to PolicyCanonicalization.scalarValue(value.value, value.type),
                            )
                        },
                ),
        )
}
