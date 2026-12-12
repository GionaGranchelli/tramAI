package dev.tramai.policy.contract

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.InSet
import dev.tramai.policy.expression.Literal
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
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.EnumDescriptor
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.ObligationParameterDescriptor
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.Collections
import java.util.IdentityHashMap

class PolicyModelImmutabilityContractTest {
    private val digest = ArtifactDigest("sha256:" + "a".repeat(64))
    private val schemaIdentity = PolicySchemaIdentity(SchemaId("test.schema"), SchemaRevision("1"), digest)

    @Test
    fun `stable identifiers reject blank whitespace and controls`() {
        val constructors: List<(String) -> Any> =
            listOf(
                ::PolicyId,
                ::PolicyRevision,
                ::RuleId,
                ::SchemaId,
                ::SchemaRevision,
                ::BoundaryId,
                ::ScopeNamespace,
                ::ScopeId,
                ::FactId,
                ::FactSourceId,
                ::EnumTypeId,
                ::EnumValueId,
                ::ObligationId,
                ::CapabilityId,
                ::ParameterId,
            )

        constructors.forEach { construct ->
            listOf("", "  ", " leading", "trailing ", "bad\nvalue", "bad\u0000value", "bad\u0085value")
                .forEach { invalid ->
                    assertThatThrownBy { construct(invalid) }.isInstanceOf(IllegalArgumentException::class.java)
                }
        }
        assertThatThrownBy { ArtifactDigest("a".repeat(64)) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            ArtifactDigest("sha256:" + "A".repeat(64))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(ArtifactDigest("sha256:" + "0".repeat(64)).value).startsWith("sha256:")
    }

    @Test
    fun `policy and schema identities preserve exact stable values`() {
        val scope = PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme"))
        val definition =
            PolicyDefinition(
                PolicyId("provider.release"),
                scope,
                PolicyRevision("3"),
                schemaIdentity,
                emptyList(),
            )

        assertThat(definition.schemaIdentity).isEqualTo(schemaIdentity)
        assertThat(definition.id.value).isEqualTo("provider.release")
        assertThat(definition.scope).isEqualTo(scope)
    }

    @Test
    fun `policy definitions reject duplicate rule identifiers`() {
        val rule = rule("same")
        assertThatThrownBy {
            PolicyDefinition(
                PolicyId("p"),
                PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
                PolicyRevision("1"),
                schemaIdentity,
                listOf(rule, rule("same")),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("unique")
    }

    @Test
    fun `policy and rule source collections are copied and exposed as unmodifiable`() {
        val constraintSource = mutableListOf(Deny)
        val rule =
            PolicyRule(
                RuleId("r1"),
                BoundaryId("provider-input"),
                Literal(true, BooleanPolicyType.BOOLEAN),
                constraintSource,
            )
        val ruleSource = mutableListOf(rule)
        val definition =
            PolicyDefinition(
                PolicyId("p"),
                PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
                PolicyRevision("1"),
                schemaIdentity,
                ruleSource,
            )

        constraintSource.clear()
        ruleSource.clear()

        assertThat(definition.rules).containsExactly(rule)
        assertThat(rule.constraints).containsExactly(Deny)
        assertThatThrownBy { (definition.rules as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (rule.constraints as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    fun `nested obligation argument source map is copied and unmodifiable`() {
        val source =
            linkedMapOf(
                ParameterId("field") to FactRef(FactId("data.text"), StringPolicyType.STRING),
            )
        val obligation =
            ObligationSpec(
                ObligationId("minimize.redact"),
                CapabilityRef(CapabilityId("redact")),
                source,
            )
        val minimizationSource = mutableListOf(obligation)
        val constraint = RequireMinimization(minimizationSource)

        source.clear()
        minimizationSource.clear()

        assertThat(obligation.arguments).containsOnlyKeys(ParameterId("field"))
        assertThat(constraint.obligations).containsExactly(obligation)
        assertThatThrownBy { (obligation.arguments as MutableMap).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (constraint.obligations as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { RequireMinimization(emptyList()) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `expression nested collections are copied and unmodifiable`() {
        val memberSource =
            mutableListOf(
                Literal(
                    PolicyEnumValue(EnumTypeId("classification"), EnumValueId("restricted")),
                    EnumPolicyType(EnumTypeId("classification")),
                ),
            )
        val setExpression =
            InSet(
                FactRef(FactId("data.classification"), EnumPolicyType(EnumTypeId("classification"))),
                memberSource,
            )
        val expressionSource =
            mutableListOf(
                FactRef(FactId("data.isSensitive"), BooleanPolicyType.BOOLEAN),
            )
        val conjunction = And(expressionSource)

        memberSource.clear()
        expressionSource.clear()

        assertThat(setExpression.members).hasSize(1)
        assertThat(conjunction.expressions).hasSize(1)
        assertThatThrownBy { (setExpression.members as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (conjunction.expressions as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    fun `fact descriptor source collections are copied and unmodifiable`() {
        val sourceSources = linkedSetOf(FactSourceId("classifier"))
        val sourceFactBoundaries = linkedSetOf(BoundaryId("provider-input"))
        val sourceOperators = linkedSetOf(PolicyOperator.EQUAL, PolicyOperator.IS_PRESENT)
        val fact =
            PolicyFactDescriptor(
                FactId("data.classification"),
                EnumPolicyType(EnumTypeId("classification")),
                FactTrustRequirements(sourceSources, optional = true, freshness = FreshnessRequirement.None),
                sourceFactBoundaries,
                sourceOperators,
            )

        sourceSources.clear()
        sourceFactBoundaries.clear()
        sourceOperators.clear()

        assertThat(fact.acceptedSources).containsExactly(FactSourceId("classifier"))
        assertThat(fact.supportedBoundaries).containsExactly(BoundaryId("provider-input"))
        assertThat(fact.legalOperators).containsExactlyInAnyOrder(PolicyOperator.EQUAL, PolicyOperator.IS_PRESENT)
        assertThat(fact.optional).isTrue()
        assertThat(fact.freshness).isEqualTo(FreshnessRequirement.None)
        assertThatThrownBy { (fact.acceptedSources as MutableSet).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (fact.supportedBoundaries as MutableSet).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (fact.legalOperators as MutableSet).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    fun `policy schema source collections are copied and unmodifiable`() {
        val boundary = BoundaryId("provider-input")
        val fact = factDescriptor(boundary)
        val enum = EnumDescriptor(EnumTypeId("classification"), listOf(EnumValueId("restricted")))
        val obligation = obligationDescriptor(boundary)
        val facts = mutableListOf(fact)
        val enums = mutableListOf(enum)
        val obligations = mutableListOf(obligation)
        val sourceSchemaBoundaries = linkedSetOf(boundary)
        val schema =
            PolicySchema(
                schemaIdentity,
                PolicySchemaContent(sourceSchemaBoundaries, facts, enums, obligations),
            )

        sourceSchemaBoundaries.clear()
        facts.clear()
        enums.clear()
        obligations.clear()

        assertThat(schema.facts).containsExactly(fact)
        assertThat(schema.enums).containsExactly(enum)
        assertThat(schema.obligations).containsExactly(obligation)
        assertThat(schema.supportedBoundaries).containsExactly(boundary)
        assertThatThrownBy { (schema.facts as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (schema.enums as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (schema.obligations as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (schema.supportedBoundaries as MutableSet).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    fun `enum and obligation descriptor nested collections are copied and unmodifiable`() {
        val enumValues = linkedSetOf(EnumValueId("restricted"))
        val enum = EnumDescriptor(EnumTypeId("classification"), enumValues)
        val parameterSource =
            mutableListOf(
                ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true),
            )
        val sourceObligationBoundaries = linkedSetOf(BoundaryId("provider-input"))
        val obligation =
            ObligationDescriptor(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redact")),
                sourceObligationBoundaries,
                parameterSource,
            )
        sourceObligationBoundaries.clear()
        enumValues.clear()
        parameterSource.clear()

        assertThat(enum.valueIds).containsExactly(EnumValueId("restricted"))
        assertThat(obligation.parameters).containsExactly(
            ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true),
        )
        assertThatThrownBy { (enum.valueIds as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (obligation.supportedBoundaries as MutableSet).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
        assertThatThrownBy { (obligation.parameters as MutableList).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    fun `schema rejects duplicate descriptor identities`() {
        val boundary = BoundaryId("provider-input")
        val fact =
            PolicyFactDescriptor(
                FactId("data.classification"),
                EnumPolicyType(EnumTypeId("classification")),
                FactTrustRequirements(
                    listOf(FactSourceId("classifier")),
                    optional = true,
                    freshness = FreshnessRequirement.None,
                ),
                listOf(boundary),
                listOf(PolicyOperator.EQUAL, PolicyOperator.IS_PRESENT),
            )
        val enum = EnumDescriptor(EnumTypeId("classification"), listOf(EnumValueId("restricted")))
        val obligation =
            ObligationDescriptor(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redact")),
                listOf(boundary),
                listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING)),
            )

        assertThatThrownBy {
            PolicySchema(
                schemaIdentity,
                PolicySchemaContent(listOf(boundary), listOf(fact, fact), listOf(enum), listOf(obligation)),
            )
        }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("fact identifiers")
        assertThatThrownBy {
            PolicySchema(
                schemaIdentity,
                PolicySchemaContent(listOf(boundary), listOf(fact), listOf(enum, enum), listOf(obligation)),
            )
        }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("enum identifiers")
        assertThatThrownBy {
            PolicySchema(
                schemaIdentity,
                PolicySchemaContent(listOf(boundary), listOf(fact), listOf(enum), listOf(obligation, obligation)),
            )
        }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("obligation identifiers")
    }

    @Test
    fun `expression constructors reject invalid local shapes`() {
        assertThatThrownBy {
            InSet(FactRef(FactId("data.text"), StringPolicyType.STRING), emptyList())
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { And(emptyList()) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            dev.tramai.policy.expression.OrderedComparison(
                Literal("a", StringPolicyType.STRING),
                PolicyOperator.LESS_THAN,
                Literal("b", StringPolicyType.STRING),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `policy structural graph contains no executable Kotlin function`() {
        val enumType = EnumTypeId("classification")
        val enumPolicyType = EnumPolicyType(enumType)
        val enumFact = FactRef(FactId("data.classification"), enumPolicyType)
        val expression =
            And(
                listOf(
                    InSet(
                        enumFact,
                        listOf(Literal(PolicyEnumValue(enumType, EnumValueId("restricted")), enumPolicyType)),
                    ),
                    Literal(true, BooleanPolicyType.BOOLEAN),
                ),
            )
        val obligation =
            ObligationSpec(
                ObligationId("redact"),
                CapabilityRef(CapabilityId("redact")),
                mapOf(ParameterId("text") to FactRef(FactId("data.text"), StringPolicyType.STRING)),
            )
        val policy =
            PolicyDefinition(
                PolicyId("p"),
                PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
                PolicyRevision("1"),
                schemaIdentity,
                listOf(
                    PolicyRule(
                        RuleId("r1"),
                        BoundaryId("provider-input"),
                        expression,
                        listOf(RequireMinimization(listOf(obligation))),
                    ),
                ),
            )

        assertThat(reachableFunctions(policy)).isEmpty()
    }

    private fun factDescriptor(boundary: BoundaryId) =
        PolicyFactDescriptor(
            FactId("data.classification"),
            EnumPolicyType(EnumTypeId("classification")),
            FactTrustRequirements(
                listOf(FactSourceId("classifier")),
                optional = true,
                freshness = FreshnessRequirement.None,
            ),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL, PolicyOperator.IS_PRESENT),
        )

    private fun obligationDescriptor(boundary: BoundaryId) =
        ObligationDescriptor(
            ObligationId("redact"),
            CapabilityRef(CapabilityId("redact")),
            listOf(boundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING)),
        )

    private fun rule(id: String) =
        PolicyRule(
            RuleId(id),
            BoundaryId("provider-input"),
            Literal(true, BooleanPolicyType.BOOLEAN),
            emptyList(),
        )

    private fun reachableFunctions(root: Any): List<Any> {
        val seen = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val functions = mutableListOf<Any>()

        val pending = ArrayDeque<Any>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val value = pending.removeLast()
            if (!seen.add(value)) continue
            if (value is kotlin.Function<*>) functions.add(value)
            pending.addAll(reachableChildren(value))
        }
        return functions
    }

    private fun reachableChildren(value: Any): List<Any> =
        when (value) {
            is Map<*, *> -> value.entries.flatMap { listOfNotNull(it.key, it.value) }
            is Iterable<*> -> value.filterNotNull()
            is Array<*> -> value.filterNotNull()
            else -> reflectedPolicyValues(value)
        }

    private fun reflectedPolicyValues(value: Any): List<Any> {
        if (isLeafValue(value) || !value.javaClass.name.startsWith("dev.tramai.policy.")) return emptyList()
        return generateSequence(value.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            .mapNotNull { field ->
                field.isAccessible = true
                field.get(value)
            }.toList()
    }

    private fun isLeafValue(value: Any): Boolean =
        when (value) {
            is String, is Number, is Boolean, is Char, is Class<*>, is java.math.BigDecimal,
            is java.time.temporal.Temporal, is Duration,
            -> true

            else -> value.javaClass.isPrimitive || value.javaClass.isEnum
        }
}
