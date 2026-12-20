package dev.tramai.build.quality

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Focused unit tests for the 0.7.0 mutation-release-acceptance DECISION logic:
 *  - version restriction (requirement 1): the acceptance is hard-scoped to 0.7.0 and is never
 *    enabled by editing the ledger's version field.
 *  - identity + kind enforcement (requirement 2): removal accepts M21 only; newSurvivor accepts
 *    M06 and the historical M34 missing-measurement-proof only; M31/M32/M33, the M34
 *    population-digest mismatch, M01, and every other diagnostic remain blocking.
 */
class MutationReleaseAcceptanceDecisionTest {
    private val releaseId = "a".repeat(64)
    private val otherId = "b".repeat(64)

    private fun acceptance(vararg entries: Pair<String, String>) =
        MutationReleaseAcceptance(
            schemaVersion = MutationReleaseAcceptance.SCHEMA_VERSION,
            version = MutationReleaseAcceptance.RELEASE_VERSION,
            reason = "test",
            authorizedBy = "Repository Owner",
            authorizedAt = "2026-12-18",
            identities =
                entries
                    .associate { (id, kind) ->
                        id to
                            MutationReleaseAcceptanceEntry(
                                identity = id,
                                kind = kind,
                                family = "approval",
                                module = ":tramai-engine",
                                className = "dev.tramai.engine.approval.X",
                                method = "m",
                                reason = "test",
                            )
                    },
        )

    private fun failure(
        code: DiagnosticCode,
        message: String,
        findingId: String?,
    ) = VerificationDiagnostic.failure(code, message, findingId = findingId)

    // ---- Requirement 1: version restriction ----

    @Test
    fun `applies only to the hard-scoped release version`() {
        assertTrue(acceptance(releaseId to "removal").appliesTo("0.7.0"))
        assertFalse(acceptance(releaseId to "removal").appliesTo("0.7.1"))
        assertFalse(acceptance(releaseId to "removal").appliesTo("0.6.0"))
    }

    @Test
    fun `release version is a compile-time constant independent of the ledger version field`() {
        // The eligible version is fixed; a ledger declaring a different version cannot redirect it.
        assertEquals("0.7.0", MutationReleaseAcceptance.RELEASE_VERSION)
        val misdeclared =
            acceptance(releaseId to "removal").copy(version = "0.7.1")
        // appliesTo never consults the ledger version; only the project version matters.
        assertTrue(misdeclared.appliesTo("0.7.0"))
        assertFalse(misdeclared.appliesTo("0.7.1"))
    }

    // ---- Requirement 2: removal accepts M21 only ----

    @Test
    fun `removal entry accepts an M21 identity-absence diagnostic`() {
        val acc = acceptance(releaseId to "removal")
        val d =
            failure(
                DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT,
                "M21: :tramai-engine dev.tramai.engine.approval.X#m [Mutator] family 'approval' " +
                    "($releaseId) exists in the base authority but is absent from the candidate " +
                    "population. Absence alone cannot distinguish a legitimate code evolution from " +
                    "an incomplete or narrowed measurement, so normal ratchet verification fails " +
                    "closed. Population removal requires explicit baseline-evolution authority.",
                releaseId,
            )
        assertTrue(acc.accepts(d))
    }

    @Test
    fun `removal entry does NOT accept an M06 or M34 diagnostic`() {
        val acc = acceptance(releaseId to "removal")
        val m06 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_NEW_SURVIVOR,
                "M06: dev.tramai.engine.approval.X#m ($releaseId) is a NEW NON_KILLED identity " +
                    "absent from the base authority.",
                releaseId,
            )
        val m34 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_ADMISSION_MISMATCH,
                "M34: $releaseId cannot be admitted: no proof of the canonical fresh measurement " +
                    "exists, so the authorized population digest cannot be checked.",
                releaseId,
            )
        assertFalse(acc.accepts(m06))
        assertFalse(acc.accepts(m34))
    }

    // ---- Requirement 2: newSurvivor accepts M06 and historical M34 only ----

    @Test
    fun `newSurvivor entry accepts M06 and historical M34 missing-proof`() {
        val acc = acceptance(releaseId to "newSurvivor")
        val m06 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_NEW_SURVIVOR,
                "M06: dev.tramai.engine.approval.X#m ($releaseId) is a NEW NON_KILLED identity " +
                    "absent from the base authority. New mutants must be killed; a PR cannot " +
                    "certify its own survivors.",
                releaseId,
            )
        val m34Historical =
            failure(
                DiagnosticCode.MUTATION_RATCHET_ADMISSION_MISMATCH,
                "M34: $releaseId cannot be admitted: no proof of the canonical fresh measurement " +
                    "exists, so the authorized population digest cannot be checked. Admission " +
                    "fails closed.",
                releaseId,
            )
        assertTrue(acc.accepts(m06))
        assertTrue(acc.accepts(m34Historical))
    }

    @Test
    fun `newSurvivor entry does NOT accept the M34 population-digest mismatch`() {
        val acc = acceptance(releaseId to "newSurvivor")
        val m34Digest =
            failure(
                DiagnosticCode.MUTATION_RATCHET_ADMISSION_MISMATCH,
                "M34: $releaseId was authorized against population digest abc12345, but this " +
                    "transition's canonical authority projection hashes to def67890.",
                releaseId,
            )
        assertFalse(acc.accepts(m34Digest))
    }

    @Test
    fun `newSurvivor entry does NOT accept an M21 diagnostic`() {
        val acc = acceptance(releaseId to "newSurvivor")
        val m21 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT,
                "M21: :tramai-engine dev.tramai.engine.approval.X#m ($releaseId) exists in the " +
                    "base authority but is absent from the candidate population.",
                releaseId,
            )
        assertFalse(acc.accepts(m21))
    }

    // ---- Requirement 2: everything else stays blocking ----

    @Test
    fun `M01 regression is never accepted even for a listed identity`() {
        for (kind in listOf("removal", "newSurvivor")) {
            val acc = acceptance(releaseId to kind)
            val m01 =
                failure(
                    DiagnosticCode.MUTATION_RATCHET_REGRESSION,
                    "M01: $releaseId regressed from KILLED to NON_KILLED.",
                    releaseId,
                )
            assertFalse(acc.accepts(m01), "M01 must block for kind=$kind")
        }
    }

    @Test
    fun `M31 M32 M33 are never accepted even for a listed identity`() {
        val acc = acceptance(releaseId to "newSurvivor")
        val m31 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_ADMISSION_UNAUTHORIZED,
                "M31: $releaseId is authorized only by this transition.",
                releaseId,
            )
        val m32 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_ADMISSION_MISMATCH,
                "M32: dev.tramai.engine.approval.X#m ($releaseId) does not match the row " +
                    "authorized in the base.",
                releaseId,
            )
        val m33 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_ADMISSION_MISMATCH,
                "M33: $releaseId was authorized under different analyzer semantics.",
                releaseId,
            )
        assertFalse(acc.accepts(m31))
        assertFalse(acc.accepts(m32))
        assertFalse(acc.accepts(m33))
    }

    @Test
    fun `analyzer semantics schema and family drift are never accepted`() {
        val acc = acceptance(releaseId to "removal")
        val codes =
            listOf(
                DiagnosticCode.MUTATION_RATCHET_SEMANTICS_DRIFT,
                DiagnosticCode.MUTATION_RATCHET_SCHEMA_DRIFT,
                DiagnosticCode.MUTATION_RATCHET_FAMILY_NARROWING,
                DiagnosticCode.MUTATION_RATCHET_AUTHORITY_INVALID,
            )
        for (code in codes) {
            val d = failure(code, "some drift for $releaseId", releaseId)
            assertFalse(acc.accepts(d), "$code must block")
        }
    }

    @Test
    fun `an unlisted identity is never accepted`() {
        val acc = acceptance(releaseId to "removal")
        val d =
            failure(
                DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT,
                "M21: :tramai-engine dev.tramai.engine.approval.X#m ($otherId) exists in the base " +
                    "authority but is absent from the candidate population.",
                otherId,
            )
        assertFalse(acc.accepts(d))
    }

    @Test
    fun `a warning severity diagnostic is never downgraded-accepted`() {
        // accepts() only ever downgrades FAILURE; a non-failure is not "accepted" as a downgrade.
        val acc = acceptance(releaseId to "removal")
        val warning =
            VerificationDiagnostic(
                code = DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT,
                severity = DiagnosticSeverity.WARNING,
                message = "M21: :tramai-engine dev.tramai.engine.approval.X#m ($releaseId) absent.",
                findingId = releaseId,
            )
        assertFalse(acc.accepts(warning))
    }

    @Test
    fun `a diagnostic without a finding identity is never accepted`() {
        val acc = acceptance(releaseId to "removal")
        val d =
            failure(
                DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT,
                "M21: :tramai-engine topology differs (no identity).",
                null,
            )
        assertFalse(acc.accepts(d))
    }

    @Test
    fun `an M21 message under a non-TARGET_DRIFT code is not accepted`() {
        // Guards the code+prefix conjunction: a stray "M21:" message that is not a TARGET_DRIFT
        // diagnostic must not be accepted.
        val acc = acceptance(releaseId to "removal")
        val d =
            failure(
                DiagnosticCode.MUTATION_RATCHET_SCHEMA_DRIFT,
                "M21: not actually a target-drift diagnostic ($releaseId).",
                releaseId,
            )
        assertFalse(acc.accepts(d))
    }

    // ---- TASK 08k: nondeterministicSurvivor accepts M05/M29 only when KILLED ----

    private fun m05(id: String) =
        failure(
            DiagnosticCode.MUTATION_RATCHET_CLASSIFICATION_INVALID,
            "M05: approved survivor $id is now KILLED but its stale classification is retained. " +
                "Removing the mutant requires removing the classification (M04).",
            id,
        )

    private fun m29(id: String) =
        failure(
            DiagnosticCode.MUTATION_RATCHET_CLASSIFICATION_INVALID,
            "M29: classification for $id is invalid — the classified mutant is KILLED in the " +
                "candidate population, not a survivor.",
            id,
        )

    @Test
    fun `nondeterministicSurvivor accepts M05 and M29 only when the mutant is KILLED`() {
        val acc = acceptance(releaseId to "nondeterministicSurvivor")
        assertTrue(acc.accepts(m05(releaseId), "KILLED"))
        assertTrue(acc.accepts(m29(releaseId), "KILLED"))
    }

    @Test
    fun `nondeterministicSurvivor does NOT accept M05 or M29 when the outcome is not KILLED`() {
        val acc = acceptance(releaseId to "nondeterministicSurvivor")
        for (outcome in listOf("NON_KILLED", "TIMED_OUT", "SURVIVED", null)) {
            assertFalse(acc.accepts(m05(releaseId), outcome), "M05 must block for outcome=$outcome")
            assertFalse(acc.accepts(m29(releaseId), outcome), "M29 must block for outcome=$outcome")
        }
    }

    @Test
    fun `nondeterministicSurvivor does NOT accept other diagnostic classes even when KILLED`() {
        val acc = acceptance(releaseId to "nondeterministicSurvivor")
        val m21 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT,
                "M21: $releaseId exists in the base authority but is absent from the candidate.",
                releaseId,
            )
        val m06 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_NEW_SURVIVOR,
                "M06: $releaseId is a NEW NON_KILLED identity.",
                releaseId,
            )
        val m01 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_REGRESSION,
                "M01: $releaseId regressed from KILLED to NON_KILLED.",
                releaseId,
            )
        assertFalse(acc.accepts(m21, "KILLED"))
        assertFalse(acc.accepts(m06, "KILLED"))
        assertFalse(acc.accepts(m01, "KILLED"))
    }

    @Test
    fun `removal and newSurvivor kinds ignore the candidate outcome`() {
        // The outcome argument only ever constrains nondeterministicSurvivor; it must never widen
        // the other kinds.
        val removal = acceptance(releaseId to "removal")
        val m21 =
            failure(
                DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT,
                "M21: $releaseId absent from the candidate population.",
                releaseId,
            )
        assertTrue(removal.accepts(m21, null))
        assertTrue(removal.accepts(m21, "KILLED"))
    }

    @Test
    fun `the fcd8be9f identity is accepted for M05 and M29 only when KILLED`() {
        val fcd = "fcd8be9fcb8113827bde6eff319d77c9b741937cb841665f27596298a9326870"
        val acc = acceptance(fcd to "nondeterministicSurvivor")
        assertTrue(acc.accepts(m05(fcd), "KILLED"))
        assertTrue(acc.accepts(m29(fcd), "KILLED"))
        assertFalse(acc.accepts(m05(fcd), "NON_KILLED"))
        assertFalse(acc.accepts(m29(fcd), null))
    }
}
