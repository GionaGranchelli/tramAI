package dev.tramai.policy.schema

import dev.tramai.policy.expression.PolicyOperator
import dev.tramai.policy.model.BoundaryId
import dev.tramai.policy.model.CapabilityRef
import dev.tramai.policy.model.EnumTypeId
import dev.tramai.policy.model.EnumValueId
import dev.tramai.policy.model.FactId
import dev.tramai.policy.model.FactSourceId
import dev.tramai.policy.model.ObligationId
import dev.tramai.policy.model.ParameterId
import dev.tramai.policy.model.PolicySchemaIdentity
import dev.tramai.policy.model.immutableList
import dev.tramai.policy.model.immutableSet
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/** Closed scalar value catalog used by PAC policy expressions. */
sealed interface PolicyType<T : Any> {
    /** True only for exact numeric and temporal scalar types with an ordering relation. */
    val ordered: Boolean

    /** Validates a model literal's runtime value without using reflection or coercion. */
    fun accepts(value: Any): Boolean
}

sealed interface OrderedPolicyType<T : Comparable<T>> : PolicyType<T>

enum class BooleanPolicyType : PolicyType<Boolean> {
    BOOLEAN,
    ;

    override val ordered: Boolean = false

    override fun accepts(value: Any): Boolean = value is Boolean

    override fun toString(): String = "BOOLEAN"
}

enum class IntegerPolicyType : OrderedPolicyType<BigInteger> {
    INTEGER,
    ;

    override val ordered: Boolean = true

    override fun accepts(value: Any): Boolean = value.javaClass == BigInteger::class.java

    override fun toString(): String = "INTEGER"
}

enum class DecimalPolicyType : OrderedPolicyType<BigDecimal> {
    DECIMAL,
    ;

    override val ordered: Boolean = true

    override fun accepts(value: Any): Boolean = value.javaClass == BigDecimal::class.java

    override fun toString(): String = "DECIMAL"
}

enum class StringPolicyType : PolicyType<String> {
    STRING,
    ;

    override val ordered: Boolean = false

    override fun accepts(value: Any): Boolean = value is String

    override fun toString(): String = "STRING"
}

enum class InstantPolicyType : OrderedPolicyType<Instant> {
    INSTANT,
    ;

    override val ordered: Boolean = true

    override fun accepts(value: Any): Boolean = value is Instant

    override fun toString(): String = "INSTANT"
}

enum class DurationPolicyType : OrderedPolicyType<Duration> {
    DURATION,
    ;

    override val ordered: Boolean = true

    override fun accepts(value: Any): Boolean = value is Duration

    override fun toString(): String = "DURATION"
}

/** A host-schema-defined enum type. Enum IDs are never inferred from JVM classes. */
data class EnumPolicyType(
    val enumTypeId: EnumTypeId,
) : PolicyType<PolicyEnumValue> {
    override val ordered: Boolean = false

    override fun accepts(value: Any): Boolean = value is PolicyEnumValue && value.enumTypeId == enumTypeId
}

/** One stable enum member in a host-defined enum namespace. */
data class PolicyEnumValue(
    val enumTypeId: EnumTypeId,
    val valueId: EnumValueId,
)

/** Stable enum identity and its allowed values, all owned by the trusted host schema. */
class EnumDescriptor(
    id: EnumTypeId,
    valueIds: Collection<EnumValueId>,
) {
    val id: EnumTypeId = id
    val valueIds: List<EnumValueId> = immutableList(valueIds, EnumValueId::class.java, "EnumDescriptor.valueIds")

    init {
        require(this.valueIds.isNotEmpty()) { "EnumDescriptor requires at least one value" }
        require(this.valueIds.toSet().size == this.valueIds.size) { "EnumDescriptor value identifiers must be unique" }
    }

    override fun equals(other: Any?): Boolean = other is EnumDescriptor && id == other.id && valueIds == other.valueIds

    override fun hashCode(): Int = 31 * id.hashCode() + valueIds.hashCode()

    override fun toString(): String = "EnumDescriptor(id=$id, valueIds=$valueIds)"
}

/** Host-controlled freshness bound; evaluation time is always supplied by a trusted caller. */
sealed interface FreshnessRequirement {
    data object None : FreshnessRequirement

    class MaximumAge(
        val maxAge: Duration,
    ) : FreshnessRequirement {
        init {
            require(!maxAge.isNegative && !maxAge.isZero) { "MaximumAge must be positive" }
        }

        override fun equals(other: Any?): Boolean = other is MaximumAge && maxAge == other.maxAge

        override fun hashCode(): Int = maxAge.hashCode()

        override fun toString(): String = "MaximumAge(maxAge=$maxAge)"
    }
}

/** Host-controlled optionality and freshness for a trusted fact value. */
data class FactValueRequirements(
    val optional: Boolean,
    val freshness: FreshnessRequirement,
)

/** A trusted host-owned declaration of one fact's type and accepted governance provenance. */
class PolicyFactDescriptor<T : Any>(
    val id: FactId,
    val type: PolicyType<T>,
    acceptedSources: Collection<FactSourceId>,
    val valueRequirements: FactValueRequirements,
    supportedBoundaries: Collection<BoundaryId>,
    legalOperators: Collection<PolicyOperator>,
) {
    val optional: Boolean = valueRequirements.optional
    val freshness: FreshnessRequirement = valueRequirements.freshness
    val acceptedSources: Set<FactSourceId> =
        immutableSet(acceptedSources, FactSourceId::class.java, "PolicyFactDescriptor.acceptedSources")
    val supportedBoundaries: Set<BoundaryId> =
        immutableSet(supportedBoundaries, BoundaryId::class.java, "PolicyFactDescriptor.supportedBoundaries")
    val legalOperators: Set<PolicyOperator> =
        immutableSet(legalOperators, PolicyOperator::class.java, "PolicyFactDescriptor.legalOperators")

    init {
        require(this.acceptedSources.isNotEmpty()) { "PolicyFactDescriptor requires at least one accepted source" }
        require(this.supportedBoundaries.isNotEmpty()) {
            "PolicyFactDescriptor requires at least one supported boundary"
        }
        require(this.legalOperators.isNotEmpty()) { "PolicyFactDescriptor requires at least one legal operator" }
        if (PolicyOperator.IS_PRESENT in this.legalOperators) {
            require(optional) { "IS_PRESENT is legal only for an optional fact" }
        }
        if (this.legalOperators.any { it.requiresOrderedType }) {
            require(type.ordered) { "Ordered operators require a numeric or temporal scalar fact type" }
        }
    }

    override fun equals(other: Any?): Boolean =
        other is PolicyFactDescriptor<*> && id == other.id && type == other.type &&
            acceptedSources == other.acceptedSources && optional == other.optional && freshness == other.freshness &&
            supportedBoundaries == other.supportedBoundaries && legalOperators == other.legalOperators

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + acceptedSources.hashCode()
        result = 31 * result + valueRequirements.hashCode()
        result = 31 * result + supportedBoundaries.hashCode()
        result = 31 * result + legalOperators.hashCode()
        return result
    }

    override fun toString(): String = "PolicyFactDescriptor(id=$id, type=$type)"
}

/** The expected type and requiredness of one declarative obligation argument. */
data class ObligationParameterDescriptor(
    val id: ParameterId,
    val type: PolicyType<*>,
    val required: Boolean = true,
)

/** Host-owned registration of an obligation and the capability that can enforce it. */
class ObligationDescriptor(
    val id: ObligationId,
    val capability: CapabilityRef,
    supportedBoundaries: Collection<BoundaryId>,
    parameters: Collection<ObligationParameterDescriptor>,
) {
    val supportedBoundaries: Set<BoundaryId> =
        immutableSet(supportedBoundaries, BoundaryId::class.java, "ObligationDescriptor.supportedBoundaries")
    val parameters: List<ObligationParameterDescriptor> =
        immutableList(parameters, ObligationParameterDescriptor::class.java, "ObligationDescriptor.parameters")

    init {
        require(this.supportedBoundaries.isNotEmpty()) {
            "ObligationDescriptor requires at least one supported boundary"
        }
        require(
            this.parameters
                .map { it.id }
                .toSet()
                .size == this.parameters.size,
        ) {
            "ObligationDescriptor parameter identifiers must be unique"
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ObligationDescriptor && id == other.id && capability == other.capability &&
            supportedBoundaries == other.supportedBoundaries && parameters == other.parameters

    override fun hashCode(): Int = listOf(id, capability, supportedBoundaries, parameters).hashCode()

    override fun toString(): String = "ObligationDescriptor(id=$id, capability=$capability, parameters=$parameters)"
}

/** Immutable, trusted host schema snapshot. It cannot be supplied or weakened by a policy artifact. */
class PolicySchema(
    val identity: PolicySchemaIdentity,
    supportedBoundaries: Collection<BoundaryId>,
    facts: Collection<PolicyFactDescriptor<*>>,
    enums: Collection<EnumDescriptor>,
    obligations: Collection<ObligationDescriptor>,
) {
    val supportedBoundaries: Set<BoundaryId> =
        immutableSet(supportedBoundaries, BoundaryId::class.java, "PolicySchema.supportedBoundaries")
    val facts: List<PolicyFactDescriptor<*>> =
        immutableList(facts, PolicyFactDescriptor::class.java, "PolicySchema.facts")
    val enums: List<EnumDescriptor> = immutableList(enums, EnumDescriptor::class.java, "PolicySchema.enums")
    val obligations: List<ObligationDescriptor> =
        immutableList(obligations, ObligationDescriptor::class.java, "PolicySchema.obligations")

    init {
        require(
            this.facts
                .map { it.id }
                .toSet()
                .size == this.facts.size,
        ) { "PolicySchema fact identifiers must be unique" }
        require(
            this.enums
                .map { it.id }
                .toSet()
                .size == this.enums.size,
        ) { "PolicySchema enum identifiers must be unique" }
        require(
            this.obligations
                .map { it.id }
                .toSet()
                .size == this.obligations.size,
        ) { "PolicySchema obligation identifiers must be unique" }
        val unknownFactBoundaries =
            this.facts.flatMap { it.supportedBoundaries }.toSet() - this.supportedBoundaries
        require(unknownFactBoundaries.isEmpty()) {
            "PolicySchema fact descriptors reference unknown boundaries: $unknownFactBoundaries"
        }
        val unknownObligationBoundaries =
            this.obligations.flatMap { it.supportedBoundaries }.toSet() - this.supportedBoundaries
        require(unknownObligationBoundaries.isEmpty()) {
            "PolicySchema obligation descriptors reference unknown boundaries: $unknownObligationBoundaries"
        }
        val enumValuesByType = this.enums.associate { enum -> enum.id to enum.valueIds.toSet() }
        val invalidEnumFacts =
            this.facts.filter { descriptor ->
                val enumType = descriptor.type as? EnumPolicyType ?: return@filter false
                enumValuesByType[enumType.enumTypeId] == null
            }
        require(invalidEnumFacts.isEmpty()) { "PolicySchema fact descriptors reference undeclared enum types" }
    }

    override fun equals(other: Any?): Boolean =
        other is PolicySchema && identity == other.identity && supportedBoundaries == other.supportedBoundaries &&
            facts == other.facts && enums == other.enums && obligations == other.obligations

    override fun hashCode(): Int = listOf(identity, supportedBoundaries, facts, enums, obligations).hashCode()

    override fun toString(): String = "PolicySchema(identity=$identity, supportedBoundaries=$supportedBoundaries)"
}
