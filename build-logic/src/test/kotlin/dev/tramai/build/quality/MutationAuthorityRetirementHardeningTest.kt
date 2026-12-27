package dev.tramai.build.quality

import org.junit.jupiter.api.Test

/**
 * Permanent regression discriminators for PR #688 review hardening (R071-04B3B-1):
 * - P1: historical promotion & evolution compatibility (unchanged inactive history permitted;
 *       added/removed/rewritten/active promotions or evolution changes rejected).
 * - P2a: isolated PROPOSE transitions and complete M42 admission-set preservation at proposal time.
 * - P2b: exact 1:1 withdrawal cardinality, order-independent per-record validation, duplicate
 *        rejection, and multi-cycle withdraw -> re-propose -> withdraw support.
 */
class MutationAuthorityRetirementHardeningTest : MutationAuthorityRetirementTestSupport() {
    private val shaBase4 = "4".repeat(40)
    private val shaBase5 = "5".repeat(40)
    private val shaBase6 = "6".repeat(40)

    private val historicalPromotion =
        MutationPopulationPromotion(
            promotionBase = shaOther,
            populationDigest = digestA,
            admissions = 3,
            certificates = 1,
        )

    private val historicalEvolution =
        MutationEvolutionRecords(
            schemaVersion = "1",
            records = listOf(evolutionRecord("hist1").copy(fromBaseSha = shaOther)),
        )

    // ── P1: Historical promotion & evolution compatibility ──

    @Test
    fun `H01 unchanged inactive historical promotion and evolution records pass PROPOSE EXECUTE and WITHDRAW`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)
        val withdrawal = withdrawalOf(proposal, withdrawnFromBaseSha = shaBase2)
        val evoEvidence = MutationEvolutionEvidence(historicalEvolution, null)

        // PROPOSE with unchanged inactive historical promotion & evolution passes.
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    basePromotion = historicalPromotion,
                    promotion = historicalPromotion,
                    baseEvolutionRecords = historicalEvolution,
                    evolutionEvidence = evoEvidence,
                ),
            ),
        )

        // EXECUTE with unchanged inactive historical promotion & evolution passes.
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    baseCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    basePromotion = historicalPromotion,
                    promotion = historicalPromotion,
                    baseEvolutionRecords = historicalEvolution,
                    evolutionEvidence = evoEvidence,
                ),
            ),
        )

        // WITHDRAW with unchanged inactive historical promotion & evolution passes.
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(withdrawal)),
                    basePromotion = historicalPromotion,
                    promotion = historicalPromotion,
                    baseEvolutionRecords = historicalEvolution,
                    evolutionEvidence = evoEvidence,
                ),
            ),
        )
    }

    private fun certifiedScenario(
        baseSha: String,
        baseRetirements: MutationAuthorityRetirements = MutationAuthorityRetirements.NONE,
        candidateRetirements: MutationAuthorityRetirements = MutationAuthorityRetirements.NONE,
        removed: Boolean = false,
    ): RetirementScenario {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        return RetirementScenario(
            baseSha = baseSha,
            baseAdmissions = adm,
            candidateAdmissions = if (removed) emptyList() else adm,
            baseCerts = listOf(cert),
            candidateCerts = if (removed) emptyList() else listOf(cert),
            baseRetirements = baseRetirements,
            candidateRetirements = candidateRetirements,
        )
    }

    @Test
    fun `H02 adding removing rewriting or activating promotion fails PROPOSE EXECUTE and WITHDRAW`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val pending = MutationAuthorityRetirements("1", retirements = listOf(proposal))
        val executed = MutationAuthorityRetirements("1", executed = listOf(executedOf(proposal, shaBase2)))
        val withdrawn = MutationAuthorityRetirements("1", withdrawals = listOf(withdrawalOf(proposal, shaBase2)))
        val execBase = certifiedScenario(shaBase2, pending, executed, removed = true)
        val withdrawBase = certifiedScenario(shaBase2, pending, withdrawn)
        val proposeBase = certifiedScenario(shaBase1, candidateRetirements = pending)

        // Deleting historical promotion during EXECUTE fails M50.
        val execDeleted = execBase.copy(basePromotion = historicalPromotion, promotion = null)
        assertAuthorityRule(verifyTransition(execDeleted), "M50")
        // Rewriting historical promotion during WITHDRAW fails M55.
        val rewritten = historicalPromotion.copy(admissions = 2)
        assertAuthorityRule(
            verifyTransition(withdrawBase.copy(basePromotion = historicalPromotion, promotion = rewritten)),
            "M55",
        )
        // Active promotion targeting baseSha fails EXECUTE even if identical on both sides.
        val activeOnBase2 = historicalPromotion.copy(promotionBase = shaBase2)
        assertAuthorityRule(
            verifyTransition(execBase.copy(basePromotion = activeOnBase2, promotion = activeOnBase2)),
            "M50",
        )
        // Adding promotion during PROPOSE fails M50.
        assertAuthorityRule(verifyTransition(proposeBase.copy(promotion = historicalPromotion)), "M50")
    }

    @Test
    fun `H03 modifying evolution records fails PROPOSE EXECUTE and WITHDRAW`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)
        val executed = executedOf(proposal, executedFromBaseSha = shaBase2)
        val withdrawal = withdrawalOf(proposal, withdrawnFromBaseSha = shaBase2)
        val addedEvo = MutationEvolutionEvidence(historicalEvolution, null)

        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    evolutionEvidence = addedEvo,
                ),
            ),
            "M50",
        )
        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", executed = listOf(executed)),
                    evolutionEvidence = addedEvo,
                ),
            ),
            "M50",
        )
        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(withdrawal)),
                    evolutionEvidence = addedEvo,
                ),
            ),
            "M55",
        )
    }

    // ── P2a: Proposal isolation & complete M42-set preservation at PROPOSE ──

    @Test
    fun `H04 PROPOSE for certified cohort rejects SHA-bound admission minting that alters complete M42 set`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val extraAdm = admission("gamma_m42_break", populationDigest = digestB, fromBaseSha = shaBase1)

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm + extraAdm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            )
        assertAuthorityRule(diagnostics, "M54")
    }

    @Test
    fun `H05 PROPOSE rejects simultaneous admission or certificate minting even without M42 coupling`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)
        val extraAdm = admission("gamma_uncert", populationDigest = digestB, fromBaseSha = shaBase1)
        val extraCert = certFor(digestB, digestBTarget, listOf(extraAdm), fromBaseSha = shaBase1)

        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm + extraAdm,
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            ),
            "M50",
        )
        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateCerts = listOf(extraCert),
                    candidateRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                ),
            ),
            "M50",
        )
    }

    @Test
    fun `H06 PROPOSE rejects simultaneous baseline classification enrollment and topology changes`() {
        val adm = cohortA()
        val proposal = proposalFor(adm, fromBaseSha = shaBase1)
        val pendingLedger = MutationAuthorityRetirements("1", retirements = listOf(proposal))
        val refreshedPop = population(listOf(anchor, row("new_k", status = "KILLED", outcome = "KILLED")))
        val enrollment = MutationClassificationEnrollment(classificationOf("alpha1", reason = "piggyback"))

        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    basePopulation = basePop,
                    candidatePopulation = refreshedPop,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = pendingLedger,
                ),
            ),
            "M50",
        )
        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    candidateClassifications = approvedClassifications("anchor"),
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = pendingLedger,
                ),
            ),
            "M50",
        )
        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    candidateEnrollments = MutationClassificationEnrollments("1", listOf(enrollment)),
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = pendingLedger,
                ),
            ),
            "M50",
        )
        assertAuthorityRule(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase1,
                    candidateTargetFamilies = mapOf(policyFamily to policyTarget, retryFamily to retryTarget),
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    candidateRetirements = pendingLedger,
                ),
            ),
            "M50",
        )
    }

    // ── P2b: Withdrawal audit integrity, exact cardinality & provenance ──

    @Test
    fun `H07 WITHDRAW rejects multiple records in both valid-invalid and invalid-valid orderings`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val validW = withdrawalOf(proposal, withdrawnFromBaseSha = shaBase2, reason = "valid first")
        val invalidW = withdrawalOf(proposal, withdrawnFromBaseSha = shaOther, reason = "invalid second")

        val validFirst =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(validW, invalidW)),
                ),
            )
        assertAuthorityRule(validFirst, "expected exactly one new withdrawal")
        assertAuthorityRule(validFirst, "does not match the pending base")

        val invalidFirst =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(invalidW, validW)),
                ),
            )
        assertAuthorityRule(invalidFirst, "expected exactly one new withdrawal")
        assertAuthorityRule(invalidFirst, "does not match the pending base")
    }

    @Test
    fun `H08 WITHDRAW rejects identical duplicate records and duplicating historical withdrawals`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val proposal = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val validW = withdrawalOf(proposal, withdrawnFromBaseSha = shaBase2)

        // Identical duplicates in the same withdrawal transition.
        val dupSameTransition =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", retirements = listOf(proposal)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(validW, validW)),
                ),
            )
        assertAuthorityRule(dupSameTransition, "expected exactly one new withdrawal")

        // Appending an identical duplicate of an already-committed historical withdrawal.
        val dupHistorical =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(validW)),
                    candidateRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(validW, validW)),
                ),
            )
        assertAuthorityRule(dupHistorical, "M55")

        // Removing a historical withdrawal fails M55.
        val removedHistorical =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseAdmissions = adm,
                    candidateAdmissions = adm,
                    baseCerts = listOf(cert),
                    candidateCerts = listOf(cert),
                    baseRetirements = MutationAuthorityRetirements("1", withdrawals = listOf(validW)),
                    candidateRetirements = MutationAuthorityRetirements.NONE,
                ),
            )
        assertAuthorityRule(removedHistorical, "M55")
    }

    @Test
    fun `H09 multi-cycle withdraw re-propose withdraw then execute passes with independent provenance`() {
        val adm = cohortA()
        val cert = certFor(digestA, digestATarget, adm)
        val p1 = proposalFor(adm, listOf(cert), fromBaseSha = shaBase1)
        val w1 = withdrawalOf(p1, withdrawnFromBaseSha = shaBase2, reason = "first withdrawal")
        val p2 = proposalFor(adm, listOf(cert), fromBaseSha = shaBase3)
        val w2 = withdrawalOf(p2, withdrawnFromBaseSha = shaBase4, reason = "second withdrawal")
        val p3 = proposalFor(adm, listOf(cert), fromBaseSha = shaBase5)
        val exec3 = executedOf(p3, executedFromBaseSha = shaBase6)

        val lP1 = MutationAuthorityRetirements("1", retirements = listOf(p1))
        val lW1 = MutationAuthorityRetirements("1", withdrawals = listOf(w1))
        val lP2 = MutationAuthorityRetirements("1", retirements = listOf(p2), withdrawals = listOf(w1))
        val lW2 = MutationAuthorityRetirements("1", withdrawals = listOf(w1, w2))
        val lP3 = MutationAuthorityRetirements("1", retirements = listOf(p3), withdrawals = listOf(w1, w2))
        val lE3 = MutationAuthorityRetirements("1", executed = listOf(exec3), withdrawals = listOf(w1, w2))

        passes(verifyTransition(certifiedScenario(shaBase2, lP1, lW1)))
        passes(verifyTransition(certifiedScenario(shaBase3, lW1, lP2)))
        passes(verifyTransition(certifiedScenario(shaBase4, lP2, lW2)))
        passes(verifyTransition(certifiedScenario(shaBase5, lW2, lP3)))
        passes(verifyTransition(certifiedScenario(shaBase6, lP3, lE3, removed = true)))
    }

    // ── Round 3 P2: RETAIN binding consistency (Cases A, B, C, D) ──

    @Test
    fun `H10 RETAIN rejects adding a new SHA-bound admission under the same pending digest`() {
        val admB = cohortB()
        val propB = proposalFor(admB, fromBaseSha = shaBase1)
        val extraB = admission("beta3", populationDigest = digestB, fromBaseSha = shaBase2)
        val pending = MutationAuthorityRetirements("1", retirements = listOf(propB))

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admB,
                    candidateAdmissions = admB + extraB,
                    baseRetirements = pending,
                    candidateRetirements = pending,
                ),
            )
        assertAuthorityRule(diagnostics, "M54")
    }

    @Test
    fun `H11 RETAIN rejects minting a new certificate for the pending uncertified population digest`() {
        val admB = cohortB()
        val propB = proposalFor(admB, fromBaseSha = shaBase1)
        val newCertB = certFor(digestB, digestBTarget, admB, fromBaseSha = shaBase2)
        val pending = MutationAuthorityRetirements("1", retirements = listOf(propB))

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admB,
                    candidateAdmissions = admB,
                    candidateCerts = listOf(newCertB),
                    baseRetirements = pending,
                    candidateRetirements = pending,
                ),
            )
        assertAuthorityRule(diagnostics, "M54")
    }

    @Test
    fun `H12 RETAIN rejects minting another certificate whose M42 set binds the pending retirement cohort`() {
        val admA = cohortA()
        val admB = cohortB()
        val allAdm = admA + admB
        val certA = certFor(digestA, digestATarget, allAdm)
        val propA = proposalFor(admA, listOf(certA), fromBaseSha = shaBase1)
        val newCertB = certFor(digestB, digestBTarget, allAdm, fromBaseSha = shaBase2)
        val pending = MutationAuthorityRetirements("1", retirements = listOf(propA))

        val diagnostics =
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = allAdm,
                    candidateAdmissions = allAdm,
                    baseCerts = listOf(certA),
                    candidateCerts = listOf(certA, newCertB),
                    baseRetirements = pending,
                    candidateRetirements = pending,
                ),
            )
        assertAuthorityRule(diagnostics, "M54")
    }

    @Test
    fun `H13 RETAIN allows genuinely unrelated admission under another digest and subsequent EXECUTE passes`() {
        val admB = cohortB()
        val propB = proposalFor(admB, fromBaseSha = shaBase1)
        val unrelatedA = admission("alpha_unrelated", populationDigest = digestA, fromBaseSha = shaBase2)
        val pending = MutationAuthorityRetirements("1", retirements = listOf(propB))
        val executed = MutationAuthorityRetirements("1", executed = listOf(executedOf(propB, shaBase3)))

        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase2,
                    baseAdmissions = admB,
                    candidateAdmissions = admB + unrelatedA,
                    baseRetirements = pending,
                    candidateRetirements = pending,
                ),
            ),
        )
        passes(
            verifyTransition(
                RetirementScenario(
                    baseSha = shaBase3,
                    baseAdmissions = admB + unrelatedA,
                    candidateAdmissions = listOf(unrelatedA),
                    baseRetirements = pending,
                    candidateRetirements = executed,
                ),
            ),
        )
    }
}
