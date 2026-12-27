package dev.tramai.build.quality

import org.junit.jupiter.api.Test

/**
 * Adversarial strict-reduction, freeze, single-use, replay/promotion, and withdrawal discriminators
 * for base-authorized mutation authority retirement (R071-04B3B-1, Step 7, N14-N26: M50, M52-M55).
 */
class MutationAuthorityRetirementLifecycleAttackTest : MutationAuthorityRetirementTestSupport() {
    @Test
    fun `N14 unauthorized removal of unrelated admissions during retirement execution fails M50 and M37`() {
        val admA = cohortA()
        val admB = cohortB()
        val proposalA = proposalFor(admA, fromBaseSha = shaBase1)
        val executedA = executedOf(proposalA, executedFromBaseSha = shaBase2)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admA + admB,
                    candidateAdmissions = listOf(admB.first()),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                ),
            )
        assertAuthorityRule(diagnostics, "M50")
        assertAdmissionRule(diagnostics, "M37")
    }

    @Test
    fun `N15 simultaneous retirement execution and baseline refresh fails M50`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)
        val refreshedPop = population(listOf(anchor, row("new_killed", status = "KILLED", outcome = "KILLED")))

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    basePopulation = basePop,
                    candidatePopulation = refreshedPop,
                    baseAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(diagnostics, "M50")
    }

    @Test
    fun `N16 simultaneous retirement execution and replacement admission or certificate mint fails M50`() {
        val admA = cohortA()
        val certA = certFor(digestA, digestATarget, admA)
        val proposalA = proposalFor(admA, listOf(certA), fromBaseSha = shaBase1)
        val executedA = executedOf(proposalA, executedFromBaseSha = shaBase2)
        val replacementAdm = admission("gamma1", populationDigest = digestB, fromBaseSha = shaBase2)

        val admMintDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admA,
                    candidateAdmissions = listOf(replacementAdm),
                    baseCerts = listOf(certA),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                ),
            )
        assertAuthorityRule(admMintDiagnostics, "M50")

        val replacementCert = certFor(digestB, digestBTarget, listOf(replacementAdm), fromBaseSha = shaBase2)
        val certMintDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admA,
                    baseCerts = listOf(certA),
                    candidateCerts = listOf(replacementCert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                ),
            )
        assertAuthorityRule(certMintDiagnostics, "M50")
    }

    @Test
    fun `N17 simultaneous retirement execution and classification or enrollment change fails M50`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)

        val classDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    candidateClassifications = approvedClassifications("anchor"),
                    baseAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(classDiagnostics, "M50")

        val enrollment =
            MutationClassificationEnrollment(
                classification = classificationOf("alpha1", reason = "sneak enrollment during retirement"),
            )
        val enrollDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    candidateEnrollments = MutationClassificationEnrollments("1", listOf(enrollment)),
                    baseAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(enrollDiagnostics, "M50")
    }

    @Test
    fun `N18 simultaneous retirement execution and population promotion or evolution fails M50`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)

        val promoDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    promotion =
                        MutationPopulationPromotion(
                            promotionBase = shaBase2,
                            populationDigest = digestB,
                            admissions = 0,
                            certificates = 0,
                        ),
                ),
            )
        assertAuthorityRule(promoDiagnostics, "M50")

        val evoDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    evolution = MutationPopulationEvolution.RECORDED_EVOLUTION,
                    evolutionEvidence = evidence(basePop),
                ),
            )
        assertAuthorityRule(evoDiagnostics, "M50")
    }

    @Test
    fun `N19 rewritten pending retirement authorization fails M54`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val rewrittenVariants =
            listOf(
                proposal.copy(reason = "quietly rewritten reason"),
                proposal.copy(fromBaseSha = shaBase2),
                proposal.copy(issue = "#999"),
                proposal.copy(targetPhase = "0.8.0"),
                proposal.copy(certificates = emptyList()),
            )

        for (rewritten in rewrittenVariants) {
            val diagnostics =
                verifyTransition(
                    RetirementScenario(
                        baseSha = shaBase2,
                        baseAdmissions = adm,
                        candidateAdmissions = adm,
                        baseCerts = listOf(cert),
                        candidateCerts = listOf(cert),
                        baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                        candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(rewritten)),
                    ),
                )
            assertAuthorityRule(diagnostics, "M54")
        }
    }

    @Test
    fun `N20 modifying affected authority or M42-bound admission set while retirement is pending fails M54`() {
        val admA = cohortA()
        val admB = cohortB()
        val certA = certFor(digestA, digestATarget, admA + admB)
        val proposal = proposalFor(admA, listOf(certA), fromBaseSha = shaBase1)

        val addedUnrelated = admission("gamma1", populationDigest = digestB, fromBaseSha = shaBase2)
        val m42FreezeDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admA + admB,
                    candidateAdmissions = admA + admB + addedUnrelated,
                    baseCerts = listOf(certA),
                    candidateCerts = listOf(certA),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(m42FreezeDiagnostics, "M54")

        val modifiedCert = certA.copy(reason = "mutated while pending")
        val certFreezeDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admA + admB,
                    candidateAdmissions = admA + admB,
                    baseCerts = listOf(certA),
                    candidateCerts = listOf(modifiedCert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(certFreezeDiagnostics, "M54")
    }

    @Test
    fun `N21 silently removed pending retirement authorization fails M55`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M55")
    }

    @Test
    fun `N22 retaining pending authorization alongside executed record fails M53`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements =
                        MutationAuthorityRetirements(
                            "1",
                            retirements = listOf(proposal),
                            executed = listOf(executed),
                        ),
                ),
            )
        assertAuthorityRule(diagnostics, "M53")
    }

    @Test
    fun `N23 replaying completed retirement or erasing executed history fails M52`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)

        val eraseDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            )
        assertAuthorityRule(eraseDiagnostics, "M52")

        val rewriteDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    candidateRetirements =
                        MutationAuthorityRetirements("1", executed = listOf(executed.copy(reason = "rewritten"))),
                ),
            )
        assertAuthorityRule(rewriteDiagnostics, "M52")

        val reProposeDiagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    candidateRetirements =
                        MutationAuthorityRetirements(
                            "1",
                            retirements = listOf(proposal.copy(fromBaseSha = shaBase3)),
                            executed = listOf(executed),
                        ),
                ),
            )
        assertAuthorityRule(reProposeDiagnostics, "M52")
    }

    @Test
    fun `N24 replay or resurrection of retired authority via promotion fails M52 and M35 and M45`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)
        val promotion =
            MutationPopulationPromotion(
                promotionBase = shaBase3,
                populationDigest = digestA,
                admissions = adm.size,
                certificates = 1,
            )

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    candidateAdmissions = adm,
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    promotion = promotion,
                ),
            )
        assertAuthorityRule(diagnostics, "M52")
        assertAdmissionRule(diagnostics, "M35")
        assertAuthorityRule(diagnostics, "M45")
    }

    @Test
    fun `N25 unrelated repository changes cannot remove admissions or certificates without retirement`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm.drop(1),
                    baseCerts = listOf(cert),
                ),
            )
        assertAdmissionRule(diagnostics, "M37")
        assertAuthorityRule(diagnostics, "M47")
    }

    @Test
    fun `N26 audited withdrawal altering underlying admissions or certificates or wrong sha fails M55`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val withdrawal = withdrawalOf(proposal, withdrawnFromBaseSha = shaBase2)

        val admAltered =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm.drop(1),
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(withdrawal)),
                ),
            )
        assertAuthorityRule(admAltered, "M55")

        val certAltered =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(withdrawal)),
                ),
            )
        assertAuthorityRule(certAltered, "M55")

        val wrongSha =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements =
                        MutationAuthorityRetirements(
                            "1",
                            withdrawals = listOf(withdrawal.copy(withdrawnFromBaseSha = shaOther)),
                        ),
                ),
            )
        assertAuthorityRule(wrongSha, "M55")
    }
}
