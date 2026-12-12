package dev.tramai.policy.facts

import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.internal.canonical.CanonicalJsonValue
import dev.tramai.policy.internal.canonical.canonicalArray
import dev.tramai.policy.internal.canonical.canonicalBoolean
import dev.tramai.policy.internal.canonical.canonicalInteger
import dev.tramai.policy.internal.canonical.canonicalObject
import dev.tramai.policy.internal.canonical.canonicalText
import dev.tramai.policy.internal.canonical.compareUtf8
import dev.tramai.policy.internal.canonical.encodeCanonicalJson
import dev.tramai.policy.internal.collections.immutableMap
import dev.tramai.policy.internal.collections.strictUtf8Length
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil

private const val BITS_PER_DECIMAL_DIGIT_UPPER_BOUND = 3.322
private const val NUMERIC_SIZE_MARGIN_BITS = 2.0
private val MAX_SNAPSHOT_INTEGER_BITS =
    ceil(PolicyResourceLimits.MAX_SNAPSHOT_BYTES * BITS_PER_DECIMAL_DIGIT_UPPER_BOUND + NUMERIC_SIZE_MARGIN_BITS)
        .toLong()

/**
 * Bounds aggregate numeric text allocated while encoding one snapshot. Numeric text is a lower
 * bound of the encoded snapshot size, so this cannot reject a snapshot the byte-capped encoder
 * would accept; it only refuses earlier, before the full intermediate representation exists.
 */
private class SnapshotNumericAccounting {
    private var chargedBytes = 0L

    fun charge(textLength: Int) {
        chargedBytes += textLength
        require(chargedBytes <= PolicyResourceLimits.MAX_SNAPSHOT_BYTES) {
            "Snapshot numeric content exceeds the snapshot byte limit"
        }
    }
}

/** A supported immutable scalar together with its claimed schema type. The validator checks exact compatibility. */
class PolicyFactValue(
    val type: PolicyType<*>,
    val value: Any,
) {
    init {
        require(isImmutableScalar(value)) { "Fact values must be supported immutable policy scalars" }
    }

    private fun isImmutableScalar(candidate: Any): Boolean =
        candidate is Boolean || candidate.javaClass == String::class.java ||
            candidate.javaClass == BigInteger::class.java || candidate.javaClass == BigDecimal::class.java ||
            candidate is Instant || candidate is Duration || candidate is PolicyEnumValue
}

sealed interface FactObservation {
    val source: FactSourceId
    val observedAt: Instant

    /** A claimed source; construction alone does not authenticate it. */
    class Present(
        val factValue: PolicyFactValue,
        override val source: FactSourceId,
        override val observedAt: Instant,
    ) : FactObservation

    /** An absence claim has provenance and time but deliberately carries no value slot. */
    class Absent(
        override val source: FactSourceId,
        override val observedAt: Instant,
    ) : FactObservation
}

/** Exact-schema and exact-target facts. Only the host factory establishes source authentication. */
class TrustedFactSnapshot private constructor(
    val schemaIdentity: PolicySchemaIdentity,
    val target: EvaluationTarget,
    val evaluationTime: Instant,
    entries: Map<FactId, FactObservation>,
    authenticated: Set<FactId>,
) {
    constructor(
        schemaIdentity: PolicySchemaIdentity,
        target: EvaluationTarget,
        evaluationTime: Instant,
        entries: Map<FactId, FactObservation>,
    ) : this(schemaIdentity, target, evaluationTime, entries, emptySet())

    val entries: Map<FactId, FactObservation> =
        immutableMap(entries, FactId::class.java, FactObservation::class.java, "TrustedFactSnapshot.entries")

    /** Authentication is established only by the host adapter, not by a source label. */
    private val authenticatedFacts: Set<FactId> = java.util.Collections.unmodifiableSet(HashSet(authenticated))

    fun isSourceAuthenticated(factId: FactId): Boolean = factId in authenticatedFacts

    companion object {
        /**
         * The trusted host authenticates each observation against its own sources before returning true.
         * Source labels are claims, not evidence. This boundary does not isolate malicious same-process code.
         */
        @JvmStatic
        fun fromAuthenticatedHost(
            schemaIdentity: PolicySchemaIdentity,
            target: EvaluationTarget,
            evaluationTime: Instant,
            entries: Map<FactId, FactObservation>,
            authenticate: java.util.function.BiPredicate<FactId, FactObservation>,
        ): TrustedFactSnapshot {
            val snapshot = TrustedFactSnapshot(schemaIdentity, target, evaluationTime, entries)
            val authenticated = snapshot.entries.filter { (id, value) -> authenticate.test(id, value) }.keys
            return TrustedFactSnapshot(schemaIdentity, target, evaluationTime, snapshot.entries, authenticated)
        }
    }

    init {
        requireIdentifier(schemaIdentity.id.value)
        requireIdentifier(schemaIdentity.revision.value)
        requireIdentifier(target.scope.namespace.value)
        requireIdentifier(target.scope.id.value)
        requireIdentifier(target.boundary.value)
        require(this.entries.size <= PolicyResourceLimits.MAX_SNAPSHOT_ENTRIES) {
            "TrustedFactSnapshot exceeds the entry limit"
        }
        this.entries.keys.forEach { id ->
            require(strictUtf8Length(id.value) <= PolicyResourceLimits.MAX_IDENTIFIER_UTF8_BYTES) {
                "TrustedFactSnapshot fact identifier exceeds the byte limit"
            }
        }
        this.entries.values.forEach { observation ->
            requireIdentifier(observation.source.value)
        }
    }

    private fun requireIdentifier(value: String) {
        require(strictUtf8Length(value) <= PolicyResourceLimits.MAX_IDENTIFIER_UTF8_BYTES) {
            "TrustedFactSnapshot identifier exceeds the byte limit"
        }
    }
}

/** Caps the only potentially huge decimal-string allocation before numeric values enter snapshot encoding. */
private fun boundedIntegerText(value: BigInteger): String {
    require(value.bitLength().toLong() <= MAX_SNAPSHOT_INTEGER_BITS) {
        "Fact numeric scalar exceeds the snapshot byte limit"
    }
    return value.toString()
}

/** Canonical structural byte accounting for a snapshot; it does not authenticate provenance or resolve facts. */
internal fun canonicalFactSnapshotBytes(
    snapshot: TrustedFactSnapshot,
    schema: PolicySchema,
): ByteArray {
    require(snapshot.schemaIdentity == schema.identity) { "Fact snapshot schema identity is incompatible" }
    require(snapshot.target.boundary in schema.supportedBoundaries) { "Fact snapshot boundary is unknown" }
    val factDescriptors = schema.facts.associateBy { it.id }
    val numericAccounting = SnapshotNumericAccounting()
    val facts =
        snapshot.entries.entries
            .sortedWith { left, right -> compareUtf8(left.key.value, right.key.value) }
            .map { (id, observation) ->
                val descriptor =
                    factDescriptors[id] ?: throw IllegalArgumentException("Fact snapshot contains an undeclared fact")
                require(snapshot.target.boundary in descriptor.supportedBoundaries) {
                    "Fact snapshot contains a fact outside the evaluation boundary"
                }
                when (observation) {
                    is FactObservation.Present -> {
                        canonicalObject(
                            "factId" to canonicalText(id.value),
                            "state" to canonicalText("PRESENT"),
                            "source" to canonicalText(observation.source.value),
                            "observedAt" to instantValue(observation.observedAt),
                            "valueType" to typeValue(observation.factValue.type),
                            "value" to rawScalarValue(observation.factValue.value, numericAccounting),
                        )
                    }

                    is FactObservation.Absent -> {
                        canonicalObject(
                            "factId" to canonicalText(id.value),
                            "state" to canonicalText("ABSENT"),
                            "source" to canonicalText(observation.source.value),
                            "observedAt" to instantValue(observation.observedAt),
                        )
                    }
                }
            }
    return encodeCanonicalJson(
        canonicalObject(
            "schemaIdentity" to
                canonicalObject(
                    "id" to canonicalText(snapshot.schemaIdentity.id.value),
                    "revision" to canonicalText(snapshot.schemaIdentity.revision.value),
                    "contentDigest" to canonicalText(snapshot.schemaIdentity.contentDigest.value),
                ),
            "target" to
                canonicalObject(
                    "scopeNamespace" to canonicalText(snapshot.target.scope.namespace.value),
                    "scopeId" to canonicalText(snapshot.target.scope.id.value),
                    "boundary" to canonicalText(snapshot.target.boundary.value),
                ),
            "evaluationTime" to instantValue(snapshot.evaluationTime),
            "entries" to canonicalArray(facts),
        ),
        PolicyResourceLimits.MAX_SNAPSHOT_BYTES,
    )
}

private fun instantValue(value: Instant): CanonicalJsonValue =
    canonicalObject(
        "epochSeconds" to canonicalInteger(value.epochSecond),
        "nanoseconds" to canonicalInteger(value.nano.toLong()),
    )

private fun typeValue(type: PolicyType<*>): CanonicalJsonValue =
    when (type) {
        BooleanPolicyType.BOOLEAN -> {
            canonicalObject("kind" to canonicalText("BOOLEAN"))
        }

        IntegerPolicyType.INTEGER -> {
            canonicalObject("kind" to canonicalText("INTEGER"))
        }

        DecimalPolicyType.DECIMAL -> {
            canonicalObject("kind" to canonicalText("DECIMAL"))
        }

        StringPolicyType.STRING -> {
            canonicalObject("kind" to canonicalText("STRING"))
        }

        InstantPolicyType.INSTANT -> {
            canonicalObject("kind" to canonicalText("INSTANT"))
        }

        DurationPolicyType.DURATION -> {
            canonicalObject("kind" to canonicalText("DURATION"))
        }

        is EnumPolicyType -> {
            canonicalObject(
                "kind" to canonicalText("ENUM"),
                "enumTypeId" to canonicalText(type.enumTypeId.value),
            )
        }
    }

private fun rawScalarValue(
    value: Any,
    numericAccounting: SnapshotNumericAccounting,
): CanonicalJsonValue =
    when (value) {
        is Boolean -> {
            canonicalBoolean(value)
        }

        is String -> {
            canonicalText(value)
        }

        is BigInteger -> {
            val text = boundedIntegerText(value)
            numericAccounting.charge(text.length)
            CanonicalJsonValue.Integer(text)
        }

        is BigDecimal -> {
            val coefficient = boundedIntegerText(value.unscaledValue())
            numericAccounting.charge(coefficient.length)
            canonicalObject(
                "coefficient" to CanonicalJsonValue.Integer(coefficient),
                "scale" to canonicalInteger(value.scale().toLong()),
            )
        }

        is Instant -> {
            instantValue(value)
        }

        is Duration -> {
            canonicalObject(
                "seconds" to canonicalInteger(value.seconds),
                "nanoseconds" to canonicalInteger(value.nano.toLong()),
            )
        }

        is PolicyEnumValue -> {
            canonicalObject(
                "enumTypeId" to canonicalText(value.enumTypeId.value),
                "valueId" to canonicalText(value.valueId.value),
            )
        }

        else -> {
            throw IllegalArgumentException("Unsupported immutable policy fact scalar")
        }
    }
