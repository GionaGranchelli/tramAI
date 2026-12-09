@file:OptIn(dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi::class)

package dev.tramai.core.provider.transport

import dev.tramai.core.time.defaultRuntimeClock
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Parses an HTTP `Retry-After` header value into a retry delay in milliseconds.
 *
 * Accepts:
 * - a non-negative integer number of seconds (`Retry-After: 120`);
 * - an RFC-1123 HTTP-date (`Retry-After: Wed, 21 Oct 2026 07:28:00 GMT`),
 *   evaluated against the supplied [clock] so tests are deterministic.
 *
 * Returns:
 * - `0` for a date in the past (retry immediately);
 * - `null` for a malformed value, a blank value, or a negative number of
 *   seconds (no retry-after information).
 */
@ExperimentalProviderTransportApi
fun parseRetryAfterMillis(
    value: String?,
    clock: Clock = defaultRuntimeClock(),
): Long? {
    val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val seconds = trimmed.toLongOrNull()
    return if (seconds == null) {
        parseRetryDateDelay(trimmed, clock)
    } else {
        // Check before converting to milliseconds so large values cannot overflow.
        seconds.takeIf { it in 0..Long.MAX_VALUE / 1_000 }?.times(1_000)
    }
}

private fun parseRetryDateDelay(
    value: String,
    clock: Clock,
): Long? =
    runCatching {
        Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC).parse(value))
    }.getOrNull()?.let { retryAt ->
        (retryAt.toEpochMilli() - clock.millis()).coerceAtLeast(0L)
    }
