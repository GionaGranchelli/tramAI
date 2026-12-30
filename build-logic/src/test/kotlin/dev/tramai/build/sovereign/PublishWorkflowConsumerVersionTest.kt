package dev.tramai.build.sovereign

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies that `.github/workflows/publish.yml` and `.github/workflows/ci.yml`
 * propagate exact TramAI version expressions and published-artifact resolution
 * flags to standalone consumer smoke examples, and that the example build
 * scripts fail closed instead of falling back to hardcoded versions.
 */
class PublishWorkflowConsumerVersionTest {
    private val repoRoot =
        File(
            requireNotNull(System.getProperty("tramai.repositoryRoot")) {
                "tramai.repositoryRoot must be set"
            },
        )

    private fun readContractInputs(): ContractInputs =
        ContractInputs(
            publishYml = File(repoRoot, ".github/workflows/publish.yml").readText(),
            ciYml = File(repoRoot, ".github/workflows/ci.yml").readText(),
            sovereignSmokeBuild =
                File(repoRoot, "examples/sovereign-runtime-consumer-smoke/build.gradle.kts").readText(),
            springbootBuild =
                File(repoRoot, "examples/kotlin-springboot-example/build.gradle.kts").readText(),
            springbootSettings =
                File(repoRoot, "examples/kotlin-springboot-example/settings.gradle.kts").readText(),
        )

    @Test
    fun `repository workflows and consumer examples satisfy publication continuity contracts`() {
        verifyContracts(readContractInputs())
    }

    @Test
    fun `rejects hardcoded version in workflow invocation`() {
        val inputs = readContractInputs()
        val mutated =
            inputs.copy(
                publishYml =
                    inputs.publishYml
                        .replace("-PtramaiVersion=\"\${TRAMAI_VERSION}\"", "-PtramaiVersion=0.6.0"),
            )
        assertFailsWith<AssertionError> { verifyContracts(mutated) }
    }

    @Test
    fun `rejects omitted tramaiVersion argument in workflow invocation`() {
        val inputs = readContractInputs()
        val mutated =
            inputs.copy(
                publishYml =
                    inputs.publishYml.replace(" -PtramaiVersion=\"\${TRAMAI_VERSION}\"", ""),
            )
        assertFailsWith<AssertionError> { verifyContracts(mutated) }
    }

    @Test
    fun `rejects disabled published mode in ci or publish workflow`() {
        val inputs = readContractInputs()
        val withoutCiFlag =
            inputs.copy(
                ciYml = inputs.ciYml.replace("-PtramaiUsePublished=true", ""),
            )
        assertFailsWith<AssertionError> { verifyContracts(withoutCiFlag) }

        val withoutPublishFlag =
            inputs.copy(
                publishYml = inputs.publishYml.replace("-PtramaiUsePublished=true", ""),
            )
        assertFailsWith<AssertionError> { verifyContracts(withoutPublishFlag) }
    }

    @Test
    fun `rejects unconditional composite includeBuild in springboot settings`() {
        val inputs = readContractInputs()
        val mutated =
            inputs.copy(
                springbootSettings =
                    "rootProject.name = \"kotlin-springboot-example\"\nincludeBuild(\"../..\")\n",
            )
        assertFailsWith<AssertionError> { verifyContracts(mutated) }
    }

    @Test
    fun `rejects hardcoded fallback version in consumer example build scripts`() {
        val inputs = readContractInputs()
        val mutatedSovereign =
            inputs.copy(
                sovereignSmokeBuild =
                    "val tramaiVersion = providers.gradleProperty(\"tramaiVersion\")" +
                        ".orElse(\"0.7.1-SNAPSHOT\")\n",
            )
        assertFailsWith<AssertionError> { verifyContracts(mutatedSovereign) }

        val mutatedSpringboot =
            inputs.copy(
                springbootBuild =
                    "val tramaiConsumerVersion = providers.gradleProperty(\"tramaiVersion\")" +
                        ".orElse(\"0.6.0\")\n",
            )
        assertFailsWith<AssertionError> { verifyContracts(mutatedSpringboot) }
    }

    private fun verifyContracts(inputs: ContractInputs) {
        val publishSpringboot =
            extractGradleInvocation(inputs.publishYml, "examples/kotlin-springboot-example")
        assertTrue(
            publishSpringboot.contains("-PtramaiVersion=\"\${TRAMAI_VERSION}\""),
            "publish.yml springboot invocation must pass -PtramaiVersion=\"\${TRAMAI_VERSION}\": $publishSpringboot",
        )
        assertTrue(
            publishSpringboot.contains("-PtramaiUsePublished=true"),
            "publish.yml springboot invocation must pass -PtramaiUsePublished=true: $publishSpringboot",
        )

        val publishSovereign =
            extractGradleInvocation(inputs.publishYml, "examples/sovereign-runtime-consumer-smoke")
        assertTrue(
            publishSovereign.contains("-PtramaiVersion=\"\${TRAMAI_VERSION}\""),
            "publish.yml sovereign smoke invocation must pass " +
                "-PtramaiVersion=\"\${TRAMAI_VERSION}\": $publishSovereign",
        )
        assertTrue(
            publishSovereign.contains("-PsovereignRuntimeVerificationRepo="),
            "publish.yml sovereign smoke invocation must pass verification repo: $publishSovereign",
        )

        val ciSpringboot =
            extractGradleInvocation(inputs.ciYml, "examples/kotlin-springboot-example")
        assertTrue(
            ciSpringboot.contains("-PtramaiVersion=\"\${TRAMAI_VERSION}\""),
            "ci.yml springboot invocation must pass -PtramaiVersion=\"\${TRAMAI_VERSION}\": $ciSpringboot",
        )
        assertTrue(
            ciSpringboot.contains("-PtramaiUsePublished=true"),
            "ci.yml springboot invocation must pass -PtramaiUsePublished=true: $ciSpringboot",
        )

        verifyNoHardcodedFallback(
            inputs.sovereignSmokeBuild,
            "examples/sovereign-runtime-consumer-smoke/build.gradle.kts",
        )
        verifyNoHardcodedFallback(
            inputs.springbootBuild,
            "examples/kotlin-springboot-example/build.gradle.kts",
        )
        assertTrue(
            inputs.springbootSettings.contains("providers.gradleProperty(\"tramaiUsePublished\")"),
            "examples/kotlin-springboot-example/settings.gradle.kts must gate includeBuild on tramaiUsePublished",
        )
    }

    private fun verifyNoHardcodedFallback(
        scriptText: String,
        path: String,
    ) {
        val hardcodedFallback = Regex("""\.orElse\(\s*"[0-9]+\.[0-9]+\.[0-9]+[^"]*"\s*\)""")
        assertFalse(
            hardcodedFallback.containsMatchIn(scriptText),
            "$path must not hardcode a version fallback",
        )
        assertFalse(
            scriptText.contains("\"0.6.0\"") || scriptText.contains("\"0.7.1-SNAPSHOT\""),
            "$path must not contain hardcoded 0.6.0 or 0.7.1-SNAPSHOT version strings",
        )
        assertTrue(
            scriptText.contains("throw GradleException("),
            "$path must fail with an actionable GradleException when version cannot be resolved",
        )
    }

    private fun extractGradleInvocation(
        workflowText: String,
        examplePath: String,
    ): String {
        val lines = workflowText.lines()
        val startIndex =
            lines.indexOfFirst { it.contains("./gradlew") && it.contains(examplePath) }
        assertTrue(
            startIndex >= 0,
            "Missing ./gradlew invocation for $examplePath",
        )
        val collected = mutableListOf<String>()
        var idx = startIndex
        while (idx < lines.size) {
            val line = lines[idx].trim()
            collected += line.removeSuffix("\\").trim()
            if (!line.endsWith("\\")) break
            idx++
        }
        return collected.joinToString(" ")
    }

    private data class ContractInputs(
        val publishYml: String,
        val ciYml: String,
        val sovereignSmokeBuild: String,
        val springbootBuild: String,
        val springbootSettings: String,
    )
}
