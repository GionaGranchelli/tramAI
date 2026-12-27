package dev.tramai.build.quality

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Adversarial provenance, binding, and atomic certified-unit discriminators for base-authorized
 * mutation authority retirement (R071-04B3B-1, Step 7, N01-N13: M48, M49, M51, M52).
 */
class MutationAuthorityRetirementAdversarialTest : MutationAuthorityRetirementTestSupport() {
    @Test
    fun `N01 candidate self-authorization without base pending proposal fails M48 and M37 and M47`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val executed = executedOf(proposalFor(adm, listOf(cert), fromBaseSha = shaBase1), shaBase1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(diagnostics, "M48")
        assertAdmissionRule(diagnostics, "M37")
        assertAuthorityRule(diagnostics, "M47")
    }

    @Test
    fun `N02 proposal and execution in the same transition fails M48 and M37 and M47`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M48")
        assertAdmissionRule(diagnostics, "M37")
        assertAuthorityRule(diagnostics, "M47")
    }

    @Test
    fun `N03 wrong fromBaseSha on proposal fails M52 even when promotion is supplied`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaOther)
        val promotion =
            MutationPopulationPromotion(
                promotionBase = shaBase1,
                populationDigest = digestA,
                admissions = 0,
                certificates = 0,
            )

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    promotion = promotion,
                ),
            )
        assertAuthorityRule(diagnostics, "M52")
    }

    @Test
    fun `N04 proposal targeting unknown populationDigest fails M49`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1).copy(populationDigest = digestUnknown)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M49")
    }

    @Test
    fun `N05 proposal with wrong admissionCount fails M49`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1).copy(admissionCount = adm.size - 1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M49")
    }

    @Test
    fun `N06 proposal with wrong admissionSetDigest fails M49`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1).copy(admissionSetDigest = "f".repeat(64))

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M49")
    }

    @Test
    fun `N07 substituted admission identity with unchanged count fails M49`() {
        val adm = cohortA()
        val substituted =
            listOf(
                adm[0],
                adm[1],
                admission("alpha_substituted", populationDigest = digestA, fromBaseSha = shaOther),
            )
        assertEquals(adm.size, substituted.size)
        val proposal = proposalFor(substituted, fromBaseSha = shaBase1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M49")
    }

    @Test
    fun `N08 modified admission payload with identical identities fails M49`() {
        val adm = cohortA()
        val alteredPayload = listOf(adm[0].copy(reason = "different reason"), adm[1], adm[2])
        val proposal = proposalFor(alteredPayload, fromBaseSha = shaBase1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M49")
    }

    @Test
    fun `N09 wrong certificate binding payload fails M49 for every bound field`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val binding = RetiredCertificateBinding.from(cert)
        val tamperedBindings =
            listOf(
                binding.copy(toDigest = "f".repeat(64)),
                binding.copy(admissionSetDigest = "f".repeat(64)),
                binding.copy(fromBaseSha = shaBase3),
                binding.copy(reason = "tampered cert reason"),
                binding.copy(
                    fromAlgorithm = MutationAuthorityDigestCertificates.ALGORITHM_AUTHORITY_V2,
                    toAlgorithm = MutationAuthorityDigestCertificates.ALGORITHM_RAW_V1,
                ),
            )

        for (badBinding in tamperedBindings) {
            val proposal =
                proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
                    .copy(certificates = listOf(badBinding))
            val diagnostics =
                verifyTransition(
                    RetirementScenario(
                        baseSha = shaBase1,
                        baseAdmissions = adm,
                        candidateAdmissions = adm,
                        baseCerts = listOf(cert),
                        candidateCerts = listOf(cert),
                        candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    ),
                )
            assertAuthorityRule(diagnostics, "M49")
        }
    }

    @Test
    fun `N10 partial retirement of certified admission set fails M51 and M37 and M47`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = listOf(adm.last()),
                    baseCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(diagnostics, "M51")
        assertAdmissionRule(diagnostics, "M37")
        assertAuthorityRule(diagnostics, "M47")
    }

    @Test
    fun `N11 orphaned certificate omitted from proposal or left behind on execution fails M51`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)

        val omittedProposal = proposalFor(adm, fromBaseSha = shaBase1)
        val proposeLedger = MutationAuthorityRetirements("1", retirements = listOf(omittedProposal))
        val proposeDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    candidateRetirements = proposeLedger,
                ),
            )
        assertAuthorityRule(proposeDiagnostics, "M51")

        val validProposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val executed = executedOf(validProposal, executedFromBaseSha = shaBase2)
        val executeDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(validProposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(executeDiagnostics, "M51")
        assertAdmissionRule(executeDiagnostics, "M37")
    }

    @Test
    fun `N12 certificate-only retirement leaving dependent admissions behind fails M51 and M47`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(diagnostics, "M51")
        assertAuthorityRule(diagnostics, "M47")
    }

    @Test
    fun `N13 retiring uncertified cohort while another live certificate binds full M42 set fails M51`() {
        val admA = cohortA()
        val admB = cohortB()
        val certB = certFor(digestB, digestBTarget, admA + admB)
        val proposalA = proposalFor(admA, fromBaseSha = shaBase1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = admA + admB,
                    candidateAdmissions = admA + admB,
                    baseCerts = listOf(certB),
                    candidateCerts = listOf(certB),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalA)),
                ),
            )
        assertAuthorityRule(diagnostics, "M51")
    }
}
