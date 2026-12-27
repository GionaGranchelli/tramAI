package dev.tramai.build.quality

import org.gradle.api.GradleException
import java.io.File

/**
 * Base-authoritative mutation authority (Epic 10.3c3).
 *
 * The mutation population and classifications that JUDGE a candidate PR must
 * come from the PR base / master, never from the candidate being judged. This
 * bundles the base `mutation-baseline.json` (exact population, identity
 * schema v2), the base `mutation-classifications.yml` (approved survivors),
 * and the base mutation slice of `test-quality.yml` (families, target
 * classes, target tests) into one hermetic snapshot.
 *
 * The base SHA is the enforcement authority. `MutationPopulationBaseline.measuredCommit`
 * is provenance only: TramAI squash-merges PRs, so the measurement commit may
 * be a pre-squash PR commit and not an ancestor of final master (true for the
 * 10.3c2 authority, measuredCommit 5856530e).
 */
data class MutationRatchetAuthority(
    val baseSha: String,
    val population: MutationPopulationBaseline,
    val classifications: MutationClassifications,
    val targetFamilies: Map<String, TestQualityConfiguration.MutationTargetFamily>,
    /**
     * Base-side preauthorizations for future classification enrollment
     * (0.7.1g1F). Defaults to [MutationClassificationEnrollments.NONE], which is
     * the most restrictive state: no authorization exists, so every
     * candidate-side classification addition still fails M08/M09.
     */
    val enrollments: MutationClassificationEnrollments = MutationClassificationEnrollments.NONE,
    /**
     * Base-side preauthorizations for admitting *appearing* candidate-only NON_KILLED identities
     * (0.7.1g1G3, M30-M39). A caller that intentionally has no authorizations must pass
     * [MutationPopulationAdmissions.NONE] explicitly; that is the most restrictive state, in which
     * every appearing survivor still fails M06.
     *
     * Deliberately has NO default: this input is enforcement authority, and a forgotten call site
     * must fail to compile rather than silently degrade the transition to "no authorizations".
     */
    val admissions: MutationPopulationAdmissions,
    /**
     * Base-side digest-migration certificates (0.7.1g1P2, M40-M47). OPTIONAL authority, like
     * [enrollments]: a base that predates the certificate ledger simply has none, which is the most
     * restrictive state - no certified migration exists, so every raw-v1 admission still fails M34.
     * A present ledger is validated by its own loader, so a malformed one fails hard rather than
     * degrading into "no certificates".
     *
     * The default is convenient for fixtures and is always the conservative answer; the loader passes
     * it explicitly, read from the base revision.
     */
    val certificates: MutationAuthorityDigestCertificates = MutationAuthorityDigestCertificates.NONE,
    /**
     * Base-side retirement authorizations and durable executed/withdrawal history (R071-04B3B-1,
     * M48-M55). OPTIONAL authority: a historical base without the ledger resolves to
     * [MutationAuthorityRetirements.NONE], so no retirement can be executed. A present but malformed
     * ledger fails closed through [MutationAuthorityRetirementLoader].
     */
    val retirements: MutationAuthorityRetirements = MutationAuthorityRetirements.NONE,
    /**
     * Base-side historical promotion declaration (if committed on the base revision). Carried here
     * so isolated retirement transitions (PROPOSE/EXECUTE/WITHDRAW) can distinguish unchanged
     * inactive historical promotion declarations from newly added, modified, removed, or active
     * promotions.
     */
    val promotion: MutationPopulationPromotion? = null,
    /**
     * Base-side historical evolution records (from `config/quality/mutation-evolution.yml` at
     * [baseSha]). Carried so isolated retirement transitions can permit unchanged historical
     * records while rejecting additions, removals, or rewrites.
     */
    val evolutionRecords: MutationEvolutionRecords = MutationEvolutionRecords("1", emptyList()),
)

/**
 * The candidate's committed proposal under review: its own mutation
 * population, classifications, and mutation target configuration. Never the
 * authority for its own regression — the base authority judges it.
 */
data class MutationRatchetCandidate(
    val population: MutationPopulationBaseline,
    val classifications: MutationClassifications,
    val targetFamilies: Map<String, TestQualityConfiguration.MutationTargetFamily>,
    /**
     * Enrollments proposed by this transition. They may be *validated* here but
     * they can never authorize a classification in the same transition: only
     * [MutationRatchetAuthority.enrollments] is consulted for authorization.
     */
    val enrollments: MutationClassificationEnrollments = MutationClassificationEnrollments.NONE,
    /**
     * Population admissions proposed by this transition. They may be *validated* here (M35 binds a
     * new authorization to the base it is proposed against), but they can never authorize an
     * admission in the same transition: only [MutationRatchetAuthority.admissions] is consulted,
     * so a candidate that both authorizes and admits fails M31.
     *
     * Deliberately has NO default, for the same reason as [MutationRatchetAuthority.admissions]:
     * the candidate ledger is the transition's proposal, so a task that forgets to load it must
     * not compile. Missing it silently turned every candidate proposal into "none".
     */
    val admissions: MutationPopulationAdmissions,
    /**
     * Certificates this transition proposes. They are validated here (M45 binds a newly introduced
     * certificate to the base it is proposed against, M46 rejects a rewritten retained one) but they
     * can never authorize a consumption in the same transition: only
     * [MutationRatchetAuthority.certificates] is consulted, so a candidate that both mints and
     * consumes fails M43.
     *
     * Defaults to [MutationAuthorityDigestCertificates.NONE] for fixtures. The loader always passes it
     * explicitly. A call site that forgot would weaken nothing: every removal then looks
     * unconsumed and M47 fails loudly, which is the conservative direction.
     */
    val certificates: MutationAuthorityDigestCertificates = MutationAuthorityDigestCertificates.NONE,
    /**
     * Promotion declaration proposed by this transition (0.7.1i). Not authority: it grants nothing
     * and authorizes no admission, it states that an already-certified evidence population is
     * carried across a release promotion boundary and therefore was not minted here, so M35/M45 do
     * not bind it to the promotion base.
     *
     * Defaults to absent, which is the conservative state: with no promotion every appearing
     * admission and certificate must still bind the transition base, exactly as before.
     */
    val promotion: MutationPopulationPromotion? = null,
    /**
     * Candidate retirement ledger (R071-04B3B-1, M48-M55). May propose new retirements (bound to
     * [MutationRatchetAuthority.baseSha] by M52), retain pending proposals (M54), record audited
     * withdrawals (M55), or execute a base-authorized retirement into immutable `executed` history
     * (M48/M50/M51/M53). Never authorizes execution in the same transition that proposes it.
     */
    val retirements: MutationAuthorityRetirements = MutationAuthorityRetirements.NONE,
)

object MutationRatchetAuthorityLoader {
    /**
     * Resolve the authoritative base SHA, mirroring cancellation safety and
     * critical coverage:
     *
     * - `-PtramaiMutationBaseSha=<sha>` (CI passes pull_request.base.sha /
     *   push event.before) — validated to be a real commit.
     * - absent → `git merge-base HEAD origin/master` (local development).
     *
     * Failure to obtain a valid SHA is a HARD failure. There is deliberately
     * no "base unavailable → use candidate authority" fallback: that would
     * destroy the entire ratchet guarantee (M20).
     */
    fun resolveBaseSha(
        rootDir: File,
        explicitBaseSha: String?,
    ): String {
        val explicit = explicitBaseSha?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) {
            requireCommitExists(rootDir, explicit)
            return explicit
        }
        val result = runGit(rootDir, listOf("merge-base", "HEAD", "origin/master"))
        if (result.exitCode != 0) {
            throw GradleException(
                "Cannot resolve mutation base SHA: pass -PtramaiMutationBaseSha=<sha> " +
                    "(CI: pull_request.base.sha / push before) or ensure origin/master is present. " +
                    "Git exit ${result.exitCode}: ${result.output.trim()}",
            )
        }
        val sha = result.output.trim()
        if (!sha.matches(Regex("[0-9a-f]{40}"))) {
            throw GradleException(
                "Cannot resolve mutation base SHA: git merge-base returned " +
                    "'$sha' — pass -PtramaiMutationBaseSha=<sha> or ensure origin/master is present.",
            )
        }
        return sha
    }

    /**
     * Load the base mutation authority at [baseSha] into a hermetic temp tree
     * so the EXISTING parsers run unchanged (including YAML validation). A
     * missing file at the base SHA is a HARD failure — the ratchet has no
     * authority to compare against and must fail closed (M20).
     */
    fun load(
        rootDir: File,
        baseSha: String,
    ): MutationRatchetAuthority {
        val tempDir =
            java.nio.file.Files
                .createTempDirectory("tramai-mutation-base-")
                .toFile()
        try {
            val qualityDir = File(tempDir, "config/quality").apply { mkdirs() }
            for (rel in MUTATION_SOURCE_FILES) {
                val result = runGit(rootDir, listOf("show", "$baseSha:$rel"))
                if (result.exitCode != 0) {
                    throw GradleException(
                        "Mutation base authority missing $rel at $baseSha: " +
                            "git exit ${result.exitCode}: ${result.output.trim()}",
                    )
                }
                File(qualityDir, rel.substringAfterLast('/')).writeText(result.output, Charsets.UTF_8)
            }
            val baselineFile = File(qualityDir, "mutation-baseline.json")
            val population = readPopulation(baselineFile, baseSha)
            val classifications = MutationClassificationLoader.load(tempDir)
            val configuration = TestQualityConfiguration.load(tempDir)
            // Optional ledgers (enrollments, admissions, certificates, retirements): absent at
            // historical bases resolves to NONE (strictest default); present malformed files fail hard.
            materializeOptional(rootDir, baseSha, MutationClassificationEnrollmentLoader.FILE_NAME, qualityDir)
            materializeOptional(rootDir, baseSha, MutationPopulationAdmissionLoader.FILE_NAME, qualityDir)
            materializeOptional(rootDir, baseSha, MutationAuthorityDigestCertificateLoader.FILE_NAME, qualityDir)
            materializeOptional(rootDir, baseSha, MutationAuthorityRetirementLoader.FILE_NAME, qualityDir)
            materializeOptional(rootDir, baseSha, MutationPopulationPromotionLoader.FILE_NAME, qualityDir)
            materializeOptional(rootDir, baseSha, "config/quality/mutation-evolution.yml", qualityDir)
            return MutationRatchetAuthority(
                baseSha = baseSha,
                population = population,
                classifications = classifications,
                targetFamilies = configuration.mutation.targetFamilies,
                enrollments = MutationClassificationEnrollmentLoader.load(tempDir),
                admissions = MutationPopulationAdmissionLoader.load(tempDir),
                certificates = MutationAuthorityDigestCertificateLoader.load(tempDir),
                retirements = MutationAuthorityRetirementLoader.load(tempDir),
                promotion = MutationPopulationPromotionLoader.load(tempDir),
                evolutionRecords = MutationEvolutionLoader.load(tempDir),
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun materializeOptional(
        rootDir: File,
        baseSha: String,
        relPath: String,
        qualityDir: File,
    ) {
        val result = runGit(rootDir, listOf("show", "$baseSha:$relPath"))
        if (result.exitCode == 0) {
            File(qualityDir, relPath.substringAfterLast('/')).writeText(result.output, Charsets.UTF_8)
        }
    }

    private fun readPopulation(
        baselineFile: File,
        baseSha: String,
    ): MutationPopulationBaseline =
        try {
            ReportNormalizer.readJson(baselineFile, MutationPopulationBaseline::class.java)
        } catch (e: com.fasterxml.jackson.core.JsonProcessingException) {
            throw GradleException("Base mutation-baseline.json at $baseSha is malformed: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw GradleException("Base mutation-baseline.json at $baseSha is malformed: ${e.message}", e)
        }

    private fun requireCommitExists(
        rootDir: File,
        sha: String,
    ) {
        val result = runGit(rootDir, listOf("cat-file", "-e", "$sha^{commit}"))
        if (result.exitCode != 0) {
            throw GradleException(
                "Mutation base SHA '$sha' is not a valid commit: git exit ${result.exitCode}: ${result.output.trim()}",
            )
        }
    }

    private data class GitResult(
        val output: String,
        val exitCode: Int,
    )

    private fun runGit(
        rootDir: File,
        args: List<String>,
    ): GitResult =
        ProcessBuilder(listOf("git") + args)
            .directory(rootDir)
            .redirectErrorStream(true)
            .start()
            .let { process ->
                val output = process.inputStream.bufferedReader().readText()
                val exitCode = process.waitFor()
                GitResult(output, exitCode)
            }

    private val MUTATION_SOURCE_FILES =
        listOf(
            "config/quality/mutation-baseline.json",
            "config/quality/mutation-classifications.yml",
            "config/quality/test-quality.yml",
            "config/quality/module-catalog.yml",
        )
}
