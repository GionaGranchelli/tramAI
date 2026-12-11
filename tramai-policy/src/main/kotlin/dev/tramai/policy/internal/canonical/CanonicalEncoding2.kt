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

internal fun constraintValue(constraint: PolicyConstraint): CanonicalJsonValue =
    when (constraint) {
        Deny -> {
            canonicalObject("kind" to canonicalText("DENY"))
        }

        is RequireMinimization -> {
            canonicalObject(
                "kind" to canonicalText("REQUIRE_MINIMIZATION"),
                "obligations" to
                    canonicalArray(
                        constraint.obligations
                            .sortedWith { left, right ->
                                canonicalOrderKey(obligationValue(left))
                                    .compareTo(canonicalOrderKey(obligationValue(right)))
                            }.map(::obligationValue),
                    ),
            )
        }
    }

internal fun obligationValue(obligation: ObligationSpec): CanonicalJsonValue =
    canonicalObject(
        "id" to canonicalText(obligation.id.value),
        "capabilityId" to canonicalText(obligation.capability.id.value),
        "arguments" to
            canonicalArray(
                obligation.arguments.entries
                    .sortedWith { left, right ->
                        compareUtf8(left.key.value, right.key.value)
                    }.map { (id, expression) ->
                        canonicalObject(
                            "parameterId" to canonicalText(id.value),
                            "expression" to expressionValue(expression),
                        )
                    },
            ),
    )

internal fun expressionValue(expression: PolicyExpression<*>): CanonicalJsonValue =
    when (expression) {
        is Literal<*> -> {
            canonicalObject(
                "node" to canonicalText("LITERAL"),
                "type" to typeValue(expression.type),
                "value" to scalarValue(expression.value, expression.type),
            )
        }

        is FactRef<*> -> {
            canonicalObject(
                "node" to canonicalText("FACT"),
                "id" to canonicalText(expression.id.value),
                "type" to typeValue(expression.type),
            )
        }

        is Equal<*> -> {
            binaryExpression("EQ", expression.left, expression.right)
        }

        is NotEqual<*> -> {
            binaryExpression("NEQ", expression.left, expression.right)
        }

        is OrderedComparison<*> -> {
            binaryExpression(expression.operator.name, expression.left, expression.right)
        }

        is InSet<*> -> {
            canonicalObject(
                "node" to canonicalText("IN"),
                "value" to expressionValue(expression.value),
                "members" to
                    canonicalArray(
                        expression.members.map(::expressionValue).sortedWith { left, right ->
                            canonicalOrderKey(left).compareTo(canonicalOrderKey(right))
                        },
                    ),
            )
        }

        is And -> {
            canonicalObject(
                "node" to canonicalText("AND"),
                "operands" to canonicalArray(expression.expressions.map(::expressionValue)),
            )
        }

        is Or -> {
            canonicalObject(
                "node" to canonicalText("OR"),
                "operands" to canonicalArray(expression.expressions.map(::expressionValue)),
            )
        }

        is Not -> {
            canonicalObject("node" to canonicalText("NOT"), "operand" to expressionValue(expression.expression))
        }

        is IsPresent<*> -> {
            canonicalObject(
                "node" to canonicalText("IS_PRESENT"),
                "fact" to expressionValue(expression.fact),
            )
        }
    }

internal fun binaryExpression(
    node: String,
    left: PolicyExpression<*>,
    right: PolicyExpression<*>,
): CanonicalJsonValue =
    canonicalObject(
        "node" to canonicalText(node),
        "left" to expressionValue(left),
        "right" to expressionValue(right),
    )

internal fun typeValue(type: PolicyType<*>): CanonicalJsonValue {
    val kind =
        canonicalText(
            when (type) {
                BooleanPolicyType.BOOLEAN -> "BOOLEAN"
                IntegerPolicyType.INTEGER -> "INTEGER"
                DecimalPolicyType.DECIMAL -> "DECIMAL"
                StringPolicyType.STRING -> "STRING"
                InstantPolicyType.INSTANT -> "INSTANT"
                DurationPolicyType.DURATION -> "DURATION"
                is EnumPolicyType -> "ENUM"
            },
        )
    return if (type is EnumPolicyType) {
        canonicalObject("kind" to kind, "enumTypeId" to canonicalText(type.enumTypeId.value))
    } else {
        canonicalObject("kind" to kind)
    }
}

internal fun enumValue(value: PolicyEnumValue): CanonicalJsonValue =
    canonicalObject(
        "enumTypeId" to canonicalText(value.enumTypeId.value),
        "valueId" to canonicalText(value.valueId.value),
    )

internal fun decimalValue(value: BigDecimal): CanonicalJsonValue =
    canonicalObject(
        "coefficient" to CanonicalJsonValue.Integer(value.unscaledValue().toString()),
        "scale" to canonicalInteger(value.scale().toLong()),
    )
