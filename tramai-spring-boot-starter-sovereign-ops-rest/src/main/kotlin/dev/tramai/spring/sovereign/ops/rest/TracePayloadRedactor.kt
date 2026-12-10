package dev.tramai.spring.sovereign.ops.rest

/**
 * Redacts secret-shaped tokens from trace payloads before they cross the REST boundary.
 * Always marks [LlmInteractionPayloadDto.redacted] when any field was masked.
 */
internal object TracePayloadRedactor {
    private val secretPatterns =
        listOf(
            Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]{8,}"""),
            Regex("""(?i)\b(sk-[A-Za-z0-9_-]{8,})\b"""),
            Regex("""(?i)((?:api[_-]?key|password|secret|token)\s*[:=]\s*["']?)[^\s"',}]+"""),
        )

    fun redact(payload: LlmInteractionPayloadDto): LlmInteractionPayloadDto {
        var anyRedacted = payload.redacted

        fun scrub(text: String?): String? {
            if (text == null) return null
            var result: String = text
            for (pattern in secretPatterns) {
                if (pattern.containsMatchIn(result)) {
                    anyRedacted = true
                    result =
                        pattern.replace(result) { match ->
                            if (match.groupValues.size > 1 && match.groupValues[1].isNotEmpty() &&
                                !match.groupValues[1].startsWith("sk-", ignoreCase = true)
                            ) {
                                "${match.groupValues[1]}[REDACTED]"
                            } else {
                                "[REDACTED]"
                            }
                        }
                }
            }
            return result
        }

        val cleanMessages =
            payload.inputMessages.map { msg ->
                msg.copy(content = scrub(msg.content) ?: "")
            }
        val cleanToolCalls =
            payload.toolCalls.map { tc ->
                tc.copy(
                    argumentsJson = scrub(tc.argumentsJson) ?: "",
                    resultJson = scrub(tc.resultJson),
                )
            }
        return payload.copy(
            systemPrompt = scrub(payload.systemPrompt),
            inputMessages = cleanMessages,
            rawOutput = scrub(payload.rawOutput),
            parsedStructuredOutput = scrub(payload.parsedStructuredOutput),
            structuredValidationError = scrub(payload.structuredValidationError),
            toolCalls = cleanToolCalls,
            redacted = anyRedacted,
        )
    }
}
