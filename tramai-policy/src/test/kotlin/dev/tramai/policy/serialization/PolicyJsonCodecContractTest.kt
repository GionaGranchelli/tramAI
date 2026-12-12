package dev.tramai.policy.serialization

import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicyRevision
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.identity.SchemaId
import dev.tramai.policy.identity.SchemaRevision
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigInteger

class PolicyJsonCodecContractTest {
    private val codec = PolicyJsonCodec()
    private val boundary = BoundaryId("provider")

    private fun schema() =
        PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(listOf(boundary), emptyList(), emptyList(), emptyList(), PolicyScalarBounds.DEFAULT),
        )

    private fun definition(
        condition: dev.tramai.policy.expression.PolicyExpression<Boolean> =
            Equal(
                FactRef(
                    dev.tramai.policy.identity
                        .FactId("data.age"),
                    IntegerPolicyType.INTEGER,
                ),
                Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            ),
    ) = PolicyDefinition(
        PolicyId("policy"),
        PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
        PolicyRevision("1"),
        schema().identity,
        listOf(PolicyRule(RuleId("r1"), boundary, condition, listOf(Deny))),
    )

    @Test
    fun `encode then decode round-trips a policy definition losslessly`() {
        val original = definition()
        val bytes = codec.encode(original)
        val decoded = codec.decode(bytes)
        assertThat(decoded).isEqualTo(original)
    }

    @Test
    fun `decode rejects a byte-order mark`() {
        val bytes = ("\uFEFF" + codec.encode(definition()).toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
        assertThatThrownBy { codec.decode(bytes) }
            .isInstanceOf(PolicyCodecException::class.java)
            .hasMessageContaining("byte-order mark")
    }

    @Test
    fun `decode rejects malformed UTF-8`() {
        // 0xC3 0x28 is an invalid UTF-8 sequence.
        assertThatThrownBy { codec.decode(byteArrayOf(0xC3.toByte(), 0x28)) }
            .isInstanceOf(PolicyCodecException::class.java)
            .hasMessageContaining("UTF-8")
    }

    @Test
    fun `decode rejects trailing tokens after the top-level value`() {
        val bytes = (codec.encode(definition()).toString(Charsets.UTF_8) + " {}").toByteArray(Charsets.UTF_8)
        assertThatThrownBy { codec.decode(bytes) }
            .isInstanceOf(PolicyCodecException::class.java)
            .hasMessageContaining("trailing tokens")
    }

    @Test
    fun `decode rejects duplicate object keys`() {
        val json =
            """{"policyId":"a","policyId":"b","revision":"1","scope":{"namespace":"n","id":"i"},""" +
                """"schemaIdentity":{"id":"s","revision":"v","contentDigest":"sha256:"+"0".repeat(64)},"rules":[]}"""
        assertThatThrownBy { codec.decode(json.toByteArray(Charsets.UTF_8)) }
            .isInstanceOf(PolicyCodecException::class.java)
            .hasMessageContaining("duplicate object key")
    }

    @Test
    fun `decode rejects an unknown field`() {
        val encoded = codec.encode(definition()).toString(Charsets.UTF_8)
        // Inject an unknown field into the top-level object.
        val tampered = encoded.replaceFirst("{", """{"evil":true,""")
        assertThatThrownBy { codec.decode(tampered.toByteArray(Charsets.UTF_8)) }
            .isInstanceOf(PolicyCodecException::class.java)
            .hasMessageContaining("unknown field")
    }

    @Test
    fun `decode rejects an unknown expression node discriminator`() {
        val encoded = codec.encode(definition()).toString(Charsets.UTF_8)
        val tampered = encoded.replace("\"LITERAL\"", "\"UNKNOWN_NODE\"")
        assertThatThrownBy { codec.decode(tampered.toByteArray(Charsets.UTF_8)) }
            .isInstanceOf(PolicyCodecException::class.java)
            .hasMessageContaining("unknown")
    }

    @Test
    fun `decode rejects a malformed number`() {
        // A number with a leading zero is malformed exact JSON; the strict reader rejects it.
        val json = """{"value":01}"""
        assertThatThrownBy { StrictJsonReader(json).readDocument() }
            .isInstanceOf(PolicyCodecException::class.java)
            .hasMessageContaining("malformed number")
    }

    @Test
    fun `encode produces the canonical policy artifact bytes`() {
        val original = definition()
        assertThat(codec.encode(original)).isEqualTo(PolicyCanonicalization.policyArtifactBytes(original))
    }

    @Test
    fun `decode of a string-literal policy round-trips`() {
        val condition =
            Equal(
                FactRef(
                    dev.tramai.policy.identity
                        .FactId("data.name"),
                    StringPolicyType.STRING,
                ),
                Literal("ada", StringPolicyType.STRING),
            )
        val original = definition(condition)
        assertThat(codec.decode(codec.encode(original))).isEqualTo(original)
    }

    @Test
    fun `decode rejects a corrupted artifact that does not re-encode to canonical bytes`() {
        val bytes = codec.encode(definition())
        // Flip one byte inside the policy identifier region; the document may still parse, but the
        // decoded definition will not re-encode to the original canonical bytes.
        val corrupted = bytes.copyOf()
        val target = corrupted.indexOf('"'.code.toByte()) + 1
        corrupted[target] = (corrupted[target].toInt() xor 0x01).toByte()
        assertThatThrownBy { codec.decode(corrupted) }.isInstanceOf(PolicyCodecException::class.java)
    }
}
