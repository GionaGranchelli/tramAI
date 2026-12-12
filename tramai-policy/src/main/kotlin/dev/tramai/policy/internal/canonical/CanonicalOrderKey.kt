package dev.tramai.policy.internal.canonical

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private const val UNSIGNED_BYTE_MASK = 0xff

internal data class CanonicalOrderKey(
    val bytes: ByteArray,
) : Comparable<CanonicalOrderKey> {
    override fun compareTo(other: CanonicalOrderKey): Int {
        val commonLength = minOf(bytes.size, other.bytes.size)
        for (index in 0 until commonLength) {
            val leftByte = bytes[index].toInt() and UNSIGNED_BYTE_MASK
            val rightByte = other.bytes[index].toInt() and UNSIGNED_BYTE_MASK
            val comparison = leftByte.compareTo(rightByte)
            if (comparison != 0) return comparison
        }
        return bytes.size.compareTo(other.bytes.size)
    }
}

internal fun canonicalOrderKey(value: CanonicalJsonValue): CanonicalOrderKey {
    val bytes = encodeCanonicalJson(value)
    return CanonicalOrderKey(bytes)
}

internal fun compareUtf8(
    left: String,
    right: String,
): Int {
    val leftBytes = left.toByteArray(StandardCharsets.UTF_8)
    val rightBytes = right.toByteArray(StandardCharsets.UTF_8)
    val commonLength = minOf(leftBytes.size, rightBytes.size)
    for (index in 0 until commonLength) {
        val leftByte = leftBytes[index].toInt() and UNSIGNED_BYTE_MASK
        val rightByte = rightBytes[index].toInt() and UNSIGNED_BYTE_MASK
        val comparison = leftByte.compareTo(rightByte)
        if (comparison != 0) return comparison
    }
    return leftBytes.size.compareTo(rightBytes.size)
}

internal fun sha256Digest(
    domain: String,
    content: ByteArray,
): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(domain.toByteArray(StandardCharsets.UTF_8))
    digest.update(content)
    return "sha256:" + digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}
