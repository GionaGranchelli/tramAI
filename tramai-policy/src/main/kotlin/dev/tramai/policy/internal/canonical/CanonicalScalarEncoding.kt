package dev.tramai.policy.internal.canonical

import java.time.Duration
import java.time.Instant

internal fun instantValue(value: Instant): CanonicalJsonValue =
    canonicalObject(
        "epochSeconds" to canonicalInteger(value.epochSecond),
        "nanoseconds" to canonicalInteger(value.nano.toLong()),
    )

internal fun durationValue(value: Duration): CanonicalJsonValue =
    canonicalObject(
        "seconds" to canonicalInteger(value.seconds),
        "nanoseconds" to canonicalInteger(value.nano.toLong()),
    )

internal fun sortedStrings(values: Collection<String>): List<CanonicalJsonValue> {
    val sorted = values.sortedWith(::compareUtf8)
    return sorted.map(::canonicalText)
}

internal fun sortCanonicalValues(values: List<CanonicalJsonValue>): List<CanonicalJsonValue> =
    values.map { canonicalOrderKey(it) to it }.sortedBy { it.first }.map { it.second }

internal fun <T> compareByUtf8(selector: (T) -> String): Comparator<T> =
    Comparator { left, right ->
        compareUtf8(selector(left), selector(right))
    }
