package dev.tramai.build.quality

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val compilerWarningsProbeBuildScript =
    """
    import org.gradle.api.file.ConfigurableFileCollection
    import org.gradle.api.file.DirectoryProperty
    import org.gradle.api.tasks.SourceSetContainer

    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.3.0" apply false
        id("tramai.compiler-warnings")
    }
    subprojects { apply(plugin = "org.jetbrains.kotlin.jvm") }
    allprojects { repositories { mavenCentral() } }

    tasks.register("inspectCompilerWarningsInputs") {
        dependsOn("verifyCompilerWarnings")
        val expectedModules = providers.gradleProperty("expectedCompilerWarningModules")
        doLast {
            val expectedModulePaths = expectedModules.get().split(",")
            val verify = tasks.named("verifyCompilerWarnings").get()
            val verifyClasspath = verify.javaClass
                .getMethod("getCompileClasspath")
                .invoke(verify) as ConfigurableFileCollection
            val actualClasspath = verifyClasspath.files.map { it.canonicalFile }.toSet()
            val expectedClasspath = expectedModulePaths.flatMap { modulePath ->
                val module = rootProject.project(modulePath)
                val sourceSets = module.extensions.getByType(SourceSetContainer::class.java)
                sourceSets.getByName("main").compileClasspath.files
            }.map { it.canonicalFile }.toSet()
            val unrelatedMarker = rootProject.project(":unrelated")
                .file("unrelated-classpath-marker").canonicalFile
            val markerExpected = ":unrelated" in expectedModulePaths
            check(actualClasspath.contains(unrelatedMarker) == markerExpected) {
                "unrelated-only classpath marker did not follow selection: " +
                    "expectedSelected=${'$'}markerExpected marker=${'$'}unrelatedMarker " +
                    "actual=${'$'}actualClasspath"
            }
            check(actualClasspath.containsAll(expectedClasspath)) {
                "verifyCompilerWarnings classpath omitted selected module inputs: " +
                    "expected=${'$'}expectedClasspath actual=${'$'}actualClasspath"
            }
            val taskPaths = gradle.taskGraph.allTasks.map { it.path }.toSet()
            check(expectedModulePaths.all { "${'$'}it:compileKotlin" in taskPaths }) {
                "verifyCompilerWarnings prerequisites omitted selected modules: " +
                    "expected=${'$'}expectedModulePaths actual=${'$'}taskPaths"
            }
            val reportsDir = verify.javaClass
                .getMethod("getReportsDir")
                .invoke(verify) as DirectoryProperty
            val executedUnits = reportsDir.get().asFile.resolve("kotlinc-out")
                .listFiles().orEmpty().map { it.name }.toSet()
            val expectedUnits = expectedModulePaths.map {
                it.removePrefix(":").replace(':', '_') + "-main"
            }.toSet()
            check(executedUnits == expectedUnits) {
                "execution-selected units differ from expected: " +
                    "expected=${'$'}expectedUnits actual=${'$'}executedUnits"
            }
            println("TASK_INPUT_COVERAGE_OK:" + expectedModulePaths.joinToString(","))
            println("EXECUTION_SELECTED=" + executedUnits.sorted().joinToString(","))
            println("TASK_GRAPH=" + taskPaths.sorted().joinToString(","))
            println("CLASSPATH=" + actualClasspath.sortedBy { it.path }.joinToString(","))
            println("UNRELATED_MARKER=" + actualClasspath.contains(unrelatedMarker))
        }
    }
    """.trimIndent()

/**
 * 10.1c C-series wiring contract (review round): `check`/`verifyPr` own the
 * compiler-warning gate; a malformed/deleted baseline fails closed before any
 * compile happens.
 */
class CompilerWarningsWiringTest : StaticAnalysisContractTestBase() {
    @TempDir
    lateinit var fixtureDir: File

    @Test
    fun `c9 check owns compiler gate`() {
        val run = gradleUntil(":verifyCompilerWarnings", "--no-build-cache", "check", "--dry-run")
        assertTrue(
            run.output.contains(":verifyCompilerWarnings"),
            "check's task graph must contain :verifyCompilerWarnings. Output: ${run.output.take(1500)}",
        )
    }

    @Test
    fun `c10 verifyPr owns compiler gate`() {
        val run = gradleUntil(":verifyCompilerWarnings", "--no-build-cache", "verifyPr", "--dry-run")
        assertTrue(
            run.output.contains(":verifyCompilerWarnings"),
            "verifyPr's task graph must contain :verifyCompilerWarnings. Output: ${run.output.take(1500)}",
        )
    }

    @Test
    fun `c7 deleted compiler baseline fails closed`() {
        val baseline = File(worktree, "config/warnings/baseline.json")
        check(baseline.isFile) { "worktree must carry the committed compiler baseline" }
        baseline.delete()
        git(worktree, "commit", "-am", "delete compiler baseline")
        val run = gradle("verifyCompilerWarnings", "-PtramaiCompilerWarningsBaseRef=HEAD", "--no-build-cache")
        assertTrue(
            run.exit != 0 && run.output.contains("fails closed"),
            "deleted baseline must fail the gate before any compile. Output: ${run.output.take(1500)}",
        )
    }

    // ── Delta invalidation (10.1c round-4, M12; P3-A impact selection) ────
    @Test
    fun `java-only delta selects the module`() {
        val modules = compilerDeltaModules("tramai-core/src/main/java/dev/tramai/core/Foo.java\n")
        assertEquals(setOf(":tramai-core"), modules)
    }

    @Test
    fun `module build-script-only delta selects the module`() {
        val modules = compilerDeltaModules("tramai-core/build.gradle.kts\n")
        assertEquals(setOf(":tramai-core"), modules)
    }

    @Test
    fun `global version or convention delta invalidates the whole repository`() {
        val noDeps = emptyMap<String, Set<String>>()
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact("gradle/libs.versions.toml\n", noDeps),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact("gradle.properties\n", noDeps),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact("settings.gradle.kts\n", noDeps),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact("build.gradle.kts\n", noDeps),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact(
                "build-logic/src/main/kotlin/dev/tramai/build/conventions/TramaiKotlinLibraryPlugin.kt\n",
                noDeps,
            ),
        )
        assertEquals(
            CompilerWarningsImpact.Modules(setOf(":tramai-core")),
            resolveCompilerWarningsImpact("tramai-core/src/main/kotlin/dev/tramai/core/X.kt\n", noDeps),
        )
        assertEquals(
            CompilerWarningsImpact.Modules(setOf(":tramai-core")),
            resolveCompilerWarningsImpact("tramai-core/build.gradle.kts\n", noDeps),
        )
    }

    // ── P3-A: build-logic scanner/verifier changes are NOT global ─────────
    @Test
    fun `build-logic scanner change leaves no module impacted`() {
        // The #362 case: mutation-measurement scanner code does not configure
        // module compilation — no module inventory can change, gate passes.
        assertEquals(
            CompilerWarningsImpact.None,
            resolveCompilerWarningsImpact(
                "build-logic/src/main/kotlin/dev/tramai/build/quality/MutationPopulationAggregator.kt\n",
                emptyMap(),
            ),
        )
        assertEquals(
            CompilerWarningsImpact.None,
            resolveCompilerWarningsImpact(
                "build-logic/src/main/kotlin/dev/tramai/build/release/ReleaseVerificationPlugin.kt\n",
                emptyMap(),
            ),
        )
    }

    @Test
    fun `convention-imported module manifest change is global`() {
        // TramaiJavaPlatformPlugin imports quality.ModuleManifest for BOM
        // constraints — a change can alter what every module resolves against.
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact(
                "build-logic/src/main/kotlin/dev/tramai/build/quality/ModuleManifest.kt\n",
                emptyMap(),
            ),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact(
                "build-logic/src/main/kotlin/dev/tramai/build/quality/ModuleCatalog.kt\n",
                emptyMap(),
            ),
        )
    }

    @Test
    fun `module-catalog and wrapper changes are global`() {
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact("config/quality/module-catalog.yml\n", emptyMap()),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact("gradle/wrapper/gradle-wrapper.properties\n", emptyMap()),
        )
    }

    @Test
    fun `module change closes over transitive dependents`() {
        val dependents =
            mapOf(
                ":tramai-core" to setOf(":tramai-engine", ":tramai-structured"),
                ":tramai-structured" to setOf(":tramai-server"),
            )
        val impact =
            resolveCompilerWarningsImpact(
                "tramai-core/src/main/kotlin/dev/tramai/core/X.kt\n",
                dependents,
            )
        assertEquals(
            CompilerWarningsImpact.Modules(
                setOf(":tramai-core", ":tramai-engine", ":tramai-structured", ":tramai-server"),
            ),
            impact,
        )
    }

    @Test
    fun `docs and workflow changes are inert`() {
        assertEquals(
            CompilerWarningsImpact.None,
            resolveCompilerWarningsImpact(
                "docs/specs/ci-parallelization-p0-p1.md\n.github/workflows/ci.yml\n",
                emptyMap(),
            ),
        )
    }

    // ── P3-A review round: production-only build-logic matching ─────────
    @Test
    fun `compiler-warnings test sources do not trigger full verification`() {
        // The gate's own test file and fixture build scripts configure no module
        // compilation — classifying them as FULL is exactly the unnecessary
        // rebuild P3-A exists to eliminate.
        assertEquals(
            CompilerWarningsImpact.None,
            resolveCompilerWarningsImpact(
                "build-logic/src/test/kotlin/dev/tramai/build/quality/CompilerWarningsWiringTest.kt\n",
                emptyMap(),
            ),
        )
        assertEquals(
            CompilerWarningsImpact.None,
            resolveCompilerWarningsImpact(
                "build-logic/src/test/resources/canonical-probe-fixture/build.gradle.kts\n",
                emptyMap(),
            ),
        )
    }

    @Test
    fun `compiler-warnings production sources still trigger full verification`() {
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact(
                "build-logic/src/main/kotlin/dev/tramai/build/quality/CompilerWarningsTasks.kt\n",
                emptyMap(),
            ),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact(
                "build-logic/src/main/kotlin/dev/tramai/build/quality/CompilerWarningsPlugin.kt\n",
                emptyMap(),
            ),
        )
        assertEquals(
            CompilerWarningsImpact.Full,
            resolveCompilerWarningsImpact("build-logic/build.gradle.kts\n", emptyMap()),
        )
    }

    // ── P3-A review round: non-vacuity guard ────────────────────────────
    @Test
    fun `modules impact verifies its compile units or falls back to full`() {
        val known = setOf(":tramai-core", ":tramai-engine")
        assertEquals(
            setOf(":tramai-core"),
            resolveVerifyModules(CompilerWarningsImpact.Modules(setOf(":tramai-core")), false, known),
        )
        // A path with no matching compile unit must never be silently dropped.
        assertEquals(
            known,
            resolveVerifyModules(CompilerWarningsImpact.Modules(setOf(":phantom")), false, known),
        )
        // Zero selected units would pass vacuously — fall back to full.
        assertEquals(
            known,
            resolveVerifyModules(CompilerWarningsImpact.Modules(emptySet()), false, known),
        )
        // Full impact and baseline edits are always exhaustive.
        assertEquals(known, resolveVerifyModules(CompilerWarningsImpact.Full, false, known))
        assertEquals(known, resolveVerifyModules(CompilerWarningsImpact.None, true, known))
    }

    // ── P3-C: compile-task graph follows the impact ─────────────────────
    @Test
    fun `none impact wires zero compile tasks`() {
        val known = setOf(":tramai-core", ":tramai-engine")
        assertEquals(
            emptySet(),
            compileTaskModulePaths(CompilerWarningsImpact.None, false, known),
        )
        // Baseline edit forces the full compile graph even when impact is None.
        assertEquals(
            known,
            compileTaskModulePaths(CompilerWarningsImpact.None, true, known),
        )
    }

    @Test
    fun `modules impact wires the affected closure only`() {
        assertCompilerWarningTaskInputs()

        val known = setOf(":tramai-core", ":tramai-engine", ":tramai-structured", ":tramai-server")
        val affectedClosure = setOf(":tramai-core", ":tramai-engine", ":tramai-structured")
        val cases =
            listOf(
                Triple(CompilerWarningsImpact.None, false, emptySet()),
                Triple(CompilerWarningsImpact.None, true, known),
                Triple(CompilerWarningsImpact.Modules(affectedClosure), false, affectedClosure),
                Triple(CompilerWarningsImpact.Modules(affectedClosure), true, known),
                Triple(CompilerWarningsImpact.Full, false, known),
                Triple(CompilerWarningsImpact.Full, true, known),
                Triple(CompilerWarningsImpact.Modules(setOf(":phantom")), false, known),
                Triple(CompilerWarningsImpact.Modules(emptySet()), false, known),
            )
        cases.forEach { (impact, baselineChanged, expected) ->
            assertEquals(expected, compileTaskModulePaths(impact, baselineChanged, known))
        }
    }

    private fun assertCompilerWarningTaskInputs() {
        val dir = File(fixtureDir, "compiler-warnings-wiring").apply { mkdirs() }
        writeCompilerWarningsFixture(dir)
        val base = commitFixtureBase(dir)
        writeFixtureFile(
            dir,
            "consumer/src/main/kotlin/Consumer.kt",
            "package fixture\nclass Consumer(val core: Core, val label: String)\n",
        )
        commitFixture(dir, "consumer source change", "consumer/src/main/kotlin/Consumer.kt")

        val moduleOnly =
            runCompilerWarningProbe(dir, base, "consumer/src/main/kotlin/Consumer.kt", ":consumer")
        assertTrue(moduleOnly.contains("TASK_INPUT_COVERAGE_OK::consumer"), moduleOnly)
        assertTrue(moduleOnly.contains("EXECUTION_SELECTED=consumer-main"), moduleOnly)
        assertTrue(!moduleOnly.contains(":unrelated:compileKotlin"), moduleOnly)
        assertTrue(moduleOnly.contains("UNRELATED_MARKER=false"), moduleOnly)

        writeFixtureFile(
            dir,
            "config/warnings/baseline.json",
            """
            {
              "schemaVersion": 2,
              "entries": []
            }
            """.trimIndent(),
        )
        commitFixture(dir, "format warning baseline", "config/warnings/baseline.json")
        val combined =
            runCompilerWarningProbe(
                dir,
                base,
                "consumer/src/main/kotlin/Consumer.kt\nconfig/warnings/baseline.json",
                ":core,:consumer,:unrelated",
            )
        assertTrue(combined.contains("TASK_INPUT_COVERAGE_OK::core,:consumer,:unrelated"), combined)
        assertTrue(
            combined.contains("EXECUTION_SELECTED=consumer-main,core-main,unrelated-main"),
            combined,
        )
        assertTrue(combined.contains(":unrelated:compileKotlin"), combined)
        assertTrue(combined.contains("UNRELATED_MARKER=true"), combined)
    }

    private fun writeCompilerWarningsFixture(dir: File) {
        writeFixtureFile(
            dir,
            "settings.gradle.kts",
            """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            rootProject.name = "compiler-warnings-wiring"
            include(":core", ":consumer", ":unrelated")
            """.trimIndent(),
        )
        writeFixtureFile(dir, "build.gradle.kts", compilerWarningsProbeBuildScript)
        writeFixtureFile(dir, "core/build.gradle.kts", "")
        writeFixtureFile(
            dir,
            "consumer/build.gradle.kts",
            "dependencies { implementation(project(\":core\")) }",
        )
        writeFixtureFile(
            dir,
            "unrelated/build.gradle.kts",
            "dependencies { compileOnly(files(\"unrelated-classpath-marker\")) }",
        )
        File(dir, "unrelated/unrelated-classpath-marker").apply {
            mkdirs()
            resolve("marker.txt").writeText("classpath marker")
        }
        writeFixtureFile(dir, "core/src/main/kotlin/Core.kt", "package fixture\nclass Core\n")
        writeFixtureFile(
            dir,
            "consumer/src/main/kotlin/Consumer.kt",
            "package fixture\nclass Consumer(val core: Core)\n",
        )
        writeFixtureFile(dir, "unrelated/src/main/kotlin/Unrelated.kt", "package fixture\nclass Unrelated\n")
        writeFixtureFile(
            dir,
            "config/warnings/baseline.json",
            "{\"schemaVersion\":2,\"entries\":[]}\n",
        )
    }

    private fun commitFixtureBase(dir: File): String {
        git(dir, "init", "--quiet")
        git(dir, "config", "user.name", "TramAI Test")
        git(dir, "config", "user.email", "tramai-test@invalid")
        git(dir, "add", ".")
        git(dir, "commit", "--quiet", "-m", "base")
        return git(dir, "rev-parse", "HEAD").trim()
    }

    private fun commitFixture(
        dir: File,
        message: String,
        vararg paths: String,
    ) {
        git(dir, "add", "--", *paths)
        git(dir, "commit", "--quiet", "-m", message)
    }

    private fun runCompilerWarningProbe(
        dir: File,
        base: String,
        delta: String,
        expectedModules: String,
    ): String =
        run {
            File(dir, "build/reports/compiler-warnings/kotlinc-out").deleteRecursively()
            GradleRunner
                .create()
                .withProjectDir(dir)
                .withGradleVersion("9.0.0")
                .withPluginClasspath()
                .withArguments(
                    "inspectCompilerWarningsInputs",
                    "--no-build-cache",
                    "-PtramaiCompilerWarningsBaseRef=$base",
                    "-PtramaiCompilerWarningsDelta=$delta",
                    "-PexpectedCompilerWarningModules=$expectedModules",
                ).build()
                .output
        }

    private fun writeFixtureFile(
        root: File,
        relativePath: String,
        contents: String,
    ) {
        File(root, relativePath).apply {
            parentFile.mkdirs()
            writeText(contents)
        }
    }

    @Test
    fun `full impact wires the whole repository`() {
        val known = setOf(":tramai-core", ":tramai-engine")
        assertEquals(
            known,
            compileTaskModulePaths(CompilerWarningsImpact.Full, false, known),
        )
        assertEquals(
            known,
            compileTaskModulePaths(CompilerWarningsImpact.Full, true, known),
        )
    }
}
