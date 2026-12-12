package dev.tramai.policy.dsl

import dev.tramai.policy.expression.PolicyExpression
import dev.tramai.policy.identity.BoundaryId
import dev.tramai.policy.identity.CapabilityId
import dev.tramai.policy.identity.CapabilityRef
import dev.tramai.policy.identity.ObligationId
import dev.tramai.policy.identity.ParameterId
import dev.tramai.policy.identity.PolicyId
import dev.tramai.policy.identity.PolicyRevision
import dev.tramai.policy.identity.PolicySchemaIdentity
import dev.tramai.policy.identity.PolicyScopeRef
import dev.tramai.policy.identity.RuleId
import dev.tramai.policy.identity.ScopeId
import dev.tramai.policy.identity.ScopeNamespace
import dev.tramai.policy.model.Deny
import dev.tramai.policy.model.ObligationSpec
import dev.tramai.policy.model.PolicyConstraint
import dev.tramai.policy.model.PolicyDefinition
import dev.tramai.policy.model.PolicyRule
import dev.tramai.policy.model.RequireMinimization

/**
 * Kotlin authoring surface over the frozen policy model.
 *
 * The DSL emits unvalidated [PolicyDefinition] values; it never produces a validated policy and
 * retains no executable closures, so the constructed graph stays purely structural. Limits and
 * semantic checks remain the responsibility of validation and canonicalization, exactly as for
 * programmatically built definitions. Expression builders live in [PolicyExpressions].
 */
@DslMarker
public annotation class PolicyDsl

/** Identity and revision of the policy under construction, plus its trusted schema identity. */
public data class PolicyIdentityRef(
    public val id: String,
    public val scopeNamespace: String,
    public val scopeId: String,
    public val revision: String,
    public val schemaIdentity: PolicySchemaIdentity,
)

/** Entry point: author one policy definition. */
@PolicyDsl
public fun policy(
    identity: PolicyIdentityRef,
    block: PolicyDefinitionBuilder.() -> Unit,
): PolicyDefinition {
    val builder = PolicyDefinitionBuilder()
    builder.block()
    return PolicyDefinition(
        PolicyId(identity.id),
        PolicyScopeRef(ScopeNamespace(identity.scopeNamespace), ScopeId(identity.scopeId)),
        PolicyRevision(identity.revision),
        identity.schemaIdentity,
        builder.rules(),
    )
}

/** Collects the rules of one policy under construction. */
@PolicyDsl
public class PolicyDefinitionBuilder internal constructor() {
    private var rules: List<PolicyRule> = emptyList()

    internal fun rules(): List<PolicyRule> = rules

    /** Appends one rule. [condition] must be a Boolean expression, as the model requires. */
    public fun rule(
        id: String,
        boundary: String,
        condition: PolicyExpression<Boolean>,
        block: PolicyRuleBuilder.() -> Unit = {},
    ) {
        val ruleBuilder = PolicyRuleBuilder()
        ruleBuilder.block()
        rules += PolicyRule(RuleId(id), BoundaryId(boundary), condition, ruleBuilder.constraints())
    }
}

/** Collects the constraints of one rule under construction. */
@PolicyDsl
public class PolicyRuleBuilder internal constructor() {
    private var constraints: List<PolicyConstraint> = emptyList()

    internal fun constraints(): List<PolicyConstraint> = constraints

    /** Adds a deny restriction; it never grants authority. */
    public fun deny() {
        constraints += Deny
    }

    /** Adds one or more declarative minimization requirements. */
    public fun requireMinimization(block: MinimizationBuilder.() -> Unit) {
        val builder = MinimizationBuilder()
        builder.block()
        constraints += RequireMinimization(builder.obligations())
    }
}

/** Collects the obligations of one minimization requirement. */
@PolicyDsl
public class MinimizationBuilder internal constructor() {
    private var obligations: List<ObligationSpec> = emptyList()

    internal fun obligations(): List<ObligationSpec> = obligations

    /** Declares one obligation with typed expression arguments keyed by parameter name. */
    public fun obligation(
        id: String,
        capability: String,
        block: ObligationBuilder.() -> Unit = {},
    ) {
        val builder = ObligationBuilder()
        builder.block()
        obligations += ObligationSpec(ObligationId(id), CapabilityRef(CapabilityId(capability)), builder.arguments())
    }
}

/** Collects the typed arguments of one obligation. */
@PolicyDsl
public class ObligationBuilder internal constructor() {
    private var arguments: Map<ParameterId, PolicyExpression<*>> = emptyMap()

    internal fun arguments(): Map<ParameterId, PolicyExpression<*>> = arguments

    /** Binds one parameter name to a typed expression. */
    public fun argument(
        parameter: String,
        expression: PolicyExpression<*>,
    ) {
        arguments += (ParameterId(parameter) to expression)
    }
}
