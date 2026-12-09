package dev.tramai.build.ci

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Independently audits `.github/workflows/ci.yml` and `.github/workflows/ci-gate-enrollment-audit.yml`
 * to prove that `verifyCiGateEnrollment` and all required governance gates are effectively executed on
 * pull requests without relying on `ci.yml`'s own invocation path (closes 0.7.4 residual risk R1).
 */
@DisableCachingByDefault(because = "Verification task has no output artifact")
abstract class VerifyIndependentCiGateEnrollmentTask : DefaultTask() {
    @get:Input
    abstract val requiredCiGates: ListProperty<String>

    @get:Input
    abstract val independentGate: Property<String>

    @get:Input
    abstract val primaryWorkflow: Property<String>

    @get:Input
    abstract val independentWorkflow: Property<String>

    @get:Input
    abstract val requiredBranch: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val workflowFiles: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val files = workflowFiles.files.filter { it.isFile }
        if (files.isEmpty()) {
            throw GradleException(
                "verifyIndependentCiGateEnrollment: no workflow files were found, so no gate could be " +
                    "audited. An empty workflow set is a finding, not a pass.",
            )
        }
        val workflows = files.associate { it.name to it.readText() }
        val findings =
            IndependentCiGateEnrollmentVerifier.verify(
                workflows = workflows,
                requiredBranch = requiredBranch.get(),
                spec =
                    IndependentCiGateEnrollmentVerifier.AuditSpec(
                        requiredCiGates = requiredCiGates.get(),
                        independentGate = independentGate.get(),
                        primaryWorkflow = primaryWorkflow.get(),
                        independentWorkflow = independentWorkflow.get(),
                    ),
            )
        if (findings.isNotEmpty()) {
            val detail = findings.joinToString(separator = "\n") { "  - ${it.describe()}" }
            throw GradleException(
                "verifyIndependentCiGateEnrollment: ${findings.size} enrollment violation(s) " +
                    "detected:\n$detail\n" +
                    "Both ci.yml (including verifyCiGateEnrollment) and the independent audit workflow " +
                    "must execute unconditionally on pull requests targeting '${requiredBranch.get()}' " +
                    "and upload diagnostics on failure.",
            )
        }
        logger.lifecycle(
            "verifyIndependentCiGateEnrollment: ${requiredCiGates.get().size} CI gate(s) and " +
                "independent gate '${independentGate.get()}' audited across ${files.size} workflow " +
                "file(s) for pull requests targeting '${requiredBranch.get()}'.",
        )
    }
}
