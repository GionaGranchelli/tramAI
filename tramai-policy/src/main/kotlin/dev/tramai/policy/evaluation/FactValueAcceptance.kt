package dev.tramai.policy.evaluation

import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor

/**
 * Scalar-value acceptance checks for trusted fact observations. A present fact value is accepted only
 * when it respects the fact descriptor's declared scalar bounds and, for an enum value, is a member
 * declared by the trusted schema; a wrong-type, oversized or undeclared enum value is never silently
 * accepted.
 */
internal object FactValueAcceptance {
    /**
     * True when a present fact value respects the fact descriptor's declared scalar bounds and, for an
     * enum value, is a member declared by the trusted schema.
     */
    fun accepted(
        descriptor: PolicyFactDescriptor<*>,
        value: PolicyFactValue,
        context: EvaluationContext,
    ): Boolean {
        if (value.type is EnumPolicyType && !isDeclaredEnumValue(value, context)) {
            return false
        }
        return try {
            PolicyCanonicalization.scalarValue(value.value, value.type, descriptor.scalarBounds)
            true
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    /** True when an enum fact value is a member declared by the trusted schema's enum descriptor. */
    private fun isDeclaredEnumValue(
        value: PolicyFactValue,
        context: EvaluationContext,
    ): Boolean {
        val enumValue = value.value as? PolicyEnumValue
        val enumType = value.type as? EnumPolicyType
        val enumDescriptor = enumType?.let { context.enumDescriptors[it.enumTypeId] }
        return enumValue != null && enumDescriptor != null && enumValue.valueId in enumDescriptor.valueIds
    }
}
