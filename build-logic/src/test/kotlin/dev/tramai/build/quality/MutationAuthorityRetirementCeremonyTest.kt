package dev.tramai.build.quality

import org.junit.jupiter.api.Test
import kotlin.reflect.KVisibility
import kotlin.reflect.full.memberFunctions
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Positive lifecycle matrix and structural encapsulation proofs for base-authorized mutation
 * authority retirement (R071-04B3B-1, Step 6, M48-M55).
 *
 * Uses synthetic cohort sizes (2, 3, and 5) so the mechanism is proven independent of any live
 * repository cohort size, release version, or commit hash.
 */
class MutationAuthorityRetirementCeremonyTest : MutationAuthorityRetirementTestSupport() {
    @Test
    fun `RetirementExecution Valid constructor and copy are private so authority cannot be fabricated`() {
        val kClass = RetirementExecution.Valid::class
        assertTrue(
            kClass.constructors.all { it.visibility == KVisibility.PRIVATE },
            "every constructor of RetirementExecution.Valid must be private",
        )
        val copyFn = kClass.memberFunctions.firstOrNull { it.name == "copy" }
        assertTrue(
            copyFn == null || copyFn.visibility == KVisibility.PRIVATE,
            "copy() on RetirementExecution.Valid must be private via @ConsistentCopyVisibility",
        )
    }

    @Test
    fun `P01 historical base without retirement configuration passes unaffected`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        passes(
            verifyTransition(
                RetirementScenario(
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                ),
            ),
        )
    }

    @Test
    fun `P02 valid retirement proposal for certified 3-admission cohort passes`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            ),
        )
    }

    @Test
    fun `P03 pending retirement survives unrelated transitions and non-enforced audit metadata updates`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val updatedAudit = proposal.copy(authorizedBy = "reviewer", authorizedAt = "2026-10-12T00:00:00Z")

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(updatedAudit)),
                ),
            ),
        )
    }

    @Test
    fun `P04 valid atomic certified retirement execution removes exact cohort and leaves next base usable`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    baseCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            ),
        )

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                ),
            ),
        )
    }

    @Test
    fun `P05 audited withdrawal leaves underlying authority intact and allows later re-proposal`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal1 = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val withdrawal = withdrawalOf(proposal1, withdrawnFromBaseSha = shaBase2)

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal1)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(withdrawal)),
                ),
            ),
        )

        val proposal2 = proposalFor(adm, listOf(cert), fromBaseSha = shaBase3)
        val nextLedger =
            MutationAuthorityRetirements("1", retirements = listOf(proposal2), withdrawals = listOf(withdrawal))
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(withdrawal)),
                    candidateRetirements = nextLedger,
                ),
            ),
        )
    }

    @Test
    fun `P06 multiple unrelated uncertified populations remain protected when one cohort is retired`() {
        val admA = cohortA()
        val admB = cohortB()
        val proposalA = proposalFor(admA, fromBaseSha = shaBase1)
        val executedA = executedOf(proposalA, executedFromBaseSha = shaBase2)

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admA + admB,
                    candidateAdmissions = admB,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                ),
            ),
        )
    }

    @Test
    fun `P07 uncertified 2-admission cohort retirement passes proposal and execution`() {
        val admB = cohortB()
        val proposalB = proposalFor(admB, fromBaseSha = shaBase1)
        val executedB = executedOf(proposalB, executedFromBaseSha = shaBase2)

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = admB,
                    candidateAdmissions = admB,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalB)),
                ),
            ),
        )
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admB,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalB)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedB)),
                ),
            ),
        )
    }

    @Test
    fun `P08 historical MutationPopulationPromotion remains valid for non-retired cohorts`() {
        val admB = cohortB()
        val executedA = executedOf(proposalFor(cohortA(), fromBaseSha = shaBase1), executedFromBaseSha = shaBase2)
        val promotion =
            MutationPopulationPromotion(
                promotionBase = shaBase3,
                populationDigest = digestB,
                admissions = admB.size,
                certificates = 0,
            )

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    candidateAdmissions = admB,
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                    promotion = promotion,
                ),
            ),
        )
    }

    @Test
    fun `P09 future independently authorized admission for previously retired identity under new digest passes`() {
        val admA = cohortA()
        val executedA = executedOf(proposalFor(admA, fromBaseSha = shaBase1), executedFromBaseSha = shaBase2)
        val newPop = population(listOf(anchor, row("alpha1")))
        val newDigest = digestOf(newPop)
        assertFalse(newDigest == digestA, "new measured digest must differ from retired digest")

        val remeasuredAdm = admission("alpha1", populationDigest = newDigest, fromBaseSha = shaBase3)
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    candidateAdmissions = listOf(remeasuredAdm),
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                ),
            ),
        )
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    basePopulation = basePop,
                    candidatePopulation = newPop,
                    baseAdmissions = listOf(remeasuredAdm),
                    baseRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                    evolution = MutationPopulationEvolution.RECORDED_EVOLUTION,
                    evolutionEvidence = evidence(newPop),
                ),
            ),
        )
    }

    @Test
    fun `P10 certified cohort retired atomically while unrelated uncertified cohort remains intact`() {
        val admA = cohortA()
        val admB = cohortB()
        val certA = certFor(digestA, digestATarget, admA + admB)
        val proposalA = proposalFor(admA, listOf(certA), fromBaseSha = shaBase1)
        val executedA = executedOf(proposalA, executedFromBaseSha = shaBase2)

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = admA + admB,
                    candidateAdmissions = admA + admB,
                    baseCerts = listOf(certA),
                    candidateCerts = listOf(certA),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalA)),
                ),
            ),
        )
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admA + admB,
                    candidateAdmissions = admB,
                    baseCerts = listOf(certA),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposalA)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executedA)),
                ),
            ),
        )
    }
}
