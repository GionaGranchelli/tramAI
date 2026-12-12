package dev.tramai.policy.internal.collections

import java.util.Collections

internal fun <T> immutableList(
    values: Collection<T>,
    elementType: Class<*>,
    name: String,
): List<T> {
    val copy = ArrayList<T>(values.size)
    values.forEachIndexed { index, value ->
        require(elementType.isInstance(value)) { "$name[$index] must be a ${elementType.simpleName}" }
        copy.add(value)
    }
    return Collections.unmodifiableList(copy)
}

internal fun <T> immutableSet(
    values: Collection<T>,
    elementType: Class<*>,
    name: String,
): Set<T> {
    val copy = LinkedHashSet<T>()
    values.forEachIndexed { index, value ->
        require(elementType.isInstance(value)) { "$name[$index] must be a ${elementType.simpleName}" }
        copy.add(value)
    }
    return Collections.unmodifiableSet(copy)
}

internal fun <K, V> immutableMap(
    values: Map<K, V>,
    keyType: Class<*>,
    valueType: Class<*>,
    name: String,
): Map<K, V> {
    val copy =
        values.entries
            .mapIndexed { index, entry ->
                val key = entry.key
                val value = entry.value
                require(keyType.isInstance(key)) { "$name key at entry $index must be a ${keyType.simpleName}" }
                require(valueType.isInstance(value)) { "$name value at entry $index must be a ${valueType.simpleName}" }
                key to value
            }.toMap()
    return Collections.unmodifiableMap(copy)
}
