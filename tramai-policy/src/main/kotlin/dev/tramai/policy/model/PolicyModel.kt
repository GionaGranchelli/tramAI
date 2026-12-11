package dev.tramai.policy.model

import dev.tramai.policy.expression.PolicyExpression
import java.util.Collections

/** Exact identity of the host-owned schema against which a policy is authored. */
data class PolicySchemaIdentity(
    val id: SchemaId,
    val revision: SchemaRevision,
    val contentDigest: ArtifactDigest,
)

/** Opaque host-owned policy assignment scope. PAC does not interpret or inherit it. */
data class PolicyScopeRef(
    val namespace: ScopeNamespace,
    val id: ScopeId,
)

/** Reference to a capability registered by the trusted host schema. */
data class CapabilityRef(
    val id: CapabilityId,
)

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

internal fun <T> immutableList(
    values: Collection<T>,
    elementType: Class<*>,
    name: String,
): List<T> {
    val copy = ArrayList<T>(values.size)
    values.forEachIndexed { index, value ->
        require(elementType.isInstance(value)) { "$name[$index] must be a ${elementType.simpleName}" }
        copy.add(value)
    }
    return Collections.unmodifiableList(copy)
}

internal fun <T> immutableSet(
    values: Collection<T>,
    elementType: Class<*>,
    name: String,
): Set<T> {
    val copy = LinkedHashSet<T>()
    values.forEachIndexed { index, value ->
        require(elementType.isInstance(value)) { "$name[$index] must be a ${elementType.simpleName}" }
        copy.add(value)
    }
    return Collections.unmodifiableSet(copy)
}

internal fun <K, V> immutableMap(
    values: Map<K, V>,
    keyType: Class<*>,
    valueType: Class<*>,
    name: String,
): Map<K, V> {
    val validatedEntries =
        values.entries.mapIndexed { index, entry ->
            val key = entry.key
            val value = entry.value
            require(keyType.isInstance(key)) { "$name key at entry $index must be a ${keyType.simpleName}" }
            require(valueType.isInstance(value)) {
                "$name value at entry $index must be a ${valueType.simpleName}"
            }
            key to value
        }
    return Collections.unmodifiableMap(validatedEntries.toMap())
}
