package dev.tramai.build.quality

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Proves repository files read by ReleaseVerificationPluginTest invalidate its Test task. */
class BuildLogicTestInputInvalidationTest : StaticAnalysisContractTestBase() {
    private val releaseContractFilter =
        "dev.tramai.build.release.ReleaseVerificationPluginTest.T18*"

    private fun releaseContractTest(): Run =
        gradle(
            ":build-logic:test",
            "--tests",
            releaseContractFilter,
            "--console=plain",
        )

    private fun testTaskLine(run: Run): String =
        run.output.lineSequence().firstOrNull {
            it == "> Task :build-logic:test" || it.startsWith("> Task :build-logic:test ")
        } ?: ""

    private fun assertPassedAndExecuted(
        run: Run,
        context: String,
    ) {
        val line = testTaskLine(run)
        assertTrue(run.exit == 0, "$context should pass. Output: ${run.output.takeLast(2000)}")
        assertTrue(line.isNotEmpty(), "$context has no :build-logic:test status line")
        assertFalse(line.contains("UP-TO-DATE"), "$context should execute :build-logic:test: $line")
    }

    private fun assertFailedAndExecuted(
        run: Run,
        context: String,
    ) {
        val line = testTaskLine(run)
        assertTrue(line.isNotEmpty(), "$context has no :build-logic:test status line")
        assertFalse(line.contains("UP-TO-DATE"), "$context should execute :build-logic:test: $line")
        assertTrue(run.exit != 0, "$context should fail")
        val failureLine =
            run.output.lineSequence().firstOrNull {
                it.contains("ReleaseVerificationPluginTest > T18")
            }
        assertTrue(
            failureLine?.endsWith(" FAILED") == true,
            "$context should identify the release contract test: ${run.output.takeLast(1500)}",
        )
    }

    private fun assertUnchangedRunIsUpToDate(run: Run) {
        assertTrue(run.exit == 0, "unchanged release contract run should pass: ${run.output.takeLast(1200)}")
        assertTrue(
            testTaskLine(run).contains("UP-TO-DATE"),
            "unchanged release contract run should be UP-TO-DATE: ${testTaskLine(run)}",
        )
    }

    private fun verifyPublishWorkflowInput() {
        val publishWorkflow = File(worktree, ".github/workflows/publish.yml")
        val valid = publishWorkflow.readText()
        val requiredInvocation = "verify060MaintainabilityRelease --no-configuration-cache"
        assertTrue(valid.contains(requiredInvocation), "release workflow fixture lacks required invocation")
        publishWorkflow.writeText(valid.replace(requiredInvocation, "verify060MaintainabilityRelease"))
        try {
            assertFailedAndExecuted(releaseContractTest(), "publish.yml contract violation")
        } finally {
            publishWorkflow.writeText(valid)
        }
        assertPassedAndExecuted(releaseContractTest(), "restored release workflow run")
    }

    private fun verifyDocumentationIsNotAnInput() {
        val documentation = File(worktree, "docs/architecture/change-guides/README.md")
        val original = documentation.readText()
        try {
            documentation.writeText("$original\n<!-- unrelated incremental input probe -->\n")
            assertUnchangedRunIsUpToDate(releaseContractTest())
        } finally {
            documentation.writeText(original)
        }
    }

    private fun verifyRootBuildScriptInput() {
        val rootBuildScript = File(worktree, "build.gradle.kts")
        val valid = rootBuildScript.readText()
        val forbiddenWiring = "dependsOn(\"verify050ReleaseReadiness\")"
        assertFalse(valid.contains(forbiddenWiring), "root build script fixture already violates the contract")
        rootBuildScript.writeText("$valid\n// $forbiddenWiring\n")
        try {
            assertFailedAndExecuted(releaseContractTest(), "root build script contract violation")
        } finally {
            rootBuildScript.writeText(valid)
        }
        assertPassedAndExecuted(releaseContractTest(), "restored root build script run")
    }

    @Test
    fun `repository release contract files invalidate build logic test inputs`() {
        assertPassedAndExecuted(releaseContractTest(), "initial release contract run")
        assertUnchangedRunIsUpToDate(releaseContractTest())
        verifyPublishWorkflowInput()
        verifyDocumentationIsNotAnInput()
        verifyRootBuildScriptInput()
    }
}
