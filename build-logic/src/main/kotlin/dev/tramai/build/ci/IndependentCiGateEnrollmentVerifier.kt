package dev.tramai.build.ci

import org.yaml.snakeyaml.Yaml

/**
 * Independently verifies that `.github/workflows/ci.yml` effectively executes all required governance
 * gates *and* `verifyCiGateEnrollment` itself, without relying on `ci.yml`'s own invocation path.
 *
 * Closes 0.7.4 residual risk R1: `verifyCiGateEnrollment` cannot observe its own removal from `ci.yml`
 * when invoked only from `ci.yml`. By running in a separate workflow (`ci-gate-enrollment-audit.yml`)
 * and excluding that audit workflow when auditing `ci.yml`, removing `verifyCiGateEnrollment` (or any
 * required governance gate) from `ci.yml` is immediately detected.
 *
 * Trust boundary (Case 7): an in-repo workflow cannot detect its own simultaneous deletion alongside
 * `ci.yml` from inside the repository alone. That residual boundary is enforced externally by:
 * 1. Mutual enrollment: `verifyCiGateEnrollment` in `ci.yml` also requires `verifyIndependentCiGateEnrollment`.
 * 2. `MergeGateTask` (`REQUIRED_WORKFLOWS` / `REQUIRED_CHECK_IDENTITIES`), which refuses merges via the
 *    GitHub API if `Independent Gate Enrollment Audit` or its check is absent or non-successful.
 * 3. GitHub Branch Protection / Repository Rulesets requiring the independent check server-side.
 */
object IndependentCiGateEnrollmentVerifier {
    const val DEFAULT_PRIMARY_WORKFLOW = "ci.yml"
    const val DEFAULT_INDEPENDENT_WORKFLOW = "ci-gate-enrollment-audit.yml"
    const val DEFAULT_INDEPENDENT_GATE = "verifyIndependentCiGateEnrollment"

    val DEFAULT_REQUIRED_CI_GATES: List<String> =
        listOf(
            "verifyModuleMatrixDrift",
            "verifyModuleDocContract",
            "verifyNoPublishedTestFixtures",
            "verifyCiGateEnrollment",
        )

    fun verify(
        workflows: Map<String, String>,
        requiredBranch: String,
        requiredCiGates: List<String> = DEFAULT_REQUIRED_CI_GATES,
        independentGate: String = DEFAULT_INDEPENDENT_GATE,
        primaryWorkflow: String = DEFAULT_PRIMARY_WORKFLOW,
        independentWorkflow: String = DEFAULT_INDEPENDENT_WORKFLOW,
        requiredEvent: String = "pull_request",
    ): List<CiGateEnrollmentFinding> {
        val findings = mutableListOf<CiGateEnrollmentFinding>()

        val primaryText = workflows[primaryWorkflow]
        if (primaryText == null) {
            findings +=
                CiGateEnrollmentFinding(
                    gate = "verifyCiGateEnrollment",
                    workflow = primaryWorkflow,
                    detail = "primary CI workflow '$primaryWorkflow' is missing, so required gates cannot be audited",
                )
        } else {
            // Audit CI workflows excluding the independent audit workflow itself so the audit workflow
            // cannot satisfy enrollment of CI gates (including verifyCiGateEnrollment) on ci.yml's behalf.
            val ciWorkflows = workflows.filterKeys { it != independentWorkflow }
            findings +=
                CiGateEnrollmentVerifier.verify(
                    workflows = ciWorkflows,
                    requiredGates = requiredCiGates,
                    requiredBranch = requiredBranch,
                    requiredEvent = requiredEvent,
                )
            findings += pathFilterFindings(primaryWorkflow, primaryText, requiredEvent, "verifyCiGateEnrollment")
        }

        val independentText = workflows[independentWorkflow]
        if (independentText == null) {
            findings +=
                CiGateEnrollmentFinding(
                    gate = independentGate,
                    workflow = independentWorkflow,
                    detail = "independent audit workflow '$independentWorkflow' is missing",
                )
        } else {
            findings +=
                CiGateEnrollmentVerifier.verify(
                    workflows = mapOf(independentWorkflow to independentText),
                    requiredGates = listOf(independentGate),
                    requiredBranch = requiredBranch,
                    requiredEvent = requiredEvent,
                )
            findings += pathFilterFindings(independentWorkflow, independentText, requiredEvent, independentGate)
        }

        return findings
    }

    /**
     * Rejects `paths` / `paths-ignore` on the required event trigger: a gate workflow filtered by path
     * would silently skip pull requests that do not touch those paths.
     */
    private fun pathFilterFindings(
        workflowName: String,
        text: String,
        requiredEvent: String,
        gate: String,
    ): List<CiGateEnrollmentFinding> {
        val root = runCatching { Yaml().load<Any?>(text) as? Map<*, *> }.getOrNull() ?: return emptyList()
        val triggers = root["on"] ?: root[true]
        val eventConfig = (triggers as? Map<*, *>)?.get(requiredEvent) as? Map<*, *> ?: return emptyList()
        val hasPathFilter = eventConfig.containsKey("paths") || eventConfig.containsKey("paths-ignore")
        return if (hasPathFilter) {
            listOf(
                CiGateEnrollmentFinding(
                    gate = gate,
                    workflow = workflowName,
                    detail =
                        "filters $requiredEvent with paths/paths-ignore, so it is not proven to run for all " +
                            "pull requests",
                ),
            )
        } else {
            emptyList()
        }
    }
}
