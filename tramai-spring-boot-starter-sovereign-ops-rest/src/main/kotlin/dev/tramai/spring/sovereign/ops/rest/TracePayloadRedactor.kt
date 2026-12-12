package dev.tramai.spring.sovereign.ops.rest

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

/**
 * Redacts secret-shaped tokens from trace payloads before they cross the REST boundary.
 * Always marks [LlmInteractionPayloadDto.redacted] when any field was masked.
 */
internal object TracePayloadRedactor {
    private val mapper = ObjectMapper()
    private val credentialKey =
        Regex(
            "(?i)^(?:(?:access|refresh|client|auth|private|api|secret)[_-]?)?" +
                "(?:key|password|secret|token|authorization)$",
        )

    private val secretPatterns =
        listOf(
            Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]{8,}"""),
            Regex("""(?i)\b(sk-[A-Za-z0-9_-]{8,})\b"""),
            Regex("""(?i)((?:api[_-]?key|password|secret|token)\s*[:=]\s*["']?)[^\s"',}]+"""),
        )

    private fun redactJsonKeys(node: JsonNode): Boolean {
        var changed = false
        if (node is ObjectNode) {
            val names = node.fieldNames().asSequence().toList()
            for (name in names) {
                if (credentialKey.matches(name)) {
                    node.put(name, "[REDACTED]")
                    changed = true
                } else if (redactJsonKeys(node.get(name))) {
                    changed = true
                }
            }
        } else if (node.isArray) {
            for (item in node) if (redactJsonKeys(item)) changed = true
        }
        return changed
    }

    fun redact(payload: LlmInteractionPayloadDto): LlmInteractionPayloadDto {
        var anyRedacted = payload.redacted

        fun scrub(text: String?): String? {
            if (text == null) return null
            var result: String = text
            val json =
                try {
                    mapper.readTree(text)
                } catch (_: JsonProcessingException) {
                    null
                }
            if (json != null && redactJsonKeys(json)) {
                anyRedacted = true
                result = mapper.writeValueAsString(json)
            }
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
