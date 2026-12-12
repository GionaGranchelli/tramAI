package dev.tramai.policy.contract

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class PolicyPackageDependencyArchitectureTest {
    @Test
    fun `production package imports follow the approved acyclic dependency graph`() {
        val sourceRoot = Path.of("src/main")
        val declarations =
            Files.walk(sourceRoot).use { paths ->
                paths
                    .filter {
                        Files.isRegularFile(it) &&
                            (it.toString().endsWith(".kt") || it.toString().endsWith(".java"))
                    }.map(::readPackageDeclaration)
                    .toList()
            }
        val packageNames = declarations.map { it.packageName }.toSet()
        val edges =
            declarations
                .flatMap { declaration ->
                    declaration.imports.mapNotNull { imported ->
                        packageNames
                            .filter { imported == it || imported.startsWith("$it.") }
                            .maxByOrNull(String::length)
                            ?.takeIf { it != declaration.packageName }
                            ?.let { declaration.packageName to it }
                    }
                }.toSet()
        val allowed = approvedPackageEdges()

        val violations = edges.filter { (from, to) -> to !in allowed[from].orEmpty() }
        assertThat(violations).isEmpty()
        assertThat(hasCycle(packageNames, edges)).isFalse()
    }

    private fun approvedPackageEdges(): Map<String, Set<String>> = foundationPackageEdges() + executionPackageEdges()

    private fun foundationPackageEdges(): Map<String, Set<String>> =
        mapOf(
            "dev.tramai.policy.identity" to emptySet(),
            "dev.tramai.policy.internal.collections" to emptySet(),
            "dev.tramai.policy.internal.budget" to
                setOf(
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.model",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.internal.collections",
                ),
            "dev.tramai.policy.schema" to
                setOf("dev.tramai.policy.identity", "dev.tramai.policy.internal.collections"),
            "dev.tramai.policy.schema.factory" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.internal.canonical",
                ),
            "dev.tramai.policy.expression" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.internal.collections",
                    "dev.tramai.policy.internal.canonical",
                ),
            "dev.tramai.policy.model" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.internal.collections",
                ),
            "dev.tramai.policy.internal.canonical" to
                setOf(
                    "dev.tramai.policy.internal.budget",
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.model",
                    "dev.tramai.policy.internal.collections",
                ),
        )

    private fun executionPackageEdges(): Map<String, Set<String>> =
        mapOf(
            "dev.tramai.policy.internal.resource" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.model",
                    "dev.tramai.policy.internal.canonical",
                    "dev.tramai.policy.facts",
                    "dev.tramai.policy.internal.collections",
                ),
            "dev.tramai.policy.facts" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.internal.collections",
                    "dev.tramai.policy.internal.canonical",
                ),
            "dev.tramai.policy.validation" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.model",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.internal.canonical",
                    "dev.tramai.policy.internal.resource",
                    "dev.tramai.policy.internal.collections",
                ),
            "dev.tramai.policy.evaluation" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.model",
                    "dev.tramai.policy.facts",
                    "dev.tramai.policy.validation",
                    "dev.tramai.policy.internal.collections",
                    "dev.tramai.policy.internal.canonical",
                    "dev.tramai.policy.internal.resource",
                ),
            "dev.tramai.policy.dsl" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.model",
                ),
            "dev.tramai.policy.serialization" to
                setOf(
                    "dev.tramai.policy.identity",
                    "dev.tramai.policy.schema",
                    "dev.tramai.policy.expression",
                    "dev.tramai.policy.model",
                    "dev.tramai.policy.internal.canonical",
                    "dev.tramai.policy.internal.resource",
                ),
        )

    private data class PackageDeclaration(
        val packageName: String,
        val imports: List<String>,
    )

    private fun readPackageDeclaration(path: Path): PackageDeclaration {
        val lines = Files.readAllLines(path)
        val packageName = lines.first { it.startsWith("package ") }.removePrefix("package ").removeSuffix(";")
        val imports =
            lines.filter { it.startsWith("import ") }.map {
                it
                    .removePrefix("import ")
                    .removeSuffix(";")
                    .removePrefix("static ")
                    .substringBefore(" as ")
            }
        return PackageDeclaration(packageName, imports)
    }

    private fun hasCycle(
        packages: Set<String>,
        edges: Set<Pair<String, String>>,
    ): Boolean {
        val outgoing = edges.groupBy({ it.first }, { it.second })
        val active = mutableSetOf<String>()
        val complete = mutableSetOf<String>()

        fun visit(node: String): Boolean =
            when {
                node in active -> {
                    true
                }

                node in complete -> {
                    false
                }

                else -> {
                    active += node
                    val cycle = outgoing[node].orEmpty().any(::visit)
                    active -= node
                    if (!cycle) complete += node
                    cycle
                }
            }
        return packages.any(::visit)
    }
}
