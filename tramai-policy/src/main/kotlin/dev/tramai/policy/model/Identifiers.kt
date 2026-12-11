package dev.tramai.policy.model

import java.util.regex.Pattern

private val identifierPattern = Pattern.compile("[^\\p{Cntrl}]+")

private fun requireIdentifier(value: String, kind: String) {
    require(value.isNotBlank()) { "$kind must not be blank" }
    require(value == value.trim()) { "$kind must not have surrounding whitespace" }
    require(identifierPattern.matcher(value).matches()) { "$kind must not contain control characters" }
}

@JvmInline value class PolicyId(val value: String) { init { requireIdentifier(value, "PolicyId") } }
@JvmInline value class PolicyRevision(val value: String) { init { requireIdentifier(value, "PolicyRevision") } }
@JvmInline value class RuleId(val value: String) { init { requireIdentifier(value, "RuleId") } }
@JvmInline value class SchemaId(val value: String) { init { requireIdentifier(value, "SchemaId") } }
@JvmInline value class SchemaRevision(val value: String) { init { requireIdentifier(value, "SchemaRevision") } }
@JvmInline value class BoundaryId(val value: String) { init { requireIdentifier(value, "BoundaryId") } }
@JvmInline value class ScopeNamespace(val value: String) { init { requireIdentifier(value, "ScopeNamespace") } }
@JvmInline value class ScopeId(val value: String) { init { requireIdentifier(value, "ScopeId") } }
@JvmInline value class FactId(val value: String) { init { requireIdentifier(value, "FactId") } }
@JvmInline value class FactSourceId(val value: String) { init { requireIdentifier(value, "FactSourceId") } }
@JvmInline value class EnumTypeId(val value: String) { init { requireIdentifier(value, "EnumTypeId") } }
@JvmInline value class EnumValueId(val value: String) { init { requireIdentifier(value, "EnumValueId") } }
@JvmInline value class ObligationId(val value: String) { init { requireIdentifier(value, "ObligationId") } }
@JvmInline value class CapabilityId(val value: String) { init { requireIdentifier(value, "CapabilityId") } }
@JvmInline value class CapabilityRevision(val value: String) { init { requireIdentifier(value, "CapabilityRevision") } }
@JvmInline value class ParameterId(val value: String) { init { requireIdentifier(value, "ParameterId") } }

/** Content identity only; it does not attest who authorized an artifact. */
@JvmInline
value class ArtifactDigest(val value: String) {
    init {
        require(value.matches(Regex("sha256:[0-9a-f]{64}"))) {
            "ArtifactDigest must use sha256 followed by 64 lowercase hexadecimal digits"
        }
    }
}
