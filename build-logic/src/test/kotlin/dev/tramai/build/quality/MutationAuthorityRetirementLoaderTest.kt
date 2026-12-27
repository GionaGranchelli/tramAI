package dev.tramai.build.quality

import org.gradle.api.GradleException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Loader validation discriminators for `config/quality/mutation-authority-retirements.yml`
 * (R071-04B3B-1, Step 2).
 */
class MutationAuthorityRetirementLoaderTest {
    @TempDir
    lateinit var tempDir: File

    private val digestA = "a".repeat(64)
    private val digestB = "b".repeat(64)
    private val setDigest = "c".repeat(64)
    private val payloadDigest = "d".repeat(64)
    private val toDigest = "e".repeat(64)
    private val sha1 = "1".repeat(40)
    private val sha2 = "2".repeat(40)

    private data class PendingYamlSpec(
        val populationDigest: String = "a".repeat(64),
        val admissionCount: Any = 3,
        val admissionSetDigest: String = "c".repeat(64),
        val admissionPayloadDigest: String = "d".repeat(64),
        val fromBaseSha: String = "1".repeat(40),
        val reason: String = "Superseded pending cohort",
        val authorizedBy: String = "owner",
        val authorizedAt: String = "2026-12-27T12:00:00Z",
        val includeCert: Boolean = true,
        val certFromDigest: String = populationDigest,
        val certFromAlgo: String = "raw-v1",
        val certToAlgo: String = "authority-v2",
    )

    private fun writeLedger(content: String) {
        val file = File(tempDir, MutationAuthorityRetirementLoader.FILE_NAME)
        file.parentFile.mkdirs()
        file.writeText(content)
    }

    private fun pendingEntryYaml(spec: PendingYamlSpec = PendingYamlSpec()): String =
        buildString {
            appendLine("  - populationDigest: \"${spec.populationDigest}\"")
            appendLine("    admissionCount: ${spec.admissionCount}")
            appendLine("    admissionSetDigest: \"${spec.admissionSetDigest}\"")
            appendLine("    admissionPayloadDigest: \"${spec.admissionPayloadDigest}\"")
            if (spec.includeCert) {
                appendLine("    certificates:")
                appendLine("      - fromAlgorithm: \"${spec.certFromAlgo}\"")
                appendLine("        fromDigest: \"${spec.certFromDigest}\"")
                appendLine("        toAlgorithm: \"${spec.certToAlgo}\"")
                appendLine("        toDigest: \"$toDigest\"")
                appendLine("        admissionSetDigest: \"$setDigest\"")
                appendLine("        fromBaseSha: \"$sha1\"")
                appendLine("        reason: \"Historical digest migration cert\"")
            } else {
                appendLine("    certificates: []")
            }
            appendLine("    fromBaseSha: \"${spec.fromBaseSha}\"")
            appendLine("    reason: \"${spec.reason}\"")
            appendLine("    issue: \"#688\"")
            appendLine("    targetPhase: \"0.7.1\"")
            appendLine("    authorizedBy: \"${spec.authorizedBy}\"")
            appendLine("    authorizedAt: \"${spec.authorizedAt}\"")
        }.trimEnd()

    @Test
    fun `absent retirement ledger resolves to NONE`() {
        assertEquals(MutationAuthorityRetirements.NONE, MutationAuthorityRetirementLoader.load(tempDir))
    }

    @Test
    fun `full ledger with pending, executed, and withdrawn entries round-trips`() {
        val pending = pendingEntryYaml(PendingYamlSpec(populationDigest = digestA, includeCert = true))
        writeLedger(
            buildString {
                appendLine("schemaVersion: \"1\"")
                appendLine("retirements:")
                appendLine(pending)
                appendLine("executed:")
                appendLine("  - populationDigest: \"$digestB\"")
                appendLine("    admissionCount: 2")
                appendLine("    admissionSetDigest: \"$setDigest\"")
                appendLine("    admissionPayloadDigest: \"$payloadDigest\"")
                appendLine("    certificates: []")
                appendLine("    proposedFromBaseSha: \"$sha1\"")
                appendLine("    executedFromBaseSha: \"$sha2\"")
                appendLine("    reason: \"Executed retirement\"")
                appendLine("    authorizedBy: \"owner\"")
                appendLine("    authorizedAt: \"2026-12-27T12:05:00Z\"")
                appendLine("withdrawals:")
                appendLine("  - populationDigest: \"$digestA\"")
                appendLine("    admissionCount: 3")
                appendLine("    admissionSetDigest: \"$setDigest\"")
                appendLine("    admissionPayloadDigest: \"$payloadDigest\"")
                appendLine("    certificates: []")
                appendLine("    proposedFromBaseSha: \"$sha1\"")
                appendLine("    withdrawnFromBaseSha: \"$sha2\"")
                appendLine("    reason: \"Withdrawn prior proposal\"")
                appendLine("    authorizedBy: \"owner\"")
                appendLine("    authorizedAt: \"2026-12-27T12:03:00Z\"")
            },
        )

        val loaded = MutationAuthorityRetirementLoader.load(tempDir)
        assertEquals("1", loaded.schemaVersion)
        assertEquals(1, loaded.retirements.size)
        assertEquals(1, loaded.executed.size)
        assertEquals(1, loaded.withdrawals.size)
        assertEquals(digestA, loaded.retirements.single().populationDigest)
        assertEquals(
            1,
            loaded.retirements
                .single()
                .certificates.size,
        )
        assertEquals(digestB, loaded.executed.single().populationDigest)
        assertEquals(sha2, loaded.executed.single().executedFromBaseSha)
        assertEquals("Withdrawn prior proposal", loaded.withdrawals.single().reason)
    }

    @Test
    fun `malformed YAML and unsupported schemaVersion fail closed`() {
        writeLedger("schemaVersion: [broken")
        assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }

        writeLedger("schemaVersion: \"2\"\nretirements: []\n")
        val err = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(err.message!!.contains("schemaVersion"))
    }

    @Test
    fun `missing required audit metadata and non-positive admissionCount fail closed`() {
        writeLedger("schemaVersion: \"1\"\nretirements:\n${pendingEntryYaml(PendingYamlSpec(authorizedBy = ""))}\n")
        val missingAudit = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(missingAudit.message!!.contains("authorizedBy"))

        writeLedger("schemaVersion: \"1\"\nretirements:\n${pendingEntryYaml(PendingYamlSpec(admissionCount = 0))}\n")
        val nonPositive = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(nonPositive.message!!.contains("positive"))
    }

    @Test
    fun `invalid digest, invalid sha, and self-migrating certificate fail closed`() {
        writeLedger(
            "schemaVersion: \"1\"\nretirements:\n${pendingEntryYaml(PendingYamlSpec(populationDigest = "not-hex"))}\n",
        )
        assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }

        writeLedger(
            "schemaVersion: \"1\"\nretirements:\n${pendingEntryYaml(PendingYamlSpec(fromBaseSha = "short"))}\n",
        )
        assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }

        val selfCert = pendingEntryYaml(PendingYamlSpec(certFromAlgo = "raw-v1", certToAlgo = "raw-v1"))
        writeLedger("schemaVersion: \"1\"\nretirements:\n$selfCert\n")
        val selfErr = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(selfErr.message!!.contains("to itself"))
    }

    @Test
    fun `duplicate populationDigest, overlapping pending and executed, and mismatched cert fromDigest fail closed`() {
        val entry = pendingEntryYaml(PendingYamlSpec(populationDigest = digestA, includeCert = false))
        writeLedger("schemaVersion: \"1\"\nretirements:\n$entry\n$entry\n")
        val dup = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(dup.message!!.contains("duplicate"))

        writeLedger(
            buildString {
                appendLine("schemaVersion: \"1\"")
                appendLine("retirements:")
                appendLine(entry)
                appendLine("executed:")
                appendLine("  - populationDigest: \"$digestA\"")
                appendLine("    admissionCount: 3")
                appendLine("    admissionSetDigest: \"$setDigest\"")
                appendLine("    admissionPayloadDigest: \"$payloadDigest\"")
                appendLine("    certificates: []")
                appendLine("    proposedFromBaseSha: \"$sha1\"")
                appendLine("    executedFromBaseSha: \"$sha2\"")
                appendLine("    reason: \"Overlap\"")
                appendLine("    authorizedBy: \"owner\"")
                appendLine("    authorizedAt: \"2026-12-27T12:05:00Z\"")
            },
        )
        val overlap = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(overlap.message!!.contains("both pending"))

        val mismatched = pendingEntryYaml(PendingYamlSpec(populationDigest = digestA, certFromDigest = digestB))
        writeLedger("schemaVersion: \"1\"\nretirements:\n$mismatched\n")
        val mismatch = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(mismatch.message!!.contains("does not match populationDigest"))
    }

    @Test
    fun `rejects unknown top-level and entry fields fail-closed`() {
        writeLedger("schemaVersion: \"1\"\nwildcard: true\nretirements: []\n")
        val topUnknown = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(topUnknown.message!!.contains("unknown field"))

        val withUnknown =
            pendingEntryYaml(PendingYamlSpec(includeCert = false)) + "\n    allowWildcard: true"
        writeLedger("schemaVersion: \"1\"\nretirements:\n$withUnknown\n")
        val entryUnknown = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(entryUnknown.message!!.contains("unknown field"))
    }

    @Test
    fun `rejects duplicate withdrawal provenance tuples while allowing distinct multi-cycle withdrawals`() {
        val sha3 = "3".repeat(40)
        val sha4 = "4".repeat(40)
        val withdrawalEntry = { propSha: String, withSha: String, reason: String ->
            buildString {
                appendLine("  - populationDigest: \"$digestA\"")
                appendLine("    admissionCount: 3")
                appendLine("    admissionSetDigest: \"$setDigest\"")
                appendLine("    admissionPayloadDigest: \"$payloadDigest\"")
                appendLine("    certificates: []")
                appendLine("    proposedFromBaseSha: \"$propSha\"")
                appendLine("    withdrawnFromBaseSha: \"$withSha\"")
                appendLine("    reason: \"$reason\"")
                appendLine("    authorizedBy: \"owner\"")
                appendLine("    authorizedAt: \"2026-12-27T12:03:00Z\"")
            }.trimEnd()
        }

        // Duplicate (digest, proposedFromBaseSha, withdrawnFromBaseSha) fails closed.
        writeLedger(
            "schemaVersion: \"1\"\nretirements: []\nwithdrawals:\n" +
                "${withdrawalEntry(sha1, sha2, "first")}\n${withdrawalEntry(sha1, sha2, "second")}\n",
        )
        val dup = assertFailsWith<GradleException> { MutationAuthorityRetirementLoader.load(tempDir) }
        assertTrue(dup.message!!.contains("duplicate"))

        // Distinct multi-cycle withdrawals for the same populationDigest load cleanly.
        writeLedger(
            "schemaVersion: \"1\"\nretirements: []\nwithdrawals:\n" +
                "${withdrawalEntry(sha1, sha2, "first")}\n${withdrawalEntry(sha3, sha4, "second")}\n",
        )
        val loaded = MutationAuthorityRetirementLoader.load(tempDir)
        assertEquals(2, loaded.withdrawals.size)
    }
}
