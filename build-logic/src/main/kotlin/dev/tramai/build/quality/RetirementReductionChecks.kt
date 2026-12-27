package dev.tramai.build.quality

/** M50 strict-authority-reduction checks split out to keep each file small and readable. */
internal object RetirementReductionChecks {
    fun violation(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): String? =
        unchangedAuthorityViolation(context)
            ?: simultaneousMintOrLedgerChangeViolation(context.base, context.candidate, proposal)
            ?: retainedRecordIntegrityViolation(context.base, context.candidate, proposal.populationDigest)

    private fun unchangedAuthorityViolation(context: RetirementTransitionContext): String? {
        val base = context.base
        val candidate = context.candidate
        return when {
            candidate.population != base.population -> {
                "retirement execution must not modify mutation-baseline.json (no simultaneous baseline refresh)."
            }

            candidate.classifications != base.classifications -> {
                "retirement execution must not modify survivor classifications."
            }

            candidate.enrollments != base.enrollments -> {
                "retirement execution must not modify classification enrollments."
            }

            candidate.targetFamilies != base.targetFamilies -> {
                "retirement execution must not modify mutation target topology."
            }

            context.evolution != MutationPopulationEvolution.FORBID ||
                context.evolutionEvidence.records.records
                    .isNotEmpty() -> {
                "retirement execution must not run with population evolution records or RECORDED_EVOLUTION."
            }

            candidate.promotion != null -> {
                "retirement execution must not combine with a population promotion declaration."
            }

            else -> {
                null
            }
        }
    }

    private fun simultaneousMintOrLedgerChangeViolation(
        base: MutationRatchetAuthority,
        candidate: MutationRatchetCandidate,
        proposal: MutationAuthorityRetirement,
    ): String? {
        val addedAdmissions = candidate.admissions.byIdentity().keys - base.admissions.byIdentity().keys
        val addedCerts = candidate.certificates.byFromDigest().keys - base.certificates.byFromDigest().keys
        val addedProposals =
            candidate.retirements.byPopulationDigest().keys - base.retirements.byPopulationDigest().keys
        val addedExecuted =
            candidate.retirements.executedByPopulationDigest().keys -
                base.retirements.executedByPopulationDigest().keys
        val baseWithdrawalPayloads =
            base.retirements.withdrawals
                .map { it.enforcedPayload() }
                .toSet()
        val candidateWithdrawalPayloads =
            candidate.retirements.withdrawals
                .map { it.enforcedPayload() }
                .toSet()
        return when {
            addedAdmissions.isNotEmpty() -> {
                "retirement execution must not simultaneously mint replacement admission(s) " +
                    "${addedAdmissions.sorted().map(::shortDigest)}."
            }

            addedCerts.isNotEmpty() -> {
                "retirement execution must not simultaneously mint certificate(s) " +
                    "${addedCerts.sorted().map(::shortDigest)}."
            }

            addedProposals.isNotEmpty() -> {
                "retirement execution must not simultaneously propose new retirement(s) " +
                    "${addedProposals.sorted().map(::shortDigest)}."
            }

            addedExecuted != setOf(proposal.populationDigest) -> {
                "retirement execution must execute exactly one authorized cohort per transition " +
                    "(found executed=${addedExecuted.sorted().map(::shortDigest)})."
            }

            candidateWithdrawalPayloads != baseWithdrawalPayloads -> {
                "retirement execution must not simultaneously withdraw another pending retirement."
            }

            else -> {
                null
            }
        }
    }

    private fun retainedRecordIntegrityViolation(
        base: MutationRatchetAuthority,
        candidate: MutationRatchetCandidate,
        executedDigest: String,
    ): String? {
        val baseAdm = base.admissions.byIdentity()
        val candAdm = candidate.admissions.byIdentity()
        val rewrittenAdm =
            candAdm.entries.firstOrNull { (id, adm) ->
                val prev = baseAdm[id]
                prev != null && prev.enforcedPayload() != adm.enforcedPayload()
            }
        val baseCerts = base.certificates.byFromDigest()
        val candCerts = candidate.certificates.byFromDigest()
        val rewrittenCert =
            candCerts.entries.firstOrNull { (from, cert) ->
                val prev = baseCerts[from]
                prev != null && prev.enforcedPayload() != cert.enforcedPayload()
            }
        val otherRemovedPending =
            (base.retirements.byPopulationDigest().keys - executedDigest) -
                candidate.retirements.byPopulationDigest().keys
        return when {
            rewrittenAdm != null -> {
                "retirement execution rewrote unrelated retained admission " +
                    "${shortDigest(rewrittenAdm.key)}."
            }

            rewrittenCert != null -> {
                "retirement execution rewrote unrelated retained certificate " +
                    "${shortDigest(rewrittenCert.key)}."
            }

            otherRemovedPending.isNotEmpty() -> {
                "retirement execution also removed unrelated pending retirement(s) " +
                    "${otherRemovedPending.sorted().map(::shortDigest)}."
            }

            else -> {
                null
            }
        }
    }
}
