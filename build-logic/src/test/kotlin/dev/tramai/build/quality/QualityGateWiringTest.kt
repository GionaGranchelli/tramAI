package dev.tramai.build.quality

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * Consolidated static wiring contract for the repository quality gates.
 *
 * Replaces the nested-Gradle `--dry-run` task-graph proofs (former C9/C10/D9)
 * that asserted gate membership by scanning console output within a bounded
 * 180s stream window. Those proofs were slow and fragile (full repository
 * configuration, console-text matching, process destruction + git lock cleanup)
 * for a property that is declared statically in the build scripts.
 *
 * This test asserts the same guarantee deterministically: the root
 * `build.gradle.kts` must join each quality gate into both the `check`
 * lifecycle and the `verifyPr` task via `tasks.named(...) { dependsOn(...) }`.
 * `verifyPr` additionally inherits the compiler/static-analysis/static-safety/
 * dependency-hygiene gates through `TramaiReleaseVerificationPlugin`'s
 * `wireCoreQualityAuthorities`, which is asserted at the source level here.
 *
 * The gate SEMANTICS (what `verifyCompilerWarnings` actually enforces, including
 * the fail-closed behaviour on a missing/malformed baseline) remain covered by
 * the verifier unit tests and the functional contract suite; this test only pins
 * the lifecycle wiring.
 */
class QualityGateWiringTest {
    private val repositoryRoot: File =
        File(
            System.getProperty("tramai.repositoryRoot")
                ?: error("tramai.repositoryRoot system property not set (wired by build-logic/build.gradle.kts)"),
        )

    private val rootBuild: String = File(repositoryRoot, "build.gradle.kts").readText()
    private val releasePlugin: String =
        File(repositoryRoot, "build-logic/src/main/kotlin/dev/tramai/build/release/TramaiReleaseVerificationPlugin.kt")
            .readText()

    /**
     * Matches `tasks.named("<lifecycle>") { dependsOn("<gate>")` allowing
     * whitespace/newlines between the tokens, so both the multi-line block form
     * and the single-line form used in the build scripts are matched. The
     * closing brace is intentionally not required.
     */
    private fun joinPattern(
        lifecycle: String,
        gate: String,
    ): Regex = Regex("""tasks\.named\("$lifecycle"\)\s*\{\s*dependsOn\("$gate"\)""")

    @Test
    fun `check lifecycle owns every repository quality gate`() {
        val gates =
            listOf(
                "verifyStaticAnalysis",
                "verifyCompilerWarnings",
                "verifyDependencyHygiene",
                "verifyStaticSafetyGuards",
            )
        for (gate in gates) {
            assertTrue(
                joinPattern("check", gate).containsMatchIn(rootBuild),
                "root build.gradle.kts must join $gate into the check lifecycle",
            )
        }
    }

    @Test
    fun `verifyPr owns every repository quality gate`() {
        val gates =
            listOf(
                "verifyStaticAnalysis",
                "verifyCompilerWarnings",
                "verifyDependencyHygiene",
                "verifyStaticSafetyGuards",
            )
        for (gate in gates) {
            val joinedInRootBuild = joinPattern("verifyPr", gate).containsMatchIn(rootBuild)
            val joinedInReleasePlugin =
                Regex("""task\.dependsOn\("$gate"\)""").containsMatchIn(releasePlugin)
            assertTrue(
                joinedInRootBuild || joinedInReleasePlugin,
                "verifyPr must own $gate (root build.gradle.kts join or TramaiReleaseVerificationPlugin wiring)",
            )
        }
    }

    @Test
    fun `verifyPr core quality authorities include the compiler gate`() {
        // wireCoreQualityAuthorities is the single source that joins the
        // compiler gate into verifyPr's authority set; pin it explicitly so a
        // future refactor cannot drop the compiler gate from verifyPr without
        // also editing this guard.
        assertTrue(
            Regex("""task\.dependsOn\("verifyCompilerWarnings"\)""").containsMatchIn(releasePlugin),
            "TramaiReleaseVerificationPlugin.wireCoreQualityAuthorities must depend on verifyCompilerWarnings",
        )
    }
}
