package dev.tramai.core.observation.attempt

import java.util.concurrent.ConcurrentHashMap

/**
 * Single message captured as part of an opt-in LLM attempt payload.
 */
public data class TraceMessageRecord(
    public val role: String,
    public val content: String,
)

/**
 * Single tool call captured as part of an opt-in LLM attempt payload.
 */
public data class TraceToolCallRecord(
    public val name: String,
    public val argumentsJson: String,
    public val resultJson: String? = null,
    public val policyVerdict: String? = null,
)

/**
 * Opt-in sensitive prompt/completion/tool payload for a single model attempt.
 *
 * Implementations and producers must only record this when payload capture is
 * explicitly enabled, and must redact secrets/credentials before exposure.
 */
public data class AttemptPayloadRecord(
    public val workflowRunId: String,
    public val invocationId: String,
    public val attempt: Int,
    public val systemPrompt: String? = null,
    public val inputMessages: List<TraceMessageRecord> = emptyList(),
    public val rawOutput: String? = null,
    public val parsedStructuredOutput: String? = null,
    public val structuredValidationError: String? = null,
    public val toolCalls: List<TraceToolCallRecord> = emptyList(),
    public val redacted: Boolean = false,
)

/**
 * Public producer/reader SPI for opt-in model-attempt interaction payloads.
 */
public interface TracePayloadStore {
    public fun recordAttemptPayload(record: AttemptPayloadRecord)

    public fun findAttemptPayload(
        workflowRunId: String,
        invocationId: String,
        attempt: Int,
    ): AttemptPayloadRecord?
}

/**
 * Thread-safe in-memory [TracePayloadStore] for local/single-node opt-in payload capture.
 */
public class InMemoryTracePayloadStore : TracePayloadStore {
    private data class Key(
        val workflowRunId: String,
        val invocationId: String,
        val attempt: Int,
    )

    private val entries = ConcurrentHashMap<Key, AttemptPayloadRecord>()

    override fun recordAttemptPayload(record: AttemptPayloadRecord) {
        entries[Key(record.workflowRunId, record.invocationId, record.attempt)] = record
    }

    override fun findAttemptPayload(
        workflowRunId: String,
        invocationId: String,
        attempt: Int,
    ): AttemptPayloadRecord? = entries[Key(workflowRunId, invocationId, attempt)]
}
