package dev.tramai.policy.runtime

import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.security.ProviderTrustZone
import dev.tramai.security.governance.ProviderDeployment
import java.time.Clock
import java.time.Instant

/**
 * Builds the schema/target-bound trusted fact snapshot for one adapter resolution.
 *
 * The snapshot facts are derived exclusively from the authoritative runtime arguments the
 * existing minimization SPI receives (the effective [DataClassification] and the selected
 * [ProviderDeployment]) plus one trusted time reading. The authentication assertion passed to
 * [TrustedFactSnapshot.fromAuthenticatedHost] applies only to observations this adapter itself
 * derived from those trusted arguments; there is no entry point accepting arbitrary caller or
 * request observation maps, so no request metadata can fabricate a trusted fact.
 *
 * Freshness is [dev.tramai.policy.schema.FreshnessRequirement.None]: these values are supplied
 * directly by the current trusted enforcement call. This does not prove the host's provider
 * registry is up to date; registry lifecycle and deployment-configuration freshness remain
 * responsibilities of the existing runtime.
 */
internal object ProviderInputRuntimeFactSnapshotFactory {
    fun create(
        classification: DataClassification,
        deployment: ProviderDeployment,
        target: EvaluationTarget,
        clock: Clock,
    ): TrustedFactSnapshot {
        val observedAt: Instant = clock.instant()
        val entries =
            mapOf(
                FactId(ProviderInputRuntimeSchema.factClassification.value) to
                    present(
                        PolicyFactValue(
                            ProviderInputRuntimeSchema.schema.content
                                .facts
                                .first { it.id == ProviderInputRuntimeSchema.factClassification }
                                .type,
                            ProviderInputRuntimeMapping.classificationEnumValue(classification),
                        ),
                        observedAt,
                    ),
                FactId(ProviderInputRuntimeSchema.factDeploymentId.value) to
                    present(
                        PolicyFactValue(
                            dev.tramai.policy.schema.StringPolicyType.STRING,
                            deployment.deploymentId,
                        ),
                        observedAt,
                    ),
                FactId(ProviderInputRuntimeSchema.factTrustZoneName.value) to
                    present(
                        PolicyFactValue(
                            dev.tramai.policy.schema.StringPolicyType.STRING,
                            deployment.trustZone.name.value,
                        ),
                        observedAt,
                    ),
                FactId(ProviderInputRuntimeSchema.factTrustZoneCategory.value) to
                    present(
                        PolicyFactValue(
                            ProviderInputRuntimeSchema.schema.content
                                .facts
                                .first { it.id == ProviderInputRuntimeSchema.factTrustZoneCategory }
                                .type,
                            ProviderInputRuntimeMapping.trustZoneEnumValue(deployment.trustZone.category),
                        ),
                        observedAt,
                    ),
            )
        return TrustedFactSnapshot.fromAuthenticatedHost(
            ProviderInputRuntimeSchema.identity,
            target,
            observedAt,
            entries,
        ) { _, _ -> true }
    }

    private fun present(
        value: PolicyFactValue,
        observedAt: Instant,
    ): FactObservation = FactObservation.Present(value, ProviderInputRuntimeSchema.factSource, observedAt)
}
