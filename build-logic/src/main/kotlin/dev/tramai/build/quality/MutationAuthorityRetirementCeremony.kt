package dev.tramai.build.quality

/**
 * Base-authorized mutation authority retirement ceremony (R071-04B3B-1, M48-M55).
 *
 * Single production site for retirement evaluation per transition: [evaluate] inspects the base
 * and candidate retirement ledgers, verifies proposals (M48/M49/M50/M51/M52/M54), pending
 * retention & freeze (M54), explicit audited withdrawal (M55), replay & promotion-resurrection
 * prevention (M52), and atomic execution (M48/M50/M51/M53), returning attributed
 * [RetirementExecution.Valid] facts consumed by M37 and M47.
 */
object MutationAuthorityRetirementCeremony {
    fun evaluate(context: RetirementTransitionContext): RetirementAuthority {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        diagnostics += historyImmutabilityChecks(context.base, context.candidate)
        diagnostics += replayPreventionChecks(context.base, context.candidate)
        diagnostics += proposalChecks(context)
        diagnostics += pendingRetentionAndFreezeChecks(context)
        val executions = executionAndWithdrawalChecks(context, diagnostics)
        return RetirementAuthority(validExecutions = executions, diagnostics = diagnostics)
    }

    /** M52/M55: durable `executed` and `withdrawals` histories are append-only and immutable. */
    private fun historyImmutabilityChecks(
        base: MutationRatchetAuthority,
        candidate: MutationRatchetCandidate,
    ): List<VerificationDiagnostic> {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        val candExecuted = candidate.retirements.executedByPopulationDigest()
        for ((digest, baseExec) in base.retirements.executedByPopulationDigest()) {
            val candExec = candExecuted[digest]
            if (candExec == null) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M52: executed retirement history for ${shortDigest(digest)} was removed. Durable retirement " +
                            "history is immutable to prevent replay.",
                    )
            } else if (candExec.enforcedPayload() != baseExec.enforcedPayload()) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M52: executed retirement history for ${shortDigest(digest)} was rewritten. " +
                            "Durable retirement history is immutable.",
                    )
            }
        }
        val baseCounts = RetirementReductionChecks.withdrawalCounts(base.retirements.withdrawals)
        val candCounts = RetirementReductionChecks.withdrawalCounts(candidate.retirements.withdrawals)
        for ((payload, baseCount) in baseCounts) {
            if ((candCounts[payload] ?: 0) < baseCount) {
                val digest = payload.first().toString()
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M55: withdrawal audit record for ${shortDigest(digest)} " +
                            "was removed or rewritten. Withdrawal history is immutable.",
                    )
            }
        }
        return diagnostics
    }

    /**
     * M52: durable replay prevention. Newly appearing admissions or certificates bound to a
     * previously retired population digest are rejected even when carried by a promotion.
     */
    private fun replayPreventionChecks(
        base: MutationRatchetAuthority,
        candidate: MutationRatchetCandidate,
    ): List<VerificationDiagnostic> {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        val retiredDigests = base.retirements.executedPopulationDigests()
        val retiredCertDigests = retiredDigests + base.retirements.executedCertificateFromDigests()
        if (retiredCertDigests.isEmpty()) return diagnostics

        val baseAdmIds = base.admissions.byIdentity().keys
        for ((id, admission) in candidate.admissions.byIdentity()) {
            if (id !in baseAdmIds && admission.populationDigest in retiredDigests) {
                diagnostics +=
                    retirementFailure(
                        id,
                        "M52: appearing admission ${shortDigest(id)} cites retired population digest " +
                            "${shortDigest(admission.populationDigest)}. Retired authority cannot be replayed or " +
                            "resurrected via promotion; independently re-measure and mint under a new digest.",
                    )
            }
        }
        val baseCertDigests = base.certificates.byFromDigest().keys
        for ((fromDigest, _) in candidate.certificates.byFromDigest()) {
            if (fromDigest !in baseCertDigests && fromDigest in retiredCertDigests) {
                diagnostics +=
                    retirementFailure(
                        fromDigest,
                        "M52: appearing certificate for source digest ${shortDigest(fromDigest)} replays previously " +
                            "retired authority. Retired certificates cannot be resurrected.",
                    )
            }
        }
        return diagnostics
    }

    /** M48/M49/M50/M51/M52/M54: validate newly proposed pending retirements against trusted base authority. */
    private fun proposalChecks(context: RetirementTransitionContext): List<VerificationDiagnostic> {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        val base = context.base
        val candidate = context.candidate
        val basePending = base.retirements.byPopulationDigest()
        val baseExecuted = base.retirements.executedPopulationDigests()
        val newProposals = candidate.retirements.byPopulationDigest().filterKeys { it !in basePending }

        for ((digest, proposal) in newProposals) {
            if (proposal.fromBaseSha != base.baseSha) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M52: retirement proposal for ${shortDigest(digest)} records fromBaseSha " +
                            "'${proposal.fromBaseSha}', not transition base '${base.baseSha}'. No promotion " +
                            "exemption applies to retirement authorization.",
                    )
            }
            if (digest in baseExecuted) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M52: population digest ${shortDigest(digest)} was already retired and cannot be re-proposed.",
                    )
            }
            RetirementExecutionChecks.checkCohortBinding(proposal, base)?.let { diagnostics += it }
            diagnostics += sameTransitionProposalExecutionChecks(proposal, context)
            RetirementReductionChecks
                .proposalIsolationViolation(proposal, context)
                ?.let { diagnostics += retirementFailure(digest, it) }
        }
        return diagnostics
    }

    /** M48: a transition proposing a retirement may not also remove its target or record execution. */
    private fun sameTransitionProposalExecutionChecks(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): List<VerificationDiagnostic> {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        val digest = proposal.populationDigest
        val baseCohortIds =
            context.base.admissions.admissions
                .filter { it.populationDigest == digest }
                .map { it.identity }
                .toSet()
        val removedTargetAdm =
            baseCohortIds -
                context.candidate.admissions
                    .byIdentity()
                    .keys
        val removedTargetCerts =
            proposal.certificates.map { it.fromDigest }.toSet() -
                context.candidate.certificates
                    .byFromDigest()
                    .keys
        val executedInSame = digest in context.candidate.retirements.executedByPopulationDigest()
        if (removedTargetAdm.isNotEmpty() || removedTargetCerts.isNotEmpty() || executedInSame) {
            diagnostics +=
                retirementFailure(
                    digest,
                    "M48: retirement for ${shortDigest(digest)} was proposed and executed in the same transition. " +
                        "Retirement authorization must already exist in the authority base before execution.",
                )
        }
        return diagnostics
    }

    /**
     * M54: pending retirement immutability and freeze of affected authority (including the complete
     * M42-bound admission set when any certificate is bound to the pending retirement).
     */
    private fun pendingRetentionAndFreezeChecks(context: RetirementTransitionContext): List<VerificationDiagnostic> {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        val base = context.base
        val candidate = context.candidate
        val candPending = candidate.retirements.byPopulationDigest()
        val baseAdmById = base.admissions.byIdentity()
        val candAdmById = candidate.admissions.byIdentity()
        val baseCertByFrom = base.certificates.byFromDigest()
        val candCertByFrom = candidate.certificates.byFromDigest()
        val baseSetDigest = MutationAuthorityDigestCertificates.admissionSetDigest(baseAdmById.keys)
        val candSetDigest = MutationAuthorityDigestCertificates.admissionSetDigest(candAdmById.keys)

        for ((digest, baseProposal) in base.retirements.byPopulationDigest()) {
            val candProposal = candPending[digest] ?: continue
            if (candProposal.enforcedPayload() != baseProposal.enforcedPayload()) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M54: retained pending retirement authorization for ${shortDigest(digest)} was rewritten. " +
                            "Pending retirement authority is immutable.",
                    )
            }
            if (digest in candidate.retirements.executedByPopulationDigest()) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M53: retirement authorization for ${shortDigest(digest)} appears in both pending " +
                            "retirements and executed history. Retirement authorizations are single-use.",
                    )
            }
            val cohortIds =
                base.admissions.admissions
                    .filter { it.populationDigest == digest }
                    .map { it.identity }
            val cohortMutated =
                cohortIds.any { id ->
                    val cand = candAdmById[id]
                    cand == null || cand.enforcedPayload() != baseAdmById.getValue(id).enforcedPayload()
                }
            val certMutated =
                baseProposal.certificates.any { binding ->
                    val cand = candCertByFrom[binding.fromDigest]
                    val baseCert = baseCertByFrom[binding.fromDigest]
                    cand == null || baseCert == null || cand.enforcedPayload() != baseCert.enforcedPayload()
                }
            val m42FrozenSetBroken = baseProposal.certificates.isNotEmpty() && candSetDigest != baseSetDigest
            if (cohortMutated || certMutated || m42FrozenSetBroken) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M54: authority bound by pending retirement ${shortDigest(digest)} (including any M42-bound " +
                            "admission set) was modified while retirement is pending. Execute or explicitly " +
                            "withdraw the pending retirement first.",
                    )
            }
        }
        return diagnostics
    }

    /** M48/M50/M51/M53/M55: classify every removed pending proposal and every newly added history record. */
    private fun executionAndWithdrawalChecks(
        context: RetirementTransitionContext,
        diagnostics: MutableList<VerificationDiagnostic>,
    ): Set<RetirementExecution.Valid> {
        val basePending = context.base.retirements.byPopulationDigest()
        val candPending = context.candidate.retirements.byPopulationDigest()
        val baseExecKeys =
            context.base.retirements
                .executedByPopulationDigest()
                .keys
        val newExecuted =
            context.candidate.retirements
                .executedByPopulationDigest()
                .filterKeys { it !in baseExecKeys }
        val newWithdrawals = newWithdrawalRecords(context.base, context.candidate)

        diagnostics += orphanHistoryDiagnostics(basePending, candPending, newExecuted, newWithdrawals)
        val validExecutions = mutableSetOf<RetirementExecution.Valid>()
        for ((digest, proposal) in basePending) {
            if (digest in candPending) continue
            val matchingWithdrawals = newWithdrawals.filter { it.populationDigest == digest }
            val hasExecuted = digest in newExecuted
            when {
                matchingWithdrawals.isNotEmpty() && hasExecuted -> {
                    diagnostics +=
                        retirementFailure(
                            digest,
                            "M55: pending retirement ${shortDigest(digest)} cannot be both withdrawn and executed " +
                                "in the same transition.",
                        )
                }

                matchingWithdrawals.isNotEmpty() -> {
                    diagnostics += validateWithdrawalsForDigest(proposal, matchingWithdrawals, context)
                }

                hasExecuted -> {
                    when (val verdict = RetirementExecution.Valid.verify(proposal, context)) {
                        is RetirementExecution.Valid -> validExecutions += verdict
                        is RetirementExecution.Invalid -> diagnostics += verdict.diagnostic
                    }
                }

                else -> {
                    diagnostics +=
                        retirementFailure(
                            digest,
                            "M55: pending retirement authorization for ${shortDigest(digest)} was removed silently " +
                                "without valid execution or an audited withdrawal record.",
                        )
                }
            }
        }
        return validExecutions
    }

    /** Multiset delta preserving exact multiplicity so duplicate historical or new withdrawals are never hidden. */
    private fun newWithdrawalRecords(
        base: MutationRatchetAuthority,
        candidate: MutationRatchetCandidate,
    ): List<MutationAuthorityRetirementWithdrawal> {
        val remainingBase =
            RetirementReductionChecks
                .withdrawalCounts(base.retirements.withdrawals)
                .toMutableMap()
        val added = mutableListOf<MutationAuthorityRetirementWithdrawal>()
        for (record in candidate.retirements.withdrawals) {
            val payload = record.enforcedPayload()
            val count = remainingBase[payload] ?: 0
            if (count > 0) {
                remainingBase[payload] = count - 1
            } else {
                added += record
            }
        }
        return added
    }

    private fun orphanHistoryDiagnostics(
        basePending: Map<String, MutationAuthorityRetirement>,
        candPending: Map<String, MutationAuthorityRetirement>,
        newExecuted: Map<String, MutationAuthorityExecutedRetirement>,
        newWithdrawals: List<MutationAuthorityRetirementWithdrawal>,
    ): List<VerificationDiagnostic> {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        for (digest in newExecuted.keys) {
            if (digest !in basePending) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M48: executed retirement record for ${shortDigest(digest)} has no matching pending " +
                            "authorization in the authority base.",
                    )
            }
        }
        for (withdrawal in newWithdrawals) {
            if (withdrawal.populationDigest !in basePending || withdrawal.populationDigest in candPending) {
                diagnostics +=
                    retirementFailure(
                        withdrawal.populationDigest,
                        "M55: withdrawal record for ${shortDigest(withdrawal.populationDigest)} does not correspond " +
                            "to a removed base pending retirement authorization.",
                    )
            }
        }
        return diagnostics
    }

    /**
     * M55: requires exact 1:1 cardinality for each withdrawn pending authorization and validates
     * every new withdrawal record individually regardless of ordering.
     */
    private fun validateWithdrawalsForDigest(
        proposal: MutationAuthorityRetirement,
        matchingWithdrawals: List<MutationAuthorityRetirementWithdrawal>,
        context: RetirementTransitionContext,
    ): List<VerificationDiagnostic> {
        val diagnostics = mutableListOf<VerificationDiagnostic>()
        val digest = proposal.populationDigest
        val baseSha = context.base.baseSha
        if (matchingWithdrawals.size != 1) {
            diagnostics +=
                retirementFailure(
                    digest,
                    "M55: expected exactly one new withdrawal record for ${shortDigest(digest)}, " +
                        "but found ${matchingWithdrawals.size}.",
                )
        }
        for (withdrawal in matchingWithdrawals) {
            if (!withdrawal.matchesProposal(proposal, baseSha)) {
                diagnostics +=
                    retirementFailure(
                        digest,
                        "M55: withdrawal record for ${shortDigest(digest)} does not match the pending base " +
                            "retirement authorization and withdrawal base SHA '$baseSha'.",
                    )
            }
        }
        RetirementReductionChecks.withdrawalIsolationViolation(context)?.let { violation ->
            diagnostics += retirementFailure(digest, "M55: $violation")
        }
        return diagnostics
    }
}
