package dev.tramai.policy.identity

private fun requireIdentifier(
    value: String,
    kind: String,
) {
    require(value.isNotBlank()) { "$kind must not be blank" }
    require(value == value.trim()) { "$kind must not have surrounding whitespace" }
    require(value.none(Char::isISOControl)) { "$kind must not contain control characters" }
}

data class PolicyId(
    val value: String,
) {
    init {
        requireIdentifier(value, "PolicyId")
    }
}

data class PolicyRevision(
    val value: String,
) {
    init {
        requireIdentifier(value, "PolicyRevision")
    }
}

data class RuleId(
    val value: String,
) {
    init {
        requireIdentifier(value, "RuleId")
    }
}

data class SchemaId(
    val value: String,
) {
    init {
        requireIdentifier(value, "SchemaId")
    }
}

data class SchemaRevision(
    val value: String,
) {
    init {
        requireIdentifier(value, "SchemaRevision")
    }
}

data class BoundaryId(
    val value: String,
) {
    init {
        requireIdentifier(value, "BoundaryId")
    }
}

data class ScopeNamespace(
    val value: String,
) {
    init {
        requireIdentifier(value, "ScopeNamespace")
    }
}

data class ScopeId(
    val value: String,
) {
    init {
        requireIdentifier(value, "ScopeId")
    }
}

data class FactId(
    val value: String,
) {
    init {
        requireIdentifier(value, "FactId")
    }
}

data class FactSourceId(
    val value: String,
) {
    init {
        requireIdentifier(value, "FactSourceId")
    }
}

data class EnumTypeId(
    val value: String,
) {
    init {
        requireIdentifier(value, "EnumTypeId")
    }
}

data class EnumValueId(
    val value: String,
) {
    init {
        requireIdentifier(value, "EnumValueId")
    }
}

data class ObligationId(
    val value: String,
) {
    init {
        requireIdentifier(value, "ObligationId")
    }
}

data class CapabilityId(
    val value: String,
) {
    init {
        requireIdentifier(value, "CapabilityId")
    }
}

data class ParameterId(
    val value: String,
) {
    init {
        requireIdentifier(value, "ParameterId")
    }
}

/** Content identity only; it does not attest who authorized an artifact. */
data class ArtifactDigest(
    val value: String,
) {
    init {
        require(value.matches(Regex("sha256:[0-9a-f]{64}"))) {
            "ArtifactDigest must use sha256 followed by 64 lowercase hexadecimal digits"
        }
    }
}

/** Exact identity of a host-owned schema; it identifies content, not authority to change it. */
data class PolicySchemaIdentity(
    val id: SchemaId,
    val revision: SchemaRevision,
    val contentDigest: ArtifactDigest,
)

/** Opaque host-owned assignment scope. PAC does not interpret or inherit it. */
data class PolicyScopeRef(
    val namespace: ScopeNamespace,
    val id: ScopeId,
)

/** Reference to a capability registered by the trusted host schema. */
data class CapabilityRef(
    val id: CapabilityId,
)

/** One explicit boundary and opaque scope for a standalone policy evaluation. */
data class EvaluationTarget(
    val scope: PolicyScopeRef,
    val boundary: BoundaryId,
)
