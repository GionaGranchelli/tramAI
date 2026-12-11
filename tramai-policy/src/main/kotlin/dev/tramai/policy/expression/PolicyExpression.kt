package dev.tramai.policy.expression

import dev.tramai.policy.model.FactId
import dev.tramai.policy.model.immutableList
import dev.tramai.policy.schema.BooleanPolicyType
import dev.tramai.policy.schema.OrderedPolicyType
import dev.tramai.policy.schema.PolicyType

/** Closed structural expression algebra. Nodes carry data only and never retain executable functions. */
sealed interface PolicyExpression<T : Any> {
    val type: PolicyType<T>
}

/** One exact, typed scalar literal. Mutable and coercible value types are excluded by PolicyType. */
class Literal<T : Any>(
    val value: T,
    override val type: PolicyType<T>,
) : PolicyExpression<T> {
    init {
        require(type.accepts(value)) { "Literal value does not match policy type $type" }
    }

    override fun equals(other: Any?): Boolean = other is Literal<*> && value == other.value && type == other.type

    override fun hashCode(): Int = 31 * value.hashCode() + type.hashCode()

    override fun toString(): String = "Literal(value=$value, type=$type)"
}

/** Reference to a trusted schema fact by stable ID; it does not embed or override its descriptor. */
class FactRef<T : Any>(
    val id: FactId,
    override val type: PolicyType<T>,
) : PolicyExpression<T> {
    override fun equals(other: Any?): Boolean = other is FactRef<*> && id == other.id && type == other.type

    override fun hashCode(): Int = 31 * id.hashCode() + type.hashCode()

    override fun toString(): String = "FactRef(id=$id, type=$type)"
}

class Equal<T : Any>(
    val left: PolicyExpression<T>,
    val right: PolicyExpression<T>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN

    init {
        require(left.type == right.type) { "EQUAL operands must have the same policy type" }
    }

    override fun equals(other: Any?): Boolean = other is Equal<*> && left == other.left && right == other.right

    override fun hashCode(): Int = 31 * left.hashCode() + right.hashCode()

    override fun toString(): String = "Equal(left=$left, right=$right)"
}

class NotEqual<T : Any>(
    val left: PolicyExpression<T>,
    val right: PolicyExpression<T>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN

    init {
        require(left.type == right.type) { "NOT_EQUAL operands must have the same policy type" }
    }

    override fun equals(other: Any?): Boolean = other is NotEqual<*> && left == other.left && right == other.right

    override fun hashCode(): Int = 31 * left.hashCode() + right.hashCode()

    override fun toString(): String = "NotEqual(left=$left, right=$right)"
}

/** Allowed operators in the closed PAC-1 schema and expression catalog. */
enum class PolicyOperator(
    val requiresOrderedType: Boolean,
) {
    EQUAL(false),
    NOT_EQUAL(false),
    LESS_THAN(true),
    LESS_THAN_OR_EQUAL(true),
    GREATER_THAN(true),
    GREATER_THAN_OR_EQUAL(true),
    IN_SET(false),
    IS_PRESENT(false),
}

class OrderedComparison<T : Comparable<T>>(
    val left: PolicyExpression<T>,
    val operator: PolicyOperator,
    val right: PolicyExpression<T>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN

    init {
        require(operator.requiresOrderedType) { "OrderedComparison requires an ordered comparison operator" }
        require(left.type == right.type) { "Ordered comparison operands must have the same policy type" }
        require(left.type is OrderedPolicyType<*>) {
            "Ordered comparison requires an exact numeric or temporal policy type"
        }
    }

    override fun equals(other: Any?): Boolean =
        other is OrderedComparison<*> && left == other.left && operator == other.operator && right == other.right

    override fun hashCode(): Int = listOf(left, operator, right).hashCode()

    override fun toString(): String = "OrderedComparison(left=$left, operator=$operator, right=$right)"
}

/** Membership in a finite, nonempty set of literals all matching the expression's scalar type. */
class InSet<T : Any>(
    val value: PolicyExpression<T>,
    members: Collection<Literal<T>>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN
    val members: List<Literal<T>> = immutableList(members, Literal::class.java, "InSet.members")

    init {
        require(this.members.isNotEmpty()) { "IN_SET requires at least one literal" }
        require(this.members.all { it.type == value.type }) { "IN_SET literals must match the value expression type" }
    }

    override fun equals(other: Any?): Boolean = other is InSet<*> && value == other.value && members == other.members

    override fun hashCode(): Int = 31 * value.hashCode() + members.hashCode()

    override fun toString(): String = "InSet(value=$value, members=$members)"
}

class And(
    expressions: Collection<PolicyExpression<Boolean>>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN
    val expressions: List<PolicyExpression<Boolean>> =
        immutableList(expressions, PolicyExpression::class.java, "And.expressions")

    init {
        require(this.expressions.isNotEmpty()) { "AND requires at least one expression" }
        require(this.expressions.all { it.type == BooleanPolicyType.BOOLEAN }) {
            "AND operands must be Boolean expressions"
        }
    }

    override fun equals(other: Any?): Boolean = other is And && expressions == other.expressions

    override fun hashCode(): Int = expressions.hashCode()

    override fun toString(): String = "And(expressions=$expressions)"
}

class Or(
    expressions: Collection<PolicyExpression<Boolean>>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN
    val expressions: List<PolicyExpression<Boolean>> =
        immutableList(expressions, PolicyExpression::class.java, "Or.expressions")

    init {
        require(this.expressions.isNotEmpty()) { "OR requires at least one expression" }
        require(this.expressions.all { it.type == BooleanPolicyType.BOOLEAN }) {
            "OR operands must be Boolean expressions"
        }
    }

    override fun equals(other: Any?): Boolean = other is Or && expressions == other.expressions

    override fun hashCode(): Int = expressions.hashCode()

    override fun toString(): String = "Or(expressions=$expressions)"
}

class Not(
    val expression: PolicyExpression<Boolean>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN

    init {
        require(expression.type == BooleanPolicyType.BOOLEAN) { "NOT operand must be a Boolean expression" }
    }

    override fun equals(other: Any?): Boolean = other is Not && expression == other.expression

    override fun hashCode(): Int = expression.hashCode()

    override fun toString(): String = "Not(expression=$expression)"
}

/** Explicit structural presence check; schema validation later confirms that the fact is optional. */
class IsPresent<T : Any>(
    val fact: FactRef<T>,
) : PolicyExpression<Boolean> {
    override val type: PolicyType<Boolean> = BooleanPolicyType.BOOLEAN

    override fun equals(other: Any?): Boolean = other is IsPresent<*> && fact == other.fact

    override fun hashCode(): Int = fact.hashCode()

    override fun toString(): String = "IsPresent(fact=$fact)"
}
