package dev.tramai.policy.dsl

import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.FactId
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
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigInteger

class PolicyDslContractTest {
    private fun schema() =
        PolicySchemaFactory.create(
            SchemaId("host-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(
                listOf(BoundaryId("provider")),
                emptyList(),
                emptyList(),
                emptyList(),
                PolicyScalarBounds.DEFAULT,
            ),
        )

    private fun identity(schemaIdentity: PolicySchemaIdentity): PolicyIdentityRef =
        PolicyIdentityRef("policy", "tenant", "acme", "1", schemaIdentity)

    private val redactionArgument: PolicyExpression<String> = literal("ssn", StringPolicyType.STRING)

    @Test
    fun `dsl-built policy is structurally equal to the equivalent programmatic policy`() {
        val identity = identity(schema().identity)
        val condition =
            eq(
                factRef("data.age", IntegerPolicyType.INTEGER),
                literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
            )

        val viaDsl =
            policy(identity) {
                rule("r1", "provider", condition) {
                    deny()
                    requireMinimization {
                        obligation("redact", "redaction") {
                            argument("field", redactionArgument)
                        }
                    }
                }
            }

        assertThat(viaDsl).isEqualTo(programmaticEquivalent(identity, condition))
        assertThat(PolicyCanonicalization.policyDigest(viaDsl))
            .isEqualTo(PolicyCanonicalization.policyDigest(programmaticEquivalent(identity, condition)))
        assertThat(PolicyCanonicalization.policyArtifactBytes(viaDsl))
            .isEqualTo(PolicyCanonicalization.policyArtifactBytes(programmaticEquivalent(identity, condition)))
    }

    private fun programmaticEquivalent(
        identity: PolicyIdentityRef,
        condition: PolicyExpression<Boolean>,
    ): PolicyDefinition =
        PolicyDefinition(
            PolicyId(identity.id),
            PolicyScopeRef(ScopeNamespace(identity.scopeNamespace), ScopeId(identity.scopeId)),
            PolicyRevision(identity.revision),
            identity.schemaIdentity,
            listOf(
                PolicyRule(
                    RuleId("r1"),
                    BoundaryId("provider"),
                    condition,
                    listOf(
                        Deny,
                        RequireMinimization(
                            listOf(
                                ObligationSpec(
                                    ObligationId("redact"),
                                    CapabilityRef(CapabilityId("redaction")),
                                    mapOf(ParameterId("field") to redactionArgument),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

    @Test
    fun `dsl expression builders match the closed algebra`() {
        val bool = boolean(true)
        assertThat(bool).isEqualTo(Literal(true, BooleanPolicyType.BOOLEAN))

        val left = factRef("data.a", IntegerPolicyType.INTEGER)
        val right = literal(BigInteger.ONE, IntegerPolicyType.INTEGER)
        assertThat(eq(left, right)).isEqualTo(
            dev.tramai.policy.expression
                .Equal(left, right),
        )
        assertThat(neq(left, right)).isEqualTo(
            dev.tramai.policy.expression
                .NotEqual(left, right),
        )
        assertThat(compare(PolicyOperator.LESS_THAN, left, right))
            .isEqualTo(
                dev.tramai.policy.expression
                    .OrderedComparison(left, PolicyOperator.LESS_THAN, right),
            )
        assertThat(not(bool)).isEqualTo(
            dev.tramai.policy.expression
                .Not(bool),
        )
        assertThat(allOf(bool, not(bool))).isEqualTo(
            dev.tramai.policy.expression
                .And(listOf(bool, not(bool))),
        )
        assertThat(anyOf(bool)).isEqualTo(
            dev.tramai.policy.expression
                .Or(listOf(bool)),
        )

        val fact: FactRef<String> = FactRef(FactId("data.b"), StringPolicyType.STRING)
        assertThat(isPresent(fact)).isEqualTo(
            dev.tramai.policy.expression
                .IsPresent(fact),
        )
        val member = literal("x", StringPolicyType.STRING) as Literal<String>
        assertThat(inSet(fact, listOf(member))).isEqualTo(
            dev.tramai.policy.expression
                .InSet(fact, listOf(member)),
        )
    }

    @Test
    fun `dsl policy graph retains no executable kotlin function`() {
        val definition =
            policy(identity(schema().identity)) {
                rule("r1", "provider", boolean(true)) {
                    deny()
                    requireMinimization {
                        obligation("redact", "redaction") {
                            argument("field", redactionArgument)
                        }
                    }
                }
            }

        // The model graph is purely structural; assert no reachable node is a Kotlin function type.
        val functions = reachableNodes(definition).filter(::isKotlinFunction)
        assertThat(functions).isEmpty()
    }

    private fun reachableNodes(root: Any): Set<Any> {
        val seen = HashSet<Any>()
        val stack = ArrayDeque<Any>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (!seen.add(node)) continue
            when (node) {
                is PolicyDefinition -> {
                    stack.addAll(node.rules)
                }

                is PolicyRule -> {
                    stack.addLast(node.condition)
                    stack.addAll(node.constraints)
                }

                is RequireMinimization -> {
                    stack.addAll(node.obligations)
                }

                is ObligationSpec -> {
                    stack.addAll(node.arguments.values)
                }

                is Literal<*> -> {
                    stack.addLast(node.value)
                }

                else -> {
                    Unit
                }
            }
        }
        return seen
    }

    private fun isKotlinFunction(candidate: Any): Boolean =
        candidate is Function<*> ||
            candidate is kotlin.reflect.KFunction<*> ||
            candidate.javaClass.name.startsWith("kotlin.jvm.internal")

    @Test
    fun `dsl rule condition must be boolean as the model enforces`() {
        val identity = identity(schema().identity)
        assertThatThrownBy {
            @Suppress("UNCHECKED_CAST")
            policy(identity) {
                rule(
                    "r1",
                    "provider",
                    literal(BigInteger.ONE, IntegerPolicyType.INTEGER) as PolicyExpression<Boolean>,
                ) {
                    deny()
                }
            }
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
