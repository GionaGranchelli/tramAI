package dev.tramai.build.ci

import dev.tramai.build.release.TramaiReleaseVerificationPlugin
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Real-task tests for `verifyIndependentCiGateEnrollment` (RC3).
 *
 * Verifies that [VerifyIndependentCiGateEnrollmentTask] actually reads workflow files from disk and
 * fails closed when `ci.yml` or `ci-gate-enrollment-audit.yml` is missing, empty, or drops a gate.
 */
class VerifyIndependentCiGateEnrollmentTaskTest {
    @TempDir
    lateinit var tempDir: File

    private fun taskOver(workflowDir: File): VerifyIndependentCiGateEnrollmentTask {
        val project = ProjectBuilder.builder().withProjectDir(tempDir).build()
        val task =
            project.tasks
                .register("verifyIndependentCiGateEnrollment", VerifyIndependentCiGateEnrollmentTask::class.java)
                .get()
        task.requiredCiGates.set(IndependentCiGateEnrollmentVerifier.DEFAULT_REQUIRED_CI_GATES)
        task.independentGate.set(IndependentCiGateEnrollmentVerifier.DEFAULT_INDEPENDENT_GATE)
        task.primaryWorkflow.set(IndependentCiGateEnrollmentVerifier.DEFAULT_PRIMARY_WORKFLOW)
        task.independentWorkflow.set(IndependentCiGateEnrollmentVerifier.DEFAULT_INDEPENDENT_WORKFLOW)
        task.requiredBranch.set("release/0.7.0")
        val workflows = project.fileTree(workflowDir)
        workflows.include("*.yml")
        workflows.include("*.yaml")
        task.workflowFiles.from(workflows)
        return task
    }

    private fun workflowDir(vararg files: Pair<String, String>): File =
        File(tempDir, "workflows").apply {
            mkdirs()
            files.forEach { (name, content) -> File(this, name).writeText(content) }
        }

    private fun compliantCi(): String =
        """
        name: CI
        on:
          pull_request:

        jobs:
          quality:
            runs-on: ubuntu-latest
            steps:
              - name: Governance integration gates
                run: |
                  ./gradlew verifyModuleMatrixDrift verifyModuleDocContract verifyNoPublishedTestFixtures verifyCiGateEnrollment --no-daemon
              - name: Upload quality reports
                if: always()
                uses: actions/upload-artifact@v4
                with:
                  name: reports
                  path: build/reports
        """.trimIndent()

    private fun compliantAudit(): String =
        """
        name: Independent Gate Enrollment Audit
        on:
          pull_request:

        jobs:
          independent-gate-enrollment:
            runs-on: ubuntu-latest
            steps:
              - name: Verify independent CI gate enrollment
                run: ./gradlew verifyIndependentCiGateEnrollment --no-daemon
              - name: Upload enrollment audit reports
                if: always()
                uses: actions/upload-artifact@v4
                with:
                  name: independent-gate-enrollment-reports
                  path: build/reports
        """.trimIndent()

    @Test
    fun `compliant workflows on disk pass`() {
        taskOver(
            workflowDir(
                "ci.yml" to compliantCi(),
                "ci-gate-enrollment-audit.yml" to compliantAudit(),
            ),
        ).verify()
    }

    @Test
    fun `empty workflow directory fails closed`() {
        val failure = assertFailsWith<GradleException> { taskOver(workflowDir()).verify() }

        assertContains(failure.message.orEmpty(), "no workflow files were found")
    }

    @Test
    fun `removing verifyCiGateEnrollment from ci yml on disk fails closed`() {
        val ciWithoutVerifier = compliantCi().replace(" verifyCiGateEnrollment", "")

        val failure =
            assertFailsWith<GradleException> {
                taskOver(
                    workflowDir(
                        "ci.yml" to ciWithoutVerifier,
                        "ci-gate-enrollment-audit.yml" to compliantAudit(),
                    ),
                ).verify()
            }

        assertContains(failure.message.orEmpty(), "verifyCiGateEnrollment")
        assertContains(failure.message.orEmpty(), "no workflow step executes it")
    }

    @Test
    fun `missing independent audit workflow on disk fails closed`() {
        val failure =
            assertFailsWith<GradleException> {
                taskOver(workflowDir("ci.yml" to compliantCi())).verify()
            }

        assertContains(failure.message.orEmpty(), "ci-gate-enrollment-audit.yml")
        assertContains(failure.message.orEmpty(), "missing")
    }

    @Test
    fun `plugin wires verifyIndependentCiGateEnrollment and verifyCiGateEnrollment with expected defaults`() {
        val project = ProjectBuilder.builder().withProjectDir(tempDir).build()
        project.plugins.apply(TramaiReleaseVerificationPlugin::class.java)

        val independentTask =
            project.tasks
                .named("verifyIndependentCiGateEnrollment", VerifyIndependentCiGateEnrollmentTask::class.java)
                .get()
        assertEquals(
            IndependentCiGateEnrollmentVerifier.DEFAULT_REQUIRED_CI_GATES,
            independentTask.requiredCiGates.get(),
        )
        assertEquals(
            IndependentCiGateEnrollmentVerifier.DEFAULT_INDEPENDENT_GATE,
            independentTask.independentGate.get(),
        )
        assertEquals(
            IndependentCiGateEnrollmentVerifier.DEFAULT_PRIMARY_WORKFLOW,
            independentTask.primaryWorkflow.get(),
        )
        assertEquals(
            IndependentCiGateEnrollmentVerifier.DEFAULT_INDEPENDENT_WORKFLOW,
            independentTask.independentWorkflow.get(),
        )
        assertEquals("release/0.7.0", independentTask.requiredBranch.get())

        val ciGateTask =
            project.tasks
                .named("verifyCiGateEnrollment", VerifyCiGateEnrollmentTask::class.java)
                .get()
        assertContains(
            ciGateTask.requiredGates.get(),
            IndependentCiGateEnrollmentVerifier.DEFAULT_INDEPENDENT_GATE,
        )
    }
}
