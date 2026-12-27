package dev.tramai.build.quality

import dev.tramai.build.quality.TestQualityConfiguration.MutationTargetFamily
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Real Git-backed Gradle task transport tests for base-authorized mutation authority retirement
 * (R071-04B3B-1, M48-M55).
 *
 * Exercises the actual `verifyMutationRatchet` Gradle task across real git base commits and
 * working-tree candidate transitions to prove authority transport end-to-end.
 */
class MutationAuthorityRetirementWiringTest : MutationRatchetTestSupport() {
    @TempDir
    lateinit var tempDir: File

    private val sampleFamily =
        MutationTargetFamily(
            modules = listOf(":sample"),
            targetClasses = listOf("dev.tramai.policy.*"),
            targetTests = listOf("dev.tramai.policy.PolicyTest"),
        )
    private val sampleFamilies = mapOf(policyFamily to sampleFamily)

    private val cohortDigest = "a".repeat(64)
    private val certToDigest = "b".repeat(64)
    private val historicalSha = "0".repeat(40)
    private val wrongBaseSha = "f".repeat(40)

    private val anchorRow = row("anchor", module = ":sample", status = "KILLED", outcome = "KILLED")
    private val basePop = population(listOf(anchorRow), families = sampleFamilies, measuredCommit = "base-head")

    private val cohortAdmissions: List<MutationPopulationAdmission> =
        listOf("m1", "m2", "m3").map { marker ->
            MutationPopulationAdmission(
                identity = identityOf(marker, policyFamily, ":sample"),
                status = "SURVIVED",
                outcome = "NON_KILLED",
                family = policyFamily,
                module = ":sample",
                analyzer = semantics,
                fromBaseSha = historicalSha,
                populationDigest = cohortDigest,
                reason = "synthetic cohort admission",
                authorizedBy = "fixture",
                authorizedAt = "2026-10-01T00:00:00Z",
            )
        }

    private val admissionSetDigest: String =
        MutationAuthorityDigestCertificates.admissionSetDigest(cohortAdmissions.map { it.identity })

    private val admissionPayloadDigest: String =
        MutationAuthorityRetirements.admissionPayloadDigest(cohortAdmissions)

    private fun fixture(name: String): File {
        val dir = File(tempDir, name).apply { mkdirs() }
        write(dir, "settings.gradle.kts", "rootProject.name = \"$name\"\ninclude(\":sample\")\n")
        write(dir, "build.gradle.kts", "plugins { id(\"tramai.maintainability-baseline\") }\n")
        write(dir, "sample/build.gradle.kts", "plugins { `java-library` }\n")
        write(
            dir,
            "config/quality/module-catalog.yml",
            """
            schemaVersion: "3"
            dependencyPolicies:
              testing:
                allowedLayers: [testing-support]
            entryDefaults:
              internal: &internal
                layer: "testing-support"
                maturity: "internal"
                publishability: "internal"
                apiStability: "excluded"
                visibility: "internal"
                owner: "testing"
                dependencyPolicy: "testing"
                releaseInclusion: "internal_only"
                rationale: "Provides a TestKit fixture module."
            modules:
              - path: ":sample"
                <<: *internal
            """.trimIndent() + "\n",
        )
        write(
            dir,
            "config/quality/test-quality.yml",
            """
            schemaVersion: "1"
            criticalModules: [":sample"]
            coverage:
              regressionTolerancePercentagePoints: 1.0
              exclusions: []
            mutation:
              regressionTolerancePercentagePoints: 1.0
              targetFamilies:
                $policyFamily:
                  modules: [":sample"]
                  targetClasses: ["dev.tramai.policy.*"]
                  targetTests: ["dev.tramai.policy.PolicyTest"]
            """.trimIndent() + "\n",
        )
        write(dir, "config/quality/mutation-classifications.yml", "schemaVersion: \"1\"\nclassifications: []\n")
        write(dir, "config/quality/mutation-evolution.yml", "schemaVersion: \"1\"\nrecords: []\n")
        ReportNormalizer.writeJson(basePop, File(dir, "config/quality/mutation-baseline.json"))
        return dir
    }

    private fun admissionsYaml(entries: List<MutationPopulationAdmission>): String {
        if (entries.isEmpty()) return "schemaVersion: \"1\"\nadmissions: []\n"
        return buildString {
            appendLine("schemaVersion: \"1\"")
            appendLine("admissions:")
            for (adm in entries) {
                appendLine("  - identity: \"${adm.identity}\"")
                appendLine("    status: \"${adm.status}\"")
                appendLine("    outcome: \"${adm.outcome}\"")
                appendLine("    family: \"${adm.family}\"")
                appendLine("    module: \"${adm.module}\"")
                appendLine("    analyzer:")
                appendLine("      pluginVersion: \"${adm.analyzer.pluginVersion}\"")
                appendLine("      engineVersion: \"${adm.analyzer.engineVersion}\"")
                appendLine("      mutators:")
                for (m in adm.analyzer.mutators) {
                    appendLine("        - \"$m\"")
                }
                appendLine("      timeoutConst: ${adm.analyzer.timeoutConst}")
                appendLine("      timeoutFactor: ${adm.analyzer.timeoutFactor}")
                appendLine("    fromBaseSha: \"${adm.fromBaseSha}\"")
                appendLine("    populationDigest: \"${adm.populationDigest}\"")
                appendLine("    reason: \"${adm.reason}\"")
                appendLine("    authorizedBy: \"${adm.authorizedBy}\"")
                appendLine("    authorizedAt: \"${adm.authorizedAt}\"")
            }
        }
    }

    private fun certificatesYaml(present: Boolean): String {
        if (!present) return "schemaVersion: \"1\"\ncertificates: []\n"
        return buildString {
            appendLine("schemaVersion: \"1\"")
            appendLine("certificates:")
            appendLine("  - fromAlgorithm: \"raw-v1\"")
            appendLine("    fromDigest: \"$cohortDigest\"")
            appendLine("    toAlgorithm: \"authority-v2\"")
            appendLine("    toDigest: \"$certToDigest\"")
            appendLine("    admissionSetDigest: \"$admissionSetDigest\"")
            appendLine("    fromBaseSha: \"$historicalSha\"")
            appendLine("    reason: \"synthetic digest migration\"")
            appendLine("    authorizedBy: \"fixture\"")
            appendLine("    authorizedAt: \"2026-10-01T00:00:00Z\"")
        }
    }

    private fun StringBuilder.appendCertificateBinding() {
        appendLine("    certificates:")
        appendLine("      - fromAlgorithm: \"raw-v1\"")
        appendLine("        fromDigest: \"$cohortDigest\"")
        appendLine("        toAlgorithm: \"authority-v2\"")
        appendLine("        toDigest: \"$certToDigest\"")
        appendLine("        admissionSetDigest: \"$admissionSetDigest\"")
        appendLine("        fromBaseSha: \"$historicalSha\"")
        appendLine("        reason: \"synthetic digest migration\"")
    }

    private fun pendingRetirementYaml(
        fromBaseSha: String,
        reason: String = "retire superseded synthetic cohort",
    ): String =
        buildString {
            appendLine("schemaVersion: \"1\"")
            appendLine("retirements:")
            appendLine("  - populationDigest: \"$cohortDigest\"")
            appendLine("    admissionCount: ${cohortAdmissions.size}")
            appendLine("    admissionSetDigest: \"$admissionSetDigest\"")
            appendLine("    admissionPayloadDigest: \"$admissionPayloadDigest\"")
            appendCertificateBinding()
            appendLine("    fromBaseSha: \"$fromBaseSha\"")
            appendLine("    reason: \"$reason\"")
            appendLine("    issue: \"#700\"")
            appendLine("    targetPhase: \"0.7.1\"")
            appendLine("    authorizedBy: \"owner\"")
            appendLine("    authorizedAt: \"2026-10-10T00:00:00Z\"")
        }

    private fun executedRetirementYaml(
        proposedFromBaseSha: String,
        executedFromBaseSha: String,
        reason: String = "retire superseded synthetic cohort",
    ): String =
        buildString {
            appendLine("schemaVersion: \"1\"")
            appendLine("retirements: []")
            appendLine("executed:")
            appendLine("  - populationDigest: \"$cohortDigest\"")
            appendLine("    admissionCount: ${cohortAdmissions.size}")
            appendLine("    admissionSetDigest: \"$admissionSetDigest\"")
            appendLine("    admissionPayloadDigest: \"$admissionPayloadDigest\"")
            appendCertificateBinding()
            appendLine("    proposedFromBaseSha: \"$proposedFromBaseSha\"")
            appendLine("    executedFromBaseSha: \"$executedFromBaseSha\"")
            appendLine("    reason: \"$reason\"")
            appendLine("    issue: \"#700\"")
            appendLine("    targetPhase: \"0.7.1\"")
            appendLine("    authorizedBy: \"owner\"")
            appendLine("    authorizedAt: \"2026-10-11T00:00:00Z\"")
        }

    private fun withdrawalYaml(
        proposedFromBaseSha: String,
        withdrawnFromBaseSha: String,
    ): String =
        buildString {
            appendLine("schemaVersion: \"1\"")
            appendLine("retirements: []")
            appendLine("withdrawals:")
            appendLine("  - populationDigest: \"$cohortDigest\"")
            appendLine("    admissionCount: ${cohortAdmissions.size}")
            appendLine("    admissionSetDigest: \"$admissionSetDigest\"")
            appendLine("    admissionPayloadDigest: \"$admissionPayloadDigest\"")
            appendCertificateBinding()
            appendLine("    proposedFromBaseSha: \"$proposedFromBaseSha\"")
            appendLine("    withdrawnFromBaseSha: \"$withdrawnFromBaseSha\"")
            appendLine("    reason: \"audited withdrawal before execution\"")
            appendLine("    issue: \"#700\"")
            appendLine("    targetPhase: \"0.7.1\"")
            appendLine("    authorizedBy: \"owner\"")
            appendLine("    authorizedAt: \"2026-10-11T00:00:00Z\"")
        }

    private fun write(
        dir: File,
        path: String,
        content: String,
    ) {
        val file = File(dir, path)
        file.parentFile.mkdirs()
        file.writeText(content)
    }

    private fun initAndCommit(
        dir: File,
        message: String,
    ): String {
        if (!File(dir, ".git").isDirectory) git(dir, "init")
        git(dir, "add", "-A")
        git(dir, "-c", "user.email=fixture@test", "-c", "user.name=fixture", "commit", "-m", message)
        return git(dir, "rev-parse", "HEAD").trim()
    }

    private fun git(
        dir: File,
        vararg args: String,
    ): String {
        val process =
            ProcessBuilder(listOf("git") + args)
                .directory(dir)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "git ${args.joinToString(" ")} failed: $output")
        return output
    }

    private fun runner(
        dir: File,
        baseSha: String,
    ): GradleRunner =
        GradleRunner
            .create()
            .withProjectDir(dir)
            .withArguments("verifyMutationRatchet", "-PtramaiMutationBaseSha=$baseSha", "--stacktrace")
            .withPluginClasspath()

    @Test
    fun `historical base without retirement ledger passes and wrong fromBaseSha on propose fails M52`() {
        val dir = fixture("propose-wiring")
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        val baseSha = initAndCommit(dir, "base with certified cohort")

        runner(dir, baseSha).build()

        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, pendingRetirementYaml(fromBaseSha = wrongBaseSha))
        val failed = runner(dir, baseSha).buildAndFail()
        assertTrue(failed.output.contains("M52"), "expected M52 from real task:\n${failed.output}")

        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, pendingRetirementYaml(fromBaseSha = baseSha))
        runner(dir, baseSha).build()
    }

    @Test
    fun `full two-phase lifecycle PROPOSE then RETAIN then EXECUTE then replay-blocked works through real task`() {
        val dir = fixture("full-lifecycle")
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        val sha1 = initAndCommit(dir, "certified base cohort")

        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, pendingRetirementYaml(fromBaseSha = sha1))
        runner(dir, sha1).build()
        val sha2 = initAndCommit(dir, "propose retirement")

        write(dir, "README.md", "unrelated doc change\n")
        runner(dir, sha2).build()

        write(
            dir,
            MutationAuthorityRetirementLoader.FILE_NAME,
            pendingRetirementYaml(fromBaseSha = sha1, reason = "rewritten while pending"),
        )
        val rewritten = runner(dir, sha2).buildAndFail()
        assertTrue(rewritten.output.contains("M54"), "expected M54 on rewrite:\n${rewritten.output}")

        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(emptyList()))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = false))
        write(
            dir,
            MutationAuthorityRetirementLoader.FILE_NAME,
            executedRetirementYaml(proposedFromBaseSha = sha1, executedFromBaseSha = sha2),
        )
        runner(dir, sha2).build()
        val sha3 = initAndCommit(dir, "execute atomic retirement")

        write(dir, "README.md", "post-retirement follow-up\n")
        runner(dir, sha3).build()

        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        write(
            dir,
            MutationPopulationPromotionLoader.FILE_NAME,
            buildString {
                appendLine("schemaVersion: \"1\"")
                appendLine("promotions:")
                appendLine("  - promotionBase: \"$sha3\"")
                appendLine("    populationDigest: \"$cohortDigest\"")
                appendLine("    admissions: ${cohortAdmissions.size}")
                appendLine("    certificates: 1")
            },
        )
        val replayed = runner(dir, sha3).buildAndFail()
        assertTrue(replayed.output.contains("M52"), "expected M52 on post-retirement replay:\n${replayed.output}")
        assertTrue(replayed.output.contains("M35"), "expected M35 when promotion is blocked:\n${replayed.output}")
        assertTrue(replayed.output.contains("M45"), "expected M45 when promotion is blocked:\n${replayed.output}")
    }

    @Test
    fun `same-transition propose and execute fails M48 and M37 and M47 at real task boundary`() {
        val dir = fixture("same-transition")
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        val baseSha = initAndCommit(dir, "certified base cohort")

        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(emptyList()))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = false))
        write(
            dir,
            MutationAuthorityRetirementLoader.FILE_NAME,
            executedRetirementYaml(proposedFromBaseSha = baseSha, executedFromBaseSha = baseSha),
        )
        val failed = runner(dir, baseSha).buildAndFail()
        assertTrue(failed.output.contains("M48"), "expected M48:\n${failed.output}")
        assertTrue(failed.output.contains("M37"), "expected M37:\n${failed.output}")
        assertTrue(failed.output.contains("M47"), "expected M47:\n${failed.output}")
    }

    @Test
    fun `silent deletion of pending proposal fails M55 while audited withdrawal passes with authority intact`() {
        val dir = fixture("withdrawal-wiring")
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        val sha1 = initAndCommit(dir, "certified base cohort")

        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, pendingRetirementYaml(fromBaseSha = sha1))
        val sha2 = initAndCommit(dir, "pending retirement committed")

        File(dir, MutationAuthorityRetirementLoader.FILE_NAME).delete()
        val silent = runner(dir, sha2).buildAndFail()
        assertTrue(silent.output.contains("M55"), "expected M55 on silent deletion:\n${silent.output}")

        write(
            dir,
            MutationAuthorityRetirementLoader.FILE_NAME,
            withdrawalYaml(proposedFromBaseSha = sha1, withdrawnFromBaseSha = sha2),
        )
        runner(dir, sha2).build()
    }

    @Test
    fun `malformed candidate retirement ledger with unknown key fails the real task closed`() {
        val dir = fixture("malformed-wiring")
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        val baseSha = initAndCommit(dir, "certified base cohort")

        write(
            dir,
            MutationAuthorityRetirementLoader.FILE_NAME,
            "schemaVersion: \"1\"\nwildcard: true\nretirements: []\n",
        )
        val failed = runner(dir, baseSha).buildAndFail()
        assertTrue(
            failed.output.contains("mutation-authority-retirements.yml"),
            "expected loader failure for unknown key:\n${failed.output}",
        )
    }

    @Test
    fun `inactive historical promotion declaration survives PROPOSE EXECUTE and WITHDRAW through real task`() {
        val dir = fixture("historical-promotion")
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        write(
            dir,
            MutationPopulationPromotionLoader.FILE_NAME,
            buildString {
                appendLine("schemaVersion: \"1\"")
                appendLine("promotions:")
                appendLine("  - promotionBase: \"$historicalSha\"")
                appendLine("    populationDigest: \"$cohortDigest\"")
                appendLine("    admissions: ${cohortAdmissions.size}")
                appendLine("    certificates: 1")
            },
        )
        val sha1 = initAndCommit(dir, "base with inactive historical promotion")

        // PROPOSE passes while preserving inactive historical promotion.
        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, pendingRetirementYaml(fromBaseSha = sha1))
        runner(dir, sha1).build()
        val sha2 = initAndCommit(dir, "propose retirement")

        // WITHDRAW passes while preserving inactive historical promotion.
        write(
            dir,
            MutationAuthorityRetirementLoader.FILE_NAME,
            withdrawalYaml(proposedFromBaseSha = sha1, withdrawnFromBaseSha = sha2),
        )
        runner(dir, sha2).build()

        // EXECUTE passes while preserving inactive historical promotion.
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(emptyList()))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = false))
        write(
            dir,
            MutationAuthorityRetirementLoader.FILE_NAME,
            executedRetirementYaml(proposedFromBaseSha = sha1, executedFromBaseSha = sha2),
        )
        runner(dir, sha2).build()
    }

    @Test
    fun `PROPOSE with simultaneous SHA-bound admission mint fails M54 and duplicate withdrawal fails M55`() {
        val dir = fixture("proposal-and-withdrawal-guards")
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        write(dir, "config/quality/mutation-authority-digest-certificates.yml", certificatesYaml(present = true))
        val sha1 = initAndCommit(dir, "certified base cohort")

        // PROPOSE + simultaneous SHA-bound admission mint alters M42 complete set -> M54.
        val extraAdm =
            MutationPopulationAdmission(
                identity = identityOf("extra_m42", policyFamily, ":sample"),
                status = "SURVIVED",
                outcome = "NON_KILLED",
                family = policyFamily,
                module = ":sample",
                analyzer = semantics,
                fromBaseSha = sha1,
                populationDigest = "c".repeat(64),
                reason = "piggyback mint",
                authorizedBy = "fixture",
                authorizedAt = "2026-10-10T00:00:00Z",
            )
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions + extraAdm))
        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, pendingRetirementYaml(fromBaseSha = sha1))
        val proposeFail = runner(dir, sha1).buildAndFail()
        assertTrue(proposeFail.output.contains("M54"), "expected M54 on PROPOSE + mint:\n${proposeFail.output}")

        // Clean PROPOSE succeeds, then WITHDRAW with valid + invalid second record fails M55.
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(cohortAdmissions))
        runner(dir, sha1).build()
        val sha2 = initAndCommit(dir, "clean propose")
        val twoWithdrawals =
            withdrawalYaml(proposedFromBaseSha = sha1, withdrawnFromBaseSha = sha2) +
                buildString {
                    appendLine("  - populationDigest: \"$cohortDigest\"")
                    appendLine("    admissionCount: ${cohortAdmissions.size}")
                    appendLine("    admissionSetDigest: \"$admissionSetDigest\"")
                    appendLine("    admissionPayloadDigest: \"$admissionPayloadDigest\"")
                    appendCertificateBinding()
                    appendLine("    proposedFromBaseSha: \"$sha1\"")
                    appendLine("    withdrawnFromBaseSha: \"$wrongBaseSha\"")
                    appendLine("    reason: \"bogus second withdrawal\"")
                    appendLine("    authorizedBy: \"owner\"")
                    appendLine("    authorizedAt: \"2026-10-11T00:00:00Z\"")
                }
        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, twoWithdrawals)
        val withdrawFail = runner(dir, sha2).buildAndFail()
        assertTrue(withdrawFail.output.contains("M55"), "expected M55 on multi-withdrawal:\n${withdrawFail.output}")
    }

    @Test
    fun `RETAIN rejects same-digest admission or cert invalidation while permitting unrelated digest admission`() {
        val dir = fixture("retain-binding-consistency")
        val twoAdm = cohortAdmissions.take(2)
        val twoSetDigest = MutationAuthorityDigestCertificates.admissionSetDigest(twoAdm.map { it.identity })
        val twoPayloadDigest = MutationAuthorityRetirements.admissionPayloadDigest(twoAdm)
        val uncertifiedPendingYaml = { baseSha: String ->
            buildString {
                appendLine("schemaVersion: \"1\"")
                appendLine("retirements:")
                appendLine("  - populationDigest: \"$cohortDigest\"")
                appendLine("    admissionCount: ${twoAdm.size}")
                appendLine("    admissionSetDigest: \"$twoSetDigest\"")
                appendLine("    admissionPayloadDigest: \"$twoPayloadDigest\"")
                appendLine("    certificates: []")
                appendLine("    fromBaseSha: \"$baseSha\"")
                appendLine("    reason: \"retire 2-admission uncertified cohort\"")
                appendLine("    authorizedBy: \"owner\"")
                appendLine("    authorizedAt: \"2026-10-10T00:00:00Z\"")
            }
        }
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(twoAdm))
        val sha1 = initAndCommit(dir, "uncertified 2-admission base")

        write(dir, MutationAuthorityRetirementLoader.FILE_NAME, uncertifiedPendingYaml(sha1))
        runner(dir, sha1).build()
        val sha2 = initAndCommit(dir, "propose uncertified retirement")

        // Case A at real task boundary: 3rd SHA-bound admission under SAME cohortDigest fails M54.
        val sameDigestThird = cohortAdmissions[2].copy(fromBaseSha = sha2)
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(twoAdm + sameDigestThird))
        val caseAFail = runner(dir, sha2).buildAndFail()
        assertTrue(caseAFail.output.contains("M54"), "expected M54 for Case A:\n${caseAFail.output}")

        // Case B at real task boundary: newly minted cert for SAME cohortDigest fails M54.
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(twoAdm))
        write(
            dir,
            "config/quality/mutation-authority-digest-certificates.yml",
            buildString {
                appendLine("schemaVersion: \"1\"")
                appendLine("certificates:")
                appendLine("  - fromAlgorithm: \"raw-v1\"")
                appendLine("    fromDigest: \"$cohortDigest\"")
                appendLine("    toAlgorithm: \"authority-v2\"")
                appendLine("    toDigest: \"$certToDigest\"")
                appendLine("    admissionSetDigest: \"$twoSetDigest\"")
                appendLine("    fromBaseSha: \"$sha2\"")
                appendLine("    reason: \"new cert on pending digest\"")
                appendLine("    authorizedBy: \"fixture\"")
                appendLine("    authorizedAt: \"2026-10-11T00:00:00Z\"")
            },
        )
        val caseBFail = runner(dir, sha2).buildAndFail()
        assertTrue(caseBFail.output.contains("M54"), "expected M54 for Case B:\n${caseBFail.output}")

        // Case D at real task boundary: genuinely unrelated SHA-bound admission under ANOTHER digest passes RETAIN.
        File(dir, "config/quality/mutation-authority-digest-certificates.yml").delete()
        val unrelated =
            sameDigestThird.copy(
                identity = identityOf("unrelated_d", policyFamily, ":sample"),
                populationDigest = "c".repeat(64),
            )
        write(dir, "config/quality/mutation-population-admissions.yml", admissionsYaml(twoAdm + unrelated))
        runner(dir, sha2).build()
    }
}
