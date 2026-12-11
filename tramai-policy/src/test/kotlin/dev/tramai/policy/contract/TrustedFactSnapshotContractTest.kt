package dev.tramai.policy.contract

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Equal
import dev.tramai.policy.expression.FactRef
import dev.tramai.policy.expression.Literal
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.facts.canonicalFactSnapshotBytes
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.EvaluationTarget
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.FactSourceId
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.identity.SchemaId
import dev.tramai.policy.identity.SchemaRevision
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.internal.resource.PolicyResourceAccounting
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.util.ArrayList
import java.util.LinkedHashMap

class TrustedFactSnapshotContractTest {
    @Test
    fun `snapshot defensively copies entries and absent observation has no value member`() {
        val source = LinkedHashMap<FactId, FactObservation>()
        val absence = FactObservation.Absent(FactSourceId("approval-store"), Instant.parse("2026-01-01T00:00:00Z"))
        source[FactId("approval.status")] = absence
        val snapshot = snapshot(source)

        source.clear()
        assertThat(snapshot.entries).containsOnlyKeys(FactId("approval.status"))
        assertThat(absence.javaClass.methods.map { it.name }).doesNotContain("getValue", "getFactValue")
        assertThatThrownBy { (snapshot.entries as MutableMap).clear() }
            .isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    fun `present and absent observations retain verified source identity and timestamp`() {
        val observedAt = Instant.parse("2026-01-01T00:00:00Z")
        val present =
            FactObservation.Present(
                PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.TEN),
                FactSourceId("ledger"),
                observedAt,
            )
        val absent = FactObservation.Absent(FactSourceId("ledger"), observedAt)

        assertThat(present.source).isEqualTo(absent.source)
        assertThat(present.observedAt).isEqualTo(absent.observedAt)
        assertThat(present.factValue.value).isEqualTo(BigInteger.TEN)
    }

    @Test
    fun `malformed numeric type may be represented immutably for evaluator diagnostics`() {
        val value = PolicyFactValue(IntegerPolicyType.INTEGER, "not-an-integer")

        assertThat(value.value).isEqualTo("not-an-integer")
        assertThat(value.type).isEqualTo(IntegerPolicyType.INTEGER)
    }

    @Test
    fun `snapshot sizing bounds huge numeric text before allocating decimal strings`() {
        val boundary = BoundaryId("provider")
        val observedAt = Instant.parse("2026-01-01T00:00:00Z")
        val hugeInteger = BigInteger.ONE.shiftLeft(4_000_000)
        val integerSchema = schemaFor(IntegerPolicyType.INTEGER, boundary)
        val decimalSchema = schemaFor(DecimalPolicyType.DECIMAL, boundary)

        assertThatThrownBy {
            canonicalFactSnapshotBytes(
                snapshotWith(
                    integerSchema,
                    boundary,
                    PolicyFactValue(IntegerPolicyType.INTEGER, hugeInteger),
                    observedAt,
                ),
                integerSchema,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            canonicalFactSnapshotBytes(
                snapshotWith(
                    decimalSchema,
                    boundary,
                    PolicyFactValue(DecimalPolicyType.DECIMAL, BigDecimal(hugeInteger, 0)),
                    observedAt,
                ),
                decimalSchema,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `preflight handles many trusted fact descriptors with deterministic bounds`() {
        val boundary = BoundaryId("provider")
        val facts =
            (0 until 1_000).map { index ->
                PolicyFactDescriptor(
                    FactId("fact.$index"),
                    StringPolicyType.STRING,
                    FactTrustRequirements(
                        listOf(FactSourceId("ledger")),
                        false,
                        FreshnessRequirement.None,
                    ),
                    listOf(boundary),
                    listOf(PolicyOperator.EQUAL),
                )
            }
        val schema =
            PolicySchemaFactory.create(
                SchemaId("schema"),
                SchemaRevision("v1"),
                PolicySchemaContent(listOf(boundary), facts, emptyList(), emptyList()),
            )
        val comparisons =
            (0 until 700).map { index ->
                Equal(
                    FactRef(FactId("fact.$index"), StringPolicyType.STRING),
                    Literal("x", StringPolicyType.STRING),
                )
            }
        val condition = And(comparisons)
        val rule =
            PolicyRule(
                RuleId("rule"),
                boundary,
                condition,
                emptyList(),
            )

        assertThat(PolicyResourceAccounting.preflightEvaluationCost(listOf(rule), schema))
            .isEqualTo(91_701L)
    }

    private fun snapshot(entries: Map<FactId, FactObservation>) =
        TrustedFactSnapshot(
            PolicySchemaIdentity(SchemaId("schema"), SchemaRevision("v1"), ArtifactDigest("sha256:" + "0".repeat(64))),
            EvaluationTarget(
                PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")),
                BoundaryId("provider"),
            ),
            Instant.parse("2026-01-01T00:01:00Z"),
            entries,
        )

    private fun schemaFor(
        type: dev.tramai.policy.schema.PolicyType<*>,
        boundary: BoundaryId,
    ): PolicySchema =
        PolicySchemaFactory.create(
            SchemaId("schema"),
            SchemaRevision("v1"),
            PolicySchemaContent(
                listOf(boundary),
                listOf(
                    PolicyFactDescriptor(
                        FactId("number"),
                        type,
                        FactTrustRequirements(
                            listOf(FactSourceId("ledger")),
                            false,
                            FreshnessRequirement.None,
                        ),
                        listOf(boundary),
                        listOf(PolicyOperator.EQUAL),
                    ),
                ),
                emptyList(),
                emptyList(),
            ),
        )

    private fun snapshotWith(
        schema: PolicySchema,
        boundary: BoundaryId,
        value: PolicyFactValue,
        observedAt: Instant,
    ) = TrustedFactSnapshot(
        schema.identity,
        EvaluationTarget(PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme")), boundary),
        observedAt,
        mapOf(
            FactId("number") to FactObservation.Present(value, FactSourceId("ledger"), observedAt),
        ),
    )
}
