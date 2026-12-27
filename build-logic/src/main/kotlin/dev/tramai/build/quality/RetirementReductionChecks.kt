package dev.tramai.build.quality

/**
 * Shared authority-isolation and strict-reduction checks for PROPOSE, EXECUTE, and WITHDRAW
 * transitions (R071-04B3B-1, M50/M54/M55).
 */
internal object RetirementReductionChecks {
    fun violation(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): String? =
        unchangedSharedAuthorityViolation(context, "retirement execution")
            ?: simultaneousMintOrLedgerChangeViolation(context.base, context.candidate, proposal)
            ?: retainedRecordIntegrityViolation(context.base, context.candidate, proposal.populationDigest)

    /**
     * Enforces isolated PROPOSE transitions: underlying baseline, topology, classifications,
     * enrollments, admissions (including the complete M42-bound admission identity set),
     * certificates, executed history, withdrawals, evolution, and promotion state must be preserved.
     */
    fun proposalIsolationViolation(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): String? {
        val base = context.base
        val candidate = context.candidate
        val admissionChanged = candidate.admissions != base.admissions
        val certChanged = candidate.certificates != base.certificates
        return when {
            admissionChanged && proposal.certificates.isNotEmpty() -> {
                "M54: retirement proposal must preserve the complete M42-bound admission set and " +
                    "must not add, remove, or modify admissions during proposal creation."
            }

            admissionChanged -> {
                "M50: retirement proposal must not simultaneously add, remove, or modify admissions."
            }

            certChanged -> {
                "M50: retirement proposal must not simultaneously add, remove, or modify certificates."
            }

            candidate.retirements.executed != base.retirements.executed -> {
                "M50: retirement proposal must not simultaneously modify executed retirement history."
            }

            withdrawalCounts(candidate.retirements.withdrawals) != withdrawalCounts(base.retirements.withdrawals) -> {
                "M50: retirement proposal must not simultaneously add, remove, or duplicate withdrawal records."
            }

            else -> {
                unchangedSharedAuthorityViolation(context, "retirement proposal")?.let { "M50: $it" }
            }
        }
    }

    /** Enforces isolated WITHDRAW transitions: all underlying authority must remain unchanged. */
    fun withdrawalIsolationViolation(context: RetirementTransitionContext): String? {
        val base = context.base
        val candidate = context.candidate
        val addedPending =
            candidate.retirements.byPopulationDigest().keys - base.retirements.byPopulationDigest().keys
        return when {
            candidate.admissions != base.admissions -> {
                "withdrawing pending retirement must leave all admissions unchanged."
            }

            candidate.certificates != base.certificates -> {
                "withdrawing pending retirement must leave all certificates unchanged."
            }

            candidate.retirements.executed != base.retirements.executed -> {
                "withdrawing pending retirement must leave executed retirement history unchanged."
            }

            addedPending.isNotEmpty() -> {
                "withdrawing pending retirement must not simultaneously propose new retirement(s)."
            }

            else -> {
                unchangedSharedAuthorityViolation(context, "withdrawing pending retirement")
            }
        }
    }

    fun withdrawalCounts(withdrawals: List<MutationAuthorityRetirementWithdrawal>): Map<List<Any?>, Int> {
        val counts = withdrawals.groupingBy { it.enforcedPayload() }.eachCount()
        return counts
    }

    private fun unchangedSharedAuthorityViolation(
        context: RetirementTransitionContext,
        operation: String,
    ): String? {
        val base = context.base
        val candidate = context.candidate
        return when {
            candidate.population != base.population -> {
                "$operation must not modify mutation-baseline.json (no simultaneous baseline refresh)."
            }

            candidate.classifications != base.classifications -> {
                "$operation must not modify survivor classifications."
            }

            candidate.enrollments != base.enrollments -> {
                "$operation must not modify classification enrollments."
            }

            candidate.targetFamilies != base.targetFamilies -> {
                "$operation must not modify mutation target topology."
            }

            context.evolution != MutationPopulationEvolution.FORBID ||
                context.evolutionEvidence.records != base.evolutionRecords -> {
                "$operation must not run under RECORDED_EVOLUTION or modify mutation-evolution.yml."
            }

            else -> {
                promotionViolation(base, candidate, operation)
            }
        }
    }

    /**
     * Permits unchanged inactive historical promotion declarations already present on the base,
     * while rejecting any addition, removal, rewrite, or active promotion targeting [base.baseSha].
     */
    private fun promotionViolation(
        base: MutationRatchetAuthority,
        candidate: MutationRatchetCandidate,
        operation: String,
    ): String? {
        val activeForBase = candidate.promotion != null && candidate.promotion.promotionBase == base.baseSha
        val carried = MutationPopulationPromotion.carried(base, candidate) != null
        return when {
            candidate.promotion != base.promotion -> {
                "$operation must not add, remove, or rewrite population promotion declarations."
            }

            activeForBase || carried -> {
                "$operation must not combine with an active population promotion targeting base '${base.baseSha}'."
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
        val withdrawalsChanged =
            withdrawalCounts(candidate.retirements.withdrawals) != withdrawalCounts(base.retirements.withdrawals)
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

            withdrawalsChanged -> {
                "retirement execution must not simultaneously add, remove, or duplicate withdrawal records."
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
