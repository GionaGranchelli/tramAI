package dev.tramai.core.observation.attempt

import dev.tramai.core.identity.WorkloadDeploymentIdentity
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

/** A payload bound by its trusted producer to the workload registration at capture time. */
public data class ScopedAttemptPayloadRecord(
    public val scope: WorkloadDeploymentIdentity,
    public val registrationVersion: Long,
    public val payload: AttemptPayloadRecord,
)

/** Optional capability of a payload store to retain capture-time authority provenance. */
public interface ScopedTracePayloadStore : TracePayloadStore {
    public fun recordScopedAttemptPayload(record: ScopedAttemptPayloadRecord)

    public fun findScopedAttemptPayload(
        workflowRunId: String,
        invocationId: String,
        attempt: Int,
    ): ScopedAttemptPayloadRecord?
}

/**
 * Thread-safe in-memory [TracePayloadStore] for local/single-node opt-in payload capture.
 */
public class InMemoryTracePayloadStore : ScopedTracePayloadStore {
    private data class Key(
        val workflowRunId: String,
        val invocationId: String,
        val attempt: Int,
    )

    private val entries = ConcurrentHashMap<Key, AttemptPayloadRecord>()
    private val scopedEntries = ConcurrentHashMap<Key, ScopedAttemptPayloadRecord>()

    override fun recordAttemptPayload(record: AttemptPayloadRecord) {
        entries[Key(record.workflowRunId, record.invocationId, record.attempt)] = record
    }

    override fun recordScopedAttemptPayload(record: ScopedAttemptPayloadRecord) {
        require(record.registrationVersion >= 0) { "registrationVersion must be non-negative" }
        val payload =
            record.payload.copy(
                inputMessages = record.payload.inputMessages.toList(),
                toolCalls = record.payload.toolCalls.toList(),
            )
        val key = Key(payload.workflowRunId, payload.invocationId, payload.attempt)
        val previous = scopedEntries.putIfAbsent(key, record.copy(payload = payload))
        require(previous == null || previous == record) { "conflicting scoped payload identity" }
    }

    override fun findScopedAttemptPayload(
        workflowRunId: String,
        invocationId: String,
        attempt: Int,
    ): ScopedAttemptPayloadRecord? = scopedEntries[Key(workflowRunId, invocationId, attempt)]

    override fun findAttemptPayload(
        workflowRunId: String,
        invocationId: String,
        attempt: Int,
    ): AttemptPayloadRecord? = entries[Key(workflowRunId, invocationId, attempt)]
}
