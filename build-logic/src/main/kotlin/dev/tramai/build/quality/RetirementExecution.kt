package dev.tramai.build.quality

/**
 * Attributed retirement execution fact (R071-04B3B-1, M48-M53).
 *
 * Mirrors [CertificateConsumption.Valid]: the constructor of [Valid] is `private` (with
 * `@ConsistentCopyVisibility` keeping `copy()` private too), so ordinary call sites and lifecycle
 * verifiers cannot manufacture retirement authority directly. The sole production path is
 * [Valid.verify], invoked exclusively through [MutationAuthorityRetirementCeremony.evaluate].
 */
sealed interface RetirementExecution {
    @ConsistentCopyVisibility
    data class Valid private constructor(
        val populationDigest: String,
        val retiredAdmissionIdentities: Set<String>,
        val retiredCertificateFromDigests: Set<String>,
    ) : RetirementExecution {
        companion object {
            internal fun verify(
                proposal: MutationAuthorityRetirement,
                context: RetirementTransitionContext,
            ): RetirementExecution {
                val failure = RetirementExecutionChecks.validate(proposal, context)
                if (failure != null) return Invalid(failure)
                val cohortIds =
                    context.base.admissions.admissions
                        .filter { it.populationDigest == proposal.populationDigest }
                        .map { it.identity }
                        .toSet()
                val certDigests = proposal.certificates.map { it.fromDigest }.toSet()
                return Valid(
                    populationDigest = proposal.populationDigest,
                    retiredAdmissionIdentities = cohortIds,
                    retiredCertificateFromDigests = certDigests,
                )
            }
        }
    }

    data class Invalid(
        val diagnostic: VerificationDiagnostic,
    ) : RetirementExecution
}

/**
 * Single transition-scoped retirement authority facts produced once by
 * [MutationAuthorityRetirementCeremony.evaluate] and shared with M37 and M47.
 */
data class RetirementAuthority(
    val validExecutions: Set<RetirementExecution.Valid> = emptySet(),
    val diagnostics: List<VerificationDiagnostic> = emptyList(),
)

/** Bundles transition inputs for retirement evaluation within the repository's parameter budget. */
data class RetirementTransitionContext(
    val base: MutationRatchetAuthority,
    val candidate: MutationRatchetCandidate,
    val evolution: MutationPopulationEvolution = MutationPopulationEvolution.FORBID,
    val evolutionEvidence: MutationEvolutionEvidence = MutationEvolutionEvidence(),
)

/**
 * Fail-closed verification chain for a single candidate execution of a base pending retirement.
 * Every check derives membership directly from trusted base authority records.
 */
internal object RetirementExecutionChecks {
    fun validate(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): VerificationDiagnostic? =
        checkBaseProvenance(proposal, context.base)
            ?: checkCohortBinding(proposal, context.base.admissions, context.base.certificates)
            ?: checkSingleUseAndExecutedRecord(proposal, context)
            ?: checkAtomicRemoval(proposal, context)
            ?: checkStrictAuthorityReduction(proposal, context)

    fun checkCohortBinding(
        proposal: MutationAuthorityRetirement,
        admissions: MutationPopulationAdmissions,
        certificates: MutationAuthorityDigestCertificates,
    ): VerificationDiagnostic? {
        val cohort = admissions.admissions.filter { it.populationDigest == proposal.populationDigest }
        val certsForDigest = certificates.certificates.filter { it.fromDigest == proposal.populationDigest }
        return checkAdmissionCohort(proposal, cohort)
            ?: checkBoundCertificates(proposal, certsForDigest)
            ?: checkUnboundCertificateM42Custody(proposal, cohort, admissions, certificates)
    }

    private fun checkBaseProvenance(
        proposal: MutationAuthorityRetirement,
        base: MutationRatchetAuthority,
    ): VerificationDiagnostic? {
        val inBase = base.retirements.byPopulationDigest()[proposal.populationDigest]
        return when {
            inBase == null -> {
                retirementFailure(
                    proposal.populationDigest,
                    "M48: retirement for population digest ${shortDigest(proposal.populationDigest)} is not " +
                        "present in the authority base. Execution requires independent base-side authorization.",
                )
            }

            inBase.enforcedPayload() != proposal.enforcedPayload() -> {
                retirementFailure(
                    proposal.populationDigest,
                    "M48: retirement for population digest ${shortDigest(proposal.populationDigest)} does not " +
                        "match the pending authorization present in the authority base.",
                )
            }

            proposal.populationDigest in base.retirements.executedPopulationDigests() -> {
                retirementFailure(
                    proposal.populationDigest,
                    "M53: population digest ${shortDigest(proposal.populationDigest)} was already retired in durable " +
                        "executed history and cannot be re-executed.",
                )
            }

            else -> {
                null
            }
        }
    }

    private fun checkAdmissionCohort(
        proposal: MutationAuthorityRetirement,
        cohort: List<MutationPopulationAdmission>,
    ): VerificationDiagnostic? {
        val digest = proposal.populationDigest
        val actualSetDigest = MutationAuthorityDigestCertificates.admissionSetDigest(cohort.map { it.identity })
        val actualPayloadDigest = MutationAuthorityRetirements.admissionPayloadDigest(cohort)
        return when {
            cohort.isEmpty() -> {
                retirementFailure(
                    digest,
                    "M49: retirement targets population digest ${shortDigest(digest)}, which matches zero admissions " +
                        "in the authority base.",
                )
            }

            cohort.size != proposal.admissionCount -> {
                retirementFailure(
                    digest,
                    "M49: retirement for ${shortDigest(digest)} declares admissionCount=${proposal.admissionCount}, " +
                        "but base authority holds ${cohort.size} admissions for that digest.",
                )
            }

            actualSetDigest != proposal.admissionSetDigest -> {
                retirementFailure(
                    digest,
                    "M49: retirement for ${shortDigest(digest)} declares admissionSetDigest " +
                        "${shortDigest(proposal.admissionSetDigest)}, but actual base admissions hash to " +
                        "${shortDigest(actualSetDigest)}.",
                )
            }

            actualPayloadDigest != proposal.admissionPayloadDigest -> {
                retirementFailure(
                    digest,
                    "M49: retirement for ${shortDigest(digest)} declares admissionPayloadDigest " +
                        "${shortDigest(proposal.admissionPayloadDigest)}, but actual base admission payloads hash to " +
                        "${shortDigest(actualPayloadDigest)}.",
                )
            }

            else -> {
                null
            }
        }
    }

    private fun checkBoundCertificates(
        proposal: MutationAuthorityRetirement,
        baseCertsForDigest: List<MutationAuthorityDigestCertificate>,
    ): VerificationDiagnostic? {
        val digest = proposal.populationDigest
        val declaredByFrom = proposal.certificates.associateBy { it.fromDigest }
        val baseByFrom = baseCertsForDigest.associateBy { it.fromDigest }
        return when {
            baseByFrom.keys - declaredByFrom.keys != emptySet<String>() -> {
                retirementFailure(
                    digest,
                    "M51: retirement for ${shortDigest(digest)} omits bound base certificate(s) " +
                        "${(baseByFrom.keys - declaredByFrom.keys).sorted().map(::shortDigest)}. All affected " +
                        "certificates must be explicitly identified and retired atomically.",
                )
            }

            declaredByFrom.keys - baseByFrom.keys != emptySet<String>() -> {
                retirementFailure(
                    digest,
                    "M49: retirement for ${shortDigest(digest)} binds unknown certificate(s) " +
                        "${(declaredByFrom.keys - baseByFrom.keys).sorted().map(::shortDigest)} absent " +
                        "from base authority.",
                )
            }

            declaredByFrom.any { (from, binding) -> !binding.matches(baseByFrom.getValue(from)) } -> {
                retirementFailure(
                    digest,
                    "M49: retirement for ${shortDigest(digest)} certificate binding does not match the complete " +
                        "enforced payload of the base certificate.",
                )
            }

            else -> {
                null
            }
        }
    }

    /**
     * M51: CertificateConsumption computes M42 over ALL base admissions. Removing a cohort cannot
     * leave behind another live base certificate whose M42 admission-set custody was bound to the
     * pre-retirement admission set.
     */
    private fun checkUnboundCertificateM42Custody(
        proposal: MutationAuthorityRetirement,
        cohort: List<MutationPopulationAdmission>,
        admissions: MutationPopulationAdmissions,
        certificates: MutationAuthorityDigestCertificates,
    ): VerificationDiagnostic? {
        val retiredCertDigests = proposal.certificates.map { it.fromDigest }.toSet()
        val remainingCerts = certificates.certificates.filter { it.fromDigest !in retiredCertDigests }
        if (remainingCerts.isEmpty()) return null
        val fullSetDigest =
            MutationAuthorityDigestCertificates.admissionSetDigest(admissions.admissions.map { it.identity })
        val cohortIds = cohort.map { it.identity }.toSet()
        val remainingSetDigest =
            MutationAuthorityDigestCertificates.admissionSetDigest(
                admissions.admissions
                    .filter { it.identity !in cohortIds }
                    .map { it.identity },
            )
        val broken =
            remainingCerts.firstOrNull { cert ->
                cert.admissionSetDigest == fullSetDigest && cert.admissionSetDigest != remainingSetDigest
            }
        return broken?.let { cert ->
            retirementFailure(
                proposal.populationDigest,
                "M51: retiring population digest ${shortDigest(proposal.populationDigest)} would leave certificate " +
                    "${shortDigest(cert.fromDigest)} with invalidated M42 admission-set custody. Certified units " +
                    "must be retired atomically with every affected certificate.",
            )
        }
    }

    private fun checkSingleUseAndExecutedRecord(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): VerificationDiagnostic? {
        val digest = proposal.populationDigest
        val retainedPending = context.candidate.retirements.byPopulationDigest()[digest] != null
        val executedRecord = context.candidate.retirements.executedByPopulationDigest()[digest]
        return when {
            retainedPending -> {
                retirementFailure(
                    digest,
                    "M53: retirement authorization for ${shortDigest(digest)} was executed but is still retained in " +
                        "pending retirements. Retirement authorizations are single-use.",
                )
            }

            executedRecord == null -> {
                retirementFailure(
                    digest,
                    "M53: executing retirement for ${shortDigest(digest)} must record an immutable entry in " +
                        "'executed' history to prevent future replay.",
                )
            }

            !executedRecord.matchesProposal(proposal, context.base.baseSha) -> {
                retirementFailure(
                    digest,
                    "M53: executed retirement record for ${shortDigest(digest)} does not match the pending base " +
                        "authorization and execution base SHA '${context.base.baseSha}'.",
                )
            }

            else -> {
                null
            }
        }
    }

    private fun checkAtomicRemoval(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): VerificationDiagnostic? {
        val digest = proposal.populationDigest
        val cohortIds =
            context.base.admissions.admissions
                .filter { it.populationDigest == digest }
                .map { it.identity }
                .toSet()
        val candidateAdmById = context.candidate.admissions.byIdentity()
        val baseAdmById = context.base.admissions.byIdentity()
        val remainingCohortIds = cohortIds intersect candidateAdmById.keys
        val candidateCertByFrom = context.candidate.certificates.byFromDigest()
        val boundCertDigests = proposal.certificates.map { it.fromDigest }.toSet()
        val remainingBoundCerts = boundCertDigests intersect candidateCertByFrom.keys
        val unauthorizedAdmRemoval = (baseAdmById.keys - cohortIds) - candidateAdmById.keys
        val unauthorizedCertRemoval =
            (
                context.base.certificates
                    .byFromDigest()
                    .keys - boundCertDigests
            ) - candidateCertByFrom.keys
        return when {
            remainingCohortIds.isNotEmpty() -> {
                retirementFailure(
                    digest,
                    "M51: partial retirement for ${shortDigest(digest)} leaves ${remainingCohortIds.size} of " +
                        "${cohortIds.size} authorized admission(s) still present. Certified units must be " +
                        "retired atomically.",
                )
            }

            remainingBoundCerts.isNotEmpty() -> {
                retirementFailure(
                    digest,
                    "M51: retirement for ${shortDigest(digest)} leaves bound certificate(s) " +
                        "${remainingBoundCerts.sorted().map(::shortDigest)} still present. Bound certificates must " +
                        "be removed atomically with their admissions.",
                )
            }

            unauthorizedAdmRemoval.isNotEmpty() -> {
                retirementFailure(
                    digest,
                    "M50: retirement for ${shortDigest(digest)} also removed unrelated admission(s) " +
                        "${unauthorizedAdmRemoval.sorted().map(::shortDigest)} outside the authorized cohort.",
                )
            }

            unauthorizedCertRemoval.isNotEmpty() -> {
                retirementFailure(
                    digest,
                    "M50: retirement for ${shortDigest(digest)} also removed unrelated certificate(s) " +
                        "${unauthorizedCertRemoval.sorted().map(::shortDigest)} outside the authorized unit.",
                )
            }

            else -> {
                null
            }
        }
    }

    private fun checkStrictAuthorityReduction(
        proposal: MutationAuthorityRetirement,
        context: RetirementTransitionContext,
    ): VerificationDiagnostic? {
        val digest = proposal.populationDigest
        val violation = RetirementReductionChecks.violation(proposal, context)
        return violation?.let { retirementFailure(digest, "M50: $it") }
    }
}

private const val RETIREMENT_SHORT_HASH_LENGTH = 8

internal fun retirementFailure(
    findingId: String,
    message: String,
): VerificationDiagnostic =
    VerificationDiagnostic.failure(
        DiagnosticCode.MUTATION_RATCHET_AUTHORITY_INVALID,
        message,
        findingId = findingId,
    )

internal fun shortDigest(digest: String): String = digest.take(RETIREMENT_SHORT_HASH_LENGTH)
