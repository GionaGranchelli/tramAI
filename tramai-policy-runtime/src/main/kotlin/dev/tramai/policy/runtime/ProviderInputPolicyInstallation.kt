package dev.tramai.policy.runtime

import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.security.ProviderRoutingConfiguration
import dev.tramai.security.governance.MinimizationObligation
import dev.tramai.security.governance.ObligationMinimizer
import dev.tramai.security.governance.ProviderMinimizationPolicy
import java.time.Clock

/**
 * The supported explicit host installation path for the experimental PAC-4 provider-input
 * integration.
 *
 * This function binds one immutable validated policy and its minimizer registry consistently
 * through the existing [ProviderRoutingConfiguration.withMinimization] path, and refuses
 * incomplete explicit configuration before anything is modified:
 *
 * 1. The governed topology must be explicitly enabled, with nonempty workload-zone and deployment
 *    configuration and explicit allowed-zone pairs. An installation on a default (ungoverned)
 *    configuration fails instead of silently enabling raw release.
 * 2. The minimizer registry is captured defensively; the adapter's trusted capability view is
 *    derived from the captured registry.
 * 3. The adapter is constructed (and therefore validated) against the captured registry. A policy
 *    that cannot bind fails before the configuration is touched.
 * 4. Only after successful construction does the function call the existing
 *    [ProviderRoutingConfiguration.withMinimization], supplying the bound adapter and the captured
 *    registry, and returns the configured routing object.
 *
 * Installation must occur after any required routing-configuration copies: `withMinimization`
 * mutates its receiver in place, and `copy` does not preserve the minimization policy or the
 * minimizers. The host must not subsequently replace the adapter or the projector configuration
 * inconsistently. Deliberate misuse of lower-level trusted APIs remains outside this guarantee, and
 * the adapter does not independently establish tenant isolation.
 */
@Suppress("LongParameterList")
public fun installProviderInputPolicy(
    routing: ProviderRoutingConfiguration,
    base: ProviderMinimizationPolicy,
    definition: PolicyDefinition,
    scope: PolicyScopeRef,
    minimizers: Map<MinimizationObligation, ObligationMinimizer>,
    clock: Clock,
): ProviderRoutingConfiguration {
    require(routing.enabled) {
        "installProviderInputPolicy: governed routing must be explicitly enabled"
    }
    require(routing.workloadZones.isNotEmpty()) {
        "installProviderInputPolicy: governed routing requires nonempty workload-zone configuration"
    }
    require(routing.providerDeployments.isNotEmpty()) {
        "installProviderInputPolicy: governed routing requires nonempty provider-deployment configuration"
    }
    require(routing.allowedZonePairs.isNotEmpty()) {
        "installProviderInputPolicy: governed routing requires explicit allowed-zone pairs"
    }
    // Constructing the adapter validates the policy against the captured registry; a binding that
    // cannot succeed throws before the configuration is modified.
    val adapter =
        PolicyBackedProviderMinimizationPolicy(base, definition, scope, minimizers, clock)
    return routing.withMinimization(
        minimizationPolicy = adapter,
        minimizers = adapter.minimizerRegistry,
    )
}
