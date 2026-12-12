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

internal fun instantValue(value: Instant): CanonicalJsonValue =
    canonicalObject(
        "epochSeconds" to canonicalInteger(value.epochSecond),
        "nanoseconds" to canonicalInteger(value.nano.toLong()),
    )

internal fun durationValue(value: Duration): CanonicalJsonValue =
    canonicalObject(
        "seconds" to canonicalInteger(value.seconds),
        "nanoseconds" to canonicalInteger(value.nano.toLong()),
    )

internal fun sortedStrings(values: Collection<String>): List<CanonicalJsonValue> {
    val sorted = values.sortedWith(::compareUtf8)
    return sorted.map(::canonicalText)
}

internal fun sortCanonicalValues(values: List<CanonicalJsonValue>): List<CanonicalJsonValue> =
    values.map { canonicalOrderKey(it) to it }.sortedBy { it.first }.map { it.second }

internal fun <T> compareByUtf8(selector: (T) -> String): Comparator<T> =
    Comparator { left, right ->
        compareUtf8(selector(left), selector(right))
    }
