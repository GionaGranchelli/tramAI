package dev.tramai.policy.runtime

import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.SchemaId
import dev.tramai.policy.identity.SchemaRevision
import dev.tramai.policy.schema.EnumDescriptor
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory

/**
 * Fixed, host-owned provider-input schema for the experimental PAC-4 runtime integration.
 *
 * Every identifier in this object is adapter-owned vocabulary for this integration, not an
 * existing runtime field name. The schema declares exactly four authoritative facts, two enum
 * types and three parameterless minimization obligations. It is constructed once through
 * [PolicySchemaFactory], so its content digest comes from the existing canonicalization
 * authority; no second schema-hashing mechanism exists.
 *
 * Facts are required (never optional), carry [FreshnessRequirement.None] because the values are
 * supplied directly by the current trusted enforcement call rather than retrieved from an
 * independently aged external source, and support only EQUAL / NOT_EQUAL / IN_SET. There is no
 * ordinal comparison semantics for classification or trust-zone enums.
 */
object ProviderInputRuntimeSchema {
    /** Schema identity components; the content digest is computed by the canonicalization authority. */
    val schemaId = SchemaId("tramai.provider-input")
    val schemaRevision = SchemaRevision("1")
    val boundary = BoundaryId("provider-input-release")
    val factSource = FactSourceId("tramai.provider-input.runtime")

    // Fact identifiers.
    val factClassification = FactId("input.classification")
    val factDeploymentId = FactId("provider.deployment-id")
    val factTrustZoneName = FactId("provider.trust-zone.name")
    val factTrustZoneCategory = FactId("provider.trust-zone.category")

    // Enum type and member identifiers.
    val classificationEnumTypeId = EnumTypeId("tramai.data-classification")
    val trustZoneEnumTypeId = EnumTypeId("tramai.provider-trust-zone")
    val enumClassificationPublic = EnumValueId("PUBLIC")
    val enumClassificationInternal = EnumValueId("INTERNAL")
    val enumClassificationConfidential = EnumValueId("CONFIDENTIAL")
    val enumClassificationRestricted = EnumValueId("RESTRICTED")
    val enumTrustZoneLocal = EnumValueId("LOCAL")
    val enumTrustZoneEuCloud = EnumValueId("EU_CLOUD")
    val enumTrustZoneGlobalCloud = EnumValueId("GLOBAL_CLOUD")

    // Obligation and capability identifiers (the closed PAC-4 catalogue).
    val obligationRedactPii = ObligationId("redact-pii")
    val obligationRedactSecrets = ObligationId("redact-secrets")
    val obligationMinimizeToPolicy = ObligationId("minimize-to-policy")
    val capabilityRedactPii = CapabilityRef(CapabilityId("tramai.minimization.redact-pii"))
    val capabilityRedactSecrets = CapabilityRef(CapabilityId("tramai.minimization.redact-secrets"))
    val capabilityMinimizeToPolicy = CapabilityRef(CapabilityId("tramai.minimization.minimize-to-policy"))

    private val supportedOperators =
        setOf(
            PolicyOperator.EQUAL,
            PolicyOperator.NOT_EQUAL,
            PolicyOperator.IN_SET,
        )

    private val factTrust =
        FactTrustRequirements(
            acceptedSources = setOf(factSource),
            optional = false,
            freshness = FreshnessRequirement.None,
        )

    /** The single immutable host schema bound to every adapter instance. */
    val schema: PolicySchema =
        PolicySchemaFactory.create(
            schemaId,
            schemaRevision,
            PolicySchemaContent(
                supportedBoundaries = setOf(boundary),
                facts =
                    listOf(
                        PolicyFactDescriptor(
                            factClassification,
                            EnumPolicyType(classificationEnumTypeId),
                            factTrust,
                            setOf(boundary),
                            supportedOperators,
                        ),
                        PolicyFactDescriptor(
                            factDeploymentId,
                            StringPolicyType.STRING,
                            factTrust,
                            setOf(boundary),
                            supportedOperators,
                        ),
                        PolicyFactDescriptor(
                            factTrustZoneName,
                            StringPolicyType.STRING,
                            factTrust,
                            setOf(boundary),
                            supportedOperators,
                        ),
                        PolicyFactDescriptor(
                            factTrustZoneCategory,
                            EnumPolicyType(trustZoneEnumTypeId),
                            factTrust,
                            setOf(boundary),
                            supportedOperators,
                        ),
                    ),
                enums =
                    listOf(
                        EnumDescriptor(
                            classificationEnumTypeId,
                            listOf(
                                enumClassificationPublic,
                                enumClassificationInternal,
                                enumClassificationConfidential,
                                enumClassificationRestricted,
                            ),
                        ),
                        EnumDescriptor(
                            trustZoneEnumTypeId,
                            listOf(enumTrustZoneLocal, enumTrustZoneEuCloud, enumTrustZoneGlobalCloud),
                        ),
                    ),
                obligations =
                    listOf(
                        ObligationDescriptor(
                            obligationRedactPii,
                            capabilityRedactPii,
                            setOf(boundary),
                            emptyList(),
                        ),
                        ObligationDescriptor(
                            obligationRedactSecrets,
                            capabilityRedactSecrets,
                            setOf(boundary),
                            emptyList(),
                        ),
                        ObligationDescriptor(
                            obligationMinimizeToPolicy,
                            capabilityMinimizeToPolicy,
                            setOf(boundary),
                            emptyList(),
                        ),
                    ),
            ),
        )

    /** The exact schema identity every policy must declare to bind to this adapter. */
    val identity = schema.identity
}
