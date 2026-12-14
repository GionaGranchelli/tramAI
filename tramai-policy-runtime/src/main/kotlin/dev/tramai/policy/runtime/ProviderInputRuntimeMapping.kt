package dev.tramai.policy.runtime

import dev.tramai.core.policy.DataClassification
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.security.ProviderTrustZone
import dev.tramai.security.governance.MinimizationObligation

/**
 * The closed, adapter-owned mapping from the existing runtime vocabulary to the fixed
 * provider-input schema vocabulary.
 *
 * Every mapping here is explicit and exhaustive. Nothing is inferred from deployment names,
 * provider brands, URLs or geographic assumptions: the trust zone is always exactly the one
 * configured on the selected deployment.
 */
object ProviderInputRuntimeMapping {
    /** Exhaustive mapping of the runtime classification enum to the schema enum value. */
    fun classificationEnumValue(classification: DataClassification): PolicyEnumValue =
        PolicyEnumValue(
            ProviderInputRuntimeSchema.classificationEnumTypeId,
            when (classification) {
                DataClassification.PUBLIC -> ProviderInputRuntimeSchema.enumClassificationPublic
                DataClassification.INTERNAL -> ProviderInputRuntimeSchema.enumClassificationInternal
                DataClassification.CONFIDENTIAL -> ProviderInputRuntimeSchema.enumClassificationConfidential
                DataClassification.RESTRICTED -> ProviderInputRuntimeSchema.enumClassificationRestricted
            },
        )

    /** Exhaustive mapping of the runtime trust-zone enum to the schema enum value. */
    fun trustZoneEnumValue(zone: ProviderTrustZone): PolicyEnumValue =
        PolicyEnumValue(
            ProviderInputRuntimeSchema.trustZoneEnumTypeId,
            when (zone) {
                ProviderTrustZone.LOCAL -> ProviderInputRuntimeSchema.enumTrustZoneLocal
                ProviderTrustZone.EU_CLOUD -> ProviderInputRuntimeSchema.enumTrustZoneEuCloud
                ProviderTrustZone.GLOBAL_CLOUD -> ProviderInputRuntimeSchema.enumTrustZoneGlobalCloud
            },
        )

    /**
     * The closed obligation catalogue: policy obligation identifier -> capability identifier ->
     * existing runtime obligation. All three descriptors have zero parameters and support only the
     * provider-input-release boundary. This is the only place these identifiers are defined.
     */
    private val obligationCatalogue: Map<ObligationId, ObligationCatalogueEntry> =
        mapOf(
            ProviderInputRuntimeSchema.obligationRedactPii to
                ObligationCatalogueEntry(
                    obligation = MinimizationObligation.REDACT_PII,
                    capability = ProviderInputRuntimeSchema.capabilityRedactPii,
                ),
            ProviderInputRuntimeSchema.obligationRedactSecrets to
                ObligationCatalogueEntry(
                    obligation = MinimizationObligation.REDACT_SECRETS,
                    capability = ProviderInputRuntimeSchema.capabilityRedactSecrets,
                ),
            ProviderInputRuntimeSchema.obligationMinimizeToPolicy to
                ObligationCatalogueEntry(
                    obligation = MinimizationObligation.MINIMIZE_TO_POLICY,
                    capability = ProviderInputRuntimeSchema.capabilityMinimizeToPolicy,
                ),
        )

    /** One entry of the closed obligation catalogue. */
    data class ObligationCatalogueEntry(
        val obligation: MinimizationObligation,
        val capability: dev.tramai.policy.identity.CapabilityRef,
    )

    /** The catalogue entry for a policy obligation identifier, or null when unknown. */
    fun catalogueEntry(obligationId: ObligationId): ObligationCatalogueEntry? = obligationCatalogue[obligationId]

    /** All known obligation identifiers, in catalogue declaration order. */
    val knownObligationIds: List<ObligationId> = obligationCatalogue.keys.toList()

    /** The provider-input-release boundary every supported obligation is restricted to. */
    val supportedBoundary: BoundaryId = ProviderInputRuntimeSchema.boundary
}
