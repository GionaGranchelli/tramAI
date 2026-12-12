package dev.tramai.policy.internal.resource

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
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.facts.canonicalFactSnapshotBytes
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.internal.collections.strictUtf8Length
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import java.util.ArrayDeque

internal fun checkIdentifier(value: String) {
    val length =
        try {
            strictUtf8Length(value)
        } catch (_: IllegalArgumentException) {
            throw PolicyResourceLimitException(PolicyResourceLimitCode.IDENTIFIER_LENGTH)
        }
    if (length > PolicyResourceLimits.MAX_IDENTIFIER_UTF8_BYTES) {
        resourceLimit(PolicyResourceLimitCode.IDENTIFIER_LENGTH)
    }
}

internal fun validateDefinitionIdentifiers(definition: PolicyDefinition) {
    checkIdentifier(definition.id.value)
    checkIdentifier(definition.revision.value)
    checkIdentifier(definition.scope.namespace.value)
    checkIdentifier(definition.scope.id.value)
    checkIdentifier(definition.schemaIdentity.id.value)
    checkIdentifier(definition.schemaIdentity.revision.value)
    definition.rules.forEach { rule ->
        checkIdentifier(rule.id.value)
        checkIdentifier(rule.boundary.value)
    }
}

internal fun validateObligationIdentifiers(obligation: ObligationSpec) {
    checkIdentifier(obligation.id.value)
    checkIdentifier(obligation.capability.id.value)
    obligation.arguments.keys.forEach { checkIdentifier(it.value) }
}

internal fun validateExpressionIdentifiers(expression: PolicyExpression<*>) {
    when (expression) {
        is FactRef<*> -> {
            checkIdentifier(expression.id.value)
        }

        is Literal<*> -> {
            val type = expression.type
            if (type is EnumPolicyType) checkIdentifier(type.enumTypeId.value)
            val value = expression.value
            if (value is PolicyEnumValue) {
                checkIdentifier(value.enumTypeId.value)
                checkIdentifier(value.valueId.value)
            }
        }

        else -> {
            Unit
        }
    }
}

internal fun resourceLimit(code: PolicyResourceLimitCode): Nothing = throw PolicyResourceLimitException(code)
