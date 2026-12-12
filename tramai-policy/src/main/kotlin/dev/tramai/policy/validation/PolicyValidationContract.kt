package dev.tramai.policy.validation

import dev.tramai.policy.identity.ArtifactDigest
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.internal.collections.immutableList
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.schema.PolicySchema

enum class ValidationDiagnosticCode {
    SCHEMA_NOT_FOUND,
    SCHEMA_IDENTITY_MISMATCH,
    SCHEMA_DIGEST_MISMATCH,
    DUPLICATE_RULE_ID,
    UNKNOWN_BOUNDARY,
    UNKNOWN_FACT,
    FACT_TYPE_MISMATCH,
    UNSUPPORTED_OPERATOR,
    INVALID_POLICY_LITERAL,
    DUPLICATE_MEMBERSHIP_VALUE,
    UNKNOWN_ENUM_VALUE,
    UNKNOWN_OBLIGATION,
    OBLIGATION_PARAMETER_TYPE_MISMATCH,
    MISSING_OBLIGATION_PARAMETER,
    UNSUPPORTED_CAPABILITY,
    RESOURCE_LIMIT_EXCEEDED,
    INVALID_EXPRESSION_STRUCTURE,
}

enum class DiagnosticSeverity {
    ERROR,
    WARNING,
}

/** A policy that can only be created by successful validation inside this module. */
class ValidatedPolicy private constructor(
    val definition: PolicyDefinition,
    val schema: PolicySchema,
    val policyDigest: ArtifactDigest,
) {
    companion object {
        /** Kotlin validator implementation hook; synthetic so Java consumers cannot call it directly. */
        @JvmSynthetic
        internal fun fromValidation(
            definition: PolicyDefinition,
            schema: PolicySchema,
            policyDigest: ArtifactDigest,
        ): ValidatedPolicy = ValidatedPolicy(definition, schema, policyDigest)
    }
}

/** Content-safe diagnostic: code and structural path only, never a supplied value or parser message. */
data class PolicyValidationDiagnostic(
    val code: ValidationDiagnosticCode,
    val path: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.ERROR,
    val policyId: PolicyId? = null,
    val ruleId: RuleId? = null,
) {
    val safeMessage: String
        get() =
            when (code) {
                ValidationDiagnosticCode.SCHEMA_NOT_FOUND -> {
                    "No trusted schema matched the policy schema identity."
                }

                ValidationDiagnosticCode.SCHEMA_IDENTITY_MISMATCH -> {
                    "The policy schema identity does not match the trusted schema."
                }

                ValidationDiagnosticCode.SCHEMA_DIGEST_MISMATCH -> {
                    "The trusted schema content digest is invalid."
                }

                ValidationDiagnosticCode.DUPLICATE_RULE_ID -> {
                    "Rule identifiers must be unique within a policy."
                }

                ValidationDiagnosticCode.UNKNOWN_BOUNDARY -> {
                    "The boundary is not supported by the trusted schema."
                }

                ValidationDiagnosticCode.UNKNOWN_FACT -> {
                    "The fact is not declared by the trusted schema."
                }

                ValidationDiagnosticCode.FACT_TYPE_MISMATCH -> {
                    "The expression fact type does not match the trusted descriptor."
                }

                ValidationDiagnosticCode.UNSUPPORTED_OPERATOR -> {
                    "The operator is not supported for this trusted fact."
                }

                ValidationDiagnosticCode.INVALID_POLICY_LITERAL -> {
                    "The literal is invalid for its declared policy type."
                }

                ValidationDiagnosticCode.DUPLICATE_MEMBERSHIP_VALUE -> {
                    "Membership values must be unique by policy semantics."
                }

                ValidationDiagnosticCode.UNKNOWN_ENUM_VALUE -> {
                    "The enum value is not declared by the trusted schema."
                }

                ValidationDiagnosticCode.UNKNOWN_OBLIGATION -> {
                    "The obligation is not declared by the trusted schema."
                }

                ValidationDiagnosticCode.OBLIGATION_PARAMETER_TYPE_MISMATCH -> {
                    "An obligation argument has an incompatible type."
                }

                ValidationDiagnosticCode.MISSING_OBLIGATION_PARAMETER -> {
                    "A required obligation argument is missing."
                }

                ValidationDiagnosticCode.UNSUPPORTED_CAPABILITY -> {
                    "The target does not support a required capability."
                }

                ValidationDiagnosticCode.RESOURCE_LIMIT_EXCEEDED -> {
                    "A policy resource limit was exceeded."
                }

                ValidationDiagnosticCode.INVALID_EXPRESSION_STRUCTURE -> {
                    "The expression structure is invalid."
                }
            }
}

sealed interface PolicyValidationResult {
    class Valid(
        val policy: ValidatedPolicy,
    ) : PolicyValidationResult

    class Invalid(
        diagnostics: Collection<PolicyValidationDiagnostic>,
    ) : PolicyValidationResult {
        val diagnostics: List<PolicyValidationDiagnostic> =
            immutableList(
                diagnostics,
                PolicyValidationDiagnostic::class.java,
                "PolicyValidationResult.Invalid.diagnostics",
            )

        init {
            require(this.diagnostics.isNotEmpty()) { "An invalid validation result requires diagnostics" }
        }
    }
}

/** Validates an untrusted policy against a caller-supplied trusted, immutable schema snapshot. */
fun interface TrustedSchemaResolver {
    fun resolve(identity: PolicySchemaIdentity): PolicySchema?
}

/** Host-owned capability support for the environment in which this policy may be evaluated. */
fun interface TrustedCapabilityView {
    fun supports(
        capability: CapabilityRef,
        boundary: BoundaryId,
    ): Boolean
}

fun interface PolicyValidator {
    fun validate(
        definition: PolicyDefinition,
        schemaResolver: TrustedSchemaResolver,
        capabilities: TrustedCapabilityView,
    ): PolicyValidationResult
}
