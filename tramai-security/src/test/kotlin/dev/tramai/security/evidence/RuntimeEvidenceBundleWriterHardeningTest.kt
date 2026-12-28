package dev.tramai.security.evidence

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class RuntimeEvidenceBundleWriterHardeningTest {
    @TempDir
    lateinit var tempDir: Path

    private val writer = RuntimeEvidenceBundleWriter()
    private val fixedTimestamp = Instant.parse("2026-07-13T10:00:00Z")

    private fun createBundleManifest(dir: Path) {
        val manifestJson =
            """{"bundleType": "sovereign-lab-evidence-bundle", "schemaVersion": 1, """ +
                """"claimBoundary": {}, "requiredFiles": [], "files": []}"""
        dir.resolve("manifest.json").toFile().writeText(manifestJson)
    }

    private val policyRecord =
        RuntimeEvidenceRecord(
            eventId = "evt-policy-001",
            eventType = "policy.decision",
            workflowRunId = "wf-001",
            correlationId = "corr-001",
            actor = "policy-engine",
            createdAt = fixedTimestamp,
            source = RuntimeEvidenceSource(component = "policy-engine", module = "v1"),
            decision = RuntimeEvidenceDecision(kind = "ALLOW", reasonCode = "policy_allowed"),
            digests =
                RuntimeEvidenceDigests(
                    subjectDigest = "sha256:0000000000000000000000000000000000000000000000000000000000000001",
                    payloadDigest = "sha256:0000000000000000000000000000000000000000000000000000000000000002",
                ),
            metadata = mapOf("providerName" to "ollama", "classification" to "low"),
        )

    private val approvalRecord =
        RuntimeEvidenceRecord(
            eventId = "evt-approval-001",
            eventType = "approval.decision",
            workflowRunId = "wf-001",
            correlationId = "corr-002",
            actor = "human-approver",
            createdAt = fixedTimestamp.plusSeconds(10),
            source = RuntimeEvidenceSource(component = "approval-control-plane", module = "approval"),
            decision = RuntimeEvidenceDecision(kind = "APPROVED", reasonCode = "approval-approved"),
            digests =
                RuntimeEvidenceDigests(
                    subjectDigest = "sha256:0000000000000000000000000000000000000000000000000000000000000003",
                    payloadDigest = "sha256:0000000000000000000000000000000000000000000000000000000000000004",
                ),
            metadata = mapOf("approvalVersion" to "1"),
        )

    @Test
    fun `failed ambiguous replacement cleans up staging temp directory and preserves backup`() {
        val isolatedBundle = Files.createDirectory(tempDir.resolve("isolated-bundle"))
        createBundleManifest(isolatedBundle)
        writer.write(isolatedBundle, listOf(policyRecord))
        val evidenceDir = isolatedBundle.resolve("runtime-evidence")
        val backupDir = isolatedBundle.resolve("runtime-evidence.bak")

        evidenceDir.toFile().listFiles()?.forEach { it.delete() }
        Files.writeString(evidenceDir.resolve("corrupt.txt"), "garbage")

        Files.createDirectories(backupDir)
        val backupJson =
            """{"schemaVersion":"runtime-evidence.v1","eventId":"bkp-1",""" +
                """"eventType":"policy.decision","createdAt":"2026-07-13T10:00:00Z",""" +
                """"source":{"component":"policy-engine"},"decision":{"kind":"ALLOW",""" +
                """"reasonCode":"policy_allowed"},"digests":{"subjectDigest":""" +
                """"sha256:0000000000000000000000000000000000000000000000000000000000000001",""" +
                """"payloadDigest":""" +
                """"sha256:0000000000000000000000000000000000000000000000000000000000000002"},""" +
                """"metadata":{}}"""
        Files.writeString(
            backupDir.resolve("policy-decisions.jsonl"),
            backupJson,
        )

        val ex =
            assertThrows(IllegalStateException::class.java) {
                writer.write(isolatedBundle, listOf(approvalRecord))
            }
        assertTrue(ex.message!!.contains("Ambiguous runtime-evidence recovery state"))
        assertTrue(Files.exists(backupDir))
        assertEquals(backupJson, Files.readString(backupDir.resolve("policy-decisions.jsonl")))
        assertEquals("garbage", Files.readString(evidenceDir.resolve("corrupt.txt")))
        assertFalse(Files.exists(evidenceDir.resolve("approval-decisions.jsonl")))
        val targetFiles =
            Files.list(evidenceDir).use { stream ->
                stream.map { it.fileName.toString() }.toList()
            }
        assertEquals(listOf("corrupt.txt"), targetFiles)
        val leftoverTempDirs =
            Files.list(isolatedBundle.parent).use { stream ->
                stream.filter { it.fileName.toString().startsWith(".runtime-evidence-") }.toList()
            }
        assertTrue(leftoverTempDirs.isEmpty(), "Expected temp dir cleanup on failure, found: $leftoverTempDirs")
    }
}
