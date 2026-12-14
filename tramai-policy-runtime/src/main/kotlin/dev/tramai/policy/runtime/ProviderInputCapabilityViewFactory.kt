package dev.tramai.policy.runtime

import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.security.governance.MinimizationObligation
import dev.tramai.security.governance.ObligationMinimizer

/**
 * Derives the trusted capability-support view from the actual configured minimizer registry.
 *
 * The view is built from the same minimizer map the host wires into the existing projector, so
 * capability support can never disagree with what the projection path can actually fulfil. A
 * separately fabricated registry is not accepted. An obligation whose minimizer handler is not
 * registered in the configured map is not supported for this binding, and any policy declaring
 * it fails validation.
 */
internal object ProviderInputCapabilityViewFactory {
    fun fromMinimizers(minimizers: Map<MinimizationObligation, ObligationMinimizer>): TrustedCapabilityView =
        TrustedCapabilityView { capability, boundary ->
            if (boundary != ProviderInputRuntimeSchema.boundary) {
                return@TrustedCapabilityView false
            }
            val entry =
                ProviderInputRuntimeMapping.knownObligationIds
                    .mapNotNull { obligationId -> ProviderInputRuntimeMapping.catalogueEntry(obligationId) }
                    .firstOrNull { it.capability == capability }
                    ?: return@TrustedCapabilityView false
            minimizers.containsKey(entry.obligation)
        }
}

/** Re-exported alias so the factory signature reads naturally against the policy contract. */
typealias TrustedCapabilityView = dev.tramai.policy.validation.TrustedCapabilityView
