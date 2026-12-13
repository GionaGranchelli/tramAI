package dev.tramai.policy.dsl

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
import dev.tramai.policy.identity.FactId
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.PolicyOperator
import dev.tramai.policy.schema.PolicyType

// Thin factories over the closed expression algebra. They retain no closures and perform no
// validation beyond the model's own constructor checks.

/** A typed literal. */
public fun <T : Any> literal(
    value: T,
    type: PolicyType<T>,
): PolicyExpression<T> = Literal(value, type)

/** A reference to a trusted schema fact. */
public fun <T : Any> factRef(
    id: String,
    type: PolicyType<T>,
): PolicyExpression<T> = FactRef(FactId(id), type)

/** Boolean equality of two same-typed operands. */
public fun <T : Any> eq(
    left: PolicyExpression<T>,
    right: PolicyExpression<T>,
): PolicyExpression<Boolean> = Equal(left, right)

/** Boolean inequality of two same-typed operands. */
public fun <T : Any> neq(
    left: PolicyExpression<T>,
    right: PolicyExpression<T>,
): PolicyExpression<Boolean> = NotEqual(left, right)

/** An ordered comparison of two same ordered-typed operands. */
public fun <T : Comparable<T>> compare(
    operator: PolicyOperator,
    left: PolicyExpression<T>,
    right: PolicyExpression<T>,
): PolicyExpression<Boolean> = OrderedComparison(left, operator, right)

/** Membership of a subject in a finite, nonempty set of same-typed literals. */
public fun <T : Any> inSet(
    value: PolicyExpression<T>,
    members: Collection<Literal<T>>,
): PolicyExpression<Boolean> = InSet(value, members)

/** Explicit structural presence check for an optional fact. */
public fun <T : Any> isPresent(fact: FactRef<T>): PolicyExpression<Boolean> = IsPresent(fact)

/** Convenience: a Boolean literal. */
public fun boolean(value: Boolean): PolicyExpression<Boolean> = Literal(value, BooleanPolicyType.BOOLEAN)
