package dev.tramai.policy.model

import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicyRevision
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.internal.collections.immutableList
import dev.tramai.policy.internal.collections.immutableMap

class PolicyDefinition(
    val id: PolicyId,
    val scope: PolicyScopeRef,
    val revision: PolicyRevision,
    val schemaIdentity: PolicySchemaIdentity,
    rules: Collection<PolicyRule>,
) {
    val rules: List<PolicyRule> = immutableList(rules, PolicyRule::class.java, "PolicyDefinition.rules")

    init {
        require(
            this.rules
                .map { it.id }
                .toSet()
                .size == this.rules.size,
        ) {
            "PolicyDefinition rule identifiers must be unique"
        }
    }

    override fun equals(other: Any?): Boolean =
        other is PolicyDefinition &&
            id == other.id && scope == other.scope && revision == other.revision &&
            schemaIdentity == other.schemaIdentity && rules == other.rules

    override fun hashCode(): Int = listOf(id, scope, revision, schemaIdentity, rules).hashCode()

    override fun toString(): String =
        "PolicyDefinition(id=$id, scope=$scope, revision=$revision, schemaIdentity=$schemaIdentity, rules=$rules)"
}

class PolicyRule(
    val id: RuleId,
    val boundary: BoundaryId,
    val condition: PolicyExpression<Boolean>,
    constraints: Collection<PolicyConstraint>,
) {
    val constraints: List<PolicyConstraint> =
        immutableList(constraints, PolicyConstraint::class.java, "PolicyRule.constraints")

    init {
        require(condition.type == dev.tramai.policy.schema.BooleanPolicyType.BOOLEAN) {
            "PolicyRule condition must be Boolean"
        }
    }

    override fun equals(other: Any?): Boolean =
        other is PolicyRule && id == other.id && boundary == other.boundary &&
            condition == other.condition && constraints == other.constraints

    override fun hashCode(): Int = listOf(id, boundary, condition, constraints).hashCode()

    override fun toString(): String =
        "PolicyRule(id=$id, boundary=$boundary, " +
            "condition=$condition, constraints=$constraints)"
}

/** Closed structural constraint catalog for PAC-1. */
sealed interface PolicyConstraint

/** Restricts the governed operation; it never grants authority. */
data object Deny : PolicyConstraint

/** Adds one or more declarative minimization requirements. */
class RequireMinimization(
    obligations: Collection<ObligationSpec>,
) : PolicyConstraint {
    val obligations: List<ObligationSpec> =
        immutableList(obligations, ObligationSpec::class.java, "RequireMinimization.obligations")

    init {
        require(this.obligations.isNotEmpty()) { "RequireMinimization requires at least one obligation" }
    }

    override fun equals(other: Any?): Boolean = other is RequireMinimization && obligations == other.obligations

    override fun hashCode(): Int = obligations.hashCode()

    override fun toString(): String = "RequireMinimization(obligations=$obligations)"
}

/** Declarative obligation arguments are expressions, never executable handlers or resolved outcomes. */
class ObligationSpec(
    val id: ObligationId,
    val capability: CapabilityRef,
    arguments: Map<ParameterId, PolicyExpression<*>>,
) {
    val arguments: Map<ParameterId, PolicyExpression<*>> =
        immutableMap(arguments, ParameterId::class.java, PolicyExpression::class.java, "ObligationSpec.arguments")

    override fun equals(other: Any?): Boolean =
        other is ObligationSpec && id == other.id && capability == other.capability && arguments == other.arguments

    override fun hashCode(): Int = listOf(id, capability, arguments).hashCode()

    override fun toString(): String = "ObligationSpec(id=$id, capability=$capability, arguments=$arguments)"
}
