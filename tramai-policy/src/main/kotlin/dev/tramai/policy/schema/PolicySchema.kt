package dev.tramai.policy.schema

import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.internal.collections.immutableList
import dev.tramai.policy.internal.collections.immutableSet
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/** Closed legal-operator catalog owned by the trusted schema layer. */
enum class PolicyOperator(
    val requiresOrderedType: Boolean,
) {
    EQUAL(false),
    NOT_EQUAL(false),
    LESS_THAN(true),
    LESS_THAN_OR_EQUAL(true),
    GREATER_THAN(true),
    GREATER_THAN_OR_EQUAL(true),
    IN_SET(false),
    IS_PRESENT(false),
}

/** Host-owned scalar maxima. Per-fact bounds may tighten, but never exceed, the selected schema bounds. */
data class PolicyScalarBounds(
    val maxStringUtf8Bytes: Int = HARD_MAX_STRING_UTF8_BYTES,
    val maxIntegerBits: Int = HARD_MAX_INTEGER_BITS,
    val maxDecimalPrecision: Int = HARD_MAX_DECIMAL_PRECISION,
    val maxRawDecimalAbsScale: Int = HARD_MAX_DECIMAL_ABS_SCALE,
    val maxCanonicalDecimalAbsScale: Int = HARD_MAX_DECIMAL_ABS_SCALE,
) {
    init {
        require(maxStringUtf8Bytes in 1..HARD_MAX_STRING_UTF8_BYTES)
        require(maxIntegerBits in 1..HARD_MAX_INTEGER_BITS)
        require(maxDecimalPrecision in 1..HARD_MAX_DECIMAL_PRECISION)
        require(maxRawDecimalAbsScale in 0..HARD_MAX_DECIMAL_ABS_SCALE)
        require(maxCanonicalDecimalAbsScale in 0..HARD_MAX_DECIMAL_ABS_SCALE)
        require(maxCanonicalDecimalAbsScale <= maxRawDecimalAbsScale) {
            "Canonical decimal scale bound must not exceed the raw scale bound"
        }
    }

    fun isNoLooserThan(other: PolicyScalarBounds): Boolean =
        maxStringUtf8Bytes <= other.maxStringUtf8Bytes &&
            maxIntegerBits <= other.maxIntegerBits &&
            maxDecimalPrecision <= other.maxDecimalPrecision &&
            maxRawDecimalAbsScale <= other.maxRawDecimalAbsScale &&
            maxCanonicalDecimalAbsScale <= other.maxCanonicalDecimalAbsScale

    companion object {
        const val HARD_MAX_STRING_UTF8_BYTES: Int = 4096
        const val HARD_MAX_INTEGER_BITS: Int = 4096
        const val HARD_MAX_DECIMAL_PRECISION: Int = 256
        const val HARD_MAX_DECIMAL_ABS_SCALE: Int = 1024
        val DEFAULT = PolicyScalarBounds()
    }
}

/** Provisional global PAC-2 maxima; qualification may tighten these, never silently increase them. */
internal object PolicyResourceLimits {
    const val MAX_ARTIFACT_BYTES: Int = 4_194_304
    const val MAX_SNAPSHOT_ENTRIES: Int = 4_096
    const val MAX_SNAPSHOT_BYTES: Int = 1_048_576
    const val MAX_RULES: Int = 256
    const val MAX_EXPRESSION_DEPTH: Int = 64
    const val MAX_EXPANDED_EXPRESSION_OCCURRENCES: Int = 50_000
    const val MAX_EVALUATION_COST: Long = 100_000
    const val MAX_MEMBERSHIP_LITERALS: Int = 1_024
    const val MAX_IDENTIFIER_UTF8_BYTES: Int = 128
}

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

/** Host-controlled provenance, optionality and freshness requirements for a trusted fact. */
class FactTrustRequirements(
    acceptedSources: Collection<FactSourceId>,
    val optional: Boolean,
    val freshness: FreshnessRequirement,
) {
    val acceptedSources: Set<FactSourceId> =
        immutableSet(acceptedSources, FactSourceId::class.java, "FactTrustRequirements.acceptedSources")

    init {
        require(this.acceptedSources.isNotEmpty()) { "FactTrustRequirements requires at least one source" }
    }

    override fun equals(other: Any?): Boolean =
        other is FactTrustRequirements && acceptedSources == other.acceptedSources &&
            optional == other.optional && freshness == other.freshness

    override fun hashCode(): Int = listOf(acceptedSources, optional, freshness).hashCode()

    override fun toString(): String = "FactTrustRequirements(optional=$optional, freshness=$freshness)"
}

/** A trusted host-owned declaration of one fact's type and accepted governance provenance. */
class PolicyFactDescriptor<T : Any>
    @JvmOverloads
    constructor(
        val id: FactId,
        val type: PolicyType<T>,
        val trustRequirements: FactTrustRequirements,
        supportedBoundaries: Collection<BoundaryId>,
        legalOperators: Collection<PolicyOperator>,
        val scalarBounds: PolicyScalarBounds = PolicyScalarBounds.DEFAULT,
    ) {
        val optional: Boolean = trustRequirements.optional
        val freshness: FreshnessRequirement = trustRequirements.freshness
        val acceptedSources: Set<FactSourceId> = trustRequirements.acceptedSources
        val supportedBoundaries: Set<BoundaryId> =
            immutableSet(supportedBoundaries, BoundaryId::class.java, "PolicyFactDescriptor.supportedBoundaries")
        val legalOperators: Set<PolicyOperator> =
            immutableSet(legalOperators, PolicyOperator::class.java, "PolicyFactDescriptor.legalOperators")

        init {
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
                trustRequirements == other.trustRequirements &&
                supportedBoundaries == other.supportedBoundaries && legalOperators == other.legalOperators &&
                scalarBounds == other.scalarBounds

        override fun hashCode(): Int {
            var result = id.hashCode()
            result = 31 * result + type.hashCode()
            result = 31 * result + trustRequirements.hashCode()
            result = 31 * result + supportedBoundaries.hashCode()
            result = 31 * result + legalOperators.hashCode()
            result = 31 * result + scalarBounds.hashCode()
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

/** Immutable descriptor body owned by a trusted host; artifacts cannot supply or weaken it. */
class PolicySchemaContent
    @JvmOverloads
    constructor(
        supportedBoundaries: Collection<BoundaryId>,
        facts: Collection<PolicyFactDescriptor<*>>,
        enums: Collection<EnumDescriptor>,
        obligations: Collection<ObligationDescriptor>,
        val scalarBounds: PolicyScalarBounds = PolicyScalarBounds.DEFAULT,
    ) {
        val supportedBoundaries: Set<BoundaryId> =
            immutableSet(supportedBoundaries, BoundaryId::class.java, "PolicySchemaContent.supportedBoundaries")
        val facts: List<PolicyFactDescriptor<*>> =
            immutableList(facts, PolicyFactDescriptor::class.java, "PolicySchemaContent.facts")
        val enums: List<EnumDescriptor> = immutableList(enums, EnumDescriptor::class.java, "PolicySchemaContent.enums")
        val obligations: List<ObligationDescriptor> =
            immutableList(obligations, ObligationDescriptor::class.java, "PolicySchemaContent.obligations")

        init {
            require(uniqueIds(this.facts.map { it.id })) { "PolicySchema fact identifiers must be unique" }
            require(uniqueIds(this.enums.map { it.id })) { "PolicySchema enum identifiers must be unique" }
            require(uniqueIds(this.obligations.map { it.id })) { "PolicySchema obligation identifiers must be unique" }
            require(this.facts.all { it.scalarBounds.isNoLooserThan(scalarBounds) }) {
                "PolicySchema fact scalar bounds must not exceed schema scalar bounds"
            }
            require(this.facts.flatMap { it.supportedBoundaries }.all { it in this.supportedBoundaries }) {
                "PolicySchema fact descriptors reference unknown boundaries"
            }
            require(this.obligations.flatMap { it.supportedBoundaries }.all { it in this.supportedBoundaries }) {
                "PolicySchema obligation descriptors reference unknown boundaries"
            }
            val enumIds = this.enums.map { it.id }.toSet()
            require(
                this.facts.none { descriptor ->
                    val enumType = descriptor.type as? EnumPolicyType
                    enumType != null && enumType.enumTypeId !in enumIds
                },
            ) { "PolicySchema fact descriptors reference undeclared enum types" }
        }

        override fun equals(other: Any?): Boolean =
            other is PolicySchemaContent && supportedBoundaries == other.supportedBoundaries &&
                facts == other.facts && enums == other.enums && obligations == other.obligations &&
                scalarBounds == other.scalarBounds

        override fun hashCode(): Int = listOf(supportedBoundaries, facts, enums, obligations, scalarBounds).hashCode()

        override fun toString(): String = "PolicySchemaContent(supportedBoundaries=$supportedBoundaries)"
    }

/** Immutable, trusted host schema snapshot. It cannot be supplied or weakened by a policy artifact. */
class PolicySchema(
    val identity: PolicySchemaIdentity,
    val content: PolicySchemaContent,
) {
    val supportedBoundaries: Set<BoundaryId> = content.supportedBoundaries
    val facts: List<PolicyFactDescriptor<*>> = content.facts
    val enums: List<EnumDescriptor> = content.enums
    val obligations: List<ObligationDescriptor> = content.obligations
    val scalarBounds: PolicyScalarBounds = content.scalarBounds

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PolicySchema) return false
        return identity == other.identity && content == other.content
    }

    override fun hashCode(): Int = 31 * identity.hashCode() + content.hashCode()

    override fun toString(): String = "PolicySchema(identity=$identity, supportedBoundaries=$supportedBoundaries)"
}

private fun <T> uniqueIds(identifiers: List<T>): Boolean = identifiers.toSet().size == identifiers.size
