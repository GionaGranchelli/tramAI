package dev.tramai.core.provider

import dev.tramai.core.exception.ProviderException
import dev.tramai.core.exception.ProviderFailureCode
import dev.tramai.core.model.Message
import dev.tramai.core.model.MessageRole
import dev.tramai.core.model.ModelRequest
import dev.tramai.core.observation.ProviderFailureDiagnosticEvent
import dev.tramai.core.observation.ProviderFailureDiagnosticObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.UncheckedIOException
import java.net.ConnectException
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpTimeoutException
import java.util.ResourceBundle
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.test.Test
import kotlin.test.assertFailsWith

class ProviderFailuresTest {
    private val secretFixture = "sk-secret-222 /path/customer/alice SELECT * FROM users bearer-token-xyz"

    @Test
    fun `applyTramaiTimeout copies request timeout onto http request`() {
        val request =
            ModelRequest(
                model = "gpt-5.1-chat-latest",
                messages = listOf(Message(MessageRole.USER, "hello")),
                timeoutMillis = 1_500,
            )

        val httpRequest =
            HttpRequest
                .newBuilder(URI("https://example.com"))
                .applyTramaiTimeout(request)
                .build()

        assertThat(httpRequest.timeout()).hasValueSatisfying { timeout ->
            assertThat(timeout.toMillis()).isEqualTo(1_500)
        }
    }

    @Test
    fun `provider http failure preserves legacy shape and safe metadata`() {
        val error = providerHttpFailure("openai", 429, "secret body", "2")

        assertThat(error.statusCode).isEqualTo(429)
        assertThat(error.retryable).isTrue()
        assertThat(error.retryAfterMillis).isEqualTo(2_000)
        assertThat(error.failureCode).isEqualTo(ProviderFailureCode.HTTP_REJECTED)
        assertThat(error.message).isEqualTo("Provider request failed with HTTP 429")
        assertThat(error.cause).isNull()
    }

    @Test
    fun `provider http failure marks transient statuses as retryable`() {
        assertThat(providerHttpFailure("openai", 429, "body").retryable).isTrue()
    }

    @Test
    fun `provider http failure captures retry after hints`() {
        assertThat(providerHttpFailure("openai", 429, "body", "2").retryAfterMillis).isEqualTo(2_000)
    }

    @Test
    fun `provider http failure marks permanent statuses as non retryable`() {
        assertThat(providerHttpFailure("openai", 401, "body").retryable).isFalse()
    }

    @Test
    fun `provider http failure never exposes the response body in the public exception`() {
        val error = providerHttpFailure("openai", 500, "body $secretFixture")

        assertThat(error.message).isEqualTo("Provider request failed with HTTP 500")
        assertThat(error.message).doesNotContain(secretFixture)
        assertThat(error.cause).isNull()
    }

    @Test
    fun `observed http failure delivers bounded preview and alias`() {
        runBlocking {
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()
            val oversized = "x".repeat(PROVIDER_ERROR_BODY_LIMIT_BYTES + 100)

            val error =
                providerHttpFailureObserved(
                    providerId = "openai",
                    providerAlias = "customer-openai",
                    statusCode = 500,
                    body = oversized,
                    observer = ProviderFailureDiagnosticObserver(events::add),
                )

            assertThat(error.message).isEqualTo("Provider request failed with HTTP 500")
            val event = events.single()
            assertThat(event.providerId).isEqualTo("openai")
            assertThat(event.providerAlias).isEqualTo("customer-openai")
            assertThat(event.statusCode).isEqualTo(500)
            assertThat(event.retryable).isTrue()
            assertThat(event.httpBodyPreview!!.toByteArray()).hasSizeLessThanOrEqualTo(PROVIDER_ERROR_BODY_LIMIT_BYTES)
            assertThat(event.httpBodyPreviewTruncated).isTrue()
            assertThat(event.failure).isNull()
        }
    }

    @Test
    fun `provider http failure delivers a bounded body preview to the diagnostic observer`() {
        runBlocking {
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()

            val error =
                providerHttpFailureObserved(
                    providerId = "openai",
                    statusCode = 429,
                    body = "x".repeat(PROVIDER_ERROR_BODY_LIMIT_BYTES + 100),
                    observer = ProviderFailureDiagnosticObserver(events::add),
                )

            assertThat(error.statusCode).isEqualTo(429)
            assertThat(error.retryable).isTrue()
            assertThat(events.single().httpBodyPreview!!.toByteArray())
                .hasSizeLessThanOrEqualTo(PROVIDER_ERROR_BODY_LIMIT_BYTES)
            assertThat(events.single().httpBodyPreviewTruncated).isTrue()
        }
    }

    @Test
    fun `observed http failure preserves caller truncation flag`() {
        runBlocking {
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()

            providerHttpFailureObserved(
                providerId = "openai",
                statusCode = 429,
                body = "small preview",
                bodyTruncated = true,
                observer = ProviderFailureDiagnosticObserver(events::add),
            )

            assertThat(events.single().httpBodyPreviewTruncated).isTrue()
        }
    }

    @Test
    fun `read error body preview bounds a large single line and retains its prefix`() {
        val input = "useful-prefix:" + "x".repeat(100 * 1024)

        val preview = readErrorBodyPreview(ByteArrayInputStream(input.toByteArray()))

        assertThat(preview.truncated).isTrue()
        assertThat(preview.text).startsWith("useful-prefix:")
        assertThat(preview.text.toByteArray()).hasSizeLessThanOrEqualTo(PROVIDER_ERROR_BODY_LIMIT_BYTES)
    }

    @Test
    fun `read error body preview keeps multibyte utf8 within the byte cap`() {
        val input = "€".repeat(PROVIDER_ERROR_BODY_LIMIT_BYTES + 1)

        val preview = readErrorBodyPreview(ByteArrayInputStream(input.toByteArray()))

        assertThat(preview.truncated).isTrue()
        assertThat(preview.text.toByteArray()).hasSizeLessThanOrEqualTo(PROVIDER_ERROR_BODY_LIMIT_BYTES)
    }

    @Test
    fun `read error body preview rejects negative byte limit`() {
        val input = CountingInputStream("abc".toByteArray())

        assertFailsWith<IllegalArgumentException> {
            readErrorBodyPreview(input, limitBytes = -1)
        }
        assertThat(input.bytesRead).isZero()
    }

    @Test
    fun `read error body preview distinguishes exact limit from one byte over`() {
        val exactPayload = "a".repeat(PROVIDER_ERROR_BODY_LIMIT_BYTES)
        val overPayload = "b".repeat(PROVIDER_ERROR_BODY_LIMIT_BYTES + 1)

        val exact = readErrorBodyPreview(ByteArrayInputStream(exactPayload.toByteArray()))
        val over = readErrorBodyPreview(ByteArrayInputStream(overPayload.toByteArray()))

        assertThat(exact.truncated).isFalse()
        assertThat(exact.text).isEqualTo(exactPayload)
        assertThat(exact.text.toByteArray()).hasSize(PROVIDER_ERROR_BODY_LIMIT_BYTES)
        assertThat(over.truncated).isTrue()
        assertThat(over.text).isEqualTo("b".repeat(PROVIDER_ERROR_BODY_LIMIT_BYTES))
        assertThat(over.text.toByteArray()).hasSize(PROVIDER_ERROR_BODY_LIMIT_BYTES)
    }

    @Test
    fun `read error body preview consumes no more than limit plus sentinel byte`() {
        val input = CountingInputStream(ByteArray(100 * 1024) { 'z'.code.toByte() })

        val preview = readErrorBodyPreview(input)

        assertThat(preview.truncated).isTrue()
        assertThat(input.bytesRead).isEqualTo(PROVIDER_ERROR_BODY_LIMIT_BYTES + 1)
        assertThat(input.closed).isTrue()
    }

    @Test
    fun `transport classifications use fixed messages without causes`() {
        val cases =
            listOf(
                HttpTimeoutException("timeout $secretFixture") to
                    Triple("Provider request timed out", ProviderFailureCode.TIMEOUT, true),
                ConnectException("connect $secretFixture") to
                    Triple("Provider connection failed", ProviderFailureCode.CONNECTION_FAILED, true),
                IOException("io $secretFixture") to Triple("Provider transport failed", ProviderFailureCode.TRANSPORT_FAILED, true),
                IllegalStateException("unexpected $secretFixture") to
                    Triple("Provider request failed", ProviderFailureCode.UNEXPECTED_FAILURE, false),
            )

        cases.forEach { (original, expected) ->
            val error = providerTransportFailure("openai", original)
            assertThat(error.message).isEqualTo(expected.first)
            assertThat(error.failureCode).isEqualTo(expected.second)
            assertThat(error.retryable).isEqualTo(expected.third)
            assertThat(error.message).doesNotContain(secretFixture)
            assertThat(error.cause).isNull()
        }
    }

    @Test
    fun `provider transport failure marks timeout as retryable with fixed message and no cause`() {
        val error = providerTransportFailure("ollama", HttpTimeoutException("timeout $secretFixture"))
        assertThat(error.retryable).isTrue()
        assertThat(error.failureCode).isEqualTo(ProviderFailureCode.TIMEOUT)
        assertThat(error.message).isEqualTo("Provider request timed out")
        assertThat(error.cause).isNull()
    }

    @Test
    fun `provider transport failure marks connection failures as retryable`() {
        val error = providerTransportFailure("anthropic", ConnectException("refused"))
        assertThat(error.retryable).isTrue()
        assertThat(error.failureCode).isEqualTo(ProviderFailureCode.CONNECTION_FAILED)
        assertThat(error.message).isEqualTo("Provider connection failed")
    }

    @Test
    fun `provider transport failure marks io failures as retryable`() {
        val error = providerTransportFailure("openai", IOException("socket closed"))
        assertThat(error.retryable).isTrue()
        assertThat(error.failureCode).isEqualTo(ProviderFailureCode.TRANSPORT_FAILED)
        assertThat(error.message).isEqualTo("Provider transport failed")
    }

    @Test
    fun `unchecked io failure is classified as retryable transport failure and observed`() {
        runBlocking {
            val original = UncheckedIOException(IOException("socket closed"))
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()

            val error =
                providerTransportFailureObserved(
                    "openai",
                    original,
                    ProviderFailureDiagnosticObserver(events::add),
                )

            assertThat(error.failureCode).isEqualTo(ProviderFailureCode.TRANSPORT_FAILED)
            assertThat(error.retryable).isTrue()
            assertThat(error.message).isEqualTo("Provider transport failed")
            assertThat(error.cause).isNull()
            assertThat(events.single().failure).isSameAs(original)
        }
    }

    @Test
    fun `provider transport failure leaves unexpected failures non retryable`() {
        val error = providerTransportFailure("openai", IllegalStateException("boom"))
        assertThat(error.retryable).isFalse()
        assertThat(error.failureCode).isEqualTo(ProviderFailureCode.UNEXPECTED_FAILURE)
        assertThat(error.message).isEqualTo("Provider request failed")
    }

    @Test
    fun `provider transport failure never exposes throwable message and retains no cause`() {
        val error = providerTransportFailure("openai", IOException("connection to $secretFixture refused"))
        assertThat(error.message).doesNotContain(secretFixture)
        assertThat(error.cause).isNull()
    }

    @Test
    fun `untrusted provider exception is sanitized and delivered only to observer`() {
        runBlocking {
            val originalCause = IllegalStateException("cause $secretFixture")
            val original =
                ProviderException(
                    message = "message $secretFixture",
                    cause = originalCause,
                    statusCode = 429,
                    retryable = true,
                    retryAfterMillis = 2_000,
                )
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()

            val result =
                providerTransportFailureObserved(
                    "openai",
                    original,
                    ProviderFailureDiagnosticObserver(events::add),
                )

            assertThat(result).isNotSameAs(original)
            assertThat(result.message).isEqualTo("Provider request failed with HTTP 429")
            assertThat(result.cause).isNull()
            assertThat(result.statusCode).isEqualTo(429)
            assertThat(result.retryable).isTrue()
            assertThat(result.retryAfterMillis).isEqualTo(2_000)
            assertThat(result.failureCode).isEqualTo(ProviderFailureCode.HTTP_REJECTED)
            assertThat(events.single().failure).isSameAs(original)
        }
    }

    @Test
    fun `safe provider failure passes through transport boundary unchanged`() {
        runBlocking {
            val trusted = safeProviderFailure("trusted caller text", ProviderFailureCode.UNEXPECTED_FAILURE)
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()

            val result =
                providerTransportFailureObserved(
                    "openai",
                    trusted,
                    ProviderFailureDiagnosticObserver(events::add),
                )

            assertThat(result).isSameAs(trusted)
            assertThat(events).isEmpty()
        }
    }

    @Test
    fun `original transport throwable reaches only the observer`() {
        runBlocking {
            val original = IOException("raw $secretFixture")
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()

            val result =
                providerTransportFailureObserved(
                    "openai",
                    original,
                    ProviderFailureDiagnosticObserver(events::add),
                )

            assertThat(result.cause).isNull()
            assertThat(events.single().failure).isSameAs(original)
            assertThat(events.single().code).isEqualTo(ProviderFailureCode.TRANSPORT_FAILED)
        }
    }

    @Test
    fun `cancellation input is rethrown without diagnostics`() {
        runBlocking {
            val events = mutableListOf<ProviderFailureDiagnosticEvent>()
            val cancellation = CancellationException("parent cancelled")

            val thrown =
                assertFailsWith<CancellationException> {
                    providerTransportFailureObserved(
                        "openai",
                        cancellation,
                        ProviderFailureDiagnosticObserver(events::add),
                    )
                }

            assertThat(thrown).isSameAs(cancellation)
            assertThat(events).isEmpty()
        }
    }

    @Test
    fun `observer cancellation while job is active leaves provider failure primary`() {
        runBlocking {
            val result =
                async {
                    providerTransportFailureObserved(
                        "openai",
                        IOException("boom"),
                        ProviderFailureDiagnosticObserver { throw CancellationException("observer bug") },
                    )
                }.await()

            assertThat(result.message).isEqualTo("Provider transport failed")
            assertThat(result.cause).isNull()
        }
    }

    @Test
    fun `parent cancellation during observer delivery remains primary`() {
        runBlocking {
            val continued = AtomicBoolean(false)
            val task =
                async {
                    val job = coroutineContext.job
                    providerTransportFailureObserved(
                        "openai",
                        IOException("boom"),
                        ProviderFailureDiagnosticObserver {
                            job.cancel(CancellationException("parent cancelled"))
                            throw CancellationException("observer observed cancellation")
                        },
                    )
                    continued.set(true)
                }

            assertFailsWith<CancellationException> { task.await() }
            assertThat(continued).isFalse()
        }
    }

    @Test
    fun `ordinary observer failure is fail open`() {
        runBlocking {
            val result =
                providerTransportFailureObserved(
                    "openai",
                    IOException("boom"),
                    ProviderFailureDiagnosticObserver { throw IllegalStateException("observer bug") },
                )

            assertThat(result.message).isEqualTo("Provider transport failed")
        }
    }

    @Test
    fun `legacy transport failure rethrows cancellation input unchanged`() {
        val cancellation = CancellationException("parent cancelled")

        val thrown =
            assertFailsWith<CancellationException> {
                providerTransportFailure("openai", cancellation)
            }

        assertThat(thrown).isSameAs(cancellation)
    }

    @Test
    fun `legacy transport failure passes safe factory failures through unchanged`() {
        val trusted = safeProviderFailure("trusted caller text", ProviderFailureCode.UNEXPECTED_FAILURE)

        val result = providerTransportFailure("openai", trusted)

        assertThat(result).isSameAs(trusted)
    }

    @Test
    fun `http failure debug log emits only when debug is loggable`() {
        val logged = mutableListOf<String>()
        val logger =
            object : System.Logger {
                override fun getName(): String = "test"

                override fun isLoggable(level: System.Logger.Level): Boolean = level == System.Logger.Level.DEBUG

                override fun log(
                    level: System.Logger.Level,
                    resourceBundle: ResourceBundle?,
                    msg: String,
                    params: Array<Any?>?,
                ) {
                    logged += msg
                }

                override fun log(
                    level: System.Logger.Level,
                    resourceBundle: ResourceBundle?,
                    msg: String,
                    thrown: Throwable?,
                ) {
                    logged += msg
                }
            }

        logProviderHttpFailureDebug(logger, "openai", 503, "overloaded")
        assertThat(logged).hasSize(1)
        assertThat(logged.single()).contains("HTTP_REJECTED").contains("503").contains("retryable=true")

        // Non-debug-capable logger stays silent.
        val silent =
            object : System.Logger {
                override fun getName(): String = "test"

                override fun isLoggable(level: System.Logger.Level): Boolean = false

                override fun log(
                    level: System.Logger.Level,
                    resourceBundle: ResourceBundle?,
                    msg: String,
                    params: Array<Any?>?,
                ) {
                    // no-op: the DEBUG-capable logger records through its own override
                }

                override fun log(
                    level: System.Logger.Level,
                    resourceBundle: ResourceBundle?,
                    msg: String,
                    thrown: Throwable?,
                ) {
                    // no-op: overload never invoked by logProviderHttpFailureDebug
                }
            }
        logged.clear()
        logProviderHttpFailureDebug(silent, "openai", 503, "overloaded")
        assertThat(logged).isEmpty()

        // Null logger (the legacy default) stays silent too.
        logProviderHttpFailureDebug(null, "openai", 503, "overloaded")
        assertThat(logged).isEmpty()
    }

    @Test
    fun `read error body preview handles a stream that reports zero-length bulk reads`() {
        // An InputStream whose bulk read temporarily reports 0 (count == 0 path)
        // must still drain via single-byte reads without losing or duplicating bytes.
        // Includes a NUL byte (0x00) so a wrong EOF comparison on the single-byte
        // fallback cannot treat real data as end-of-stream. Each zero-length bulk
        // read requires a single-byte fallback before another bulk read so a caller
        // that ignores count == 0 fails immediately instead of spinning without progress.
        val data = byteArrayOf('a'.code.toByte(), 0, 'c'.code.toByte(), 'd'.code.toByte(), 'e'.code.toByte())
        val stream =
            object : InputStream() {
                private var position = 0
                private var awaitingSingleByteRead = false

                override fun read(): Int {
                    awaitingSingleByteRead = false
                    return if (position < data.size) data[position++].toInt() and 0xFF else -1
                }

                override fun read(
                    target: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int {
                    assertThat(awaitingSingleByteRead)
                        .withFailMessage("Repeated zero-length bulk read without single-byte fallback progress")
                        .isFalse()
                    awaitingSingleByteRead = true
                    return 0 // always report zero bulk reads
                }
            }

        val preview = readErrorBodyPreview(stream, limitBytes = 10)

        assertThat(preview.text).isEqualTo("a\u0000cde")
        assertThat(preview.truncated).isFalse()
    }

    @Test
    fun `read error body preview accepts a zero byte limit`() {
        val nonEmpty = CountingInputStream("abc".toByteArray())
        val preview = readErrorBodyPreview(nonEmpty, limitBytes = 0)

        assertThat(preview.text).isEmpty()
        assertThat(preview.truncated).isTrue()
        assertThat(nonEmpty.bytesRead).isEqualTo(1)
        assertThat(nonEmpty.closed).isTrue()

        val empty = CountingInputStream(ByteArray(0))
        val emptyPreview = readErrorBodyPreview(empty, limitBytes = 0)

        assertThat(emptyPreview.text).isEmpty()
        assertThat(emptyPreview.truncated).isFalse()
        assertThat(empty.bytesRead).isZero()
        assertThat(empty.closed).isTrue()
    }

    @Test
    fun `read error body preview trims a multibyte character split by the byte cap`() {
        // (LIMIT-1) ASCII bytes then one euro sign: the cap cuts inside the
        // multibyte character, so naive UTF-8 decoding would overshoot the byte
        // limit and the trim loop must pull it back under while retaining the prefix.
        val prefix = "a".repeat(PROVIDER_ERROR_BODY_LIMIT_BYTES - 1)
        val input = prefix + "€"

        val preview = readErrorBodyPreview(ByteArrayInputStream(input.toByteArray()))

        assertThat(preview.truncated).isTrue()
        assertThat(preview.text).isEqualTo(prefix)
        assertThat(preview.text.toByteArray()).hasSizeLessThanOrEqualTo(PROVIDER_ERROR_BODY_LIMIT_BYTES)
    }

    @Test
    fun `read error body preview trims to empty when split multibyte exceeds positive limit`() {
        // A 3-byte UTF-8 character truncated to 1 byte decodes to U+FFFD (3 UTF-8 bytes),
        // which exceeds limitBytes=1 and must trim down to empty text cleanly.
        val input = CountingInputStream("€".toByteArray(Charsets.UTF_8))

        val preview = readErrorBodyPreview(input, limitBytes = 1)

        assertThat(preview.text).isEmpty()
        assertThat(preview.truncated).isTrue()
        assertThat(input.bytesRead).isEqualTo(2)
        assertThat(input.closed).isTrue()
    }

    @Test
    fun `read error body preview preserves single-byte exact fit and empty positive-limit input`() {
        val exactOne = readErrorBodyPreview(ByteArrayInputStream("a".toByteArray(Charsets.UTF_8)), limitBytes = 1)
        assertThat(exactOne.text).isEqualTo("a")
        assertThat(exactOne.truncated).isFalse()

        val truncatedOne = readErrorBodyPreview(ByteArrayInputStream("ab".toByteArray(Charsets.UTF_8)), limitBytes = 1)
        assertThat(truncatedOne.text).isEqualTo("a")
        assertThat(truncatedOne.truncated).isTrue()

        val emptyPositive = readErrorBodyPreview(ByteArrayInputStream(ByteArray(0)), limitBytes = 16)
        assertThat(emptyPositive.text).isEmpty()
        assertThat(emptyPositive.truncated).isFalse()
    }

    @Test
    fun `read error body preview handles exact multibyte, split two-three-four-byte utf8, and malformed sequences`() {
        val exactMultibyte = "é€😀" // 2 + 3 + 4 = 9 UTF-8 bytes
        val exactPreview =
            readErrorBodyPreview(ByteArrayInputStream(exactMultibyte.toByteArray(Charsets.UTF_8)), limitBytes = 9)
        assertThat(exactPreview.text).isEqualTo(exactMultibyte)
        assertThat(exactPreview.truncated).isFalse()

        // Split 2-byte char at limit 1 -> U+FFFD (3 bytes) exceeds cap -> trims to empty
        val splitTwo = readErrorBodyPreview(ByteArrayInputStream("é".toByteArray(Charsets.UTF_8)), limitBytes = 1)
        assertThat(splitTwo.text).isEmpty()
        assertThat(splitTwo.truncated).isTrue()

        // Split 3-byte char after ASCII prefix at limit 2 -> "a\uFFFD" (4 bytes > 2) -> trims to "a"
        val splitThree = readErrorBodyPreview(ByteArrayInputStream("a€".toByteArray(Charsets.UTF_8)), limitBytes = 2)
        assertThat(splitThree.text).isEqualTo("a")
        assertThat(splitThree.truncated).isTrue()

        // Split 4-byte char after ASCII prefix:
        // - at limit 3: "a\uFFFD" (4 bytes > 3) trims to "a"
        // - at limit 4: "a\uFFFD" (4 bytes <= 4) retains U+FFFD within the byte cap
        val splitFourTrimmed =
            readErrorBodyPreview(ByteArrayInputStream("a😀".toByteArray(Charsets.UTF_8)), limitBytes = 3)
        assertThat(splitFourTrimmed.text).isEqualTo("a")
        assertThat(splitFourTrimmed.truncated).isTrue()

        val splitFourRetained =
            readErrorBodyPreview(ByteArrayInputStream("a😀".toByteArray(Charsets.UTF_8)), limitBytes = 4)
        assertThat(splitFourRetained.text).isEqualTo("a\uFFFD")
        assertThat(splitFourRetained.text.toByteArray(Charsets.UTF_8)).hasSize(4)
        assertThat(splitFourRetained.truncated).isTrue()

        // Malformed UTF-8 byte (0x80) decodes to U+FFFD (3 bytes): trimmed at cap 2, retained at cap 3
        val malformedTrimmed = readErrorBodyPreview(ByteArrayInputStream(byteArrayOf(0x80.toByte())), limitBytes = 2)
        assertThat(malformedTrimmed.text).isEmpty()
        assertThat(malformedTrimmed.truncated).isFalse()

        val malformedRetained = readErrorBodyPreview(ByteArrayInputStream(byteArrayOf(0x80.toByte())), limitBytes = 3)
        assertThat(malformedRetained.text).isEqualTo("\uFFFD")
        assertThat(malformedRetained.truncated).isFalse()
    }

    @Test
    fun `read error body preview closes stream when reading fails`() {
        val closed = AtomicBoolean(false)
        val failingStream =
            object : InputStream() {
                override fun read(): Int = throw IOException("simulated read failure")

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int = throw IOException("simulated bulk read failure")

                override fun close() {
                    closed.set(true)
                }
            }

        assertFailsWith<IOException> {
            readErrorBodyPreview(failingStream, limitBytes = 16)
        }
        assertThat(closed.get()).isTrue()
    }

    private class CountingInputStream(
        bytes: ByteArray,
    ) : InputStream() {
        private val delegate = ByteArrayInputStream(bytes)
        var bytesRead: Int = 0
            private set
        var closed: Boolean = false
            private set

        override fun read(): Int = delegate.read().also { if (it >= 0) bytesRead++ }

        override fun read(
            target: ByteArray,
            offset: Int,
            length: Int,
        ): Int = delegate.read(target, offset, length).also { if (it > 0) bytesRead += it }

        override fun close() {
            closed = true
            delegate.close()
        }
    }
}
