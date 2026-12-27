package dev.tramai.build.quality

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Real-task custody transport for the certificate lifecycle (Step 3b, M44-M47) and single-site
 * authority invariants.
 *
 * Historical P1M certificate assertions load immutable commit [P1M_MERGE] through
 * [MutationRatchetAuthorityLoader] so they remain permanent proof of the real P1M artifact even
 * after live repository authority is later retired or replaced. Separate tests verify live-tree
 * loader transport and single-production-site wiring.
 */
class CertificateCustodyTransportTest {
    private val repositoryRoot = repositoryRoot()
    private val p1mAuthority = MutationRatchetAuthorityLoader.load(repositoryRoot, P1M_MERGE)
    private val base = p1mAuthority.certificates
    private val admissions = p1mAuthority.admissions
    private val real = base.certificates.single()

    private fun checks(
        candidate: MutationAuthorityDigestCertificates,
        validConsumptions: Set<CertificateConsumption.Valid> = emptySet(),
    ) = MutationAuthorityDigestCertificateCeremony.checks(
        base = base,
        candidate = candidate,
        baseSha = base.certificates.single().fromBaseSha,
        validConsumptions = validConsumptions,
    )

    /** The facts the verifier produces for this base: same production site, same inputs. */
    private fun facts() = certifiedConsumptions(base, admissions, base.certificates.single().toDigest)

    @Test
    fun `the committed certificate survives an unchanged transition`() {
        val diagnostics = checks(base)

        assertTrue(diagnostics.isEmpty(), diagnostics.joinToString { it.message })
    }

    @Test
    fun `the committed certificate cannot be dropped without a proven consumption`() {
        val diagnostics = checks(MutationAuthorityDigestCertificates.NONE)

        assertTrue(diagnostics.single().message.contains("M47"), diagnostics.single().message)
    }

    @Test
    fun `dropping it is permitted once the consumption is proven from the real ledgers`() {
        val diagnostics = checks(MutationAuthorityDigestCertificates.NONE, facts())

        assertTrue(diagnostics.isEmpty(), diagnostics.joinToString { it.message })
    }

    @Test
    fun `the committed ledger really does prove a consumption for its own target digest`() {
        assertEquals(1, facts().size)
    }

    // ── The remaining lifecycle discriminators, over the real committed ledger ──

    @Test
    fun `T18 a retained certificate whose enforced payload was rewritten fails M46`() {
        val rewritten =
            MutationAuthorityDigestCertificate(
                fromAlgorithm = real.fromAlgorithm,
                fromDigest = real.fromDigest,
                toAlgorithm = real.toAlgorithm,
                toDigest = real.toDigest,
                admissionSetDigest = real.admissionSetDigest,
                fromBaseSha = real.fromBaseSha,
                reason = "rewritten after it was minted",
            )

        val diagnostics = checks(MutationAuthorityDigestCertificates("1", listOf(rewritten)))

        assertTrue(diagnostics.single().message.contains("M46"), diagnostics.single().message)
    }

    @Test
    fun `T17 a certificate introduced against another base fails M45`() {
        val foreign = foreignCertificate(fromDigest = "2".repeat(64), fromBaseSha = "b".repeat(40))

        val diagnostics =
            MutationAuthorityDigestCertificateCeremony.checks(
                base = base,
                candidate = MutationAuthorityDigestCertificates("1", listOf(real, foreign)),
                baseSha = real.fromBaseSha,
            )

        assertTrue(diagnostics.single().message.contains("M45"), diagnostics.single().message)
    }

    @Test
    fun `T14 a certificate absent from the base cannot be consumed, however it is cited`() {
        val foreign = foreignCertificate(fromDigest = "3".repeat(64), fromBaseSha = real.fromBaseSha)

        val verdict =
            verifyCertificateConsumption(
                certificate = foreign,
                baseCertificates = base,
                citedAdmissionPopulationDigest = foreign.fromDigest,
                baseAdmissionIdentities = admissions.admissions.map { it.identity },
                freshAuthorityProjectionHash = foreign.toDigest,
            )

        assertTrue(verdict is CertificateConsumption.Invalid, "expected a refusal, got $verdict")
        assertTrue(
            (verdict as CertificateConsumption.Invalid).diagnostic.message.contains("M43"),
            verdict.diagnostic.message,
        )
    }

    /** A certificate with the real one's shape but a different provenance or source digest. */
    private fun foreignCertificate(
        fromDigest: String,
        fromBaseSha: String,
    ) = MutationAuthorityDigestCertificate(
        fromAlgorithm = real.fromAlgorithm,
        fromDigest = fromDigest,
        toAlgorithm = real.toAlgorithm,
        toDigest = real.toDigest,
        admissionSetDigest = real.admissionSetDigest,
        fromBaseSha = fromBaseSha,
        reason = "foreign certificate",
    )

    @Test
    fun `T7 the real committed baseline cannot supply the authority context itself`() {
        val committed =
            ReportNormalizer.readJson(
                File(repositoryRoot, "config/quality/mutation-baseline.json"),
                MutationPopulationBaseline::class.java,
            )

        // The real task's authority context is derived from the fresh measurement: an identical
        // committed population yields the proof, and its authority projection is the measured one.
        val matched = MutationPopulationEvolutionProof.exactComparison(committed, committed)
        assertTrue(matched.diagnostics.isEmpty(), matched.diagnostics.toString())
        assertTrue(matched.proof != null, "an identical measurement must produce a proof")

        // A baseline edited on the candidate side - here by one extra row - obtains no proof at all,
        // so an edited ledger cannot put its own authority context in front of M34/M44/M47.
        val tampered =
            committed.copy(
                mutants = committed.mutants + committed.mutants.first().copy(identity = "fabricated-identity"),
            )
        assertEquals(null, MutationPopulationEvolutionProof.exactComparison(committed, tampered).proof)
    }

    @Test
    fun `the authority facts are produced exactly once and shared with every consumer`() {
        val verifier = source("MutationRatchetVerifier.kt")
        val ceremony = source("MutationPopulationAdmissionCeremony.kt")

        // One production event for the whole transition. Value-equal recomputation is not the same
        // property as shared evidence: only one production site makes it impossible for M34, the
        // admission lifecycle and M44/M47 to disagree about which consumptions were proven.
        assertEquals(
            1,
            Regex("admissionAuthority\\(").findAll(verifier).count(),
            "the transition must produce its authority facts exactly once",
        )
        // The ceremony receives the authority; it must never rebuild it.
        assertEquals(
            0,
            Regex("admissionAuthority\\(").findAll(ceremony).count(),
            "the admission ceremony must not re-derive authority facts",
        )
        // And the certificate lifecycle consumes that same local rather than its own copy.
        assertTrue(
            verifier.contains("validConsumptions = admissionAuthority.certifiedConsumptions"),
            "M44/M47 must consume the same local authority M34 was judged on",
        )
        // Retirement authority (M48-M55) likewise has exactly one production site shared by M37/M47.
        assertEquals(
            1,
            Regex("MutationAuthorityRetirementCeremony\\.evaluate\\(").findAll(verifier).count(),
            "the transition must produce its retirement authority facts exactly once",
        )
        assertEquals(
            0,
            Regex("MutationAuthorityRetirementCeremony\\.evaluate\\(").findAll(ceremony).count(),
            "the admission ceremony must not re-derive retirement authority",
        )
        assertTrue(
            verifier.contains("validRetirements = retirementAuthority.validExecutions"),
            "M47 must consume the same retirement authority facts M37 was judged on",
        )
    }

    @Test
    fun `live repository ledgers load through the real loaders and remain custody-consistent`() {
        val liveCertificates = MutationAuthorityDigestCertificateLoader.load(repositoryRoot)
        val liveAdmissions = MutationPopulationAdmissionLoader.load(repositoryRoot)
        val liveRetirements = MutationAuthorityRetirementLoader.load(repositoryRoot)
        val liveCertChecks =
            MutationAuthorityDigestCertificateCeremony.checks(
                base = liveCertificates,
                candidate = liveCertificates,
                baseSha = P1M_MERGE,
            )
        assertTrue(liveCertChecks.isEmpty(), liveCertChecks.joinToString { it.message })
        assertTrue(liveAdmissions.schemaVersion == "1")
        assertTrue(liveRetirements.schemaVersion == "1")
    }

    private val qualitySource = "build-logic/src/main/kotlin/dev/tramai/build/quality"

    private fun source(name: String) = File(repositoryRoot, "$qualitySource/$name").readText()

    /**
     * The repository root, found by walking up to the `gradlew` marker (the idiom the other
     * real-task tests use) rather than assuming a fixed depth below it.
     */
    private fun repositoryRoot(): File {
        var candidate = File(System.getProperty("user.dir"))
        while (candidate.parentFile != null && !File(candidate, "gradlew").isFile) {
            candidate = candidate.parentFile!!
        }
        check(File(candidate, "gradlew").isFile) {
            "no repository root (gradlew marker) found above ${System.getProperty("user.dir")}"
        }
        return candidate
    }

    private companion object {
        /** Immutable P1M merge commit carrying the historical 67 admissions and 1 certificate. */
        const val P1M_MERGE = "9ebe7b4430760ac313874750e7c5ac9bbe56ef1e"
    }
}
