package dev.tramai.build.quality

import kotlin.test.assertTrue

/**
 * Shared synthetic-cohort test harness for the M48-M55 retirement ceremony suites.
 *
 * Abstract so JUnit discovers `@Test` methods only in the concrete positive and adversarial suites.
 */
abstract class MutationAuthorityRetirementTestSupport : MutationRatchetTestSupport() {
    protected val shaBase1 = "1".repeat(40)
    protected val shaBase2 = "2".repeat(40)
    protected val shaBase3 = "3".repeat(40)
    protected val shaOther = "9".repeat(40)

    protected val digestA = "a".repeat(64)
    protected val digestATarget = "b".repeat(64)
    protected val digestB = "c".repeat(64)
    protected val digestBTarget = "d".repeat(64)
    protected val digestUnknown = "e".repeat(64)

    protected val anchor = row("anchor", status = "KILLED", outcome = "KILLED")
    protected val basePop = population(listOf(anchor))

    protected data class RetirementScenario(
        val baseSha: String = "1".repeat(40),
        val basePopulation: MutationPopulationBaseline? = null,
        val candidatePopulation: MutationPopulationBaseline? = null,
        val baseClassifications: MutationClassifications? = null,
        val candidateClassifications: MutationClassifications? = null,
        val baseEnrollments: MutationClassificationEnrollments = MutationClassificationEnrollments.NONE,
        val candidateEnrollments: MutationClassificationEnrollments = MutationClassificationEnrollments.NONE,
        val baseAdmissions: List<MutationPopulationAdmission> = emptyList(),
        val candidateAdmissions: List<MutationPopulationAdmission> = emptyList(),
        val baseCerts: List<MutationAuthorityDigestCertificate> = emptyList(),
        val candidateCerts: List<MutationAuthorityDigestCertificate> = emptyList(),
        val baseRetirements: MutationAuthorityRetirements = MutationAuthorityRetirements.NONE,
        val candidateRetirements: MutationAuthorityRetirements = MutationAuthorityRetirements.NONE,
        val basePromotion: MutationPopulationPromotion? = null,
        val promotion: MutationPopulationPromotion? = null,
        val baseEvolutionRecords: MutationEvolutionRecords = MutationEvolutionRecords("1", emptyList()),
        val candidateTargetFamilies: Map<String, TestQualityConfiguration.MutationTargetFamily>? = null,
        val evolution: MutationPopulationEvolution = MutationPopulationEvolution.FORBID,
        val evolutionEvidence: MutationEvolutionEvidence = MutationEvolutionEvidence(),
    )

    protected fun cohortA(): List<MutationPopulationAdmission> =
        listOf(
            admission("alpha1", populationDigest = digestA, fromBaseSha = shaOther),
            admission("alpha2", populationDigest = digestA, fromBaseSha = shaOther),
            admission("alpha3", populationDigest = digestA, fromBaseSha = shaOther),
        )

    protected fun cohortB(): List<MutationPopulationAdmission> =
        listOf(
            admission("beta1", populationDigest = digestB, fromBaseSha = shaOther),
            admission("beta2", populationDigest = digestB, fromBaseSha = shaOther),
        )

    protected fun certFor(
        fromDigest: String,
        toDigest: String,
        boundAdmissions: List<MutationPopulationAdmission>,
        fromBaseSha: String = shaOther,
        reason: String = "synthetic digest migration",
    ): MutationAuthorityDigestCertificate =
        MutationAuthorityDigestCertificate(
            fromAlgorithm = MutationAuthorityDigestCertificates.ALGORITHM_RAW_V1,
            fromDigest = fromDigest,
            toAlgorithm = MutationAuthorityDigestCertificates.ALGORITHM_AUTHORITY_V2,
            toDigest = toDigest,
            admissionSetDigest =
                MutationAuthorityDigestCertificates.admissionSetDigest(boundAdmissions.map { it.identity }),
            fromBaseSha = fromBaseSha,
            reason = reason,
            authorizedBy = "fixture",
            authorizedAt = "2026-10-01T00:00:00Z",
        )

    protected fun proposalFor(
        cohort: List<MutationPopulationAdmission>,
        certs: List<MutationAuthorityDigestCertificate> = emptyList(),
        fromBaseSha: String = shaBase1,
        reason: String = "retire superseded cohort",
    ): MutationAuthorityRetirement =
        MutationAuthorityRetirement(
            populationDigest = cohort.first().populationDigest,
            admissionCount = cohort.size,
            admissionSetDigest = MutationAuthorityDigestCertificates.admissionSetDigest(cohort.map { it.identity }),
            admissionPayloadDigest = MutationAuthorityRetirements.admissionPayloadDigest(cohort),
            certificates = certs.map { RetiredCertificateBinding.from(it) },
            fromBaseSha = fromBaseSha,
            reason = reason,
            issue = "#700",
            targetPhase = "0.7.1",
            authorizedBy = "owner",
            authorizedAt = "2026-10-10T00:00:00Z",
        )

    protected fun executedOf(
        proposal: MutationAuthorityRetirement,
        executedFromBaseSha: String = shaBase2,
    ): MutationAuthorityExecutedRetirement =
        MutationAuthorityExecutedRetirement(
            populationDigest = proposal.populationDigest,
            admissionCount = proposal.admissionCount,
            admissionSetDigest = proposal.admissionSetDigest,
            admissionPayloadDigest = proposal.admissionPayloadDigest,
            certificates = proposal.certificates,
            proposedFromBaseSha = proposal.fromBaseSha,
            executedFromBaseSha = executedFromBaseSha,
            reason = proposal.reason,
            issue = proposal.issue,
            targetPhase = proposal.targetPhase,
            authorizedBy = "owner",
            authorizedAt = "2026-10-11T00:00:00Z",
        )

    protected fun withdrawalOf(
        proposal: MutationAuthorityRetirement,
        withdrawnFromBaseSha: String = shaBase2,
        reason: String = "withdrawal before execution",
    ): MutationAuthorityRetirementWithdrawal =
        MutationAuthorityRetirementWithdrawal(
            populationDigest = proposal.populationDigest,
            admissionCount = proposal.admissionCount,
            admissionSetDigest = proposal.admissionSetDigest,
            admissionPayloadDigest = proposal.admissionPayloadDigest,
            certificates = proposal.certificates,
            proposedFromBaseSha = proposal.fromBaseSha,
            withdrawnFromBaseSha = withdrawnFromBaseSha,
            reason = reason,
            issue = proposal.issue,
            targetPhase = proposal.targetPhase,
            authorizedBy = "owner",
            authorizedAt = "2026-10-11T00:00:00Z",
        )

    protected fun verifyTransition(scenario: RetirementScenario): List<VerificationDiagnostic> =
        MutationRatchetVerifier().verify(
            base =
                MutationRatchetAuthority(
                    baseSha = scenario.baseSha,
                    population = scenario.basePopulation ?: basePop,
                    classifications = scenario.baseClassifications ?: classifications(),
                    targetFamilies = baseFamilies,
                    enrollments = scenario.baseEnrollments,
                    admissions = MutationPopulationAdmissions("1", scenario.baseAdmissions),
                    certificates = MutationAuthorityDigestCertificates("1", scenario.baseCerts),
                    retirements = scenario.baseRetirements,
                    promotion = scenario.basePromotion,
                    evolutionRecords = scenario.baseEvolutionRecords,
                ),
            candidate =
                MutationRatchetCandidate(
                    population = scenario.candidatePopulation ?: basePop,
                    classifications = scenario.candidateClassifications ?: classifications(),
                    targetFamilies = scenario.candidateTargetFamilies ?: baseFamilies,
                    enrollments = scenario.candidateEnrollments,
                    admissions = MutationPopulationAdmissions("1", scenario.candidateAdmissions),
                    certificates = MutationAuthorityDigestCertificates("1", scenario.candidateCerts),
                    promotion = scenario.promotion,
                    retirements = scenario.candidateRetirements,
                ),
            executable = semantics,
            evolution = scenario.evolution,
            evolutionEvidence = scenario.evolutionEvidence,
        )

    protected fun assertAuthorityRule(
        diagnostics: List<VerificationDiagnostic>,
        rule: String,
    ) {
        assertRuleWithCode(diagnostics, DiagnosticCode.MUTATION_RATCHET_AUTHORITY_INVALID, rule)
    }

    protected fun assertAdmissionRule(
        diagnostics: List<VerificationDiagnostic>,
        rule: String,
    ) {
        assertRuleWithCode(diagnostics, DiagnosticCode.MUTATION_RATCHET_ADMISSION_INVALID, rule)
    }

    private fun assertRuleWithCode(
        diagnostics: List<VerificationDiagnostic>,
        code: DiagnosticCode,
        rule: String,
    ) {
        val failed = failures(diagnostics)
        val summary = failed.map { "${it.code}: ${it.message}" }
        assertTrue(
            failed.any { it.code == code && it.message.contains(rule) },
            "expected $rule under $code, got: $summary",
        )
    }
}
