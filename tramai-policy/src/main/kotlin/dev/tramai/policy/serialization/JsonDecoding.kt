package dev.tramai.policy.serialization

import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/** Maximum nanosecond component of an exact temporal value. */
internal const val MAX_NANOSECONDS: Long = 999_999_999

/** Strict field access for decoded JSON objects; every miss or wrong shape is a codec error. */
internal fun requireObject(
    value: StrictJsonReader.Value,
    context: String,
): StrictJsonReader.Value.JsonObject =
    value as? StrictJsonReader.Value.JsonObject
        ?: throw PolicyCodecException("expected a JSON object for $context")

internal fun requireArray(
    value: StrictJsonReader.Value,
    context: String,
): List<StrictJsonReader.Value> =
    (value as? StrictJsonReader.Value.JsonArray)?.elements
        ?: throw PolicyCodecException("expected a JSON array for $context")

internal fun requireString(value: StrictJsonReader.Value): String =
    (value as? StrictJsonReader.Value.JsonString)?.value
        ?: throw PolicyCodecException("expected a JSON string")

internal fun requireBoolean(value: StrictJsonReader.Value): Boolean =
    (value as? StrictJsonReader.Value.JsonBoolean)?.value
        ?: throw PolicyCodecException("expected a JSON boolean")

internal fun requireNumberText(value: StrictJsonReader.Value): String =
    (value as? StrictJsonReader.Value.JsonNumber)?.text
        ?: throw PolicyCodecException("expected a JSON number")

internal fun requireText(
    owner: StrictJsonReader.Value.JsonObject,
    field: String,
): String = requireString(requireField(owner, field))

internal fun requireField(
    owner: StrictJsonReader.Value.JsonObject,
    field: String,
): StrictJsonReader.Value = owner.fields[field] ?: throw PolicyCodecException("missing required field '$field'")

internal fun requireNoUnknownFields(
    owner: StrictJsonReader.Value.JsonObject,
    known: Set<String>,
) {
    val unknown = owner.fields.keys - known
    if (unknown.isNotEmpty()) {
        throw PolicyCodecException("unknown field(s) ${unknown.sorted()}")
    }
}

/** Decodes one canonical scalar value against its declared policy type, with no coercion. */
internal object PolicyScalarDecoder {
    fun decode(
        value: StrictJsonReader.Value,
        type: PolicyType<*>,
    ): Any =
        when (type) {
            BooleanPolicyType.BOOLEAN -> requireBoolean(value)
            IntegerPolicyType.INTEGER -> BigInteger(requireNumberText(value))
            DecimalPolicyType.DECIMAL -> decodeDecimal(value)
            StringPolicyType.STRING -> requireString(value)
            InstantPolicyType.INSTANT -> decodeInstant(value)
            DurationPolicyType.DURATION -> decodeDuration(value)
            is EnumPolicyType -> decodeEnum(value, type)
        }

    private fun decodeDecimal(value: StrictJsonReader.Value): BigDecimal {
        val objectValue = requireObject(value, "decimal")
        requireNoUnknownFields(objectValue, setOf("coefficient", "scale"))
        val coefficient = BigInteger(requireNumberText(requireField(objectValue, "coefficient")))
        val scale = requireNumberText(requireField(objectValue, "scale")).toInt()
        return BigDecimal(coefficient, scale)
    }

    private fun decodeInstant(value: StrictJsonReader.Value): Instant {
        val objectValue = requireObject(value, "instant")
        requireNoUnknownFields(objectValue, setOf("epochSeconds", "nanoseconds"))
        val seconds = requireNumberText(requireField(objectValue, "epochSeconds")).toLong()
        val nanoseconds = requireNumberText(requireField(objectValue, "nanoseconds")).toLong()
        require(nanoseconds in 0..MAX_NANOSECONDS) { "instant nanoseconds out of range" }
        return Instant.ofEpochSecond(seconds, nanoseconds)
    }

    private fun decodeDuration(value: StrictJsonReader.Value): Duration {
        val objectValue = requireObject(value, "duration")
        requireNoUnknownFields(objectValue, setOf("seconds", "nanoseconds"))
        val seconds = requireNumberText(requireField(objectValue, "seconds")).toLong()
        val nanoseconds = requireNumberText(requireField(objectValue, "nanoseconds")).toLong()
        require(nanoseconds in 0..MAX_NANOSECONDS) { "duration nanoseconds out of range" }
        return Duration.ofSeconds(seconds, nanoseconds)
    }

    private fun decodeEnum(
        value: StrictJsonReader.Value,
        type: EnumPolicyType,
    ): PolicyEnumValue {
        val objectValue = requireObject(value, "enum")
        requireNoUnknownFields(objectValue, setOf("enumTypeId", "valueId"))
        val enumTypeId = EnumTypeId(requireText(objectValue, "enumTypeId"))
        if (enumTypeId != type.enumTypeId) {
            throw PolicyCodecException("enum value type identifier does not match the literal type")
        }
        return PolicyEnumValue(enumTypeId, EnumValueId(requireText(objectValue, "valueId")))
    }
}
