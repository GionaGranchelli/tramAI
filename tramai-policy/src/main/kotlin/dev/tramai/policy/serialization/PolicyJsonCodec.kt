package dev.tramai.policy.serialization

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.InSet
import dev.tramai.policy.expression.IsPresent
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.Not
import dev.tramai.policy.expression.NotEqual
import dev.tramai.policy.expression.Or
import dev.tramai.policy.expression.OrderedComparison
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicyRevision
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.identity.SchemaId
import dev.tramai.policy.identity.SchemaRevision
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.internal.canonical.compareByUtf8
import dev.tramai.policy.internal.canonical.compareUtf8
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.ObligationParameterDescriptor
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.serialization.requireArray
import dev.tramai.policy.serialization.requireBoolean
import dev.tramai.policy.serialization.requireField
import dev.tramai.policy.serialization.requireNoUnknownFields
import dev.tramai.policy.serialization.requireNumberText
import dev.tramai.policy.serialization.requireObject
import dev.tramai.policy.serialization.requireString
import dev.tramai.policy.serialization.requireText
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant

/**
 * The experimental PAC-2E policy codec.
 *
 * [encode] produces the canonical policy artifact bytes via the single canonicalization owner;
 * [decode] reverses that canonical form into an unvalidated [PolicyDefinition]. Decoding never
 * validates or authorizes a policy: the decoded definition must pass through the same validator as
 * any other source. Strict decode rejects malformed UTF-8 surfaces, a byte-order mark, duplicate
 * object keys, unknown fields, unknown node/type discriminators, executable JVM class names,
 * trailing tokens, malformed exact numbers, invalid enum encodings and over-limit input, and it
 * coerces nothing and silently ignores no field.
 *
 * JSON compatibility is experimental; passing the foundation round-trip does not imply runtime
 * enforcement or advanced-node support.
 */
public class PolicyJsonCodec {
    /**
     * Encodes one policy definition to its canonical artifact bytes by delegating to the guarded
     * canonicalization entry point, which owns the byte cap and the canonical encoding authority.
     */
    public fun encode(definition: PolicyDefinition): ByteArray = PolicyCanonicalization.policyArtifactBytes(definition)

    /**
     * Decodes canonical policy artifact bytes into an unvalidated [PolicyDefinition]. A successful
     * decode is not semantic validation; callers must validate the result.
     */
    public fun decode(bytes: ByteArray): PolicyDefinition {
        rejectOversizedArtifact(bytes)
        val text = decodeStrictUtf8(bytes)
        requireNoByteOrderMark(text)
        val document = StrictJsonReader(text, BoundedDecodeBudget()).readDocument()
        val definition = canonicalizeDecoded(PolicyDecoder(document).definition())
        // Round-trip guard: re-encoding the decoded definition must reproduce the canonical bytes.
        val reEncoded = encode(definition)
        if (!reEncoded.contentEquals(bytes)) {
            throw PolicyCodecException("decoded policy does not re-encode to the canonical artifact bytes")
        }
        return definition
    }

    /**
     * Returns a definition whose lists and maps are in the same canonical order the canonical
     * encoder uses (rules by UTF-8 id, constraints by structural signature, obligations by UTF-8
     * id, parameters by UTF-8 id). Encoding is already order-independent and structural equality
     * ignores order, so this does not change the encoded bytes or the round-trip guard; it makes
     * the decoded object match the canonical artifact ordering, so a decoded definition is
     * structurally equal to any definition with the same canonical content.
     */
    private fun canonicalizeDecoded(definition: PolicyDefinition): PolicyDefinition =
        PolicyDefinition(
            definition.id,
            definition.scope,
            definition.revision,
            definition.schemaIdentity,
            definition.rules
                .sortedWith(compareByUtf8 { it.id.value })
                .map { rule ->
                    PolicyRule(
                        rule.id,
                        rule.boundary,
                        rule.condition,
                        rule.constraints
                            .sortedWith { left, right -> compareUtf8(signatureOf(left), signatureOf(right)) },
                    )
                },
        )

    private fun signatureOf(constraint: PolicyConstraint): String =
        when (constraint) {
            Deny -> {
                "deny"
            }

            is RequireMinimization -> {
                "min:" +
                    constraint.obligations
                        .sortedWith(compareByUtf8 { it.id.value })
                        .joinToString(";") { obligation ->
                            obligation.id.value +
                                ":" +
                                obligation.capability.id.value +
                                ":" +
                                obligation.arguments.entries
                                    .sortedWith(compareByUtf8 { it.key.value })
                                    .joinToString(",") { entry ->
                                        entry.key.value + "=" + expressionSignature(entry.value)
                                    }
                        }
            }
        }

    private fun expressionSignature(expression: PolicyExpression<*>): String =
        when (expression) {
            is Literal -> "lit:" + expression.value
            is FactRef -> "fact:" + expression.id.value
            else -> expression::class.simpleName + ":" + expression.hashCode()
        }

    /** Checks the raw artifact byte limit before any UTF-8 decoding or parsing. */
    private fun rejectOversizedArtifact(bytes: ByteArray) {
        if (bytes.size > PolicyResourceLimits.MAX_ARTIFACT_BYTES) {
            throw PolicyCodecException("policy artifact exceeds the maximum artifact byte limit")
        }
    }

    /** Rejects a leading byte-order mark before any parsing. */
    private fun requireNoByteOrderMark(text: String) {
        if (text.startsWith("\uFEFF")) {
            throw PolicyCodecException("policy artifact must not contain a byte-order mark")
        }
    }

    /** Returns the canonical artifact bytes for an already-encoded policy. */
    public fun canonicalBytes(definition: PolicyDefinition): ByteArray = encode(definition)

    private fun decodeStrictUtf8(bytes: ByteArray): String =
        try {
            java.nio.charset.StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString()
        } catch (failure: java.nio.charset.CharacterCodingException) {
            throw PolicyCodecException("policy artifact is not valid UTF-8").apply { initCause(failure) }
        }
}

/** Decode-time bounds shared by the strict reader and the model decoder. */
internal class BoundedDecodeBudget {
    var depth = 0
    var scalarDigits = 0

    fun enter(): Int {
        depth++
        if (depth > MAX_PARSE_DEPTH) {
            throw PolicyCodecException("policy artifact exceeds the maximum parser depth")
        }
        return depth
    }

    fun exit() {
        depth--
    }

    fun chargeDigits(count: Int) {
        scalarDigits += count
        if (scalarDigits > MAX_SCALAR_DIGITS) {
            throw PolicyCodecException("policy artifact scalar content exceeds the decode budget")
        }
    }

    companion object {
        /**
         * The canonical JSON of a maximum-depth (64) policy AST nests to roughly 130 levels (about two
         * JSON levels per AST level plus the policy/rule/condition wrappers), so the parser depth must
         * exceed that to round-trip a valid policy, while remaining far below pathological input such as
         * a 200-level nested array, which the policy AST depth limit rejects at validation anyway.
         */
        const val MAX_PARSE_DEPTH = 160
        const val MAX_SCALAR_DIGITS = 4_096
    }
}

/** Reverses the canonical policy JSON form into the frozen model, rejecting every unknown or malformed construct. */
internal class PolicyDecoder(
    private val document: StrictJsonReader.Value,
) {
    fun definition(): PolicyDefinition {
        val root = requireObject(document, "policy artifact")
        val id = requireText(root, "policyId")
        val revision = requireText(root, "revision")
        val scope = requireObject(requireField(root, "scope"), "scope")
        val schemaIdentity = decodeSchemaIdentity(requireField(root, "schemaIdentity"))
        val rules = requireArray(requireField(root, "rules"), "rules").map(::decodeRule)
        requireNoUnknownFields(root, setOf("policyId", "revision", "scope", "schemaIdentity", "rules", "contentDigest"))
        return PolicyDefinition(
            PolicyId(id),
            PolicyScopeRef(ScopeNamespace(requireText(scope, "namespace")), ScopeId(requireText(scope, "id"))),
            PolicyRevision(revision),
            schemaIdentity,
            rules,
        )
    }

    private fun decodeSchemaIdentity(value: StrictJsonReader.Value): PolicySchemaIdentity {
        val objectValue = requireObject(value, "schemaIdentity")
        requireNoUnknownFields(objectValue, setOf("id", "revision", "contentDigest"))
        return PolicySchemaIdentity(
            SchemaId(requireText(objectValue, "id")),
            SchemaRevision(requireText(objectValue, "revision")),
            ArtifactDigest(requireText(objectValue, "contentDigest")),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeRule(value: StrictJsonReader.Value): PolicyRule {
        val objectValue = requireObject(value, "rule")
        requireNoUnknownFields(objectValue, setOf("id", "boundary", "condition", "constraints"))
        return PolicyRule(
            RuleId(requireText(objectValue, "id")),
            BoundaryId(requireText(objectValue, "boundary")),
            decodeExpression(requireField(objectValue, "condition")) as PolicyExpression<Boolean>,
            requireArray(requireField(objectValue, "constraints"), "constraints").map(::decodeConstraint),
        )
    }

    private fun decodeConstraint(value: StrictJsonReader.Value): PolicyConstraint {
        val objectValue = requireObject(value, "constraint")
        val kind = requireText(objectValue, "kind")
        return when (kind) {
            "DENY" -> {
                requireNoUnknownFields(objectValue, setOf("kind"))
                Deny
            }

            "REQUIRE_MINIMIZATION" -> {
                requireNoUnknownFields(objectValue, setOf("kind", "obligations"))
                RequireMinimization(
                    requireArray(requireField(objectValue, "obligations"), "obligations").map(::decodeObligation),
                )
            }

            else -> {
                throw PolicyCodecException("unknown constraint kind '$kind'")
            }
        }
    }

    private fun decodeObligation(value: StrictJsonReader.Value): ObligationSpec {
        val objectValue = requireObject(value, "obligation")
        requireNoUnknownFields(objectValue, setOf("id", "capabilityId", "arguments"))
        val arguments =
            requireArray(requireField(objectValue, "arguments"), "arguments").associate { entry ->
                val entryObject = requireObject(entry, "obligation argument")
                requireNoUnknownFields(entryObject, setOf("parameterId", "expression"))
                ParameterId(requireText(entryObject, "parameterId")) to
                    decodeExpression(requireField(entryObject, "expression"))
            }
        return ObligationSpec(
            ObligationId(requireText(objectValue, "id")),
            CapabilityRef(CapabilityId(requireText(objectValue, "capabilityId"))),
            arguments.entries
                .sortedWith(compareByUtf8 { it.key.value })
                .associate { it.toPair() },
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeExpression(value: StrictJsonReader.Value): PolicyExpression<*> {
        val objectValue = requireObject(value, "expression")
        val node = requireText(objectValue, "node")
        return when (node) {
            "LITERAL" -> {
                requireNoUnknownFields(objectValue, setOf("node", "type", "value"))
                val type = decodeType(requireField(objectValue, "type"))
                Literal(PolicyScalarDecoder.decode(requireField(objectValue, "value"), type), type as PolicyType<Any>)
            }

            "FACT" -> {
                requireNoUnknownFields(objectValue, setOf("node", "id", "type"))
                FactRef(
                    FactId(requireText(objectValue, "id")),
                    decodeType(requireField(objectValue, "type")) as PolicyType<Any>,
                )
            }

            "EQ", "NEQ" -> {
                decodeEquality(objectValue, node)
            }

            "LESS_THAN", "LESS_THAN_OR_EQUAL", "GREATER_THAN", "GREATER_THAN_OR_EQUAL" -> {
                decodeOrdered(objectValue, node)
            }

            "IN" -> {
                requireNoUnknownFields(objectValue, setOf("node", "value", "members"))
                val subject = decodeExpression(requireField(objectValue, "value")) as PolicyExpression<Any>
                val members =
                    requireArray(requireField(objectValue, "members"), "members")
                        .map { decodeExpression(it) as Literal<Any> }
                InSet(subject, members)
            }

            "AND" -> {
                requireNoUnknownFields(objectValue, setOf("node", "operands"))
                And(
                    requireArray(requireField(objectValue, "operands"), "operands")
                        .map { decodeExpression(it) as PolicyExpression<Boolean> },
                )
            }

            "OR" -> {
                requireNoUnknownFields(objectValue, setOf("node", "operands"))
                Or(
                    requireArray(requireField(objectValue, "operands"), "operands")
                        .map { decodeExpression(it) as PolicyExpression<Boolean> },
                )
            }

            "NOT" -> {
                requireNoUnknownFields(objectValue, setOf("node", "operand"))
                Not(decodeExpression(requireField(objectValue, "operand")) as PolicyExpression<Boolean>)
            }

            "IS_PRESENT" -> {
                requireNoUnknownFields(objectValue, setOf("node", "fact"))
                IsPresent(decodeExpression(requireField(objectValue, "fact")) as FactRef<Any>)
            }

            else -> {
                throw PolicyCodecException("unknown expression node '$node'")
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeEquality(
        objectValue: StrictJsonReader.Value.JsonObject,
        node: String,
    ): PolicyExpression<Boolean> {
        requireNoUnknownFields(objectValue, setOf("node", "left", "right"))
        val left = decodeExpression(requireField(objectValue, "left")) as PolicyExpression<Any>
        val right = decodeExpression(requireField(objectValue, "right")) as PolicyExpression<Any>
        return if (node == "EQ") Equal(left, right) else NotEqual(left, right)
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeOrdered(
        objectValue: StrictJsonReader.Value.JsonObject,
        node: String,
    ): PolicyExpression<Boolean> {
        requireNoUnknownFields(objectValue, setOf("node", "left", "right"))
        val operator = PolicyOperator.valueOf(node)
        val left = decodeExpression(requireField(objectValue, "left")) as PolicyExpression<Comparable<Any>>
        val right = decodeExpression(requireField(objectValue, "right")) as PolicyExpression<Comparable<Any>>
        return OrderedComparison(left, operator, right)
    }

    private fun decodeType(value: StrictJsonReader.Value): PolicyType<*> {
        val objectValue = requireObject(value, "type")
        val kind = requireText(objectValue, "kind")
        return when (kind) {
            "BOOLEAN" -> {
                requireNoUnknownFields(objectValue, setOf("kind"))
                BooleanPolicyType.BOOLEAN
            }

            "INTEGER" -> {
                requireNoUnknownFields(objectValue, setOf("kind"))
                IntegerPolicyType.INTEGER
            }

            "DECIMAL" -> {
                requireNoUnknownFields(objectValue, setOf("kind"))
                DecimalPolicyType.DECIMAL
            }

            "STRING" -> {
                requireNoUnknownFields(objectValue, setOf("kind"))
                StringPolicyType.STRING
            }

            "INSTANT" -> {
                requireNoUnknownFields(objectValue, setOf("kind"))
                InstantPolicyType.INSTANT
            }

            "DURATION" -> {
                requireNoUnknownFields(objectValue, setOf("kind"))
                DurationPolicyType.DURATION
            }

            "ENUM" -> {
                requireNoUnknownFields(objectValue, setOf("kind", "enumTypeId"))
                EnumPolicyType(EnumTypeId(requireText(objectValue, "enumTypeId")))
            }

            else -> {
                throw PolicyCodecException("unknown policy type '$kind'")
            }
        }
    }
}
