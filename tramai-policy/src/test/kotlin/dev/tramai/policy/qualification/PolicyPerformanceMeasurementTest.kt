package dev.tramai.policy.qualification

import dev.tramai.policy.evaluation.TrustedPolicyEvaluator
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicyRevision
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
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.ObligationParameterDescriptor
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import dev.tramai.policy.serialization.PolicyJsonCodec
import dev.tramai.policy.validation.PolicyValidationResult
import dev.tramai.policy.validation.TrustedCapabilityView
import dev.tramai.policy.validation.TrustedSchemaPolicyValidator
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Instant

/**
 * PAC-3 representative artifact-size and lifecycle performance measurements.
 *
 * These are representative measurements, not a benchmark suite: they record the canonical artifact
 * byte size across representative policy sizes and the encode/decode/evaluate lifecycle timings, so
 * the qualification report can state concrete artifact-size and lifecycle figures. The measurements
 * are printed and asserted only for sanity (the lifecycle completes and produces a result); they are
 * not a performance gate.
 */
class PolicyPerformanceMeasurementTest {
    private val boundary = BoundaryId("provider")
    private val scope = PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme"))
    private val target = EvaluationTarget(scope, boundary)
    private val observedAt = Instant.parse("2026-06-01T12:00:00Z")
    private val evaluationTime = Instant.parse("2026-06-01T12:00:05Z")

    private val ageFact =
        PolicyFactDescriptor<BigInteger>(
            FactId("data.age"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("ledger")), false, FreshnessRequirement.None),
            listOf(boundary),
            listOf(PolicyOperator.EQUAL, PolicyOperator.GREATER_THAN),
        )

    private fun obligation(id: String) =
        ObligationDescriptor(
            ObligationId(id),
            CapabilityRef(CapabilityId("cap")),
            listOf(boundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
        )

    private fun schema(obligationCount: Int) =
        PolicySchemaFactory.create(
            SchemaId("perf-schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(
                listOf(boundary),
                listOf(ageFact),
                emptyList(),
                (0 until obligationCount).map { obligation("ob-$it") },
                PolicyScalarBounds.DEFAULT,
            ),
        )

    private fun definition(
        schema: dev.tramai.policy.schema.PolicySchema,
        ruleCount: Int,
        obligationCount: Int,
    ): PolicyDefinition {
        val rules =
            (0 until ruleCount).map { r ->
                val condition =
                    Equal(
                        FactRef(FactId("data.age"), IntegerPolicyType.INTEGER),
                        Literal(BigInteger.valueOf(21), IntegerPolicyType.INTEGER),
                    )
                val constraints =
                    if (obligationCount > 0 && r == 0) {
                        listOf(
                            RequireMinimization(
                                (0 until obligationCount).map {
                                    ObligationSpec(
                                        ObligationId("ob-$it"),
                                        CapabilityRef(CapabilityId("cap")),
                                        mapOf(
                                            ParameterId("field") to
                                                (
                                                    Literal(
                                                        "v$it",
                                                        StringPolicyType.STRING,
                                                    ) as dev.tramai.policy.expression.PolicyExpression<*>
                                                ),
                                        ),
                                    )
                                },
                            ),
                            Deny,
                        )
                    } else {
                        listOf(Deny)
                    }
                PolicyRule(RuleId("rule-$r"), boundary, condition, constraints)
            }
        return PolicyDefinition(PolicyId("perf-policy"), scope, PolicyRevision("1"), schema.identity, rules)
    }

    private fun snapshot(schema: dev.tramai.policy.schema.PolicySchema) =
        TrustedFactSnapshot.fromAuthenticatedHost(
            schema.identity,
            target,
            evaluationTime,
            mapOf(
                FactId("data.age") to
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(21)),
                        FactSourceId("ledger"),
                        observedAt,
                    ),
            ),
        ) { _, _ -> true }

    @Test
    fun `representative artifact-size and lifecycle measurements`() {
        val codec = PolicyJsonCodec()
        val validator = TrustedSchemaPolicyValidator()
        val capabilities = TrustedCapabilityView { _, _ -> true }
        val evaluator = TrustedPolicyEvaluator()

        // Representative sizes: small / medium / large policy definitions.
        val sizes = listOf(Triple(1, 1, "small"), Triple(8, 4, "medium"), Triple(64, 16, "large"))
        val report = StringBuilder("PAC-3 artifact-size and lifecycle measurements\n")
        for ((ruleCount, obligationCount, label) in sizes) {
            val schema = schema(obligationCount)
            val definition = definition(schema, ruleCount, obligationCount)
            val validated =
                (validator.validate(definition, { schema }, capabilities) as PolicyValidationResult.Valid).policy

            // Artifact size.
            val artifactBytes = codec.encode(definition).size

            // Lifecycle: encode, decode, evaluate — timed over repeated iterations.
            val iterations = 200
            var encodeNanos = 0L
            var decodeNanos = 0L
            var evaluateNanos = 0L
            repeat(20) { codec.encode(definition) } // warmup
            repeat(iterations) {
                var t = System.nanoTime()
                val bytes = codec.encode(definition)
                encodeNanos += System.nanoTime() - t
                t = System.nanoTime()
                val decoded = codec.decode(bytes)
                decodeNanos += System.nanoTime() - t
                t = System.nanoTime()
                evaluator.evaluate(validated, target, snapshot(schema))
                evaluateNanos += System.nanoTime() - t
                check(decoded.schemaIdentity.contentDigest == definition.schemaIdentity.contentDigest)
            }
            report.append(
                "\n$label (rules=$ruleCount, obligations=$obligationCount):" +
                    "\n  artifact bytes      = $artifactBytes" +
                    "\n  encode avg          = ${encodeNanos / iterations / 1000} us" +
                    "\n  decode avg          = ${decodeNanos / iterations / 1000} us" +
                    "\n  evaluate avg        = ${evaluateNanos / iterations / 1000} us",
            )
        }
        println(report.toString())

        // Sanity assertions: the lifecycle completes and the large artifact stays within the limit.
        val largeSchema = schema(16)
        val largeBytes = codec.encode(definition(largeSchema, 64, 16)).size
        org.assertj.core.api.Assertions
            .assertThat(largeBytes)
            .isLessThan(4_194_304)
    }
}
