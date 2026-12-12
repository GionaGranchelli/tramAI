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

internal enum class PolicyResourceLimitCode {
    ARTIFACT_BYTES,
    RULE_COUNT,
    EXPRESSION_DEPTH,
    EXPRESSION_OCCURRENCES,
    MEMBERSHIP_CARDINALITY,
    EVALUATION_COST,
    COST_OVERFLOW,
    IDENTIFIER_LENGTH,
    SCALAR_VALUE,
    SNAPSHOT_ENTRIES,
    SNAPSHOT_BYTES,
}

internal class PolicyResourceLimitException(
    val limitCode: PolicyResourceLimitCode,
) : IllegalArgumentException("Policy resource limit exceeded: $limitCode")

private const val COMPARISON_COST_BLOCK_SIZE = 32L
private const val COMPARISON_COST_ROUNDING_OFFSET = COMPARISON_COST_BLOCK_SIZE - 1L

private data class Visit(
    val expression: PolicyExpression<*>,
    val depth: Int,
)

internal object PolicyResourceAccounting {
    fun validateDefinitionStructure(definition: PolicyDefinition) {
        validateDefinitionIdentifiers(definition)
        if (definition.rules.size > PolicyResourceLimits.MAX_RULES) {
            resourceLimit(PolicyResourceLimitCode.RULE_COUNT)
        }
        val nodes = collectExpressions(definition.rules)
        nodes.forEach(::validateExpressionIdentifiers)
        definition.rules.forEach { rule ->
            rule.constraints.forEach { constraint ->
                if (constraint is RequireMinimization) {
                    constraint.obligations.forEach(::validateObligationIdentifiers)
                }
            }
        }
        if (nodes.size > PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES) {
            resourceLimit(PolicyResourceLimitCode.EXPRESSION_OCCURRENCES)
        }
        try {
            PolicyCanonicalization.policyArtifactBytes(definition)
        } catch (_: IllegalArgumentException) {
            resourceLimit(PolicyResourceLimitCode.ARTIFACT_BYTES)
        }
    }

    fun validateSchemaStructure(schema: PolicySchema) {
        checkIdentifier(schema.identity.id.value)
        checkIdentifier(schema.identity.revision.value)
        schema.supportedBoundaries.forEach { checkIdentifier(it.value) }
        schema.facts.forEach { fact ->
            checkIdentifier(fact.id.value)
            fact.acceptedSources.forEach { checkIdentifier(it.value) }
            fact.supportedBoundaries.forEach { checkIdentifier(it.value) }
        }
        schema.enums.forEach { enum ->
            checkIdentifier(enum.id.value)
            enum.valueIds.forEach { checkIdentifier(it.value) }
        }
        schema.obligations.forEach { obligation ->
            checkIdentifier(obligation.id.value)
            checkIdentifier(obligation.capability.id.value)
            obligation.supportedBoundaries.forEach { checkIdentifier(it.value) }
            obligation.parameters.forEach { checkIdentifier(it.id.value) }
        }
        try {
            PolicyCanonicalization.schemaArtifactBytes(schema)
        } catch (_: IllegalArgumentException) {
            resourceLimit(PolicyResourceLimitCode.ARTIFACT_BYTES)
        }
    }

    fun validateSnapshotSize(
        snapshot: TrustedFactSnapshot,
        schema: PolicySchema,
    ) {
        if (snapshot.entries.size > PolicyResourceLimits.MAX_SNAPSHOT_ENTRIES) {
            resourceLimit(PolicyResourceLimitCode.SNAPSHOT_ENTRIES)
        }
        try {
            canonicalFactSnapshotBytes(snapshot, schema)
        } catch (_: IllegalArgumentException) {
            resourceLimit(PolicyResourceLimitCode.SNAPSHOT_BYTES)
        }
    }

    fun preflightEvaluationCost(
        applicableRules: List<PolicyRule>,
        schema: PolicySchema,
    ): Long {
        var cost = 0L
        var occurrences = 0
        val factScalarBounds = schema.facts.associate { it.id to it.scalarBounds }
        val stack = initialVisits(applicableRules)
        while (stack.isNotEmpty()) {
            val (expression, depth) = stack.removeLast()
            if (depth > PolicyResourceLimits.MAX_EXPRESSION_DEPTH) {
                resourceLimit(PolicyResourceLimitCode.EXPRESSION_DEPTH)
            }
            occurrences = checkedOccurrenceIncrement(occurrences)
            if (occurrences > PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES) {
                resourceLimit(PolicyResourceLimitCode.EXPRESSION_OCCURRENCES)
            }
            cost = checkedCostAdd(cost, 1L)
            cost = checkedCostAdd(cost, expressionCharge(expression, schema.scalarBounds, factScalarBounds))
            pushChildren(expression, depth, stack, preflight = true)
        }

        if (cost > PolicyResourceLimits.MAX_EVALUATION_COST) {
            resourceLimit(PolicyResourceLimitCode.EVALUATION_COST)
        }
        return cost
    }

    fun validateLiteralBounds(
        definition: PolicyDefinition,
        schema: PolicySchema,
    ) {
        val expressions = collectExpressions(definition.rules)
        expressions.forEach { expression ->
            if (expression is Literal<*>) {
                try {
                    PolicyCanonicalization.scalarValue(expression.value, expression.type, schema.scalarBounds)
                } catch (_: IllegalArgumentException) {
                    throw PolicyResourceLimitException(PolicyResourceLimitCode.SCALAR_VALUE)
                }
            }
        }
    }
}

private fun collectExpressions(rules: List<PolicyRule>): List<PolicyExpression<*>> {
    val result = ArrayList<PolicyExpression<*>>()
    val stack = initialVisits(rules)
    while (stack.isNotEmpty()) {
        val (expression, depth) = stack.removeLast()
        if (depth > PolicyResourceLimits.MAX_EXPRESSION_DEPTH) {
            throw PolicyResourceLimitException(PolicyResourceLimitCode.EXPRESSION_DEPTH)
        }
        result += expression
        if (result.size > PolicyResourceLimits.MAX_EXPANDED_EXPRESSION_OCCURRENCES) {
            throw PolicyResourceLimitException(PolicyResourceLimitCode.EXPRESSION_OCCURRENCES)
        }
        pushChildren(expression, depth, stack)
    }
    return result
}

private fun pushChildren(
    expression: PolicyExpression<*>,
    depth: Int,
    stack: ArrayDeque<Visit>,
    preflight: Boolean = false,
) {
    when (expression) {
        is Literal<*>, is FactRef<*> -> {
            Unit
        }

        is Equal<*> -> {
            stack.addLast(Visit(expression.right, depth + 1))
            stack.addLast(Visit(expression.left, depth + 1))
        }

        is NotEqual<*> -> {
            stack.addLast(Visit(expression.right, depth + 1))
            stack.addLast(Visit(expression.left, depth + 1))
        }

        is OrderedComparison<*> -> {
            stack.addLast(Visit(expression.right, depth + 1))
            stack.addLast(Visit(expression.left, depth + 1))
        }

        is InSet<*> -> {
            if (expression.members.size > PolicyResourceLimits.MAX_MEMBERSHIP_LITERALS) {
                throw PolicyResourceLimitException(PolicyResourceLimitCode.MEMBERSHIP_CARDINALITY)
            }
            pushOrdered(expression.members, depth, stack, preflight)
            stack.addLast(Visit(expression.value, depth + 1))
        }

        is And -> {
            pushOrdered(expression.expressions, depth, stack, preflight)
        }

        is Or -> {
            pushOrdered(expression.expressions, depth, stack, preflight)
        }

        is Not -> {
            stack.addLast(Visit(expression.expression, depth + 1))
        }

        is IsPresent<*> -> {
            stack.addLast(Visit(expression.fact, depth + 1))
        }
    }
}

private fun pushOrdered(
    expressions: List<PolicyExpression<*>>,
    depth: Int,
    stack: ArrayDeque<Visit>,
    preflight: Boolean,
) {
    val ordered = if (preflight) expressions else expressions.asReversed()
    ordered.forEach { stack.addLast(Visit(it, depth + 1)) }
}

private fun initialVisits(rules: List<PolicyRule>): ArrayDeque<Visit> {
    val stack = ArrayDeque<Visit>()
    rules.forEach { rule ->
        stack.addLast(Visit(rule.condition, 1))
        rule.constraints.filterIsInstance<RequireMinimization>().forEach { constraint ->
            constraint.obligations.forEach { obligation -> addObligationVisits(stack, obligation) }
        }
    }
    return stack
}

private fun addObligationVisits(
    stack: ArrayDeque<Visit>,
    obligation: ObligationSpec,
) {
    obligation.arguments.values.forEach { stack.addLast(Visit(it, 1)) }
}

private fun expressionCharge(
    expression: PolicyExpression<*>,
    bounds: PolicyScalarBounds,
    factBounds: Map<FactId, PolicyScalarBounds>,
): Long =
    when (expression) {
        is Equal<*> -> {
            comparisonCharge(expression.left, expression.right, bounds, factBounds)
        }

        is NotEqual<*> -> {
            comparisonCharge(expression.left, expression.right, bounds, factBounds)
        }

        is OrderedComparison<*> -> {
            comparisonCharge(expression.left, expression.right, bounds, factBounds)
        }

        is InSet<*> -> {
            expression.members.fold(0L) { total, member ->
                checkedCostAdd(total, comparisonCharge(expression.value, member, bounds, factBounds))
            }
        }

        else -> {
            0L
        }
    }

private fun comparisonCharge(
    left: PolicyExpression<*>,
    right: PolicyExpression<*>,
    schemaBounds: PolicyScalarBounds,
    factBounds: Map<FactId, PolicyScalarBounds>,
): Long {
    val work = maxOf(workBound(left, schemaBounds, factBounds), workBound(right, schemaBounds, factBounds))
    return (work + COMPARISON_COST_ROUNDING_OFFSET) / COMPARISON_COST_BLOCK_SIZE
}

private fun workBound(
    expression: PolicyExpression<*>,
    schemaBounds: PolicyScalarBounds,
    factBounds: Map<FactId, PolicyScalarBounds>,
): Long {
    val bounds =
        if (expression is FactRef<*>) {
            factBounds[expression.id] ?: schemaBounds
        } else {
            schemaBounds
        }
    return when (expression.type) {
        BooleanPolicyType.BOOLEAN, InstantPolicyType.INSTANT, DurationPolicyType.DURATION -> {
            1L
        }

        is EnumPolicyType -> {
            1L
        }

        StringPolicyType.STRING -> {
            bounds.maxStringUtf8Bytes.toLong()
        }

        IntegerPolicyType.INTEGER -> {
            bounds.maxIntegerBits.toLong()
        }

        DecimalPolicyType.DECIMAL -> {
            bounds.maxDecimalPrecision.toLong() + 2L *
                maxOf(
                    bounds.maxRawDecimalAbsScale,
                    bounds.maxCanonicalDecimalAbsScale,
                )
        }
    }
}

private fun checkedOccurrenceIncrement(current: Int): Int =
    try {
        Math.addExact(current, 1)
    } catch (_: ArithmeticException) {
        throw PolicyResourceLimitException(PolicyResourceLimitCode.EXPRESSION_OCCURRENCES)
    }

private fun checkedCostAdd(
    current: Long,
    increment: Long,
): Long =
    try {
        Math.addExact(current, increment)
    } catch (_: ArithmeticException) {
        throw PolicyResourceLimitException(PolicyResourceLimitCode.COST_OVERFLOW)
    }
