package dev.tramai.spring.sovereign.ops.rest

internal data class TraceMessageDto(
    val role: String,
    val content: String,
)

internal data class TraceToolCallDto(
    val name: String,
    val argumentsJson: String,
    val resultJson: String? = null,
    val policyVerdict: String? = null,
)

internal data class LlmInteractionPayloadDto(
    val invocationId: String,
    val attempt: Int,
    val systemPrompt: String? = null,
    val inputMessages: List<TraceMessageDto> = emptyList(),
    val rawOutput: String? = null,
    val parsedStructuredOutput: String? = null,
    val structuredValidationError: String? = null,
    val toolCalls: List<TraceToolCallDto> = emptyList(),
    val redacted: Boolean = false,
)

internal data class TracePayloadResponse(
    val status: String,
    val workflowRunId: String,
    val invocationId: String,
    val attempt: Int,
    val payload: LlmInteractionPayloadDto? = null,
    val reasonCode: String? = null,
)

internal fun interface TracePayloadStore {
    fun findAttemptPayload(
        workflowRunId: String,
        invocationId: String,
        attempt: Int,
    ): LlmInteractionPayloadDto?
}
