package dev.tramai.policy.qualification

import dev.tramai.policy.evaluation.EvaluationContext
import dev.tramai.policy.evaluation.EvaluationDiagnostic
import dev.tramai.policy.evaluation.EvaluationFailureCode
import dev.tramai.policy.evaluation.FactResolutionCode
import dev.tramai.policy.evaluation.FactValueAcceptance
import dev.tramai.policy.evaluation.ObservationResolution
import dev.tramai.policy.evaluation.PolicyConditionEvaluator
import dev.tramai.policy.evaluation.PolicyConstraintResolver
import dev.tramai.policy.evaluation.PolicyEvaluationResult
import dev.tramai.policy.evaluation.PolicyEvaluator
import dev.tramai.policy.evaluation.PolicyFactResolver
import dev.tramai.policy.evaluation.PolicyScalarOrdering
import dev.tramai.policy.evaluation.PolicyTruthValue
import dev.tramai.policy.evaluation.ResolvedDeny
import dev.tramai.policy.evaluation.ResolvedObligation
import dev.tramai.policy.evaluation.ResolvedPolicyConstraint
import dev.tramai.policy.evaluation.ResolvedPolicyValue
import dev.tramai.policy.evaluation.ResolvedRequireMinimization
import dev.tramai.policy.evaluation.TrustedPolicyEvaluator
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
import dev.tramai.policy.facts.FactObservation
import dev.tramai.policy.facts.PolicyFactValue
import dev.tramai.policy.facts.TrustedFactSnapshot
import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.EnumValueId
import dev.tramai.policy.identity.EvaluationTarget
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
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.DecimalPolicyType
import dev.tramai.policy.schema.DurationPolicyType
import dev.tramai.policy.schema.EnumDescriptor
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.FactTrustRequirements
import dev.tramai.policy.schema.FreshnessRequirement
import dev.tramai.policy.schema.InstantPolicyType
import dev.tramai.policy.schema.IntegerPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.ObligationParameterDescriptor
import dev.tramai.policy.schema.OrderedPolicyType
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyResourceLimits
import dev.tramai.policy.schema.PolicyScalarBounds
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicySchemaContent
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.schema.StringPolicyType
import dev.tramai.policy.schema.factory.PolicySchemaFactory
import dev.tramai.policy.serialization.PolicyJsonCodec
import dev.tramai.policy.validation.DiagnosticSeverity
import dev.tramai.policy.validation.PolicyExpressionValidation
import dev.tramai.policy.validation.PolicyValidationDiagnostic
import dev.tramai.policy.validation.PolicyValidationResult
import dev.tramai.policy.validation.PolicyValidator
import dev.tramai.policy.validation.TrustedCapabilityView
import dev.tramai.policy.validation.TrustedSchemaPolicyValidator
import dev.tramai.policy.validation.TrustedSchemaResolver
import dev.tramai.policy.validation.ValidatedPolicy
import dev.tramai.policy.validation.ValidationDiagnosticCode
import dev.tramai.policy.validation.ValidationState
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Instant

/**
 * PAC-3 Track D: a realistic standalone provider-input governance scenario.
 *
 * Multiple rules and boundaries, nested Boolean conditions, multiple minimization constraints,
 * multiple obligations with typed parameters, trusted/missing/stale/invalid facts, canonical
 * artifact round-trip, and equivalent evaluation before and after serialization. Uses only the
 * standalone policy library; no TramAI runtime enforcement connection.
 */
class PolicyStandaloneAcceptanceWorkloadTest {
    private val providerBoundary = BoundaryId("provider")
    private val auditorBoundary = BoundaryId("auditor")
    private val scope = PolicyScopeRef(ScopeNamespace("tenant"), ScopeId("acme"))
    private val providerTarget = EvaluationTarget(scope, providerBoundary)
    private val observedAt = Instant.parse("2026-06-01T12:00:00Z")
    private val evaluationTime = Instant.parse("2026-06-01T12:00:05Z")

    // Facts: sensitivity (integer, both boundaries), region (string, provider), dataCategory
    // (string, provider, optional with freshness), approvalToken (string, auditor).
    private val sensitivityFact =
        PolicyFactDescriptor<BigInteger>(
            FactId("workload.sensitivity"),
            IntegerPolicyType.INTEGER,
            FactTrustRequirements(listOf(FactSourceId("classification")), false, FreshnessRequirement.None),
            listOf(providerBoundary, auditorBoundary),
            listOf(
                PolicyOperator.EQUAL,
                PolicyOperator.GREATER_THAN,
                PolicyOperator.LESS_THAN,
                PolicyOperator.LESS_THAN_OR_EQUAL,
            ),
        )
    private val regionFact =
        PolicyFactDescriptor<String>(
            FactId("deployment.region"),
            StringPolicyType.STRING,
            FactTrustRequirements(listOf(FactSourceId("registry")), false, FreshnessRequirement.None),
            listOf(providerBoundary),
            listOf(PolicyOperator.EQUAL),
        )
    private val dataCategoryFact =
        PolicyFactDescriptor<String>(
            FactId("workload.dataCategory"),
            StringPolicyType.STRING,
            FactTrustRequirements(
                listOf(FactSourceId("classification")),
                true,
                FreshnessRequirement.MaximumAge(java.time.Duration.ofHours(1)),
            ),
            listOf(providerBoundary),
            listOf(PolicyOperator.EQUAL),
        )
    private val approvalTokenFact =
        PolicyFactDescriptor<String>(
            FactId("release.approvalToken"),
            StringPolicyType.STRING,
            FactTrustRequirements(listOf(FactSourceId("approval-ledger")), false, FreshnessRequirement.None),
            listOf(auditorBoundary),
            listOf(PolicyOperator.EQUAL),
        )

    private val piiObligation =
        ObligationDescriptor(
            ObligationId("redact-pii"),
            CapabilityRef(CapabilityId("pii-redaction")),
            listOf(providerBoundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
        )
    private val secretObligation =
        ObligationDescriptor(
            ObligationId("redact-secret"),
            CapabilityRef(CapabilityId("secret-redaction")),
            listOf(providerBoundary),
            listOf(ObligationParameterDescriptor(ParameterId("field"), StringPolicyType.STRING, true)),
        )

    private fun schema() =
        PolicySchemaFactory.create(
            SchemaId("provider-input-schema"),
            SchemaRevision("v3"),
            PolicySchemaContent(
                listOf(providerBoundary, auditorBoundary),
                listOf(sensitivityFact, regionFact, dataCategoryFact, approvalTokenFact),
                emptyList(),
                listOf(piiObligation, secretObligation),
                PolicyScalarBounds.DEFAULT,
            ),
        )

    private fun piiSpec(field: String) =
        ObligationSpec(
            ObligationId("redact-pii"),
            CapabilityRef(CapabilityId("pii-redaction")),
            mapOf(ParameterId("field") to (Literal(field, StringPolicyType.STRING) as PolicyExpression<*>)),
        )

    private fun secretSpec(field: String) =
        ObligationSpec(
            ObligationId("redact-secret"),
            CapabilityRef(CapabilityId("secret-redaction")),
            mapOf(ParameterId("field") to (Literal(field, StringPolicyType.STRING) as PolicyExpression<*>)),
        )

    /**
     * The governance policy:
     * - rule "deny-high-sensitivity" (provider): sensitivity > 7 => Deny.
     * - rule "minimize-low-sensitivity" (provider): sensitivity <= 7 AND region != "restricted"
     *   AND dataCategory != "public" => RequireMinimization(pii + secret).
     * - rule "auditor-approval" (auditor): approvalToken == "approved" => Deny (audit gate).
     */
    private fun policy(schemaIdentity: PolicySchemaIdentity): PolicyDefinition =
        PolicyDefinition(
            PolicyId("provider-input-gate"),
            scope,
            PolicyRevision("v3"),
            schemaIdentity,
            listOf(
                PolicyRule(
                    RuleId("deny-high-sensitivity"),
                    providerBoundary,
                    sensitivityHigh(),
                    listOf(Deny),
                ),
                PolicyRule(
                    RuleId("minimize-low-sensitivity"),
                    providerBoundary,
                    minimizeCondition(),
                    listOf(RequireMinimization(listOf(secretSpec("api_key"), piiSpec("national_id")))),
                ),
                PolicyRule(
                    RuleId("auditor-approval"),
                    auditorBoundary,
                    approvalGranted(),
                    listOf(Deny),
                ),
            ),
        )

    private fun sensitivityHigh() =
        OrderedComparison(
            FactRef(FactId("workload.sensitivity"), IntegerPolicyType.INTEGER),
            PolicyOperator.GREATER_THAN,
            Literal(BigInteger.valueOf(7), IntegerPolicyType.INTEGER),
        )

    private fun sensitivityLow() =
        OrderedComparison(
            FactRef(FactId("workload.sensitivity"), IntegerPolicyType.INTEGER),
            PolicyOperator.LESS_THAN_OR_EQUAL,
            Literal(BigInteger.valueOf(7), IntegerPolicyType.INTEGER),
        )

    private fun regionNotRestricted() =
        Not(
            Equal(
                FactRef(FactId("deployment.region"), StringPolicyType.STRING),
                Literal("restricted", StringPolicyType.STRING),
            ),
        )

    private fun categoryNotPublic() =
        Not(
            Equal(
                FactRef(FactId("workload.dataCategory"), StringPolicyType.STRING),
                Literal("public", StringPolicyType.STRING),
            ),
        )

    private fun minimizeCondition() = And(listOf(sensitivityLow(), regionNotRestricted(), categoryNotPublic()))

    private fun approvalGranted() =
        Equal(
            FactRef(FactId("release.approvalToken"), StringPolicyType.STRING),
            Literal("approved", StringPolicyType.STRING),
        )

    private fun validate(
        schema: PolicySchema,
        definition: PolicyDefinition,
    ) = TrustedSchemaPolicyValidator().validate(definition, { schema }, TrustedCapabilityView { _, _ -> true })

    private fun validated(
        schema: PolicySchema,
        definition: PolicyDefinition,
    ): ValidatedPolicy = (validate(schema, definition) as PolicyValidationResult.Valid).policy

    private fun providerSnapshot(
        schema: PolicySchema,
        sensitivity: Int?,
        region: String?,
        category: String?,
    ) = TrustedFactSnapshot.fromAuthenticatedHost(
        schema.identity,
        providerTarget,
        evaluationTime,
        buildMap {
            sensitivity?.let {
                put(
                    FactId("workload.sensitivity"),
                    FactObservation.Present(
                        PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(it.toLong())),
                        FactSourceId("classification"),
                        observedAt,
                    ),
                )
            }
            region?.let {
                put(
                    FactId("deployment.region"),
                    FactObservation.Present(
                        PolicyFactValue(StringPolicyType.STRING, it),
                        FactSourceId("registry"),
                        observedAt,
                    ),
                )
            }
            category?.let {
                put(
                    FactId("workload.dataCategory"),
                    FactObservation.Present(
                        PolicyFactValue(StringPolicyType.STRING, it),
                        FactSourceId("classification"),
                        observedAt,
                    ),
                )
            }
        },
    ) { _, _ -> true }

    // ── Workload scenarios ─────────────────────────────────────────────────────────────

    @Test
    fun `high sensitivity release is denied`() {
        val schema = schema()
        val validated = validated(schema, policy(schema.identity))
        val result =
            TrustedPolicyEvaluator()
                .evaluate(validated, providerTarget, providerSnapshot(schema, 9, "us-east", "internal"))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds.map { it.value }).containsExactly("deny-high-sensitivity")
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    @Test
    fun `low sensitivity non-restricted non-public release requires both minimizations in canonical order`() {
        val schema = schema()
        val validated = validated(schema, policy(schema.identity))
        val result =
            TrustedPolicyEvaluator()
                .evaluate(validated, providerTarget, providerSnapshot(schema, 3, "us-east", "internal"))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds.map { it.value }).containsExactly("minimize-low-sensitivity")
        val minimization = resolved.constraints.filterIsInstance<ResolvedRequireMinimization>().single()
        // Canonical UTF-8 order: redact-pii before redact-secret.
        assertThat(minimization.obligations.map { it.id.value }).containsExactly("redact-pii", "redact-secret")
        assertThat(minimization.obligations[0].parameters[ParameterId("field")]?.value).isEqualTo("national_id")
        assertThat(minimization.obligations[1].parameters[ParameterId("field")]?.value).isEqualTo("api_key")
    }

    @Test
    fun `restricted region release is not minimized`() {
        val schema = schema()
        val validated = validated(schema, policy(schema.identity))
        // region == "restricted": the regionNotRestricted operand is False, dominating the And.
        val result =
            TrustedPolicyEvaluator()
                .evaluate(validated, providerTarget, providerSnapshot(schema, 3, "restricted", "internal"))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds).isEmpty()
        assertThat(resolved.constraints).isEmpty()
    }

    @Test
    fun `missing sensitivity fact makes evaluation indeterminate with no partial constraints`() {
        val schema = schema()
        val validated = validated(schema, policy(schema.identity))
        // sensitivity missing: both provider rules read it; the result is indeterminate.
        val result =
            TrustedPolicyEvaluator()
                .evaluate(validated, providerTarget, providerSnapshot(schema, null, "us-east", "internal"))
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics).isNotEmpty()
        assertThat(indeterminate.diagnostics.map { it.code }).containsOnly(FactResolutionCode.MISSING_REQUIRED_FACT)
    }

    @Test
    fun `stale data category fact makes the minimize rule indeterminate`() {
        val schema = schema()
        val validated = validated(schema, policy(schema.identity))
        // dataCategory observed 2 hours ago, max age 1 hour: stale.
        val staleSnapshot =
            TrustedFactSnapshot.fromAuthenticatedHost(
                schema.identity,
                providerTarget,
                evaluationTime,
                mapOf(
                    FactId("workload.sensitivity") to
                        FactObservation.Present(
                            PolicyFactValue(IntegerPolicyType.INTEGER, BigInteger.valueOf(3)),
                            FactSourceId("classification"),
                            observedAt,
                        ),
                    FactId("deployment.region") to
                        FactObservation.Present(
                            PolicyFactValue(StringPolicyType.STRING, "us-east"),
                            FactSourceId("registry"),
                            observedAt,
                        ),
                    FactId("workload.dataCategory") to
                        FactObservation.Present(
                            PolicyFactValue(StringPolicyType.STRING, "internal"),
                            FactSourceId("classification"),
                            observedAt.minusSeconds(2 * 3600),
                        ),
                ),
            ) { _, _ -> true }
        val result = TrustedPolicyEvaluator().evaluate(validated, providerTarget, staleSnapshot)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
        val indeterminate = result as PolicyEvaluationResult.Indeterminate
        assertThat(indeterminate.diagnostics.map { it.code }).contains(FactResolutionCode.STALE_FACT)
    }

    @Test
    fun `invalid fact value makes evaluation indeterminate`() {
        val schema = schema()
        val validated = validated(schema, policy(schema.identity))
        // sensitivity supplied as a string value where an integer is declared: invalid fact value.
        val invalidSnapshot =
            TrustedFactSnapshot.fromAuthenticatedHost(
                schema.identity,
                providerTarget,
                evaluationTime,
                mapOf(
                    FactId("workload.sensitivity") to
                        FactObservation.Present(
                            PolicyFactValue(StringPolicyType.STRING, "high"),
                            FactSourceId("classification"),
                            observedAt,
                        ),
                ),
            ) { _, _ -> true }
        val result = TrustedPolicyEvaluator().evaluate(validated, providerTarget, invalidSnapshot)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Indeterminate::class.java)
    }

    @Test
    fun `canonical artifact round-trip preserves equivalent evaluation`() {
        val schema = schema()
        val definition = policy(schema.identity)
        val codec = PolicyJsonCodec()
        val bytes = codec.encode(definition)
        val decoded = codec.decode(bytes)
        // Canonical bytes round-trip and the content digest is stable.
        assertThat(codec.encode(decoded)).isEqualTo(bytes)
        assertThat(decoded.schemaIdentity.contentDigest).isEqualTo(definition.schemaIdentity.contentDigest)
        // Equivalent evaluation before and after serialization.
        val originalResult =
            TrustedPolicyEvaluator().evaluate(
                validated(schema, definition),
                providerTarget,
                providerSnapshot(schema, 3, "us-east", "internal"),
            )
        val decodedResult =
            TrustedPolicyEvaluator().evaluate(
                validated(schema, decoded),
                providerTarget,
                providerSnapshot(schema, 3, "us-east", "internal"),
            )
        assertThat(describe(decodedResult)).isEqualTo(describe(originalResult))
        val origMin =
            (originalResult as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        val decMin =
            (decodedResult as PolicyEvaluationResult.Resolved)
                .constraints
                .filterIsInstance<ResolvedRequireMinimization>()
                .single()
        assertThat(origMin.obligations.map { it.id.value }).containsExactly("redact-pii", "redact-secret")
        assertThat(decMin.obligations.map { it.id.value }).containsExactly("redact-pii", "redact-secret")
    }

    @Test
    fun `auditor boundary rule applies only at the auditor boundary`() {
        val schema = schema()
        val validated = validated(schema, policy(schema.identity))
        val auditorTarget = EvaluationTarget(scope, auditorBoundary)
        val auditorSnapshot =
            TrustedFactSnapshot.fromAuthenticatedHost(
                schema.identity,
                auditorTarget,
                evaluationTime,
                mapOf(
                    FactId("release.approvalToken") to
                        FactObservation.Present(
                            PolicyFactValue(StringPolicyType.STRING, "approved"),
                            FactSourceId("approval-ledger"),
                            observedAt,
                        ),
                ),
            ) { _, _ -> true }
        val result = TrustedPolicyEvaluator().evaluate(validated, auditorTarget, auditorSnapshot)
        assertThat(result).isInstanceOf(PolicyEvaluationResult.Resolved::class.java)
        val resolved = result as PolicyEvaluationResult.Resolved
        assertThat(resolved.matchedRuleIds.map { it.value }).containsExactly("auditor-approval")
        assertThat(resolved.constraints).containsExactly(ResolvedDeny)
    }

    private fun describe(result: PolicyEvaluationResult): String =
        when (result) {
            is PolicyEvaluationResult.Resolved -> {
                "Resolved(matched=${result.matchedRuleIds.map { it.value }}, constraints=${result.constraints.size})"
            }

            is PolicyEvaluationResult.Indeterminate -> {
                "Indeterminate(${result.diagnostics.size})"
            }

            is PolicyEvaluationResult.Failed -> {
                "Failed(${result.code.name})"
            }
        }
}
