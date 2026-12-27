package dev.tramai.build.quality

import java.security.MessageDigest

/**
 * Base-side mutation authority retirement model (R071-04B3B-1, M48-M55).
 *
 * Retirement is an explicit, two-phase, strictly authority-reducing lifecycle for superseded
 * pending population admissions and their bound digest-migration certificates:
 *
 * ```
 * PROPOSE  (M49 + M51 + M52) -> add pending retirement bound to exact base SHA and exact cohort
 * RETAIN   (M54)             -> pending retirement immutable; affected / M42-bound authority frozen
 * WITHDRAW (M55)             -> audited removal of unexecuted proposal; underlying authority intact
 * EXECUTE  (M48 + M50 + M51 + M53) -> remove exact cohort + bound certs; record immutable history
 * REPLAY   (M52)             -> executed history blocks re-admission or promotion resurrection
 * ```
 *
 * Retirement only subtracts authority. It never authorizes a survivor, classification, baseline
 * refresh, replacement admission, certificate mint, or population evolution.
 */
data class RetiredCertificateBinding(
    val fromAlgorithm: String,
    val fromDigest: String,
    val toAlgorithm: String,
    val toDigest: String,
    val admissionSetDigest: String,
    val fromBaseSha: String,
    val reason: String,
) {
    /** Complete enforceable payload matching certificate enforcedPayload. */
    fun enforcedPayload(): List<Any?> =
        listOf(
            fromAlgorithm,
            fromDigest,
            toAlgorithm,
            toDigest,
            admissionSetDigest,
            fromBaseSha,
            reason,
        )

    fun matches(certificate: MutationAuthorityDigestCertificate): Boolean {
        val expected = certificate.enforcedPayload()
        return enforcedPayload() == expected
    }

    companion object {
        fun from(certificate: MutationAuthorityDigestCertificate): RetiredCertificateBinding =
            RetiredCertificateBinding(
                fromAlgorithm = certificate.fromAlgorithm,
                fromDigest = certificate.fromDigest,
                toAlgorithm = certificate.toAlgorithm,
                toDigest = certificate.toDigest,
                admissionSetDigest = certificate.admissionSetDigest,
                fromBaseSha = certificate.fromBaseSha,
                reason = certificate.reason,
            )
    }
}

/**
 * A pending base-side retirement authorization in `config/quality/mutation-authority-retirements.yml`.
 *
 * Audit metadata ([authorizedBy], [authorizedAt]) is required by the loader for accountability but
 * excluded from [enforcedPayload] so authority never depends on mutable actor/timestamp fields.
 */
data class MutationAuthorityRetirement(
    val populationDigest: String,
    val admissionCount: Int,
    val admissionSetDigest: String,
    val admissionPayloadDigest: String,
    val certificates: List<RetiredCertificateBinding> = emptyList(),
    val fromBaseSha: String,
    val reason: String,
    val issue: String? = null,
    val targetPhase: String? = null,
    val authorizedBy: String,
    val authorizedAt: String,
) {
    fun enforcedPayload(): List<Any?> =
        listOf(
            populationDigest,
            admissionCount,
            admissionSetDigest,
            admissionPayloadDigest,
            certificates.sortedBy { it.fromDigest }.map { it.enforcedPayload() },
            fromBaseSha,
            reason,
            issue,
            targetPhase,
        )
}

/**
 * Durable immutable history of a completed retirement (M52/M53).
 *
 * Persisted in the `executed:` section of `config/quality/mutation-authority-retirements.yml` at
 * execution time and immutable thereafter. Prevents replaying the retired population digest or
 * resurrecting retired admissions/certificates through [MutationPopulationPromotion].
 */
data class MutationAuthorityExecutedRetirement(
    val populationDigest: String,
    val admissionCount: Int,
    val admissionSetDigest: String,
    val admissionPayloadDigest: String,
    val certificates: List<RetiredCertificateBinding> = emptyList(),
    val proposedFromBaseSha: String,
    val executedFromBaseSha: String,
    val reason: String,
    val issue: String? = null,
    val targetPhase: String? = null,
    val authorizedBy: String,
    val authorizedAt: String,
) {
    fun enforcedPayload(): List<Any?> =
        listOf(
            populationDigest,
            admissionCount,
            admissionSetDigest,
            admissionPayloadDigest,
            certificates.sortedBy { it.fromDigest }.map { it.enforcedPayload() },
            proposedFromBaseSha,
            executedFromBaseSha,
            reason,
            issue,
            targetPhase,
        )

    fun matchesProposal(
        proposal: MutationAuthorityRetirement,
        executionBaseSha: String,
    ): Boolean =
        enforcedPayload() ==
            listOf(
                proposal.populationDigest,
                proposal.admissionCount,
                proposal.admissionSetDigest,
                proposal.admissionPayloadDigest,
                proposal.certificates.sortedBy { it.fromDigest }.map { it.enforcedPayload() },
                proposal.fromBaseSha,
                executionBaseSha,
                proposal.reason,
                proposal.issue,
                proposal.targetPhase,
            )
}

/**
 * Explicit audited withdrawal of an unexecuted retirement proposal (M55).
 *
 * Recorded in `withdrawals:` when a pending proposal is cancelled before execution. Distinguishes
 * deliberate audited withdrawal from silent deletion while leaving all underlying authority intact.
 */
data class MutationAuthorityRetirementWithdrawal(
    val populationDigest: String,
    val admissionCount: Int,
    val admissionSetDigest: String,
    val admissionPayloadDigest: String,
    val certificates: List<RetiredCertificateBinding> = emptyList(),
    val proposedFromBaseSha: String,
    val withdrawnFromBaseSha: String,
    val reason: String,
    val issue: String? = null,
    val targetPhase: String? = null,
    val authorizedBy: String,
    val authorizedAt: String,
) {
    fun enforcedPayload(): List<Any?> =
        listOf(
            populationDigest,
            admissionCount,
            admissionSetDigest,
            admissionPayloadDigest,
            certificates.sortedBy { it.fromDigest }.map { it.enforcedPayload() },
            proposedFromBaseSha,
            withdrawnFromBaseSha,
            reason,
            issue,
            targetPhase,
        )

    fun matchesProposal(
        proposal: MutationAuthorityRetirement,
        withdrawalBaseSha: String,
    ): Boolean =
        listOf(
            populationDigest,
            admissionCount,
            admissionSetDigest,
            admissionPayloadDigest,
            certificates.sortedBy { it.fromDigest }.map { it.enforcedPayload() },
            proposedFromBaseSha,
            withdrawnFromBaseSha,
        ) ==
            listOf(
                proposal.populationDigest,
                proposal.admissionCount,
                proposal.admissionSetDigest,
                proposal.admissionPayloadDigest,
                proposal.certificates.sortedBy { it.fromDigest }.map { it.enforcedPayload() },
                proposal.fromBaseSha,
                withdrawalBaseSha,
            )
}

data class MutationAuthorityRetirements(
    val schemaVersion: String,
    val retirements: List<MutationAuthorityRetirement> = emptyList(),
    val executed: List<MutationAuthorityExecutedRetirement> = emptyList(),
    val withdrawals: List<MutationAuthorityRetirementWithdrawal> = emptyList(),
) {
    fun byPopulationDigest(): Map<String, MutationAuthorityRetirement> = retirements.associateBy { it.populationDigest }

    fun executedByPopulationDigest(): Map<String, MutationAuthorityExecutedRetirement> {
        val map = executed.associateBy { it.populationDigest }
        return map
    }

    fun executedPopulationDigests(): Set<String> = executed.map { it.populationDigest }.toSet()

    fun executedCertificateFromDigests(): Set<String> {
        val digests = executed.flatMap { record -> record.certificates.map { it.fromDigest } }
        return digests.toSet()
    }

    companion object {
        private const val HEX_BYTE_MASK = 0xFF
        private const val FIELD_SEPARATOR = "\u001f"

        /** No pending, executed, or withdrawn retirement records (strictest default). */
        val NONE =
            MutationAuthorityRetirements(
                schemaVersion = "1",
                retirements = emptyList(),
                executed = emptyList(),
                withdrawals = emptyList(),
            )

        /**
         * Canonical SHA-256 over the exact enforced payloads of every admission in a retired cohort.
         *
         * Binds not only the identities (already bound by `admissionSetDigest`) but every
         * enforceable field of each admission row (status, outcome, family, module, analyzer
         * semantics, fromBaseSha, populationDigest, reason, issue, targetPhase), so a modified
         * admission payload cannot silently satisfy a retirement authorization (M49).
         */
        fun admissionPayloadDigest(admissions: Collection<MutationPopulationAdmission>): String {
            val lines =
                admissions
                    .map(::canonicalAdmissionLine)
                    .sorted()
            val payload = lines.joinToString("\n", postfix = if (lines.isEmpty()) "" else "\n")
            return MessageDigest
                .getInstance("SHA-256")
                .digest(payload.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and HEX_BYTE_MASK) }
        }

        private fun canonicalAdmissionLine(admission: MutationPopulationAdmission): String {
            val analyzer = admission.analyzer
            return listOf(
                admission.identity,
                admission.status,
                admission.outcome,
                admission.family,
                admission.module,
                analyzer.pluginVersion,
                analyzer.engineVersion,
                analyzer.mutators.joinToString(","),
                analyzer.timeoutConst.toString(),
                analyzer.timeoutFactor.toString(),
                admission.fromBaseSha,
                admission.populationDigest,
                admission.reason,
                admission.issue.orEmpty(),
                admission.targetPhase.orEmpty(),
            ).joinToString(FIELD_SEPARATOR)
        }
    }
}
