package dev.tramai.policy.dsl

import dev.tramai.policy.expression.And
import dev.tramai.policy.expression.Not
import dev.tramai.policy.expression.Or
import dev.tramai.policy.expression.PolicyExpression

// Boolean combinators over the closed expression algebra. They retain no closures and short-circuit
// in the stored operand order, exactly as the model nodes do.

/** Conjunction; short-circuits in stored operand order. */
public fun allOf(vararg operands: PolicyExpression<Boolean>): PolicyExpression<Boolean> = And(operands.toList())

/** Conjunction over a collection. */
public fun allOf(operands: Collection<PolicyExpression<Boolean>>): PolicyExpression<Boolean> = And(operands)

/** Disjunction; short-circuits in stored operand order. */
public fun anyOf(vararg operands: PolicyExpression<Boolean>): PolicyExpression<Boolean> = Or(operands.toList())

/** Disjunction over a collection. */
public fun anyOf(operands: Collection<PolicyExpression<Boolean>>): PolicyExpression<Boolean> = Or(operands)

/** Negation. */
public fun not(operand: PolicyExpression<Boolean>): PolicyExpression<Boolean> = Not(operand)
