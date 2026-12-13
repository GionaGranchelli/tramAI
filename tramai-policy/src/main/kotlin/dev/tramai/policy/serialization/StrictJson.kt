package dev.tramai.policy.serialization

/**
 * A minimal, strict JSON reader for the policy codec.
 *
 * It is deliberately narrow: it parses the canonical JSON subset the codec emits and rejects every
 * deviation the codec contract forbids — a leading byte-order mark (checked by the codec), duplicate
 * object keys, trailing tokens after the top-level value, malformed or non-exact numbers, and
 * unterminated strings or structures. It performs no coercion and silently ignores no field; the
 * decoder layer enforces the schema.
 *
 * This parser exists only because the policy module is framework-agnostic and carries no JSON
 * dependency; it is not a general-purpose JSON library. String and escape parsing live in
 * [JsonStringScanner]; field access lives in [JsonFields].
 */
internal class StrictJsonReader(
    val input: String,
    private val budget: BoundedDecodeBudget = BoundedDecodeBudget(),
) {
    var position = 0

    private val strings = JsonStringScanner(this)
    private val numbers = JsonNumberScanner(this)

    sealed interface Value {
        class JsonObject(
            val fields: Map<String, Value>,
        ) : Value

        class JsonArray(
            val elements: List<Value>,
        ) : Value

        class JsonString(
            val value: String,
        ) : Value

        class JsonNumber(
            val text: String,
        ) : Value

        class JsonBoolean(
            val value: Boolean,
        ) : Value

        data object JsonNull : Value
    }

    fun readDocument(): Value {
        skipWhitespace()
        val value = readValue()
        skipWhitespace()
        if (position != input.length) {
            fail("trailing tokens after the top-level JSON value")
        }
        return value
    }

    private fun readValue(): Value {
        skipWhitespace()
        if (position >= input.length) {
            fail("unexpected end of JSON input")
        }
        budget.enter()
        try {
            return readValueUncounted()
        } finally {
            budget.exit()
        }
    }

    private fun readValueUncounted(): Value =
        when (val character = input[position]) {
            '{' -> {
                readObject()
            }

            '[' -> {
                readArray()
            }

            '"' -> {
                Value.JsonString(strings.readString())
            }

            't' -> {
                readLiteral("true", Value.JsonBoolean(true))
            }

            'f' -> {
                readLiteral("false", Value.JsonBoolean(false))
            }

            'n' -> {
                readLiteral("null", Value.JsonNull)
            }

            else -> {
                if (character == '-' || character.isDigit()) {
                    numbers.readNumber()
                } else {
                    fail("unexpected character '$character' at position $position")
                }
            }
        }

    private fun readObject(): Value.JsonObject {
        expect('{')
        val fields = ArrayList<Pair<String, Value>>()
        // Bounded O(1) duplicate-key lookup via a key set (avoids a linear rescan per key).
        val seenKeys = HashSet<String>()
        skipWhitespace()
        if (peek() == '}') {
            position++
            return Value.JsonObject(fields.toMap())
        }
        while (true) {
            skipWhitespace()
            val key = strings.readString()
            if (!seenKeys.add(key)) {
                fail("duplicate object key '$key'")
            }
            skipWhitespace()
            expect(':')
            fields += (key to readValue())
            skipWhitespace()
            when (peek()) {
                ',' -> {
                    position++
                }

                '}' -> {
                    position++
                    return Value.JsonObject(fields.toMap())
                }

                else -> {
                    fail("expected ',' or '}' in object at position $position")
                }
            }
        }
    }

    private fun readArray(): Value.JsonArray {
        expect('[')
        val elements = ArrayList<Value>()
        skipWhitespace()
        if (peek() == ']') {
            position++
            return Value.JsonArray(elements)
        }
        while (true) {
            elements += readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> {
                    position++
                }

                ']' -> {
                    position++
                    return Value.JsonArray(elements)
                }

                else -> {
                    fail("expected ',' or ']' in array at position $position")
                }
            }
        }
    }

    private fun readLiteral(
        literal: String,
        value: Value,
    ): Value {
        if (!input.startsWith(literal, position)) {
            fail("invalid literal at position $position")
        }
        position += literal.length
        return value
    }

    fun skipWhitespace() {
        while (position < input.length && input[position].isJsonWhitespace()) {
            position++
        }
    }

    fun peek(): Char? = if (position < input.length) input[position] else null

    fun expect(expected: Char) {
        if (peek() != expected) {
            fail("expected '$expected' at position $position")
        }
        position++
    }
}

/** Reads JSON string literals and escape sequences from a [StrictJsonReader]'s shared cursor. */
internal class JsonStringScanner(
    private val reader: StrictJsonReader,
) {
    private val input: String get() = reader.input
    private var position: Int
        get() = reader.position
        set(value) {
            reader.position = value
        }

    fun readString(): String {
        reader.expect('"')
        val builder = StringBuilder()
        while (true) {
            if (position >= input.length) {
                fail("unterminated string")
            }
            val character = input[position]
            when {
                character == '"' -> {
                    position++
                    return builder.toString()
                }

                character == '\\' -> {
                    readEscape(builder)
                }

                character < ' ' -> {
                    fail("unescaped control character in string at position $position")
                }

                else -> {
                    builder.append(character)
                    position++
                }
            }
        }
    }

    private fun readEscape(builder: StringBuilder) {
        position++ // consume the backslash
        if (position >= input.length) {
            fail("unterminated escape sequence")
        }
        when (val escaped = input[position]) {
            '"', '\\', '/' -> builder.append(escaped)
            'b' -> builder.append('\b')
            'f' -> builder.append('\u000C')
            'n' -> builder.append('\n')
            'r' -> builder.append('\r')
            't' -> builder.append('\t')
            'u' -> readUnicodeEscape(builder)
            else -> fail("invalid escape '\\$escaped' at position $position")
        }
        position++
    }

    private fun readUnicodeEscape(builder: StringBuilder) {
        // Surrogate pairs are combined; unpaired surrogates are rejected by the caller's strict UTF-8 check.
        val high = readHex4()
        if (high !in SURROGATE_HIGH_MIN..SURROGATE_HIGH_MAX || !startsLowSurrogateEscape()) {
            builder.append(high.toChar())
            return
        }
        position += 2
        val low = readHex4()
        if (low !in SURROGATE_LOW_MIN..SURROGATE_LOW_MAX) {
            fail("invalid surrogate pair at position $position")
        }
        builder.appendCodePoint(
            SUPPLEMENTARY_OFFSET + ((high - SURROGATE_HIGH_MIN) shl SURROGATE_SHIFT) + (low - SURROGATE_LOW_MIN),
        )
    }

    private fun startsLowSurrogateEscape(): Boolean = at(position + 1) == '\\' && at(position + 2) == 'u'

    private fun at(offset: Int): Char? = if (offset < input.length) input[offset] else null

    private fun readHex4(): Int {
        if (position + HEX_DIGITS > input.length) {
            fail("truncated unicode escape at position $position")
        }
        val hex = input.substring(position, position + HEX_DIGITS)
        val value = hex.toIntOrNull(HEX_RADIX) ?: fail("invalid unicode escape '$hex' at position $position")
        position += HEX_DIGITS
        return value
    }

    private fun fail(message: String): Nothing = throw PolicyCodecException(message)

    private companion object {
        const val SURROGATE_HIGH_MIN = 0xD800
        const val SURROGATE_HIGH_MAX = 0xDBFF
        const val SURROGATE_LOW_MIN = 0xDC00
        const val SURROGATE_LOW_MAX = 0xDFFF
        const val SUPPLEMENTARY_OFFSET = 0x10000
        const val HEX_DIGITS = 4
        const val HEX_RADIX = 16
        const val SURROGATE_SHIFT = 10
    }
}

private fun Char.isJsonWhitespace(): Boolean = this == ' ' || this == '\t' || this == '\n' || this == '\r'

internal fun fail(message: String): Nothing = throw PolicyCodecException(message)

/** Raised when the codec rejects input or produces an invalid structure. */
public class PolicyCodecException(
    message: String,
) : IllegalArgumentException(message)

/** Reads exact JSON numbers from a [StrictJsonReader]'s shared cursor, rejecting malformed forms. */
internal class JsonNumberScanner(
    private val reader: StrictJsonReader,
) {
    private val input: String get() = reader.input
    private var position: Int
        get() = reader.position
        set(value) {
            reader.position = value
        }

    internal fun readNumber(): StrictJsonReader.Value.JsonNumber {
        val start = position
        if (peek() == '-') {
            position++
        }
        readIntegerPart(start)
        readFractionPart(start)
        readExponentPart(start)
        val text = input.substring(start, position)
        // Early scalar magnitude check: reject an oversized exact number before the model decoder
        // constructs a BigInteger/BigDecimal from it.
        val digitCount = text.count { it.isDigit() }
        if (digitCount > BoundedDecodeBudget.MAX_SCALAR_DIGITS) {
            fail("policy artifact scalar content exceeds the decode budget")
        }
        return StrictJsonReader.Value.JsonNumber(text)
    }

    private fun readIntegerPart(start: Int) {
        if (peek() == '0') {
            position++
            if (peek()?.isDigit() == true) {
                fail("malformed number with leading zero at position $start")
            }
        } else if (peek()?.isDigit() == true) {
            while (peek()?.isDigit() == true) {
                position++
            }
        } else {
            fail("malformed number at position $start")
        }
    }

    private fun readFractionPart(start: Int) {
        if (peek() != '.') {
            return
        }
        position++
        if (peek()?.isDigit() != true) {
            fail("malformed number fraction at position $start")
        }
        while (peek()?.isDigit() == true) {
            position++
        }
    }

    private fun readExponentPart(start: Int) {
        if (peek() != 'e' && peek() != 'E') {
            return
        }
        position++
        if (peek() == '+' || peek() == '-') {
            position++
        }
        if (peek()?.isDigit() != true) {
            fail("malformed number exponent at position $start")
        }
        while (peek()?.isDigit() == true) {
            position++
        }
    }

    private fun peek(): Char? = if (position < input.length) input[position] else null

    private fun fail(message: String): Nothing = throw PolicyCodecException(message)
}
