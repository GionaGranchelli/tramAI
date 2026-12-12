package dev.tramai.policy.internal.collections

private const val UTF8_ASCII_MAX = 0x7f
private const val UTF8_TWO_BYTE_MAX = 0x7ff
private const val UTF8_SURROGATE_PAIR_BYTES = 4
private const val UTF8_THREE_BYTE_LENGTH = 3

/**
 * Measures a string's UTF-8 byte length without allocating, rejecting unpaired surrogates so
 * malformed sequences fail consistently across budget preflight and canonical encoding.
 */
internal fun strictUtf8Length(value: String): Int {
    var length = 0L
    var index = 0
    while (index < value.length) {
        val character = value[index]
        length +=
            when {
                character.code <= UTF8_ASCII_MAX -> {
                    1
                }

                character.code <= UTF8_TWO_BYTE_MAX -> {
                    2
                }

                character.isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate() -> {
                    index += 1
                    UTF8_SURROGATE_PAIR_BYTES
                }

                character.isSurrogate() -> {
                    throw IllegalArgumentException("String contains an unpaired surrogate")
                }

                else -> {
                    UTF8_THREE_BYTE_LENGTH
                }
            }
        require(length <= Int.MAX_VALUE) { "UTF-8 length exceeds the supported range" }
        index += 1
    }
    return length.toInt()
}
