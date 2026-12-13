package dev.tramai.policy.validation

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
import dev.tramai.policy.identity.EnumTypeId
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.internal.canonical.PolicyCanonicalization
import dev.tramai.policy.internal.canonical.PolicyScalarSemantics
import dev.tramai.policy.internal.resource.PolicyResourceAccounting
import dev.tramai.policy.internal.resource.PolicyResourceLimitException
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.EnumDescriptor
import dev.tramai.policy.schema.EnumPolicyType
import dev.tramai.policy.schema.ObligationDescriptor
import dev.tramai.policy.schema.PolicyEnumValue
import dev.tramai.policy.schema.PolicyFactDescriptor
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicySchema
import dev.tramai.policy.schema.PolicyType
import dev.tramai.policy.validation.DiagnosticSeverity.ERROR
import dev.tramai.policy.validation.ValidationDiagnosticCode.DUPLICATE_RULE_ID
import dev.tramai.policy.validation.ValidationDiagnosticCode.FACT_TYPE_MISMATCH
import dev.tramai.policy.validation.ValidationDiagnosticCode.INVALID_POLICY_LITERAL
import dev.tramai.policy.validation.ValidationDiagnosticCode.MISSING_OBLIGATION_PARAMETER
import dev.tramai.policy.validation.ValidationDiagnosticCode.OBLIGATION_PARAMETER_TYPE_MISMATCH
import dev.tramai.policy.validation.ValidationDiagnosticCode.RESOURCE_LIMIT_EXCEEDED
import dev.tramai.policy.validation.ValidationDiagnosticCode.SCHEMA_DIGEST_MISMATCH
import dev.tramai.policy.validation.ValidationDiagnosticCode.SCHEMA_IDENTITY_MISMATCH
import dev.tramai.policy.validation.ValidationDiagnosticCode.SCHEMA_NOT_FOUND
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_BOUNDARY
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_ENUM_VALUE
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_FACT
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNKNOWN_OBLIGATION
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNSUPPORTED_CAPABILITY
import dev.tramai.policy.validation.ValidationDiagnosticCode.UNSUPPORTED_OPERATOR

/**
 * The concrete [PolicyValidator] for PAC-2C.
 *
 * It validates an unvalidated [PolicyDefinition] against a trusted [PolicySchema] supplied by the
 * caller's [TrustedSchemaResolver], verifies the definition's canonical digest, checks structural,
 * type, semantic and capability boundaries against the caller's [TrustedCapabilityView], and
 * constructs a [ValidatedPolicy] only when every check passes. Diagnostics are deterministic and
 * content-safe: identity and structural codes only, with no literal values, fact values or source
 * text.
 *
 * Resource limits are enforced by [PolicyResourceAccounting]; a limit breach is reported as
 * [RESOURCE_LIMIT_EXCEEDED]. Expression-walking checks live in [PolicyExpressionValidation].
 */
public class TrustedSchemaPolicyValidator : PolicyValidator {
    override fun validate(
        definition: PolicyDefinition,
        schemaResolver: TrustedSchemaResolver,
        capabilities: TrustedCapabilityView,
    ): PolicyValidationResult {
        val schema =
            try {
                schemaResolver.resolve(definition.schemaIdentity)
            } catch (_: Exception) {
                null
            }
        if (schema == null) {
            return PolicyValidationResult.Invalid(
                listOf(PolicyValidationDiagnostic(SCHEMA_NOT_FOUND, "schema", ERROR, definition.id)),
            )
        }
        return validateResolved(definition, schema, capabilities)
    }

    private fun validateResolved(
        definition: PolicyDefinition,
        schema: PolicySchema,
        capabilities: TrustedCapabilityView,
    ): PolicyValidationResult {
        val state = ValidationState(definition, schema, capabilities)
        state.checkSchemaIdentity()
        // Trusted schema structural protection first; a breach yields no further checks. Policy
        // resource protection second; a structural resource rejection stops all further processing so
        // a rejected definition can never produce a ValidatedPolicy.
        val structuralFailure = schemaStructuralFailure(state) || !state.checkResourceLimits()
        if (!structuralFailure) {
            val seenRuleIds = HashSet<RuleId>()
            for ((ruleIndex, rule) in definition.rules.withIndex()) {
                state.checkRule(rule, ruleIndex, seenRuleIds)
            }
        }
        return if (state.diagnostics.isNotEmpty()) {
            PolicyValidationResult.Invalid(state.diagnostics.sortedWith(DIAGNOSTIC_ORDER))
        } else {
            PolicyValidationResult.Valid(
                ValidatedPolicy.fromValidation(definition, schema, PolicyCanonicalization.policyDigest(definition)),
            )
        }
    }

    /** Records a schema structural resource breach; true when the schema failed structural protection. */
    private fun schemaStructuralFailure(state: ValidationState): Boolean =
        try {
            PolicyResourceAccounting.validateSchemaStructure(state.schema)
            false
        } catch (_: PolicyResourceLimitException) {
            state.diagnostics += state.diagnostic(RESOURCE_LIMIT_EXCEEDED, "schema")
            true
        }

    private companion object {
        /** Deterministic, content-safe diagnostic ordering. */
        val DIAGNOSTIC_ORDER: Comparator<PolicyValidationDiagnostic> =
            Comparator { left, right ->
                compareValuesBy(
                    left,
                    right,
                    { it.severity.ordinal },
                    { it.code.name },
                    { it.path },
                    { it.policyId?.value },
                    { it.ruleId?.value },
                )
            }
    }
}

/** Mutable validation state: the definition under validation, its trusted schema and accumulated diagnostics. */
internal class ValidationState(
    val definition: PolicyDefinition,
    val schema: PolicySchema,
    private val capabilities: TrustedCapabilityView,
) {
    val diagnostics = ArrayList<PolicyValidationDiagnostic>()
    val factDescriptors: Map<FactId, PolicyFactDescriptor<*>> = schema.facts.associateBy { it.id }
    val enumDescriptors: Map<EnumTypeId, EnumDescriptor> = schema.enums.associateBy { it.id }
    val obligationDescriptors: Map<ObligationId, ObligationDescriptor> = schema.obligations.associateBy { it.id }

    /** The rule whose expression subtree is currently being validated; diagnostics attribute to it. */
    var currentRule: PolicyRule? = null

    val rule: PolicyRule
        get() = currentRule ?: error("no rule under validation")

    fun checkSchemaIdentity() {
        if (schema.identity != definition.schemaIdentity) {
            diagnostics += diagnostic(SCHEMA_IDENTITY_MISMATCH, "schema")
        }
        if (PolicyCanonicalization.schemaDigest(schema) != definition.schemaIdentity.contentDigest) {
            diagnostics += diagnostic(SCHEMA_DIGEST_MISMATCH, "schema")
        }
    }

    /** True when the definition passes structural and scalar-limit protection. */
    fun checkResourceLimits(): Boolean =
        try {
            PolicyResourceAccounting.validateDefinitionStructure(definition)
            PolicyResourceAccounting.validateLiteralBounds(definition, schema)
            true
        } catch (_: PolicyResourceLimitException) {
            diagnostics += diagnostic(RESOURCE_LIMIT_EXCEEDED, "definition")
            false
        }

    fun checkRule(
        rule: PolicyRule,
        ruleIndex: Int,
        seenRuleIds: MutableSet<RuleId>,
    ) {
        val rulePath = "rules[$ruleIndex]"
        currentRule = rule
        if (!seenRuleIds.add(rule.id)) {
            diagnostics += diagnostic(DUPLICATE_RULE_ID, rulePath, rule)
        }
        if (rule.boundary !in schema.supportedBoundaries) {
            diagnostics += diagnostic(UNKNOWN_BOUNDARY, "$rulePath.boundary", rule)
        }
        val expressionValidator = PolicyExpressionValidation(this)
        expressionValidator.validate(rule.condition, "$rulePath.condition")
        for ((constraintIndex, constraint) in rule.constraints.withIndex()) {
            validateConstraint(constraint, "$rulePath.constraints[$constraintIndex]", rule)
        }
    }

    private fun validateConstraint(
        constraint: PolicyConstraint,
        path: String,
        rule: PolicyRule,
    ) {
        when (constraint) {
            Deny -> {
                Unit
            }

            is RequireMinimization -> {
                constraint.obligations.forEachIndexed { index, obligation ->
                    validateObligation(obligation, "$path.obligations[$index]", rule)
                }
            }
        }
    }

    private fun validateObligation(
        obligation: ObligationSpec,
        path: String,
        rule: PolicyRule,
    ) {
        val descriptor = obligationDescriptors[obligation.id]
        if (descriptor == null) {
            diagnostics += diagnostic(UNKNOWN_OBLIGATION, path, rule)
            return
        }
        if (descriptor.capability != obligation.capability) {
            diagnostics += diagnostic(UNSUPPORTED_CAPABILITY, path, rule)
            return
        }
        if (rule.boundary !in descriptor.supportedBoundaries) {
            diagnostics += diagnostic(UNKNOWN_BOUNDARY, "$path.boundary", rule)
        }
        if (!capabilities.supports(obligation.capability, rule.boundary)) {
            diagnostics += diagnostic(UNSUPPORTED_CAPABILITY, path, rule)
        }
        val parameters = descriptor.parameters.associateBy { it.id }
        for ((parameterId, argument) in obligation.arguments) {
            val parameter = parameters[parameterId]
            if (parameter == null) {
                diagnostics += diagnostic(MISSING_OBLIGATION_PARAMETER, "$path.arguments", rule)
                continue
            }
            val argumentType = PolicyExpressionValidation.inferType(argument)
            if (argumentType == null || argumentType != parameter.type) {
                diagnostics += diagnostic(OBLIGATION_PARAMETER_TYPE_MISMATCH, "$path.arguments", rule)
            }
            PolicyExpressionValidation(this).validate(argument, "$path.arguments")
        }
        for (parameter in descriptor.parameters) {
            if (parameter.required && parameter.id !in obligation.arguments) {
                diagnostics += diagnostic(MISSING_OBLIGATION_PARAMETER, "$path.arguments", rule)
            }
        }
    }

    internal fun diagnostic(
        code: ValidationDiagnosticCode,
        path: String,
        rule: PolicyRule? = null,
    ) = PolicyValidationDiagnostic(code, path, ERROR, definition.id, rule?.id)
}

/** Walks and type-checks one policy expression tree against the trusted schema. */
internal class PolicyExpressionValidation(
    private val state: ValidationState,
) {
    fun validate(
        expression: PolicyExpression<*>,
        path: String,
    ) {
        when (expression) {
            is Literal<*> -> {
                validateLiteral(expression, path)
            }

            is FactRef<*> -> {
                validateFactRef(expression, path)
            }

            is Equal<*> -> {
                validateBinaryBoolean(expression.left, expression.right, PolicyOperator.EQUAL, path)
            }

            is NotEqual<*> -> {
                validateBinaryBoolean(expression.left, expression.right, PolicyOperator.NOT_EQUAL, path)
            }

            is OrderedComparison<*> -> {
                validateOrdered(expression, path)
            }

            is InSet<*> -> {
                validateInSet(expression, path)
            }

            is And -> {
                expression.expressions.forEachIndexed { index, operand ->
                    validate(operand, "$path.expressions[$index]")
                }
            }

            is Or -> {
                expression.expressions.forEachIndexed { index, operand ->
                    validate(operand, "$path.expressions[$index]")
                }
            }

            is Not -> {
                validate(expression.expression, "$path.expression")
            }

            is IsPresent<*> -> {
                validateIsPresent(expression, path)
            }
        }
    }

    private fun validateLiteral(
        literal: Literal<*>,
        path: String,
    ) {
        if (!literal.type.accepts(literal.value)) {
            state.diagnostics += state.diagnostic(INVALID_POLICY_LITERAL, path)
            return
        }
        if (literal.type is EnumPolicyType) {
            val descriptor = state.enumDescriptors[literal.type.enumTypeId]
            val value = literal.value as PolicyEnumValue
            if (descriptor == null || value.valueId !in descriptor.valueIds) {
                state.diagnostics += state.diagnostic(UNKNOWN_ENUM_VALUE, path)
            }
        }
        // Scalar literal bounds are enforced once over the whole definition in the resource phase
        // against the schema-wide bounds; per-fact bounds apply to supplied fact values at evaluation.
    }

    private fun validateFactRef(
        factRef: FactRef<*>,
        path: String,
    ) {
        val descriptor = state.factDescriptors[factRef.id]
        if (descriptor == null) {
            state.diagnostics += state.diagnostic(UNKNOWN_FACT, path)
            return
        }
        if (descriptor.type != factRef.type) {
            state.diagnostics += state.diagnostic(FACT_TYPE_MISMATCH, path)
        }
        // A fact may only be referenced at a boundary the trusted schema declares for it.
        if (state.rule.boundary !in descriptor.supportedBoundaries) {
            state.diagnostics += state.diagnostic(UNKNOWN_BOUNDARY, path)
        }
    }

    private fun validateBinaryBoolean(
        left: PolicyExpression<*>,
        right: PolicyExpression<*>,
        operator: PolicyOperator,
        path: String,
    ) {
        val leftType = inferType(left)
        val rightType = inferType(right)
        if (leftType == null || rightType == null || leftType != rightType) {
            state.diagnostics += state.diagnostic(FACT_TYPE_MISMATCH, path)
            return
        }
        validate(left, "$path.left")
        validate(right, "$path.right")
        // The schema-declared legal-operator set must admit the expression's own operator for every
        // fact operand, so a NOT_EQUAL policy is rejected by an EQUAL-only schema.
        requireOperator(operator, left, path)
        requireOperator(operator, right, path)
    }

    /** The schema-declared legal-operator set must admit [operator] for every fact operand. */
    private fun requireOperator(
        operator: PolicyOperator,
        operand: PolicyExpression<*>,
        path: String,
    ) {
        if (operand is FactRef<*>) {
            val descriptor = state.factDescriptors[operand.id]
            if (descriptor != null && operator !in descriptor.legalOperators) {
                state.diagnostics += state.diagnostic(UNSUPPORTED_OPERATOR, path)
            }
        }
    }

    private fun validateOrdered(
        comparison: OrderedComparison<*>,
        path: String,
    ) {
        val leftType = inferType(comparison.left)
        if (leftType == null || !leftType.ordered) {
            state.diagnostics += state.diagnostic(UNSUPPORTED_OPERATOR, path)
            return
        }
        validateBinaryBoolean(comparison.left, comparison.right, comparison.operator, path)
        requireOperator(comparison.operator, comparison.left, path)
        requireOperator(comparison.operator, comparison.right, path)
    }

    private fun validateInSet(
        inSet: InSet<*>,
        path: String,
    ) {
        val subjectType = inferType(inSet.value)
        val seen = ArrayList<Any>()
        for ((index, member) in inSet.members.withIndex()) {
            // Members are literals: validate them as such so an undeclared enum member in a membership
            // set is rejected (UNKNOWN_ENUM_VALUE), not silently accepted.
            validateLiteral(member, "$path.members[$index]")
            if (subjectType != null && member.type != subjectType) {
                state.diagnostics += state.diagnostic(FACT_TYPE_MISMATCH, path)
            }
            // Duplicate membership is judged by policy-semantic equality, not reference equality.
            if (seen.any { PolicyScalarSemantics.semanticallyEqual(it, member.value, member.type) }) {
                state.diagnostics +=
                    state.diagnostic(
                        dev.tramai.policy.validation.ValidationDiagnosticCode.DUPLICATE_MEMBERSHIP_VALUE,
                        path,
                    )
            } else {
                seen += member.value
            }
        }
        validate(inSet.value, "$path.value")
        requireOperator(PolicyOperator.IN_SET, inSet.value, path)
    }

    private fun validateIsPresent(
        isPresent: IsPresent<*>,
        path: String,
    ) {
        val descriptor = state.factDescriptors[isPresent.fact.id]
        if (descriptor == null) {
            state.diagnostics += state.diagnostic(UNKNOWN_FACT, path)
            return
        }
        if (!descriptor.optional || PolicyOperator.IS_PRESENT !in descriptor.legalOperators) {
            state.diagnostics += state.diagnostic(UNSUPPORTED_OPERATOR, path)
        }
        if (state.rule.boundary !in descriptor.supportedBoundaries) {
            state.diagnostics += state.diagnostic(UNKNOWN_BOUNDARY, path)
        }
    }

    internal companion object {
        fun inferType(expression: PolicyExpression<*>): PolicyType<*>? =
            when (expression) {
                is Literal<*> -> expression.type
                is FactRef<*> -> expression.type
                is Equal<*> -> BooleanPolicyType.BOOLEAN
                is NotEqual<*> -> BooleanPolicyType.BOOLEAN
                is OrderedComparison<*> -> BooleanPolicyType.BOOLEAN
                is InSet<*> -> BooleanPolicyType.BOOLEAN
                is And -> BooleanPolicyType.BOOLEAN
                is Or -> BooleanPolicyType.BOOLEAN
                is Not -> BooleanPolicyType.BOOLEAN
                is IsPresent<*> -> BooleanPolicyType.BOOLEAN
            }
    }
}
