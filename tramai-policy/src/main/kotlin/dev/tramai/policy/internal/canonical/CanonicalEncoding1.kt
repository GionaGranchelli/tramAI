package dev.tramai.policy.internal.canonical

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.InSet
import dev.tramai.policy.expression.IsPresent
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.Not
import dev.tramai.policy.expression.NotEqual
import dev.tramai.policy.expression.Or
import dev.tramai.policy.expression.OrderedComparison
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.internal.canonical.PolicyCanonicalization.constraintOrderKey
import dev.tramai.policy.internal.canonical.PolicyCanonicalization.policyDigest
import dev.tramai.policy.internal.canonical.PolicyCanonicalization.scalarValue
import dev.tramai.policy.internal.canonical.PolicyCanonicalization.schemaDigest
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

internal fun schemaValue(
    schema: PolicySchema,
    includeDigest: Boolean,
): CanonicalJsonValue.Object {
    val fields =
        listOf(
            "schemaId" to canonicalText(schema.identity.id.value),
            "schemaRevision" to canonicalText(schema.identity.revision.value),
            "supportedBoundaries" to canonicalArray(sortedStrings(schema.supportedBoundaries.map { it.value })),
            "scalarBounds" to scalarBoundsValue(schema.scalarBounds),
            "facts" to canonicalArray(schema.facts.sortedWith(compareByUtf8 { it.id.value }).map(::factValue)),
            "enums" to
                canonicalArray(
                    schema.enums.sortedWith(compareByUtf8 { it.id.value }).map { enum ->
                        canonicalObject(
                            "id" to canonicalText(enum.id.value),
                            "values" to canonicalArray(sortedStrings(enum.valueIds.map { it.value })),
                        )
                    },
                ),
            "obligations" to
                canonicalArray(
                    schema.obligations.sortedWith(compareByUtf8 { it.id.value }).map(::obligationDescriptorValue),
                ),
        )
    return CanonicalJsonValue.Object(
        if (includeDigest) fields + ("contentDigest" to canonicalText(schemaDigest(schema).value)) else fields,
    )
}

internal fun policyValue(
    definition: PolicyDefinition,
    includeDigest: Boolean,
): CanonicalJsonValue.Object {
    val fields =
        listOf(
            "policyId" to canonicalText(definition.id.value),
            "revision" to canonicalText(definition.revision.value),
            "scope" to
                canonicalObject(
                    "namespace" to canonicalText(definition.scope.namespace.value),
                    "id" to canonicalText(definition.scope.id.value),
                ),
            "schemaIdentity" to schemaIdentityValue(definition.schemaIdentity),
            "rules" to canonicalArray(definition.rules.sortedWith(compareByUtf8 { it.id.value }).map(::ruleValue)),
        )
    return CanonicalJsonValue.Object(
        if (includeDigest) fields + ("contentDigest" to canonicalText(policyDigest(definition).value)) else fields,
    )
}

internal fun schemaIdentityValue(identity: PolicySchemaIdentity): CanonicalJsonValue =
    canonicalObject(
        "id" to canonicalText(identity.id.value),
        "revision" to canonicalText(identity.revision.value),
        "contentDigest" to canonicalText(identity.contentDigest.value),
    )

internal fun scalarBoundsValue(bounds: PolicyScalarBounds): CanonicalJsonValue =
    canonicalObject(
        "maxStringUtf8Bytes" to canonicalInteger(bounds.maxStringUtf8Bytes.toLong()),
        "maxIntegerBits" to canonicalInteger(bounds.maxIntegerBits.toLong()),
        "maxDecimalPrecision" to canonicalInteger(bounds.maxDecimalPrecision.toLong()),
        "maxRawDecimalAbsScale" to canonicalInteger(bounds.maxRawDecimalAbsScale.toLong()),
        "maxCanonicalDecimalAbsScale" to canonicalInteger(bounds.maxCanonicalDecimalAbsScale.toLong()),
    )

internal fun factValue(fact: PolicyFactDescriptor<*>): CanonicalJsonValue =
    canonicalObject(
        "id" to canonicalText(fact.id.value),
        "type" to typeValue(fact.type),
        "acceptedSources" to canonicalArray(sortedStrings(fact.acceptedSources.map { it.value })),
        "optional" to canonicalBoolean(fact.optional),
        "freshness" to
            when (val freshness = fact.freshness) {
                dev.tramai.policy.schema.FreshnessRequirement.None -> {
                    canonicalObject("kind" to canonicalText("NONE"))
                }

                is dev.tramai.policy.schema.FreshnessRequirement.MaximumAge -> {
                    canonicalObject(
                        "kind" to canonicalText("MAXIMUM_AGE"),
                        "seconds" to canonicalInteger(freshness.maxAge.seconds),
                        "nanoseconds" to canonicalInteger(freshness.maxAge.nano.toLong()),
                    )
                }
            },
        "supportedBoundaries" to canonicalArray(sortedStrings(fact.supportedBoundaries.map { it.value })),
        "legalOperators" to canonicalArray(sortedStrings(fact.legalOperators.map { it.name })),
        "scalarBounds" to scalarBoundsValue(fact.scalarBounds),
    )

internal fun obligationDescriptorValue(obligation: ObligationDescriptor): CanonicalJsonValue =
    canonicalObject(
        "id" to canonicalText(obligation.id.value),
        "capabilityId" to canonicalText(obligation.capability.id.value),
        "supportedBoundaries" to canonicalArray(sortedStrings(obligation.supportedBoundaries.map { it.value })),
        "parameters" to
            canonicalArray(
                obligation.parameters.sortedWith(compareByUtf8 { it.id.value }).map { parameter ->
                    canonicalObject(
                        "id" to canonicalText(parameter.id.value),
                        "type" to typeValue(parameter.type),
                        "required" to canonicalBoolean(parameter.required),
                    )
                },
            ),
    )

internal fun ruleValue(rule: PolicyRule): CanonicalJsonValue =
    canonicalObject(
        "id" to canonicalText(rule.id.value),
        "boundary" to canonicalText(rule.boundary.value),
        "condition" to expressionValue(rule.condition),
        "constraints" to canonicalArray(rule.constraints.sortedBy(::constraintOrderKey).map(::constraintValue)),
    )
