package dev.tramai.build.quality

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 10.1c D-series wiring contract (review round): `check`/`verifyPr` own the
 * dependency-hygiene gate.
 *
 * The lifecycle joins for this gate (check and verifyPr owning
 * verifyDependencyHygiene) are asserted deterministically by the consolidated
 * static wiring contract in QualityGateWiringTest; d10 below pins the verifyPr
 * join at the build-script level.
 */
class DependencyHygieneWiringTest : StaticAnalysisContractTestBase() {
    // D9 (check owns the dependency gate) moved to the consolidated static
    // wiring contract in QualityGateWiringTest.

    @Test
    fun `d10 verifyPr owns dependency gate`() {
        val rootBuild = File(worktree, "build.gradle.kts").readText()
        val join = Regex("tasks\\.named\\(\"verifyPr\"\\)\\s*\\{\\s*dependsOn\\(\"verifyDependencyHygiene\"\\)")
        assertTrue(
            join.containsMatchIn(rootBuild),
            "root build.gradle.kts must join verifyDependencyHygiene into verifyPr",
        )
    }

    @Test
    fun `coordinate extraction works on both path separator styles`() {
        // 10.1c review: the jar-coordinate scan must not silently go vacuous on
        // Windows, where Gradle cache paths use backslashes.
        val unix =
            File("/home/ci/.gradle/caches/modules-2/files-2.1/com.example/used-lib/1.0/abc123/used-lib-1.0.jar")
        val windows =
            File(
                "C:\\Users\\ci\\.gradle\\caches\\modules-2\\files-2.1\\com.example\\used-lib" +
                    "\\1.0\\abc123\\used-lib-1.0.jar",
            )
        assertEquals("com.example:used-lib", coordinateFromPath(unix))
        assertEquals("com.example:used-lib", coordinateFromPath(windows))
    }
}
