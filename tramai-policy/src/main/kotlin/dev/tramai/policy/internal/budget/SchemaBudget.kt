package dev.tramai.policy.internal.budget

import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicySchema

/** Descriptor identifier count ceiling derivable from the artifact byte budget. */
private const val MAX_SCHEMA_ENTRY_COUNT: Int = PolicyResourceLimits.MAX_ARTIFACT_BYTES / 8

/** Rejects inputs whose mandatory descriptor identifiers alone exceed the artifact budget. */
internal fun checkSchemaBudget(schema: PolicySchema) {
    var bytes = 0L
    var entries = 0L

    fun identifier(value: String) {
        require(value.length <= PolicyResourceLimits.MAX_IDENTIFIER_UTF8_BYTES) { "Identifier exceeds limit" }
        val size = value.toByteArray(Charsets.UTF_8).size
        require(size <= PolicyResourceLimits.MAX_IDENTIFIER_UTF8_BYTES) { "Identifier exceeds limit" }
        bytes += size
        entries++
        require(bytes <= PolicyResourceLimits.MAX_ARTIFACT_BYTES && entries <= MAX_SCHEMA_ENTRY_COUNT) {
            "Schema exceeds artifact budget"
        }
    }
    identifier(schema.identity.id.value)
    identifier(schema.identity.revision.value)
    schema.supportedBoundaries.forEach { identifier(it.value) }
    schema.facts.forEach { fact ->
        identifier(fact.id.value)
        fact.acceptedSources.forEach { identifier(it.value) }
        fact.supportedBoundaries.forEach { identifier(it.value) }
    }
    schema.enums.forEach { descriptor ->
        identifier(descriptor.id.value)
        descriptor.valueIds.forEach { identifier(it.value) }
    }
    schema.obligations.forEach { obligation ->
        identifier(obligation.id.value)
        identifier(obligation.capability.id.value)
        obligation.supportedBoundaries.forEach { identifier(it.value) }
        obligation.parameters.forEach { identifier(it.id.value) }
    }
}
