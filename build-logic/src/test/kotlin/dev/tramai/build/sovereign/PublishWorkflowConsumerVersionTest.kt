package dev.tramai.build.sovereign

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies that `.github/workflows/publish.yml` propagates `TRAMAI_VERSION` to the
 * standalone consumer smoke examples and that those examples do not hardcode a
 * stale `0.6.0` fallback version.
 */
class PublishWorkflowConsumerVersionTest {
    private val repoRoot =
        File(
            requireNotNull(System.getProperty("tramai.repositoryRoot")) {
                "tramai.repositoryRoot must be set"
            },
        )

    @Test
    fun `publish workflow passes tramaiVersion to both standalone consumer examples`() {
        val publishYml = File(repoRoot, ".github/workflows/publish.yml").readText()
        val springbootLine =
            publishYml
                .lineSequence()
                .dropWhile { !it.contains("examples/kotlin-springboot-example") }
                .take(3)
                .joinToString("\n")
        assertTrue(
            springbootLine.contains("-PtramaiVersion="),
            "publish.yml must pass -PtramaiVersion to examples/kotlin-springboot-example",
        )
        assertTrue(
            springbootLine.contains("-PtramaiUsePublished=true"),
            "publish.yml must pass -PtramaiUsePublished=true to examples/kotlin-springboot-example " +
                "so it resolves published mavenLocal artifacts instead of composite project()",
        )

        val sovereignSmokeLine =
            publishYml
                .lineSequence()
                .dropWhile { !it.contains("examples/sovereign-runtime-consumer-smoke") }
                .take(4)
                .joinToString("\n")
        assertTrue(
            sovereignSmokeLine.contains("-PtramaiVersion="),
            "publish.yml must pass -PtramaiVersion to examples/sovereign-runtime-consumer-smoke",
        )
    }

    @Test
    fun `standalone consumer examples do not hardcode stale 0_6_0 fallback`() {
        val sovereignSmoke = File(repoRoot, "examples/sovereign-runtime-consumer-smoke/build.gradle.kts").readText()
        assertFalse(
            sovereignSmoke.contains(".orElse(\"0.6.0\")"),
            "examples/sovereign-runtime-consumer-smoke/build.gradle.kts must not hardcode stale 0.6.0 fallback",
        )

        val springbootExample = File(repoRoot, "examples/kotlin-springboot-example/build.gradle.kts").readText()
        assertFalse(
            springbootExample.contains(".orElse(\"0.6.0\")"),
            "examples/kotlin-springboot-example/build.gradle.kts must not hardcode stale 0.6.0 fallback",
        )
    }
}
