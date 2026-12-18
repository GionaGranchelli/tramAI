package dev.tramai.build.quality

import org.gradle.api.GradleException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MutationReleaseAcceptanceLoaderTest {
    @Test
    fun `absent ledger is null (fail-closed default)`(
        @TempDir root: File,
    ) {
        assertNull(MutationReleaseAcceptanceLoader.loadOrNull(root))
    }

    @Test
    fun `valid ledger loads version and identities`(
        @TempDir root: File,
    ) {
        write(root, ledger(identity("a".repeat(64)), kind = "removal"))
        val loaded = MutationReleaseAcceptanceLoader.load(rootFile(root))!!
        assertEquals("0.7.0", loaded.version)
        assertEquals("Repository Owner", loaded.authorizedBy)
        assertEquals(setOf("a".repeat(64)), loaded.acceptedIdentities)
        assertEquals("removal", loaded.identities.getValue("a".repeat(64)).kind)
    }

    @Test
    fun `newSurvivor kind is accepted`(
        @TempDir root: File,
    ) {
        write(root, ledger(identity("b".repeat(64)), kind = "newSurvivor"))
        val loaded = MutationReleaseAcceptanceLoader.load(rootFile(root))!!
        assertEquals("newSurvivor", loaded.identities.getValue("b".repeat(64)).kind)
    }

    @Test
    fun `nondeterministicSurvivor kind is accepted`(
        @TempDir root: File,
    ) {
        write(root, ledger(identity("b".repeat(64)), kind = "nondeterministicSurvivor"))
        val loaded = MutationReleaseAcceptanceLoader.load(rootFile(root))!!
        assertEquals(
            "nondeterministicSurvivor",
            loaded.identities.getValue("b".repeat(64)).kind,
        )
    }

    @Test
    fun `non-canonical identity fails`(
        @TempDir root: File,
    ) {
        write(root, ledger("not-a-hex-identity", kind = "removal"))
        assertFailsWith<GradleException> { MutationReleaseAcceptanceLoader.load(rootFile(root)) }
    }

    @Test
    fun `unknown kind fails`(
        @TempDir root: File,
    ) {
        write(root, ledger(identity("c".repeat(64)), kind = "wildcard"))
        assertFailsWith<GradleException> { MutationReleaseAcceptanceLoader.load(rootFile(root)) }
    }

    @Test
    fun `duplicate identity fails`(
        @TempDir root: File,
    ) {
        val id = identity("d".repeat(64))
        write(root, ledger(id, kind = "removal") + ledger(id, kind = "newSurvivor"))
        assertFailsWith<GradleException> { MutationReleaseAcceptanceLoader.load(rootFile(root)) }
    }

    @Test
    fun `missing version fails`(
        @TempDir root: File,
    ) {
        val raw = ledger(identity("e".repeat(64)), kind = "removal").replace("version: \"0.7.0\"\n", "")
        write(root, raw)
        assertFailsWith<GradleException> { MutationReleaseAcceptanceLoader.load(rootFile(root)) }
    }

    @Test
    fun `unsupported schema version fails`(
        @TempDir root: File,
    ) {
        val raw =
            ledger(identity("f".repeat(64)), kind = "removal")
                .replace("schemaVersion: \"1\"", "schemaVersion: \"2\"")
        write(root, raw)
        assertFailsWith<GradleException> { MutationReleaseAcceptanceLoader.load(rootFile(root)) }
    }

    private fun rootFile(root: File) = File(root, MutationReleaseAcceptance.FILE)

    private fun write(
        root: File,
        content: String,
    ) {
        rootFile(root).parentFile.mkdirs()
        rootFile(root).writeText(content)
    }

    private fun identity(hex: String) = hex

    private fun ledger(
        id: String,
        kind: String,
    ): String =
        """
        schemaVersion: "1"
        version: "0.7.0"
        reason: "test reason"
        authorizedBy: "Repository Owner"
        authorizedAt: "2026-12-18"
        identities:
          - identity: "$id"
            kind: $kind
            family: "approval"
            module: ":tramai-engine"
            className: "dev.tramai.engine.approval.X"
            method: "m"
            reason: "test"
        """.trimIndent() + "\n"
}
