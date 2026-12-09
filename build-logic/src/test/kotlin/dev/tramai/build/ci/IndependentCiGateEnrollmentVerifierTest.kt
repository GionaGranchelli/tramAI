package dev.tramai.build.ci

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Adversarial contract tests for [IndependentCiGateEnrollmentVerifier] (RC3 / R1 closure).
 *
 * Covers cases 1-6:
 * 1. Normal CI configuration -> PASS
 * 2. Remove `verifyCiGateEnrollment` invocation -> FAIL
 * 3. Disable its job (`if: false`, etc.) -> FAIL
 * 4. Add an unreachable execution condition -> FAIL
 * 5. Mask its failure (`continue-on-error: true`, `|| true`, etc.) -> FAIL
 * 6. Remove a required governance gate (`verifyModuleMatrixDrift`, `verifyModuleDocContract`,
 *    `verifyNoPublishedTestFixtures`) -> FAIL
 */
class IndependentCiGateEnrollmentVerifierTest {
    private val defaultCiGates =
        listOf(
            "verifyModuleMatrixDrift",
            "verifyModuleDocContract",
            "verifyNoPublishedTestFixtures",
            "verifyCiGateEnrollment",
        )

    private data class CiWorkflowSpec(
        val gates: List<String> =
            listOf(
                "verifyModuleMatrixDrift",
                "verifyModuleDocContract",
                "verifyNoPublishedTestFixtures",
                "verifyCiGateEnrollment",
            ),
        val jobIf: String? = null,
        val stepIf: String? = null,
        val continueOnErrorJob: Boolean = false,
        val continueOnErrorStep: Boolean = false,
        val mask: String = "",
        val branches: String? = "[release/0.7.0, master]",
        val branchesIgnore: String? = null,
        val pathsFilter: String? = null,
    )

    private fun ciWorkflow(spec: CiWorkflowSpec = CiWorkflowSpec()): String {
        val lines = mutableListOf("name: CI", "on:", "  pull_request:")
        spec.branches?.let { lines += "    branches: $it" }
        spec.branchesIgnore?.let { lines += "    branches-ignore: $it" }
        spec.pathsFilter?.let { lines += "    $it" }
        lines += "jobs:"
        lines += "  quality:"
        lines += "    runs-on: ubuntu-latest"
        spec.jobIf?.let { lines += "    if: $it" }
        if (spec.continueOnErrorJob) lines += "    continue-on-error: true"
        lines += "    strategy:"
        lines += "      matrix:"
        lines += "        include:"
        lines += "          - name: governance-integration"
        lines += "            gates: ${spec.gates.joinToString(" ")}"
        lines += "    steps:"
        lines += "      - uses: actions/checkout@v4"
        lines += "      - name: Run quality gates (\${{ matrix.name }})"
        spec.stepIf?.let { lines += "        if: $it" }
        if (spec.continueOnErrorStep) lines += "        continue-on-error: true"
        lines += "        run: |"
        lines += "          GRADLE_ARGS=(\${{ matrix.gates }} --no-daemon)"
        lines += "          ./gradlew \"\${GRADLE_ARGS[@]}\" ${spec.mask}"
        lines += "      - name: Upload quality reports"
        lines += "        if: always()"
        lines += "        uses: actions/upload-artifact@v4"
        lines += "        with:"
        lines += "          name: reports"
        lines += "          path: build/reports"
        return lines.joinToString("\n")
    }

    private fun independentWorkflow(
        command: String = "./gradlew verifyIndependentCiGateEnrollment --no-daemon",
        jobIf: String? = null,
        continueOnErrorStep: Boolean = false,
        branchesIgnore: String? = null,
        pathsFilter: String? = null,
    ): String {
        val lines = mutableListOf("name: Independent Gate Enrollment Audit", "on:", "  pull_request:")
        branchesIgnore?.let { lines += "    branches-ignore: $it" }
        pathsFilter?.let { lines += "    $it" }
        lines += "jobs:"
        lines += "  independent-gate-enrollment:"
        lines += "    runs-on: ubuntu-latest"
        jobIf?.let { lines += "    if: $it" }
        lines += "    steps:"
        lines += "      - uses: actions/checkout@v4"
        lines += "      - name: Verify independent CI gate enrollment"
        if (continueOnErrorStep) lines += "        continue-on-error: true"
        lines += "        run: $command"
        lines += "      - name: Upload enrollment audit reports"
        lines += "        if: always()"
        lines += "        uses: actions/upload-artifact@v4"
        lines += "        with:"
        lines += "          name: independent-gate-enrollment-reports"
        lines += "          path: build/reports"
        return lines.joinToString("\n")
    }

    private fun verify(
        ci: String? = ciWorkflow(),
        independent: String? = independentWorkflow(),
    ): List<CiGateEnrollmentFinding> {
        val workflows =
            buildMap {
                ci?.let { put("ci.yml", it) }
                independent?.let { put("ci-gate-enrollment-audit.yml", it) }
            }
        return IndependentCiGateEnrollmentVerifier.verify(
            workflows = workflows,
            requiredBranch = "release/0.7.0",
        )
    }

    // Case 1: Normal CI configuration -> PASS
    @Test
    fun `case 1 normal CI configuration passes`() {
        assertEquals(emptyList(), verify())
    }

    // Case 2: Remove verifyCiGateEnrollment invocation -> FAIL
    @Test
    fun `case 2 removing verifyCiGateEnrollment from ci yml fails`() {
        val withoutVerifier = defaultCiGates.filterNot { it == "verifyCiGateEnrollment" }
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(gates = withoutVerifier)))

        assertTrue(
            findings.any { it.gate == "verifyCiGateEnrollment" && it.detail.contains("no workflow step executes it") },
            "expected verifyCiGateEnrollment removal finding, got: $findings",
        )
    }

    @Test
    fun `case 2 moving verifyCiGateEnrollment into the independent audit workflow still fails`() {
        val withoutVerifier = defaultCiGates.filterNot { it == "verifyCiGateEnrollment" }
        val smuggledIndependent =
            independentWorkflow(
                command = "./gradlew verifyIndependentCiGateEnrollment verifyCiGateEnrollment --no-daemon",
            )
        val findings =
            verify(ci = ciWorkflow(CiWorkflowSpec(gates = withoutVerifier)), independent = smuggledIndependent)

        assertTrue(
            findings.any { it.gate == "verifyCiGateEnrollment" && it.detail.contains("no workflow step executes it") },
            "audit workflow must not satisfy verifyCiGateEnrollment on ci.yml's behalf, got: $findings",
        )
    }

    // Case 3: Disable its job (if: false, etc.) -> FAIL
    @Test
    fun `case 3 disabling the CI job with if false fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(jobIf = "false")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("job is conditional") }, "got: $findings")
    }

    @Test
    fun `case 3 disabling the CI job with expression false fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(jobIf = "\${{ false }}")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("job is conditional") }, "got: $findings")
    }

    // Case 4: Add an unreachable execution condition -> FAIL
    @Test
    fun `case 4 unreachable step condition on push event fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(stepIf = "\${{ github.event_name == 'push' }}")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("not proven to run for pull requests") }, "got: $findings")
    }

    @Test
    fun `case 4 unreachable conjoined pull_request condition fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(stepIf = "github.event_name == 'pull_request' && false")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("not proven to run for pull requests") }, "got: $findings")
    }

    @Test
    fun `case 4 pull_request branch filter excluding integration branch fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(branches = "[master]")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("does not run for pull_request events") }, "got: $findings")
    }

    @Test
    fun `case 4 pull_request paths filter on ci yml fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(pathsFilter = "paths: ['docs/**']")))

        assertTrue(
            findings.any { it.workflow == "ci.yml" && it.detail.contains("paths/paths-ignore") },
            "expected paths filter rejection, got: $findings",
        )
    }

    @Test
    fun `case 4 pull_request paths-ignore filter on ci yml fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(pathsFilter = "paths-ignore: ['.github/workflows/**']")))

        assertTrue(
            findings.any { it.workflow == "ci.yml" && it.detail.contains("paths/paths-ignore") },
            "expected paths-ignore filter rejection, got: $findings",
        )
    }

    // Case 5: Mask its failure (continue-on-error: true, || true, etc.) -> FAIL
    @Test
    fun `case 5 continue-on-error on step fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(continueOnErrorStep = true)))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("continue-on-error") }, "got: $findings")
    }

    @Test
    fun `case 5 continue-on-error on job fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(continueOnErrorJob = true)))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("continue-on-error") }, "got: $findings")
    }

    @Test
    fun `case 5 masking exit status with or-true fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(mask = "|| true")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("masks its exit status") }, "got: $findings")
    }

    @Test
    fun `case 5 masking exit status with or-exit-zero fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(mask = "|| exit 0")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("masks its exit status") }, "got: $findings")
    }

    // Case 6: Remove a required governance gate -> FAIL
    @Test
    fun `case 6 removing verifyModuleMatrixDrift fails and names it`() {
        val reduced = defaultCiGates.filterNot { it == "verifyModuleMatrixDrift" }
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(gates = reduced)))

        assertEquals(setOf("verifyModuleMatrixDrift"), findings.map { it.gate }.toSet())
        assertTrue(findings.single().detail.contains("no workflow step executes it"))
    }

    @Test
    fun `case 6 removing verifyModuleDocContract fails and names it`() {
        val reduced = defaultCiGates.filterNot { it == "verifyModuleDocContract" }
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(gates = reduced)))

        assertEquals(setOf("verifyModuleDocContract"), findings.map { it.gate }.toSet())
        assertTrue(findings.single().detail.contains("no workflow step executes it"))
    }

    @Test
    fun `case 6 removing verifyNoPublishedTestFixtures fails and names it`() {
        val reduced = defaultCiGates.filterNot { it == "verifyNoPublishedTestFixtures" }
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(gates = reduced)))

        assertEquals(setOf("verifyNoPublishedTestFixtures"), findings.map { it.gate }.toSet())
        assertTrue(findings.single().detail.contains("no workflow step executes it"))
    }

    // Boundary checks on missing / tampered workflows
    @Test
    fun `missing ci yml fails closed`() {
        val findings = verify(ci = null)

        assertTrue(findings.any { it.workflow == "ci.yml" && it.detail.contains("missing") }, "got: $findings")
    }

    @Test
    fun `missing independent audit workflow fails closed`() {
        val findings = verify(independent = null)

        assertTrue(
            findings.any { it.workflow == "ci-gate-enrollment-audit.yml" && it.detail.contains("missing") },
            "got: $findings",
        )
    }

    @Test
    fun `disabled independent audit workflow fails closed`() {
        val findings = verify(independent = independentWorkflow(jobIf = "false"))

        assertTrue(
            findings.any {
                it.workflow == "ci-gate-enrollment-audit.yml" &&
                    it.gate == "verifyIndependentCiGateEnrollment" &&
                    it.detail.contains("job is conditional")
            },
            "got: $findings",
        )
    }

    @Test
    fun `case 4 pull_request branches-ignore excluding integration branch on ci yml fails`() {
        val findings = verify(ci = ciWorkflow(CiWorkflowSpec(branches = null, branchesIgnore = "['release/**']")))

        assertEquals(defaultCiGates.toSet(), findings.map { it.gate }.toSet())
        assertTrue(findings.all { it.detail.contains("does not run for pull_request events") }, "got: $findings")
    }

    @Test
    fun `case 4 pull_request branches-ignore excluding integration branch on audit workflow fails`() {
        val findings = verify(independent = independentWorkflow(branchesIgnore = "[release/0.7.0]"))

        assertTrue(
            findings.any {
                it.workflow == "ci-gate-enrollment-audit.yml" &&
                    it.gate == "verifyIndependentCiGateEnrollment" &&
                    it.detail.contains("does not run for pull_request events")
            },
            "got: $findings",
        )
    }
}
