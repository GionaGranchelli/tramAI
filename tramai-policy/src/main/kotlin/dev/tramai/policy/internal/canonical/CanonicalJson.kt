package dev.tramai.policy.internal.canonical

import dev.tramai.policy.schema.PolicyResourceLimits
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

private const val JSON_CONTROL_CODE_LIMIT = 0x20

internal sealed interface CanonicalJsonValue {
    data class Object(
        val fields: List<Pair<String, CanonicalJsonValue>>,
    ) : CanonicalJsonValue

    data class Array(
        val values: List<CanonicalJsonValue>,
    ) : CanonicalJsonValue

    data class Text(
        val value: String,
    ) : CanonicalJsonValue

    data class Integer(
        val value: String,
    ) : CanonicalJsonValue

    data class BooleanValue(
        val value: Boolean,
    ) : CanonicalJsonValue
}

internal fun canonicalObject(vararg fields: Pair<String, CanonicalJsonValue>): CanonicalJsonValue.Object =
    CanonicalJsonValue.Object(fields.toList())

internal fun canonicalArray(values: Iterable<CanonicalJsonValue>): CanonicalJsonValue.Array {
    val copiedValues = values.toList()
    return CanonicalJsonValue.Array(copiedValues)
}

internal fun canonicalText(value: String): CanonicalJsonValue.Text = CanonicalJsonValue.Text(value)

internal fun canonicalInteger(value: Long): CanonicalJsonValue.Integer = CanonicalJsonValue.Integer(value.toString())

internal fun canonicalBoolean(value: Boolean): CanonicalJsonValue.BooleanValue = CanonicalJsonValue.BooleanValue(value)

internal fun encodeCanonicalJson(
    value: CanonicalJsonValue,
    maximumBytes: Int = PolicyResourceLimits.MAX_ARTIFACT_BYTES,
): ByteArray {
    val output = LimitedByteArrayOutputStream(maximumBytes)
    writeCanonicalJson(value, output)
    return output.toByteArray()
}

private class LimitedByteArrayOutputStream(
    private val maximumBytes: Int,
) : ByteArrayOutputStream() {
    override fun write(value: Int) {
        require(size() < maximumBytes) { "Canonical artifact exceeds the configured byte limit" }
        super.write(value)
    }

    override fun write(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        require(length >= 0 && size().toLong() + length <= maximumBytes.toLong()) {
            "Canonical artifact exceeds the configured byte limit"
        }
        super.write(bytes, offset, length)
    }
}

private fun writeCanonicalJson(
    value: CanonicalJsonValue,
    output: ByteArrayOutputStream,
) {
    when (value) {
        is CanonicalJsonValue.Object -> {
            output.write('{'.code)
            value.fields
                .sortedWith { left, right -> compareUtf8(left.first, right.first) }
                .forEachIndexed { index, (key, fieldValue) ->
                    if (index > 0) output.write(','.code)
                    writeJsonString(key, output)
                    output.write(':'.code)
                    writeCanonicalJson(fieldValue, output)
                }
            output.write('}'.code)
        }

        is CanonicalJsonValue.Array -> {
            output.write('['.code)
            value.values.forEachIndexed { index, item ->
                if (index > 0) output.write(','.code)
                writeCanonicalJson(item, output)
            }
            output.write(']'.code)
        }

        is CanonicalJsonValue.Text -> {
            writeJsonString(value.value, output)
        }

        is CanonicalJsonValue.Integer -> {
            require(value.value.matches(Regex("-?(0|[1-9][0-9]*)"))) { "Canonical JSON integer is malformed" }
            output.write(value.value.toByteArray(StandardCharsets.US_ASCII))
        }

        is CanonicalJsonValue.BooleanValue -> {
            output.write((if (value.value) "true" else "false").toByteArray(StandardCharsets.US_ASCII))
        }
    }
}

private fun writeJsonString(
    value: String,
    output: ByteArrayOutputStream,
) {
    output.write('"'.code)
    var index = 0
    while (index < value.length) {
        val character = value[index]
        when {
            character == '"' -> {
                output.write("\\\"".toByteArray(StandardCharsets.US_ASCII))
            }

            character == '\\' -> {
                output.write("\\\\".toByteArray(StandardCharsets.US_ASCII))
            }

            character.code < JSON_CONTROL_CODE_LIMIT -> {
                val escaped = "\\u%04x".format(character.code)
                output.write(escaped.toByteArray(StandardCharsets.US_ASCII))
            }

            character.isHighSurrogate() -> {
                if (index + 1 < value.length && value[index + 1].isLowSurrogate()) {
                    output.write(value.substring(index, index + 2).toByteArray(StandardCharsets.UTF_8))
                    index += 1
                } else {
                    output.write("\\u%04x".format(character.code).toByteArray(StandardCharsets.US_ASCII))
                }
            }

            character.isLowSurrogate() -> {
                output.write("\\u%04x".format(character.code).toByteArray(StandardCharsets.US_ASCII))
            }

            else -> {
                output.write(character.toString().toByteArray(StandardCharsets.UTF_8))
            }
        }
        index += 1
    }
    output.write('"'.code)
}
