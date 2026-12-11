package dev.tramai.policy.schema.factory

import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.SchemaId
import dev.tramai.policy.identity.SchemaRevision
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent

private const val SHA_256_HEX_LENGTH = 64

/** Host-facing construction helper that computes, rather than accepts, the schema content digest. */
object PolicySchemaFactory {
    @JvmStatic
    fun create(
        id: SchemaId,
        revision: SchemaRevision,
        content: PolicySchemaContent,
    ): PolicySchema {
        val placeholder = ArtifactDigest("sha256:" + "0".repeat(SHA_256_HEX_LENGTH))
        val provisional = PolicySchema(PolicySchemaIdentity(id, revision, placeholder), content)
        val computedIdentity =
            provisional.identity.copy(contentDigest = PolicyCanonicalization.schemaDigest(provisional))
        val schema = PolicySchema(computedIdentity, content)
        PolicyCanonicalization.schemaArtifactBytes(schema)
        return schema
    }
}
