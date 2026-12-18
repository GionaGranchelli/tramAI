package dev.tramai.build.quality

import dev.tramai.build.release.VerifyPublicationMetadataTask
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.kotlin.dsl.register
import org.gradle.testing.jacoco.tasks.JacocoReport
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Gradle plugin that registers all maintainability baseline generation and verification tasks.
 *
 * Registered as "tramai.maintainability-baseline" in build-logic/build.gradle.kts.
 * Apply in root build.gradle.kts with: `plugins { id("tramai.maintainability-baseline") }`
 */
abstract class MaintainabilityBaselinePlugin : Plugin<Project> {
    private data class MutationMeasurementRequest(
        val project: Project,
        val generator: BaselineGenerator,
        val configuration: TestQualityConfiguration,
        val reportDir: File,
        val measurementName: String,
        val persistCommittedBaseline: Boolean,
    )

    private data class MutationMeasurement(
        val measuredCommit: String,
        val mutationRoot: File,
        val familyTimings: Map<String, Long>,
    )

    /** Root project this plugin was applied to (set in apply()). */
    private lateinit var rootProject: Project

    /** 10.3c1-C1: pinned PIT DEFAULTS mutator set (engine 1.22.1), expanded. */
    private val mutatorSet: List<String> =
        listOf(
            "CONDITIONALS_BOUNDARY",
            "INCREMENTS",
            "INVERT_NEGS",
            "MATH",
            "NEGATE_CONDITIONALS",
            "TRUE_RETURNS",
            "FALSE_RETURNS",
            "PRIMITIVE_RETURNS",
            "EMPTY_RETURNS",
            "NULL_RETURNS",
            "VOID_METHOD_CALLS",
        )

    /** Fail-soft consumer compile-proof producers (Epic 10.2); markers feed the
     * architecture gate as typed api-architecture evidence (a3c3). */
    private val consumerMarkerProviders = mutableListOf<TaskProvider<ConsumerSmokeCompileTask>>()

    override fun apply(project: Project) {
        rootProject = project
        if (project != project.rootProject) return

        val ctx = MeasurementContext.fromProject(project)
        val generator = BaselineGenerator(ctx)
        val graphAnalyzer = ModuleGraphAnalyzer(ctx)
        val sourceMetricsAnalyzer = SourceMetricsAnalyzer(ctx)
        val cancellationInventory = CancellationCatchInventory(ctx)
        val globalStateInventory = GlobalStateInventory(ctx)
        val nondeterminismInventory = NondeterminismInventory(ctx)
        val testQualityConfiguration = TestQualityConfiguration.load(project.rootDir)
        val criticalModules = testQualityConfiguration.criticalModules.toSet()
        val reportDir =
            File(
                project.layout.buildDirectory
                    .get()
                    .asFile,
                "reports/maintainability",
            )

        // Register JaCoCo on ALL java projects so every test task emits execution
        // data. Option-B semantics: repository-execution coverage projected onto
        // critical modules — a TCK/integration test physically located in another
        // module must credit the critical production code it exercises.
        val criticalCoverageReportTaskPaths = criticalModules.sorted().map { "$it:jacocoTestReport" }

        project.allprojects
            .forEach { measuringProject ->
                measuringProject.pluginManager.withPlugin("java") {
                    measuringProject.pluginManager.apply("jacoco")

                    if (measuringProject.path in criticalModules) {
                        val excludedPatterns =
                            testQualityConfiguration.coverage.exclusions.map { it.pattern }
                        measuringProject.tasks.named("jacocoTestReport", JacocoReport::class.java) {
                            // Cross-module execution: merge every java project's exec data
                            // (resolved lazily at execution time — only existing files).
                            executionData.setFrom(
                                project.provider {
                                    project.allprojects
                                        .map {
                                            it.layout.buildDirectory
                                                .file("jacoco/test.exec")
                                                .get()
                                                .asFile
                                        }.filter { it.isFile }
                                },
                            )
                            project.allprojects
                                .forEach { otherProject ->
                                    otherProject.pluginManager.withPlugin("java") {
                                        dependsOn(otherProject.tasks.named("test", Test::class.java))
                                    }
                                }
                            reports {
                                xml.required.set(true)
                                html.required.set(true)
                            }
                            // Filter class directories to exclude patterns using Gradle fileTree
                            val mainSourceSet =
                                measuringProject.extensions
                                    .getByType(
                                        org.gradle.api.plugins.JavaPluginExtension::class.java,
                                    ).sourceSets
                                    .getByName("main")
                            classDirectories.from(
                                mainSourceSet.output.classesDirs.files.map { root ->
                                    measuringProject.fileTree(root) {
                                        exclude(excludedPatterns)
                                    }
                                },
                            )
                        }
                    }
                }
            }

        // ---- Generation Tasks ----

        project.tasks.register("generatePublicApiBaseline") {
            group = "maintainability"
            description = "Generates per-module public API dump records"
            doLast {
                val apiBaseline = generator.generateApiBaseline()
                println(
                    "Public API baseline: ${apiBaseline.modules.size} modules, " +
                        "${apiBaseline.modules.count { it.applicable }} applicable, " +
                        "${apiBaseline.modules.count { it.sha256.isNotBlank() }} with dumps",
                )
            }
        }

        // Register per-project dependency probe tasks (Gradle 9: each task owns its config)
        val perProjectProbeTasks = mutableListOf<String>()
        val dependencyProbeTaskName = "generateResolvedDependencyBaseline"
        project.allprojects.filter { it != project && it.buildFile.exists() }.forEach { sub ->
            val probe = sub.tasks.register(dependencyProbeTaskName, GenerateResolvedDependencyBaselineTask::class.java)
            probe.configure {
                group = "maintainability"
                description = "Resolves external dependencies for ${sub.path}"
                outputFile.set(
                    sub.layout.buildDirectory.file("reports/maintainability/resolved-dependencies.json"),
                )
                val probePath = sub.path
                consumerPath.set(probePath)
                resolution.set(
                    sub.provider {
                        val probeConfigs =
                            listOf("compileClasspath", "runtimeClasspath")
                                .mapNotNull { name -> sub.configurations.findByName(name) }
                        runCatching { collectResolvedDependencies(probePath, probeConfigs) }
                            .fold(
                                onSuccess = { DependencyResolutionResult(it) },
                                onFailure = { e ->
                                    DependencyResolutionResult(
                                        records = emptyList(),
                                        failureMessage = e.message ?: e.javaClass.name,
                                    )
                                },
                            )
                    },
                )
            }
            perProjectProbeTasks.add("${sub.path}:$dependencyProbeTaskName")
        }

        // Root aggregation task depends on all per-project probes and merges their outputs.
        // Typed (Epic 9.2d-a3c1): probeFiles + expectedProbeOwners are paired,
        // index-aligned inputs built in the same deterministic (sorted) order.
        val expectedAggregateProjects =
            project.allprojects
                .filter { it != project && it.buildFile.exists() }
                .sortedBy { it.path }
        project.tasks.register<AggregateResolvedDependencyBaselineTask>("generateResolvedDependencyBaseline") {
            group = "maintainability"
            description = "Aggregates per-project resolved dependency baselines"
            dependsOn(*perProjectProbeTasks.toTypedArray())
            aggregateFile.set(project.layout.buildDirectory.file("reports/maintainability/resolved-dependencies.json"))
            expectedAggregateProjects.forEach { sub ->
                probeFiles.from(
                    sub.tasks
                        .named(dependencyProbeTaskName, GenerateResolvedDependencyBaselineTask::class.java)
                        .flatMap { it.outputFile },
                )
                expectedProbeOwners.add(sub.path)
            }
        }

        // Fail-soft per-project dependency probes for the architecture gate.
        // Unlike the tasks above they never throw on unresolved dependencies;
        // the gate reads their outputs and converts resolution failure into
        // typed fail-closed evidence, so the report is always written.
        val architectureProbeTasks = mutableListOf<String>()
        val architectureProbeProviders = mutableListOf<TaskProvider<ArchitectureDependencyProbeTask>>()
        project.allprojects.filter { it != project && it.buildFile.exists() }.forEach { sub ->
            val probe = sub.tasks.register("architectureDependencyProbe", ArchitectureDependencyProbeTask::class.java)
            probe.configure {
                group = "verification"
                description = "Resolves external dependencies for ${sub.path} (fail-soft, architecture gate)"
                outputFile.set(
                    sub.layout.buildDirectory.file("reports/maintainability/architecture-dependencies.json"),
                )
                val probePath = sub.path
                consumerPath.set(probePath)
                resolution.set(
                    sub.provider {
                        val probeConfigs =
                            listOf("compileClasspath", "runtimeClasspath")
                                .mapNotNull { name -> sub.configurations.findByName(name) }
                        runCatching { collectResolvedDependencies(probePath, probeConfigs) }
                            .fold(
                                onSuccess = { DependencyResolutionResult(it) },
                                onFailure = { e ->
                                    DependencyResolutionResult(
                                        records = emptyList(),
                                        failureMessage = e.message ?: e.javaClass.name,
                                    )
                                },
                            )
                    },
                )
            }
            architectureProbeTasks.add("${sub.path}:architectureDependencyProbe")
            architectureProbeProviders.add(probe)
        }

        project.tasks.register("generateModuleDependencyGraph") {
            group = "maintainability"
            description = "Generates the module dependency graph (JSON, DOT, Mermaid)"
            doLast {
                val structural = generator.generateModuleDependencyGraph(graphAnalyzer)
                val prodEdges = structural.moduleDependencies.edges.size
                val prodCycles = structural.moduleDependencies.cycles.size
                println("Module dependency graph: $prodEdges production edges, $prodCycles cycles")
                val testEdges = structural.moduleDependenciesTest.edges.size
                println("Test dependency graph: $testEdges test edges")
                if (structural.moduleDependencies.cycles.isNotEmpty()) {
                    println("WARNING: Production dependency cycles detected")
                }
            }
        }

        project.tasks.register("generateSourceMetrics") {
            group = "maintainability"
            description = "Counts lines of code per module and source set"
            doLast {
                val metrics = sourceMetricsAnalyzer.analyze()
                generator.generateSourceMetrics(metrics)
                val totalProd = metrics.values.sumOf { it.production.codeLines }
                val totalTest = metrics.values.sumOf { it.test.codeLines }
                println("Source metrics: $totalProd production LOC, $totalTest test LOC across ${metrics.size} modules")
            }
        }

        project.tasks.register("generateStructuralHotspots") {
            group = "maintainability"
            description = "Ranks files by size and structural complexity"
            doLast {
                val hotspots = generator.generateStructuralHotspots()
                println("Structural hotspots: ${hotspots.largestProductionFiles.size} largest files identified")
                hotspots.largestProductionFiles.take(5).forEach {
                    println("  ${it.module}/${it.path}: ${it.value} lines")
                }
            }
        }

        project.tasks.register("generateCancellationCatchInventory") {
            group = "maintainability"
            description = "Scans for broad exception catches in suspend-capable code"
            doLast {
                val findings = cancellationInventory.inventory()
                val critical = findings.count { it.risk == "critical" }
                val high = findings.count { it.risk == "high" }
                val outDir =
                    File(
                        project.layout.buildDirectory
                            .get()
                            .asFile,
                        "reports/maintainability",
                    )
                outDir.mkdirs()
                ReportNormalizer.writeJson(mapOf("findings" to findings), File(outDir, "cancellation-safety.json"))
                println("Cancellation catch inventory: ${findings.size} findings ($critical critical, $high high)")
            }
        }

        project.tasks.register("generateGlobalStateInventory") {
            group = "maintainability"
            description = "Scans for process-global mutable state"
            doLast {
                val findings = globalStateInventory.inventory()
                val outDir =
                    File(
                        project.layout.buildDirectory
                            .get()
                            .asFile,
                        "reports/maintainability",
                    )
                outDir.mkdirs()
                ReportNormalizer.writeJson(mapOf("findings" to findings), File(outDir, "global-state.json"))
                println("Global state inventory: ${findings.size} mutable globals found")
            }
        }

        project.tasks.register("generateNondeterminismInventory") {
            group = "maintainability"
            description = "Scans for direct clock/randomness/identity access"
            doLast {
                val findings = nondeterminismInventory.inventory()
                val outDir =
                    File(
                        project.layout.buildDirectory
                            .get()
                            .asFile,
                        "reports/maintainability",
                    )
                outDir.mkdirs()
                ReportNormalizer.writeJson(mapOf("findings" to findings), File(outDir, "nondeterminism.json"))
                val byCategory = findings.groupBy { it.category }
                println("Nondeterminism inventory: ${findings.size} findings")
                byCategory.forEach { (cat, items) -> println("  $cat: ${items.size}") }
            }
        }

        project.tasks.register("generateResolvedDependencyGraph") {
            group = "maintainability"
            description = "Reads the resolved dependency baseline and prints summary"
            dependsOn("generateResolvedDependencyBaseline")
            doLast {
                val file =
                    project.layout.buildDirectory
                        .file("reports/maintainability/resolved-dependencies.json")
                        .get()
                        .asFile
                if (file.isFile) {
                    val deps = ReportNormalizer.readJson(file, Array<ResolvedDependency>::class.java).toList()
                    println("Resolved dependency graph: ${deps.size} dependencies")
                }
            }
        }

        project.tasks.register("generateRuntimeProtocolCatalog") {
            group = "maintainability"
            description = "Scans production Kotlin sources for runtime protocol identifiers"
            doLast {
                val catalog = generator.generateRuntimeProtocolCatalog()
                println("Runtime protocol catalog: ${catalog.entries.size} entries")
            }
        }

        project.tasks.register("generateCoverageBaseline") {
            group = "maintainability"
            description = "Generates JaCoCo coverage measurements for critical modules"
            dependsOn(criticalCoverageReportTaskPaths)
            doLast {
                val coverage =
                    CoverageCollector(
                        project.rootDir,
                        testQualityConfiguration,
                    ).collect()
                reportDir.mkdirs()
                ReportNormalizer.writeJson(coverage, File(reportDir, "coverage-summary.json"))
                println(
                    "Critical coverage baseline: ${coverage.criticalModules.size} modules, " +
                        "${"%.2f".format(coverage.overallLineCoverage)}% lines, " +
                        "${"%.2f".format(coverage.overallBranchCoverage)}% branches",
                )
            }
        }

        project.tasks.register("generateCriticalMutationBaseline") {
            group = "maintainability"
            description = "Runs targeted PITest mutation analysis and generates the critical mutation baseline"
            doLast {
                runMutationMeasurement(
                    MutationMeasurementRequest(
                        project,
                        generator,
                        testQualityConfiguration,
                        reportDir,
                        measurementName = "mutation",
                        persistCommittedBaseline = true,
                    ),
                )
            }
        }

        project.tasks.register("generateTestPerformanceBaseline") {
            group = "maintainability"
            description = "Runs one warm-up and three measured critical-module test executions"
            doLast {
                val outputRoot = File(reportDir, "test-performance")
                val runsRoot = File(outputRoot, "runs")
                if (runsRoot.exists()) runsRoot.deleteRecursively()
                runsRoot.mkdirs()
                val testTaskPaths = criticalModules.sorted().map { "$it:test" }

                runNestedGradle(project, listOf("--rerun-tasks") + testTaskPaths)
                val collector = TestPerformanceCollector(project.rootDir, testQualityConfiguration)
                val observations =
                    (1..3).flatMap { run ->
                        runNestedGradle(project, listOf("--rerun-tasks") + testTaskPaths)
                        copyTestReports(project.rootDir, criticalModules, File(runsRoot, run.toString()))
                        collector.collectMeasuredRun(
                            run = run,
                            gradleVersion = project.gradle.gradleVersion,
                            reportRoot = runsRoot,
                        )
                    }
                val performance = TestPerformanceAggregator().aggregate(observations)
                ReportNormalizer.writeJson(
                    observations,
                    File(outputRoot, "observations.json"),
                )
                ReportNormalizer.writeJson(performance, File(outputRoot, "median.json"))
                println(
                    "Test performance baseline: ${performance.totalTestCount} tests, " +
                        "${performance.totalDurationMs}ms aggregate median",
                )
            }
        }

        // ---- Aggregate Task ----

        project.tasks.register("generateMaintainabilityBaseline") {
            group = "maintainability"
            description = "Generates the complete maintainability baseline"
            dependsOn(
                "generateModuleDependencyGraph",
                "generateSourceMetrics",
                "generateStructuralHotspots",
                "generateCancellationCatchInventory",
                "generateGlobalStateInventory",
                "generateNondeterminismInventory",
                "generatePublicApiBaseline",
                "generateResolvedDependencyBaseline",
                "generateRuntimeProtocolCatalog",
            )
            doLast {
                val baseline = generator.generateCompleteBaseline()
                generator.updateBaselineJson(baseline)
                println("Maintainability baseline generated: ${ctx.rootDir}/config/quality/0.6.0-baseline.json")
            }
        }

        project.tasks.register("generateFullMaintainabilityBaseline") {
            group = "maintainability"
            description = "Generates structural, API, dependency, coverage, mutation, and timing baselines"
            dependsOn(
                "generateMaintainabilityBaseline",
                "generateCoverageBaseline",
                "generateTestPerformanceBaseline",
                "generateCriticalMutationBaseline",
            )
            doLast {
                val baselineFile = File(project.rootDir, "config/quality/0.6.0-baseline.json")
                val generated = generator.generateFullBaseline()
                val structuralBaseline =
                    ReportNormalizer.readJson(
                        baselineFile,
                        BaselineDocument::class.java,
                    )
                val coverage =
                    ReportNormalizer.readJson(
                        File(reportDir, "coverage-summary.json"),
                        CoverageData::class.java,
                    )
                val mutation =
                    ReportNormalizer.readJson(
                        File(reportDir, "mutation-summary.json"),
                        MutationData::class.java,
                    )
                val performance =
                    ReportNormalizer.readJson(
                        File(reportDir, "test-performance/median.json"),
                        TestPerformanceData::class.java,
                    )
                generator.updateBaselineJson(
                    structuralBaseline.copy(
                        baselineIdentity = generated.baselineIdentity,
                        testQuality = TestQualityBaseline(performance, coverage, mutation),
                        generatedAt = generated.generatedAt,
                        generatedBy = "generateFullMaintainabilityBaseline",
                        environment = generated.environment,
                    ),
                )
                println("Full maintainability baseline generated: ${baselineFile.absolutePath}")
            }
        }

        // ---- Verification ----

        project.tasks.register("verifyPublicApiBaseline") {
            group = "maintainability"
            description = "Verifies public API baseline — runs inline in verifyMaintainabilityBaseline"
            doLast {
                println("Public API baseline verification is integrated into verifyMaintainabilityBaseline")
            }
        }

        project.tasks.register("verifyResolvedDependencyBaseline") {
            group = "maintainability"
            description = "Verifies resolved dependency baseline — runs inline in verifyMaintainabilityBaseline"
            doLast {
                println("Resolved dependency baseline verification is integrated into verifyMaintainabilityBaseline")
            }
        }

        // ---- Maintainability baseline verification (Epic 9.2d-a3c2) ----
        // apiCheck module set snapshotted once configuration has finished
        // (a3c1 discipline: model inspected while configuring task
        // properties, never lazily inside the task action — a lazy
        // provider would capture Project and walk the model at execution).
        // Registered at apply scope, NOT inside the register action: register
        // actions run at task realization (post-evaluation), where
        // projectsEvaluated is illegal; configureEach applies whenever the
        // task is realized.
        project.gradle.projectsEvaluated {
            val apiModules =
                project.allprojects
                    .filter { it.tasks.findByName("apiCheck") != null }
                    .map { it.path }
                    .toList()
            // a3c2 round 2: capture the project dependency model as a declared
            // plain-value snapshot at configuration time. Directory mode cannot
            // rediscover Gradle edges; the snapshot is the execution authority
            // for cycle / forbidden-edge / dependency-policy enforcement.
            val graphCtx = MeasurementContext.fromProject(project)
            val graph = ModuleGraphAnalyzer(graphCtx).analyze()
            project.tasks.withType(VerifyMaintainabilityBaselineTask::class.java).configureEach {
                apiValidationModules.set(apiModules)
                dependencyGraph.set(
                    DependencyGraphSnapshot(
                        production = graph.moduleDependencies,
                        test = graph.moduleDependenciesTest,
                    ),
                )
            }
            // a3c3: same configuration-time snapshots for the architecture gate
            // (declared inputs are the execution authority — no Project in the action).
            project.tasks.withType(VerifyArchitectureTask::class.java).configureEach {
                apiValidationModules.set(apiModules)
                dependencyGraph.set(
                    DependencyGraphSnapshot(
                        production = graph.moduleDependencies,
                        test = graph.moduleDependenciesTest,
                    ),
                )
                actualProjectPaths.set(
                    project.allprojects
                        .filter { it != project && it.buildFile.exists() }
                        .map { it.path },
                )
                publishedModulePaths.set(
                    ModuleManifest.publishableModulePaths(project.rootDir),
                )
                val bomProject = project.allprojects.firstOrNull { it.name == "tramai-bom" }
                bomModulePaths.set(
                    bomProject
                        ?.configurations
                        ?.findByName("api")
                        ?.dependencyConstraints
                        .orEmpty()
                        .mapNotNull { constraint ->
                            constraint.name.takeIf { it.startsWith("tramai-") || it.startsWith("examples:") }?.let { ":$it" }
                        },
                )
                enrollmentResultsDir.from(
                    project.tasks
                        .named("architectureContractEnrollmentTest", Test::class.java)
                        .map {
                            it.reports.junitXml.outputLocation
                                .get()
                        },
                )
                // Generated BCV dumps — typed apiBuild task outputs, paired
                // with their module paths so the gate consumes the EXACT
                // declared files (a3c3 P1: no conventional build/api rediscovery).
                project.allprojects
                    .filter { sub -> sub != project && sub.tasks.findByName("apiBuild") != null }
                    .filter { sub -> ApiCompatibilityEvidenceReader.committedDumpPath(sub.projectDir, sub.name).isFile }
                    .forEach { sub ->
                        generatedApiDumpOwners.add(sub.path)
                        generatedApiDumpFiles.from(sub.tasks.named("apiBuild").map { it.outputs.files })
                    }
            }
        }

        // Typed, configuration-cache-safe: declared inputs (committed baseline,
        // deviations, catalog, boundaries, aggregate resolved-dependency output,
        // measured source tree, apiCheck snapshot) are the execution authority.
        // The action builds a directory-mode MeasurementContext from the
        // declared catalog file — never Task.project.
        project.tasks.register<VerifyMaintainabilityBaselineTask>("verifyMaintainabilityBaseline") {
            group = "maintainability"
            description = "Compares current measurements against committed baseline and rejects regressions"
            dependsOn("generateResolvedDependencyBaseline")
            dependsOn("verifyRuntimeNondeterminism")
            // Only declare the committed baseline when it exists; an unset
            // property keeps @Optional semantics so the action's fail-closed
            // "Committed baseline not found" diagnostic runs (Gradle 9
            // validates set-but-missing @InputFile eagerly).
            val committedBaseline = project.layout.projectDirectory.file("config/quality/0.6.0-baseline.json")
            if (committedBaseline.asFile.isFile) {
                committedBaselineFile.set(committedBaseline)
            } else {
                committedBaselineFile.unset()
            }
            deviationsFile.set(project.layout.projectDirectory.file("config/quality/maintainability-deviations.yml"))
            moduleCatalogFile.set(project.layout.projectDirectory.file("config/quality/module-catalog.yml"))
            moduleBoundariesFile.set(project.layout.projectDirectory.file("config/quality/module-boundaries.yml"))
            settingsFile.set(project.layout.projectDirectory.file("settings.gradle.kts"))
            this.reportDir.set(project.layout.buildDirectory.dir("reports/maintainability"))
            // Typed signal from the a3c1 aggregate task — never a conventional path.
            resolvedDependenciesFile.set(
                project.tasks
                    .named("generateResolvedDependencyBaseline", AggregateResolvedDependencyBaselineTask::class.java)
                    .flatMap { it.aggregateFile },
            )
            // Measured tree: module sources/build files, settings, version
            // properties, root build script + version catalog, committed api
            // dumps, release notes. Declared so a source change invalidates the
            // gate (never a stale CC PASS). Candidates are declared WITHOUT an
            // existence filter: @InputFiles fingerprints absent paths, so a
            // source directory created later still invalidates the gate.
            val measuredDirs =
                project.allprojects
                    .filter { it != project && it.buildFile.exists() }
                    .flatMap { sub ->
                        listOf(
                            File(sub.projectDir, "src/main/kotlin"),
                            File(sub.projectDir, "src/main/java"),
                            File(sub.projectDir, "src/test/kotlin"),
                            File(sub.projectDir, "src/testFixtures/kotlin"),
                            sub.buildFile,
                        )
                    }
            sourceTree.from(project.files(measuredDirs))
            sourceTree.from(
                project.files(
                    project.rootDir.resolve("settings.gradle.kts"),
                    project.rootDir.resolve("gradle.properties"),
                    project.rootDir.resolve("build.gradle.kts"),
                    project.rootDir.resolve("gradle/libs.versions.toml"),
                ),
            )
            sourceTree.from(
                project.rootDir.resolve(
                    "docs/releases/0.6.0-maintainability-baseline.md",
                ),
            )
            sourceTree.from(
                project.files(
                    project.allprojects
                        .filter { it != project && it.buildFile.exists() }
                        .map { sub ->
                            File(sub.projectDir, "api/${sub.name}.api")
                        },
                ),
            )
        }

        // ── Epic 8.3d PR 2: nondeterminism authority contract verifier ──
        // Fail-closed semantic allowlist gate. verifyMaintainabilityBaseline
        // depends on it, so every CI path that runs the maintainability gate
        // also enforces the nondeterminism authority contract.
        //
        // Source inputs: every module's src/main/kotlin + src/main/java are
        // declared as stable file trees (kt + java includes) REGARDLESS of
        // whether the root exists today. A source root created later changes
        // the input tree and forces a rerun — the declared input universe and
        // the scanner's execution universe are the same set.
        val nonDetCtx = MeasurementContext.fromProject(project)
        val nonDetSourceFiles = project.objects.fileCollection()
        val nonDetScanSpec =
            nonDetCtx.modules.map { mod ->
                listOf("src/main/kotlin", "src/main/java").forEach { rel ->
                    val dir = File(mod.projectDir, rel)
                    nonDetSourceFiles.from(
                        project.fileTree(mapOf("dir" to dir, "include" to listOf("**/*.kt", "**/*.java"))),
                    )
                }
                mapOf("name" to mod.name, "dir" to mod.projectDir.relativeTo(project.rootDir).path)
            }
        project.tasks.register("verifyRuntimeNondeterminism", VerifyRuntimeNondeterminismTask::class.java) {
            group = "maintainability"
            description =
                "Fails on unclassified, stale, mismatched, or occurrence-drifted entries in config/quality/runtime-nondeterminism.yml"
            allowlistFile.set(project.rootDir.resolve("config/quality/runtime-nondeterminism.yml"))
            sourceFiles.from(nonDetSourceFiles)
            scanSpec.set(
                com.fasterxml.jackson.databind
                    .ObjectMapper()
                    .registerModule(
                        com.fasterxml.jackson.module.kotlin.KotlinModule
                            .Builder()
                            .build(),
                    ).writeValueAsString(nonDetScanSpec),
            )
            rootDir.set(project.rootDir.absolutePath)
            reportFile.set(project.layout.buildDirectory.file("reports/maintainability/runtime-nondeterminism-verification.json"))
        }

        project.tasks.register<VerifyCancellationSafetyTask>("verifyCancellationSafety") {
            group = "maintainability"
            description =
                "Scans all production source for broad catches in suspend-capable code and rejects " +
                "newly introduced critical/high findings and risk worsenings. Accepts " +
                "-PtramaiCancellationBaseSha for PR base SHA comparison."
            rootDir.set(project.rootDir)
            baseSha.set(project.providers.gradleProperty("tramaiCancellationBaseSha"))
            // Candidate population must match the historical verifier:
            // ordinary non-example Gradle subprojects only. Recursively
            // matching rootDir's **/src/main/** would also capture
            // includeBuild("build-logic") sources (not a settings include, so
            // absent from the base-side population), breaking candidate/base
            // parity. Build the collection from project.allprojects instead.
            // Exclude task-output dirs (build/, api/) or Gradle 9 flags the
            // input as overlapping a task output.
            scanInputs.from(
                project.allprojects
                    .filter { it != project }
                    .filterNot { it.path.startsWith(":examples:") }
                    .map { subproject ->
                        val srcMain = subproject.layout.projectDirectory.dir("src/main")
                        project.fileTree(srcMain) {
                            include("**/*.kt", "**/*.java")
                            exclude("**/build/**", "**/api/**")
                        }
                    },
            )
        }

        project.tasks.register("verifyCriticalCoverage") {
            group = "maintainability"
            description =
                "Base-authoritative coverage ratchet: judges current JaCoCo measurement and the " +
                "candidate policy against the PR base / master authority. Accepts " +
                "-PtramaiCoverageBaseSha for PR base SHA comparison (mirrors cancellation safety)."
            dependsOn("generateCoverageBaseline")
            doLast {
                val baseSha =
                    CoverageAuthorityLoader.resolveBaseSha(
                        project.rootDir,
                        project.findProperty("tramaiCoverageBaseSha")?.toString(),
                    )
                val authority = CoverageAuthorityLoader.load(project.rootDir, baseSha)
                val candidateBaseline = readCandidateCoverageBaseline(project)
                val current =
                    ReportNormalizer.readJson(
                        File(reportDir, "coverage-summary.json"),
                        CoverageData::class.java,
                    )
                val diagnostics =
                    CoveragePolicyDeltaVerifier()
                        .verify(
                            authority = authority,
                            candidateConfiguration = testQualityConfiguration,
                            candidateBaseline = candidateBaseline,
                            current = current,
                        )
                verifyTestQualityDiagnostics(
                    project,
                    "Critical coverage (base $baseSha)",
                    diagnostics,
                )
            }
        }

        // ── Epic 10.3c3: base-authoritative mutation ratchet ──
        // Fail-closed exact-set gate over the COMMITTED candidate population
        // (config/quality/mutation-baseline.json), classifications
        // (mutation-classifications.yml) and mutation target configuration
        // (test-quality.yml) vs the PR base / master authority. Deliberately
        // runs NO PITest campaign: it compares exact identities and canonical
        // KILLED|NON_KILLED outcomes in memory, so it joins verifyPr without
        // adding a measurement run. Recorded evolution performs a fresh exact
        // measurement before it can authorize any removal. Accepts
        // -PtramaiMutationBaseSha for PR base SHA comparison (mirrors cancellation safety and coverage).
        project.tasks.register("verifyMutationRatchet") {
            group = "maintainability"
            description =
                "Base-authoritative mutation ratchet: judges candidate population and classifications, " +
                "and target configuration against the PR base / master authority. Accepts " +
                "-PtramaiMutationBaseSha for PR base SHA comparison and -P${MutationPopulationEvolution.PROPERTY} " +
                "for population evolution authority. Runs no PITest campaign in the default FORBID " +
                "mode; recorded evolution runs a fresh canonical campaign first."
            doLast {
                val baseSha =
                    MutationRatchetAuthorityLoader.resolveBaseSha(
                        project.rootDir,
                        project.findProperty("tramaiMutationBaseSha")?.toString(),
                    )
                val authority = MutationRatchetAuthorityLoader.load(project.rootDir, baseSha)
                val candidatePopulationFile = File(project.rootDir, "config/quality/mutation-baseline.json")
                if (!candidatePopulationFile.isFile) {
                    throw GradleException(
                        "Candidate mutation population not found: ${candidatePopulationFile.absolutePath} — " +
                            "the committed mutation-baseline.json is the ratchet proposal; removing it is not " +
                            "a valid population evolution.",
                    )
                }
                val candidatePopulation =
                    try {
                        ReportNormalizer.readJson(candidatePopulationFile, MutationPopulationBaseline::class.java)
                    } catch (e: Exception) {
                        throw GradleException("Failed to read candidate mutation population: ${e.message}", e)
                    }
                val candidateClassifications = MutationClassificationLoader.load(project.rootDir)
                // The property is invocation authority; YAML records are the per-identity audit trail.
                val evolution =
                    MutationPopulationEvolution.fromProperty(
                        project.findProperty(MutationPopulationEvolution.PROPERTY)?.toString(),
                    )
                val evolutionRecords = MutationEvolutionLoader.load(project.rootDir)
                val exactMeasurement =
                    if (evolution == MutationPopulationEvolution.RECORDED_EVOLUTION) {
                        val fresh =
                            runMutationMeasurement(
                                MutationMeasurementRequest(
                                    project,
                                    generator,
                                    testQualityConfiguration,
                                    reportDir,
                                    measurementName = "mutation-evolution",
                                    persistCommittedBaseline = false,
                                ),
                            )
                        MutationPopulationEvolutionProof.exactComparison(fresh, candidatePopulation)
                    } else {
                        MutationPopulationExactComparison(null, emptyList())
                    }
                val candidate =
                    MutationRatchetCandidate(
                        population = candidatePopulation,
                        classifications = candidateClassifications,
                        targetFamilies = testQualityConfiguration.mutation.targetFamilies,
                        enrollments = MutationClassificationEnrollmentLoader.load(project.rootDir),
                        // The transition's own proposal must be loaded from the repository, not
                        // defaulted away: without it M35 cannot bind a minted authorization to its
                        // base, and M36-M38 cannot see retention or rewriting of a pending row.
                        admissions = MutationPopulationAdmissionLoader.load(project.rootDir),
                        // The transition's own certificate ledger, loaded the same way: M45 binds a
                        // newly minted certificate to this base, M46 rejects a rewritten retained one,
                        // and M47 must be able to see a base certificate disappear.
                        certificates = MutationAuthorityDigestCertificateLoader.load(project.rootDir),
                        // The promotion declaration is loaded from the transition's OWN tree by design:
                        // it is candidate-side, because it must name the base SHA it promotes onto and
                        // the base branch cannot name the commit that will contain it. Absent means "no
                        // promotion", which is the fail-closed state - M35/M45 then bind every
                        // appearing row to the transition base exactly as before.
                        promotion = MutationPopulationPromotionLoader.load(project.rootDir),
                    )
                val diagnostics =
                    MutationRatchetVerifier().verify(
                        authority,
                        candidate,
                        executable = MutationPopulationAggregator.canonicalSemantics(),
                        evolution = evolution,
                        evolutionEvidence =
                            MutationEvolutionEvidence(evolutionRecords, exactMeasurement.proof),
                    )
                verifyTestQualityDiagnostics(
                    project,
                    "Mutation ratchet (base $baseSha)",
                    exactMeasurement.diagnostics + diagnostics,
                )
            }
        }

        project.tasks.register("verifyReleaseMutation") {
            group = "maintainability"
            description =
                "Runs a fresh bounded PIT measurement and verifies it against the committed mutation authority."
            notCompatibleWithConfigurationCache("Release mutation verification runs a nested PIT build.")
            doLast {
                val current =
                    runMutationMeasurement(
                        MutationMeasurementRequest(
                            project,
                            generator,
                            testQualityConfiguration,
                            reportDir,
                            measurementName = "release-mutation",
                            persistCommittedBaseline = false,
                        ),
                    )
                val committedFile = File(project.rootDir, "config/quality/mutation-baseline.json")
                if (!committedFile.isFile) {
                    throw GradleException("Release mutation authority missing: ${committedFile.absolutePath}.")
                }
                val committed =
                    try {
                        ReportNormalizer.readJson(committedFile, MutationPopulationBaseline::class.java)
                    } catch (e: Exception) {
                        throw GradleException("Failed to read release mutation authority: ${e.message}", e)
                    }
                val classifications = MutationClassificationLoader.load(project.rootDir)
                // The release check compares a fresh measurement against the committed authority in the
                // same tree, so the enrollment ledger is identical on both sides: an enrollment can never
                // authorize a classification in the transition that introduces it (M23 still applies).
                val enrollments = MutationClassificationEnrollmentLoader.load(project.rootDir)
                // Release verification reasons over the committed authority surface on both sides,
                // exactly like the enrollment ledger above, so the candidate side supplies the same
                // loaded ledger instead of a default.
                val admissions = MutationPopulationAdmissionLoader.load(project.rootDir)
                val diagnostics =
                    MutationRatchetVerifier().verify(
                        base =
                            MutationRatchetAuthority(
                                baseSha = "committed mutation authority",
                                population = committed,
                                classifications = classifications,
                                targetFamilies = testQualityConfiguration.mutation.targetFamilies,
                                enrollments = enrollments,
                                admissions = admissions,
                            ),
                        candidate =
                            MutationRatchetCandidate(
                                population = current,
                                classifications = classifications,
                                targetFamilies = testQualityConfiguration.mutation.targetFamilies,
                                enrollments = enrollments,
                                admissions = admissions,
                            ),
                        executable = MutationPopulationAggregator.canonicalSemantics(),
                    )
                verifyTestQualityDiagnostics(
                    project,
                    "Release mutation",
                    applyReleaseAcceptance(project, diagnostics, current),
                )
            }
        }

        project.tasks.register("verifyCriticalMutationBaseline") {
            group = "maintainability"
            description = "Compares current critical mutation results with the committed baseline"
            dependsOn("generateCriticalMutationBaseline")
            doLast {
                val committed = readCommittedBaseline(project)
                val current =
                    ReportNormalizer.readJson(
                        File(reportDir, "mutation-summary.json"),
                        MutationData::class.java,
                    )
                verifyTestQualityDiagnostics(
                    project,
                    "Critical mutation",
                    MutationBaselineVerifier(testQualityConfiguration, project.rootDir)
                        .verify(committed.testQuality.mutation, current),
                )
            }
        }

        project.tasks.register("verifyTestPerformanceBaseline") {
            group = "maintainability"
            description = "Compares current median test timing with the committed baseline"
            dependsOn("generateTestPerformanceBaseline")
            doLast {
                val committed = readCommittedBaseline(project)
                val current =
                    ReportNormalizer.readJson(
                        File(reportDir, "test-performance/median.json"),
                        TestPerformanceData::class.java,
                    )
                verifyTestQualityDiagnostics(
                    project,
                    "Test performance",
                    TestPerformanceVerifier(testQualityConfiguration)
                        .verify(committed.testQuality.testPerformance, current),
                )
            }
        }

        // ---- Canonical Baseline Generation ----
        // Only for tagged releases. Runs from a detached v0.5.0 worktree.
        // Set maintainability.sourceRoot to the worktree path, or run from the
        // worktree itself.

        project.tasks.register("generateCanonicalMaintainabilityBaseline") {
            group = "maintainability"
            description =
                "Generates the canonical baseline from v0.5.0. Set -Pmaintainability.sourceRoot=<worktree> to scan a detached checkout."

            doLast {
                // Verify the analyzer (PR) checkout is clean before generation
                val analyzerStatus =
                    ProcessBuilder(listOf("git", "status", "--porcelain"))
                        .directory(project.rootDir)
                        .redirectErrorStream(true)
                        .start()
                val analyzerOutput = analyzerStatus.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val analyzerExitCode = analyzerStatus.waitFor()
                project.logger.lifecycle("DEBUG analyzer checkout: exit=$analyzerExitCode output='${analyzerOutput.trim()}'")
                if (analyzerExitCode != 0 || analyzerOutput.isNotBlank()) {
                    throw GradleException(
                        "Analyzer checkout must be clean before canonical generation.\n" +
                            "Commit or stash changes in ${project.rootDir} first.",
                    )
                }

                val sourceRootProp = project.findProperty("maintainability.sourceRoot")?.toString()
                val canonicalGenerator =
                    if (sourceRootProp != null) {
                        val sourceRoot = project.rootDir.resolve(sourceRootProp).normalize()
                        if (!sourceRoot.isDirectory) {
                            throw GradleException(
                                "maintainability.sourceRoot='$sourceRootProp' resolved to " +
                                    "'${sourceRoot.absolutePath}' but is not a directory",
                            )
                        }
                        BaselineGenerator.fromDirectory(sourceRoot, analyzerRoot = project.rootDir)
                    } else {
                        BaselineGenerator.fromProject(project)
                    }

                // When probing a detached worktree, use CanonicalGradleProbe for API/dependency
                // measurements. The generator handles structural/scanner data from directory mode.
                val sourceRootFile = if (sourceRootProp != null) project.rootDir.resolve(sourceRootProp).normalize() else null
                val outputDirProp = project.findProperty("maintainability.outputDir")?.toString()
                val probeOutputDir =
                    if (outputDirProp != null) {
                        project.rootDir.resolve(outputDirProp).also { it.mkdirs() }
                    } else {
                        null
                    }
                val canonicalProbe =
                    sourceRootFile?.let {
                        CanonicalGradleProbe(
                            sourceRoot = it,
                            outputDir = probeOutputDir,
                            analyzerRoot = project.rootDir,
                        )
                    }
                val apiOverride: ApiBaseline? =
                    if (sourceRootFile != null) {
                        val result = canonicalProbe!!.probeApiBaseline()
                        project.logger.lifecycle("Canonical API probe: ${result.records.size} records")
                        val stabilities = result.records.groupBy { it.stability }.mapValues { it.value.size }
                        project.logger.lifecycle("  Stability breakdown: $stabilities")
                        if (result.records.none { it.applicable && it.sha256.isNotBlank() }) {
                            throw GradleException(
                                "Canonical API probe produced no valid API hashes. " +
                                    "At least one applicable module must have a captured API dump.",
                            )
                        }
                        ApiBaseline(
                            modules = result.records,
                            aggregateHash =
                                java.security.MessageDigest
                                    .getInstance("SHA-256")
                                    .digest(ReportNormalizer.toJson(result.records).toByteArray(Charsets.UTF_8))
                                    .joinToString("") { "%02x".format(it) },
                        )
                    } else {
                        null
                    }

                val dependencyOverride: List<ResolvedDependency>? =
                    if (sourceRootFile != null) {
                        val result = canonicalProbe!!.probeDependencyBaseline()
                        project.logger.lifecycle("Canonical dependency probe: ${result.records.size} records")
                        if (result.records.isEmpty()) {
                            throw GradleException(
                                "Canonical dependency probe produced no dependency records. " +
                                    "Non-empty dependency baseline is required.",
                            )
                        }
                        result.records
                    } else {
                        null
                    }

                val testQualityOverride =
                    canonicalProbe?.probeTestQualityBaseline(
                        testQualityConfiguration,
                    )
                if (testQualityOverride != null) {
                    project.logger.lifecycle(
                        "Canonical test-quality probe: " +
                            "${testQualityOverride.coverage.criticalModules.size} coverage modules, " +
                            "${testQualityOverride.mutation.totalMutants} mutants, " +
                            "${testQualityOverride.testPerformance.totalTestCount} tests",
                    )
                }

                val baseline =
                    canonicalGenerator.generateCompleteBaseline(
                        apiOverride = apiOverride,
                        dependencyOverride = dependencyOverride,
                        coverageOverride = testQualityOverride?.coverage,
                        mutationOverride = testQualityOverride?.mutation,
                        testPerformanceOverride = testQualityOverride?.testPerformance,
                    )
                val identity = baseline.baselineIdentity

                // Provenance gates
                if (identity.measuredCommitSha != identity.baselineCommitSha) {
                    throw GradleException(
                        "Canonical baseline must be generated at ${identity.releaseTag}. " +
                            "HEAD=${identity.measuredCommitSha.take(8)}, " +
                            "tag=${identity.baselineCommitSha.take(8)}. " +
                            "Use -Pmaintainability.sourceRoot=<v0.5.0-worktree-path>",
                    )
                }

                if (!identity.workingTreeClean) {
                    throw GradleException(
                        "Canonical baseline must be generated from a clean worktree. " +
                            "Commit or stash changes first.",
                    )
                }

                if (identity.measuredSourceTreeHash.isBlank()) {
                    throw GradleException(
                        "Canonical baseline has an empty measuredSourceTreeHash. " +
                            "Ensure the worktree is clean and git is available.",
                    )
                }

                if (identity.measuredGitTreeSha.isBlank()) {
                    throw GradleException(
                        "Canonical baseline has an empty measuredGitTreeSha. " +
                            "Ensure git is available in the source root.",
                    )
                }

                // Write directly to PR branch (not the worktree)
                val prBaselineFile = File(project.rootDir, "config/quality/0.6.0-baseline.json")
                ReportNormalizer.writeJson(baseline, prBaselineFile)
                println("  Wrote canonical baseline to ${prBaselineFile.absolutePath}")
                println(
                    "Canonical maintainability baseline generated for " +
                        "${identity.releaseTag} at ${identity.measuredCommitSha.take(8)}",
                )
                println("  Git tree SHA: ${identity.measuredGitTreeSha.take(8)}")
                println("  Source tree hash: ${identity.measuredSourceTreeHash.take(16)}...")
            }
        }

        project.tasks.register("verifyFullMaintainabilityBaseline") {
            group = "maintainability"
            description = "Full verification including API, dependency, coverage, mutation, and timing"
            dependsOn(
                "verifyMaintainabilityBaseline",
                "verifyCriticalCoverage",
                "verifyCriticalMutationBaseline",
                "verifyTestPerformanceBaseline",
                "verifyRuntimeNondeterminism",
            )
            doLast {
                println("Full maintainability baseline verification complete.")
            }
        }

        // ---- Change Policy Verification ----

        project.tasks.register("verifyChangePolicy", ChangePolicyVerifierTask::class.java) {
            group = "maintainability"
            description = "Enforces change-policy rules: forbidden path combinations and deviation evidence"
            rootDir.set(project.rootDir)

            // Override base ref for CI: ./gradlew verifyChangePolicy -PchangePolicyBase=${{ github.event.pull_request.base.sha }}
            val ciBase = project.findProperty("changePolicyBase")?.toString()
            if (ciBase != null) {
                baseRef.set(ciBase)
                deviationBaseRef.set(ciBase)
            } else {
                baseRef.set("origin/master")
                deviationBaseRef.set("origin/master")
            }

            // Override change class: ./gradlew verifyChangePolicy -PchangeClass=baseline-migration
            val declaredClass = project.findProperty("changeClass")?.toString()
            if (declaredClass != null) {
                changeClass.set(declaredClass)
            }
        }

        // ---- Authoritative module manifest ----
        // Typed (Epic 9.2d-a3c1). projectPaths/bomPaths are configuration-side
        // snapshots; publishedPaths is wired from the release task's typed model
        // via withPlugin (the maintainability plugin applies BEFORE
        // tramai.release-verification in the root build script, so the provider
        // is connected lazily — never read the root extra here).
        val verifyModuleManifest =
            project.tasks.register<VerifyModuleManifestTask>("verifyModuleManifest") {
                group = "verification"
                description = "Verifies manifest/settings equality and publishing/BOM membership against independent Gradle model signals"
                moduleCatalogFile.set(project.layout.projectDirectory.file("config/quality/module-catalog.yml"))
                projectPaths.set(ModuleTopologySnapshot.projectPaths(project))
                // Fail-closed default: without the release plugin the historical
                // implementation supplied an EMPTY publication set and produced the
                // typed MODULE_CATALOG_PUBLISHING_DRIFT diagnostic. Preserve that —
                // never die on an unset property. The withPlugin wiring below
                // overrides the convention with the release task's typed model.
                publishedPaths.convention(emptyList())
                // BOM signal read LAZILY through a provider: the java-platform model
                // is incomplete at plugin apply time (Epic 9.2d-a1 rule). Never eager,
                // never a Configuration as a task property — converted to List<String>.
                bomPaths.set(project.provider { ModuleTopologySnapshot.bomPaths(project) })
            }
        project.pluginManager.withPlugin("tramai.release-verification") {
            verifyModuleManifest.configure {
                val releaseTask =
                    project.tasks.named(
                        "verifyPublicationMetadata",
                        VerifyPublicationMetadataTask::class.java,
                    )
                // Module names -> Gradle paths (":name"), sorted, from the release
                // task's typed model — NOT the tramai.publishableModulePaths extra.
                publishedPaths.set(
                    releaseTask
                        .flatMap { it.publishableModules }
                        .map { names -> names.map { ":$it" }.sorted() },
                )
            }
        }

        project.tasks.register("generateModuleMatrix") {
            group = "documentation"
            description = "Generates the deterministic TramAI module matrix from the manifest"
            doLast {
                val target = File(project.rootDir, "docs/reference/module-matrix.md")
                target.parentFile.mkdirs()
                target.writeText(ModuleManifest.matrix(project.rootDir))
            }
        }

        project.tasks.register<ModuleMatrixDriftVerifierTask>("verifyModuleMatrixDrift") {
            group = "verification"
            description = "Fails when docs/reference/module-matrix.md differs from the manifest"
            this.rootDir.set(project.rootDir)
            moduleMatrixFile.set(project.layout.projectDirectory.file("docs/reference/module-matrix.md"))
            moduleCatalogFile.from(project.layout.projectDirectory.file("config/quality/module-catalog.yml"))
        }

        val enrollmentTest =
            project.tasks.register("architectureContractEnrollmentTest", Test::class.java) {
                group = "verification"
                description = "Runs provider and store enrollment architecture contracts"
                val testingProject = project.project(":tramai-testing")
                val testSourceSet =
                    testingProject.extensions
                        .getByType(JavaPluginExtension::class.java)
                        .sourceSets
                        .getByName("test")
                dependsOn(testingProject.tasks.named("testClasses"))
                testClassesDirs = testSourceSet.output.classesDirs
                classpath = testSourceSet.runtimeClasspath
                // The enrollment contracts read provider sources off disk, and the classpath
                // does NOT model that: without these inputs, editing a scanned source left this
                // task UP-TO-DATE, and the aggregating gate re-reported its previous verdict
                // (a stale red after a real fix). Declare exactly what the scan reads, so a
                // source change invalidates the task normally and --rerun-tasks is unnecessary.
                inputs
                    .files(
                        project.fileTree(project.rootDir).apply {
                            include("tramai-*/src/main/kotlin/**/*.kt")
                            include("tramai-*/src/test/kotlin/**/*.kt")
                            include("settings.gradle.kts")
                        },
                    ).withPropertyName("scannedEnrollmentSources")
                useJUnitPlatform()
                filter.includeTestsMatching("dev.tramai.testing.*EnrollmentArchitectureTest")
                ignoreFailures = true
                binaryResultsDirectory.set(
                    testingProject.layout.buildDirectory.dir("test-results/architectureContractEnrollmentTest/binary"),
                )
                reports.junitXml.outputLocation.set(
                    testingProject.layout.buildDirectory.dir("test-results/architectureContractEnrollmentTest"),
                )
                reports.html.outputLocation.set(
                    testingProject.layout.buildDirectory.dir("reports/tests/architectureContractEnrollmentTest"),
                )
            }

        project.tasks.register<VerifyArchitectureTask>("verify060Architecture") {
            group = "verification"
            description = "build(quality): add unified 0.6.0 architecture gate"
            dependsOn(*architectureProbeTasks.toTypedArray())
            dependsOn(enrollmentTest)
            // C1: regenerate every applicable BCV dump from current source so
            // Contract-1 runs on a clean workspace instead of silently skipping
            // missing build/api/*.api artifacts (fail-closed: absence → FAIL).
            val apiBuildTasks =
                project.allprojects
                    .filter { sub -> sub != project && sub.tasks.findByName("apiBuild") != null }
                    .filter { sub -> ApiCompatibilityEvidenceReader.committedDumpPath(sub.projectDir, sub.name).isFile }
                    .map { "${it.path}:apiBuild" }
            dependsOn(*apiBuildTasks.toTypedArray())

            // ---- Declared inputs (execution authority — a3 discipline) ----
            val committedBaseline = project.layout.projectDirectory.file("config/quality/0.6.0-baseline.json")
            if (committedBaseline.asFile.isFile) {
                committedBaselineFile.set(committedBaseline)
            } else {
                committedBaselineFile.unset()
            }
            deviationsFile.set(project.layout.projectDirectory.file("config/quality/maintainability-deviations.yml"))
            moduleCatalogFile.set(project.layout.projectDirectory.file("config/quality/module-catalog.yml"))
            moduleBoundariesFile.set(project.layout.projectDirectory.file("config/quality/module-boundaries.yml"))
            settingsFile.set(project.layout.projectDirectory.file("settings.gradle.kts"))
            // api-migrations.yml is optional (absent in minimal fixtures and
            // handled as empty by parseMigrations); set-but-missing would trip
            // Gradle 9's eager @InputFile validation before the action runs.
            val migrationsFile = project.layout.projectDirectory.file("config/quality/api-migrations.yml")
            if (migrationsFile.asFile.isFile) {
                apiMigrationsFile.set(migrationsFile)
            } else {
                apiMigrationsFile.unset()
            }
            baseRef.set(project.findProperty("changePolicyBase")?.toString() ?: "origin/master")
            projectVersion.set(project.providers.gradleProperty("tramaiVersion").orElse("0.5.0"))
            // Architecture gate owns its own report dir (the maintainability
            // report dir belongs to verifyMaintainabilityBaselineTask).
            this.reportDir.set(project.layout.buildDirectory.dir("reports/tramai/architecture"))
            architectureReportFile.set(
                project.layout.buildDirectory.file("reports/tramai/architecture/architecture-report.json"),
            )
            // Fail-soft probe outputs — typed task outputs, never a path walk.
            dependencyProbeFiles.from(
                architectureProbeProviders.map { probe -> probe.flatMap { it.outputFile } },
            )
            // Fail-soft consumer compile markers — typed task outputs (fixture
            // projects; registered in registerConsumerCompatibilityTask).
            consumerMarkers.from(consumerMarkerProviders.map { it.flatMap { task -> task.markerFile } })
            // Measured tree: module sources/build files, settings, version
            // properties, root build script + version catalog, committed api
            // dumps, release notes (same universe as verifyMaintainabilityBaseline).
            val measuredDirs =
                project.allprojects
                    .filter { it != project && it.buildFile.exists() }
                    .flatMap { sub ->
                        listOf(
                            File(sub.projectDir, "src/main/kotlin"),
                            File(sub.projectDir, "src/main/java"),
                            File(sub.projectDir, "src/test/kotlin"),
                            File(sub.projectDir, "src/testFixtures/kotlin"),
                            sub.buildFile,
                        )
                    }
            sourceTree.from(project.files(measuredDirs))
            sourceTree.from(
                project.files(
                    project.rootDir.resolve("settings.gradle.kts"),
                    project.rootDir.resolve("gradle.properties"),
                    project.rootDir.resolve("build.gradle.kts"),
                    project.rootDir.resolve("gradle/libs.versions.toml"),
                ),
            )
            sourceTree.from(
                project.rootDir.resolve(
                    "docs/releases/0.6.0-maintainability-baseline.md",
                ),
            )
            sourceTree.from(
                project.files(
                    project.allprojects
                        .filter { it != project && it.buildFile.exists() }
                        .map { sub ->
                            File(sub.projectDir, "api/${sub.name}.api")
                        },
                ),
            )
        }

        // ---- Consumer compile proofs (Epic 10.2): real sources, real classes ----
        // C3/C4: these are FAIL-SOFT producers. They never throw, so they can
        // never terminate the task graph before verify060Architecture's report
        // is written. Each task runs the real compiler (javac / K2JVMCompiler)
        // with ignoreExitValue=true and writes a marker file; the gate reads
        // the markers as typed api-architecture evidence (B2 fail-closed model).

        registerConsumerCompatibilityTask(
            "verifyJavaConsumerCompatibility",
            ":examples:java-consumer-smoke",
            "java",
            "java",
        )
        registerConsumerCompatibilityTask(
            "verifyKotlinConsumerCompatibility",
            ":examples:kotlin-consumer-smoke",
            "kotlin",
            "org.jetbrains.kotlin.jvm",
        )
        project.tasks.named("verify060Architecture") {
            // Depend on the collected producer providers, not hard-coded task
            // paths: in minimal fixtures (TestKit) only the producers whose
            // language plugin actually applied exist, and a missing path would
            // abort task-graph resolution before the gate's report is written.
            dependsOn(consumerMarkerProviders)
        }

        // Module documentation contract gate (Epic 11.2b3) — wired into the 0.6.0
        // architecture gate (verifyPr wiring follows its registration below).
        // Registered by a separate plugin that minimal TestKit fixtures do not
        // apply; guard so a missing task cannot abort task-graph resolution
        // before the gate's fail-closed report is written.
        if (project.tasks.findByName("verifyModuleDocContract") != null) {
            project.tasks.named("verify060Architecture") {
                dependsOn("verifyModuleDocContract")
            }
        }

        // ---- PR Verification (primary local check gate) ----

        val verifyPr =
            project.tasks.register("verifyPr") {
                group = "verification"
                description =
                    "Primary local verification gate. Runs subproject tests, build-logic tests, " +
                    "maintainability baseline, and change policy. Not a full CI replica — " +
                    "see .github/AGENTS.md for additional step commands."

                dependsOn("verifyMaintainabilityBaseline")
                dependsOn("verifyChangePolicy")
                dependsOn("verifyModuleManifest")
                dependsOn("verifyModuleMatrixDrift")
                dependsOn("verifyCriticalCoverage")
                // 10.3c3: static base-authoritative mutation ratchet. Runs no
                // PITest campaign (the exact-set comparison is pure in-memory).
                dependsOn("verifyMutationRatchet")
                // Module documentation contract gate is registered by a
                // separate plugin (TramaiDocsGuardsPlugin). It is a REQUIRED
                // authority: if it disappears, verifyPr must fail closed, never
                // silently pass without it (10.3b review P1).
                dependsOn("verifyModuleDocContract")

                // Include build-logic tests (included build — must use includedBuild API).
                // Fail-closed: if the build-logic authority is missing, verifyPr must
                // FAIL, never warn-and-pass (10.3b review P1).
                val buildLogicTestTask =
                    project.gradle.includedBuilds
                        .firstOrNull { it.name == "build-logic" }
                        ?.task(":test")
                        ?: throw GradleException(
                            "verifyPr: included build 'build-logic' not found — " +
                                "build-logic tests are a required verification authority",
                        )
                dependsOn(buildLogicTestTask)

                doLast {
                    logger.lifecycle("verifyPr completed — see individual task results above.")
                }
            }

        // ---- JUnit test-signature integrity (silently-skipped tests guard) ----
        // JUnit Jupiter discards @Test methods whose JVM return type is not void.
        // Kotlin expression-bodied tests ending in a chainable assertion compile
        // to non-void methods and are silently never discovered. This task scans
        // every test source and fails on non-Unit expression-bodied @Test fns.
        project.tasks.register<JUnitTestSignatureVerifierTask>("verifyJUnitTestSignatures") {
            group = "verification"
            description = "Fails if any @Test function uses an expression body whose inferred " +
                "return type is not provably Unit (JUnit silently skips non-void @Test methods)."
            this.scanRoot.set(project.rootDir)
            // Inputs are subproject-rooted fileTrees for src/test and src/testFixtures.
            // Narrowing roots avoids root FileTree aliasing in Gradle 9 and prevents
            // eager configuration-time evaluation that breaks CC reuse.
            project.allprojects
                .filter { it != project && it.buildFile.exists() }
                .forEach { sub ->
                    listOf("src/test", "src/testFixtures").forEach { rel ->
                        val dir = File(sub.projectDir, rel)
                        testSources.from(
                            project.fileTree(dir) {
                                include("**/*.kt")
                            },
                        )
                    }
                }
        }
        verifyPr.configure {
            dependsOn("verifyJUnitTestSignatures")
        }

        // Wire subproject test tasks lazily — use withPlugin so they register
        // after subproject build scripts evaluate, not as an eager snapshot.
        project.subprojects.forEach { subproject ->
            subproject.pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
                verifyPr.configure {
                    dependsOn(subproject.tasks.named("test"))
                }
            }
            subproject.pluginManager.withPlugin("java") {
                verifyPr.configure {
                    dependsOn(subproject.tasks.named("test"))
                }
            }
        }
    }

    private fun readCommittedBaseline(project: Project): BaselineDocument {
        val file = File(project.rootDir, "config/quality/0.6.0-baseline.json")
        if (!file.isFile) throw GradleException("Committed baseline not found: ${file.absolutePath}")
        return try {
            ReportNormalizer.readJson(file, BaselineDocument::class.java)
        } catch (e: Exception) {
            throw GradleException("Failed to read committed baseline: ${e.message}", e)
        }
    }

    private fun readCandidateCoverageBaseline(project: Project): CoverageData {
        // The candidate's own committed coverage baseline (10.3a artifact).
        // This is the PROPOSAL being judged — never the authority for its own
        // regression (10.3b-E compares it module-by-module against the base).
        val file = File(project.rootDir, "config/quality/coverage-baseline.json")
        if (!file.isFile) {
            throw GradleException(
                "Candidate coverage baseline not found: ${file.absolutePath} — " +
                    "generateCoverageBaseline must be run and the result committed.",
            )
        }
        return try {
            ReportNormalizer.readJson(file, CoverageData::class.java)
        } catch (e: Exception) {
            throw GradleException("Failed to read candidate coverage baseline: ${e.message}", e)
        }
    }

    /**
     * Runs the canonical bounded PIT campaign and parses its exact population.
     * Release verification reuses this authority but never writes the committed
     * population; only the enrollment task may persist that file.
     */
    private fun runMutationMeasurement(request: MutationMeasurementRequest): MutationPopulationBaseline {
        val measurement = executeMutationMeasurement(request)
        val mutation = request.generator.generateMutationBaseline(request.configuration, measurement.mutationRoot)
        ReportNormalizer.writeJson(
            mutation,
            File(request.reportDir, "${request.measurementName}-summary.json"),
        )
        val population = aggregateMutationPopulation(request, measurement)
        if (request.persistCommittedBaseline) persistMutationBaseline(request, population)
        printMutationCostTable(request.project, population, measurement.familyTimings)
        println(
            "Critical mutation measurement: ${mutation.totalMutants} mutants, " +
                "${"%.2f".format(mutation.mutationScore)}% killed",
        )
        return population
    }

    private fun executeMutationMeasurement(request: MutationMeasurementRequest): MutationMeasurement {
        val measuredCommit = requireCleanProvenance(request.project)
        val mutationRoot = File(request.reportDir, request.measurementName)
        clearMutationRoot(mutationRoot)
        mutationRoot.mkdirs()
        val initScript = File(request.reportDir, "${request.measurementName}.init.gradle")
        initScript.writeText(mutationInitScript(request.configuration, mutationRoot), Charsets.UTF_8)
        val familyTimings = linkedMapOf<String, Long>()
        request.configuration.mutation.targetFamilies.keys.sorted().forEach { family ->
            val started = System.nanoTime()
            runNestedGradle(
                request.project,
                listOf(
                    "--rerun-tasks",
                    "--no-parallel",
                    "--init-script",
                    initScript.absolutePath,
                    "-PtramaiMutationFamily=$family",
                    "canonicalMutationProbe",
                ),
            )
            familyTimings[family] = (System.nanoTime() - started) / NANOS_PER_MILLI
        }
        val completedCommit = requireCleanProvenance(request.project)
        if (completedCommit != measuredCommit) {
            throw GradleException(
                "Mutation measurement repository identity changed during execution: started at " +
                    "$measuredCommit, completed at $completedCommit.",
            )
        }
        return MutationMeasurement(measuredCommit, mutationRoot, familyTimings)
    }

    private fun clearMutationRoot(mutationRoot: File) {
        if (mutationRoot.exists() && !mutationRoot.deleteRecursively()) {
            throw GradleException("Cannot clear stale mutation measurement directory: ${mutationRoot.absolutePath}")
        }
    }

    private fun aggregateMutationPopulation(
        request: MutationMeasurementRequest,
        measurement: MutationMeasurement,
    ): MutationPopulationBaseline {
        val reports =
            request.configuration.mutation.targetFamilies.flatMap { (family, target) ->
                target.modules.map { module ->
                    val moduleSlug = module.removePrefix(":").replace(":", "_")
                    val report = File(measurement.mutationRoot, "$family/$moduleSlug/mutations.xml")
                    MutationReportParser().parse(module, family, requireMutationXml(report, family, module))
                }
            }
        return MutationPopulationAggregator.aggregate(
            reports = reports,
            configuredFamilies = request.configuration.mutation.targetFamilies,
            measuredCommit = measurement.measuredCommit,
            semantics =
                MutationAnalyzerSemantics(
                    pluginVersion = "1.19.0",
                    engineVersion = "1.22.1",
                    mutators = mutatorSet,
                    timeoutConst = 4_000,
                    timeoutFactor = 1.25,
                ),
        )
    }

    private fun requireMutationXml(
        report: File,
        family: String,
        module: String,
    ): File {
        if (!report.isFile) {
            throw GradleException(
                "No PITest XML for configured target $family/$module; expected $report. " +
                    "Authoritative population requires mutations.xml (HTML is not an authority input).",
            )
        }
        return report
    }

    private fun persistMutationBaseline(
        request: MutationMeasurementRequest,
        population: MutationPopulationBaseline,
    ) {
        ReportNormalizer.writeJson(
            population,
            File(request.project.rootDir, "config/quality/mutation-baseline.json"),
        )
        MutationSurvivorInventory.write(
            population,
            File(request.reportDir, "mutation-survivors.json"),
        )
    }

    /**
     * TASK 08i — version-scoped release mutation-drift acceptance.
     *
     * When (and only when) a `mutation-release-acceptance.yml` ledger is present AND the
     * project version equals the ledger's declared version, the drift diagnostics whose
     * canonical identity is named in that ledger (M21 removal, M06/M34 new survivor) are
     * downgraded from FAILURE to a visible WARNING. Everything else is untouched:
     *
     *  - KILLED->NON_KILLED regressions (M01) and every analyzer/semantics/schema/family
     *    diagnostic remain FAILURE.
     *  - Any identity NOT named in the ledger remains FAILURE.
     *  - With no ledger, or a version mismatch, the diagnostics pass through unchanged and
     *    the gate fails closed exactly as before.
     *
     * The fresh canonical measurement has already run by this point; the ledger never
     * replaces or suppresses it. Diagnostics remain visible as warnings.
     */
    private fun applyReleaseAcceptance(
        project: Project,
        diagnostics: List<VerificationDiagnostic>,
        candidatePopulation: MutationPopulationBaseline,
    ): List<VerificationDiagnostic> {
        // Requirement: the acceptance is hard-scoped to a single release. The eligible version
        // is a compile-time constant, never read from the ledger, so editing the ledger's
        // `version` field can never enable acceptance for another release. The ledger is only
        // honoured when it declares exactly this version; any other declared version is rejected
        // (fail-closed) rather than trusted.
        val acceptance = eligibleReleaseAcceptance(project) ?: return diagnostics
        // The fresh canonical outcome per identity, so the nondeterministicSurvivor acceptance can
        // downgrade M05/M29 only when the measurement genuinely recorded the mutant as KILLED.
        val outcomeById = candidatePopulation.mutants.associateBy({ it.identity }, { it.outcome })
        val acceptedDiagnostics =
            diagnostics.map { diagnostic ->
                downgradeIfAccepted(diagnostic, acceptance, outcomeById[diagnostic.findingId])
            }
        logReleaseAcceptance(project, acceptance, acceptedDiagnostics, diagnostics)
        return acceptedDiagnostics
    }

    /**
     * The ledger to honour for this build, or null when the acceptance must not apply: the project
     * version is not the hard-scoped release, the ledger is absent, or the ledger declares a
     * different version (fail-closed). A misdeclared version is logged and ignored, never trusted.
     */
    private fun eligibleReleaseAcceptance(project: Project): MutationReleaseAcceptance? {
        if (projectVersion(project) != MutationReleaseAcceptance.RELEASE_VERSION) return null
        val acceptance = MutationReleaseAcceptanceLoader.loadOrNull(project.rootDir)
        val versionOk =
            acceptance?.version == MutationReleaseAcceptance.RELEASE_VERSION
        if (acceptance != null && !versionOk) {
            project.logger.warn(
                "verifyReleaseMutation: ignoring mutation-release-acceptance.yml — it declares " +
                    "version '${acceptance.version}' but this acceptance is hard-scoped to " +
                    "${MutationReleaseAcceptance.RELEASE_VERSION}. The ledger is not applied.",
            )
        }
        return acceptance.takeIf { versionOk }
    }

    private fun projectVersion(project: Project): String =
        project.providers
            .gradleProperty("tramaiVersion")
            .orElse("0.5.0")
            .get()

    private fun downgradeIfAccepted(
        diagnostic: VerificationDiagnostic,
        acceptance: MutationReleaseAcceptance,
        candidateOutcome: String?,
    ): VerificationDiagnostic {
        if (!acceptance.accepts(diagnostic, candidateOutcome)) return diagnostic
        val attribution =
            "Accepted by mutation-release-acceptance.yml " +
                "(authorizedBy=${acceptance.authorizedBy}, authorizedAt=${acceptance.authorizedAt})."
        return VerificationDiagnostic(
            code = diagnostic.code,
            severity = DiagnosticSeverity.WARNING,
            message = "RELEASE-ACCEPTED (${acceptance.version}): ${diagnostic.message} $attribution",
            modulePath = diagnostic.modulePath,
            findingId = diagnostic.findingId,
        )
    }

    private fun logReleaseAcceptance(
        project: Project,
        acceptance: MutationReleaseAcceptance,
        acceptedDiagnostics: List<VerificationDiagnostic>,
        original: List<VerificationDiagnostic>,
    ) {
        val acceptedCount =
            acceptedDiagnostics.zip(original).count { (after, before) ->
                after.severity != before.severity
            }
        if (acceptedCount > 0) {
            project.logger.lifecycle(
                "verifyReleaseMutation: accepted $acceptedCount pre-existing drift identity(ies) " +
                    "under the ${acceptance.version} release-acceptance ledger " +
                    "(authorizedBy=${acceptance.authorizedBy}). All other mutation gates remain enforced.",
            )
        }
    }

    private fun verifyTestQualityDiagnostics(
        project: Project,
        label: String,
        diagnostics: List<VerificationDiagnostic>,
    ) {
        diagnostics
            .filter { it.severity == DiagnosticSeverity.WARNING }
            .forEach { project.logger.warn("WARN: ${it.message}") }
        val failures = diagnostics.filter { it.severity == DiagnosticSeverity.FAILURE }
        failures.forEach { project.logger.error("FAIL: ${it.message}") }
        if (failures.isNotEmpty()) {
            throw GradleException(
                "$label baseline verification FAILED:\n" +
                    failures.joinToString("\n") { "  - ${it.message}" },
            )
        }
        println("$label baseline verification PASSED.")
    }

    private fun runNestedGradle(
        project: Project,
        arguments: List<String>,
    ) {
        val wrapper =
            File(
                project.rootDir,
                if (System.getProperty("os.name").startsWith("Windows")) "gradlew.bat" else "gradlew",
            )
        val command = mutableListOf<String>()
        if (!wrapper.canExecute() && !wrapper.name.endsWith(".bat")) command += "bash"
        command += wrapper.absolutePath
        command +=
            listOf(
                "--no-daemon",
                "--no-build-cache",
                "--no-configuration-cache",
                "--no-parallel",
                "--console=plain",
            )
        command += arguments
        val process =
            ProcessBuilder(command)
                .directory(project.rootDir)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw GradleException(
                "Nested Gradle execution failed with exit code $exitCode:\n$output",
            )
        }
        project.logger.lifecycle(output.trimEnd())
    }

    /**
     * P0 (10.3c1 review): authoritative baseline provenance must identify the
     * measured tree. Require a parseable HEAD SHA and a clean working tree —
     * the measurement implementation must be committed before PIT runs, so
     * measuredCommit means measured tree. Never default a missing commit.
     */
    private fun requireCleanProvenance(project: Project): String {
        val sha = requireHeadSha(project)
        val dirty =
            project.providers
                .exec { commandLine("git", "status", "--porcelain") }
                .standardOutput.asText
                .get()
                .isNotBlank()
        if (dirty) {
            throw GradleException(
                "Cannot generate authoritative mutation baseline: working tree is dirty at $sha. " +
                    "Commit the measurement implementation first so measuredCommit identifies the measured tree.",
            )
        }
        return sha
    }

    private fun requireHeadSha(project: Project): String {
        val sha =
            try {
                project.providers
                    .exec { commandLine("git", "rev-parse", "HEAD") }
                    .standardOutput.asText
                    .get()
                    .trim()
            } catch (e: Exception) {
                throw GradleException("Cannot generate authoritative mutation baseline: git rev-parse HEAD failed", e)
            }
        if (!Regex("[0-9a-f]{40}").matches(sha)) {
            throw GradleException("Cannot generate authoritative mutation baseline: unexpected HEAD SHA '$sha'")
        }
        return sha
    }

    private fun printMutationCostTable(
        project: Project,
        population: MutationPopulationBaseline,
        familyTimings: Map<String, Long>,
    ) {
        val header =
            "%-20s %8s %8s %9s %11s %12s %7s".format(
                "Family",
                "Mutants",
                "Killed",
                "Survived",
                "NoCoverage",
                "Timeout/Err",
                "Time(s)",
            )
        project.logger.lifecycle(header)
        project.logger.lifecycle("-".repeat(header.length))
        var totalMutants = 0
        var totalKilled = 0
        var totalSurvived = 0
        var totalNoCoverage = 0
        var totalErrors = 0
        var totalTimeMs = 0L
        for (family in population.byFamily.keys.sorted()) {
            val metrics = population.byFamily.getValue(family)
            val timeMs = familyTimings[family] ?: 0L
            totalMutants += metrics.totalMutants
            totalKilled += metrics.killedMutants
            totalSurvived += metrics.survivedMutants
            totalNoCoverage += metrics.noCoverageMutants
            totalErrors += metrics.timedOutMutants + metrics.errorMutants
            totalTimeMs += timeMs
            project.logger.lifecycle(
                "%-20s %8d %8d %9d %11d %12d %7.1f".format(
                    family,
                    metrics.totalMutants,
                    metrics.killedMutants,
                    metrics.survivedMutants,
                    metrics.noCoverageMutants,
                    metrics.timedOutMutants + metrics.errorMutants,
                    timeMs / MILLIS_PER_SECOND,
                ),
            )
        }
        project.logger.lifecycle("-".repeat(header.length))
        project.logger.lifecycle(
            "%-20s %8d %8d %9d %11d %12d %7.1f".format(
                "TOTAL",
                totalMutants,
                totalKilled,
                totalSurvived,
                totalNoCoverage,
                totalErrors,
                totalTimeMs / MILLIS_PER_SECOND,
            ),
        )
        project.logger.lifecycle(
            "Mutation score (informational): ${
                "%.2f".format(if (totalMutants == 0) 0.0 else PERCENT_FACTOR * totalKilled / totalMutants)
            }% killed",
        )
    }

    private fun copyTestReports(
        repositoryRoot: File,
        criticalModules: Set<String>,
        runRoot: File,
    ) {
        criticalModules.sorted().forEach { module ->
            val modulePath = module.removePrefix(":").replace(":", "/")
            val sourceDir = File(repositoryRoot, "$modulePath/build/test-results/test")
            val destinationDir = File(runRoot, modulePath)
            val reports =
                sourceDir
                    .listFiles { file ->
                        file.isFile && file.name.startsWith("TEST-") && file.extension == "xml"
                    }?.sortedBy { it.name }
                    .orEmpty()
            if (reports.isEmpty()) {
                throw GradleException(
                    "Missing expected test report for $module at ${sourceDir.absolutePath}",
                )
            }
            destinationDir.mkdirs()
            reports.forEach { it.copyTo(File(destinationDir, it.name), overwrite = true) }
        }
    }

    private fun mutationInitScript(
        configuration: TestQualityConfiguration,
        reportRoot: File,
    ): String = MutationProbeInitScript.render(configuration, reportRoot)

    /**
     * Registers a consumer-compatibility PRODUCER task (Epic 10.2, C3/C4).
     *
     * Unlike the original throwing verify task, this task NEVER throws: it
     * invokes the real compiler (javac via toolchain for java, K2JVMCompiler
     * via kotlinCompilerClasspath for kotlin) with ignoreExitValue=true, then
     * writes a marker file. The verify060Architecture gate depends on these
     * producers (they cannot abort the graph) and reads the markers as typed
     * api-architecture evidence — preserving the B2 fail-closed contract that
     * the report is always written before the terminal GradleException.
     *
     * Marker shape (build/reports/maintainability/consumer-<lang>.json):
     *   { "sources": N, "classes": M, "exitCode": E, "ok": bool }
     */
    private fun registerConsumerCompatibilityTask(
        taskName: String,
        modulePath: String,
        extension: String,
        languagePluginId: String,
    ) {
        rootProject.subprojects.forEach { fixture ->
            if (fixture.path != modulePath) return@forEach
            fixture.pluginManager.withPlugin(languagePluginId) {
                val markerFile = fixture.layout.buildDirectory.file("reports/maintainability/consumer-$extension.json")
                val classesDir = fixture.layout.buildDirectory.dir("reports/maintainability/consumer-$extension-classes")

                val task =
                    fixture.tasks.register<ConsumerSmokeCompileTask>(taskName) {
                        group = "verification"
                        description =
                            "Compiles the $extension consumer smoke fixture against the stable API"

                        dependsOn(":tramai-core:jar")

                        this.extension.set(extension)
                        this.workDir.set(project.rootDir)
                        val toolchains = fixture.extensions.getByType(JavaToolchainService::class.java)
                        if (extension == "java") {
                            this.javacExecutable.set(
                                toolchains
                                    .compilerFor { languageVersion.set(JavaLanguageVersion.of(21)) }
                                    .map { it.executablePath.toString() },
                            )
                        } else {
                            this.javaExecutable.set(
                                toolchains
                                    .launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
                                    .map { it.executablePath.toString() },
                            )
                        }
                        this.classesDir.set(classesDir)
                        this.markerFile.set(markerFile)
                        val sourceDir = if (extension == "kotlin") "kotlin" else "java"
                        val sourceExt = if (extension == "kotlin") "kt" else "java"
                        val sourceDirectory = fixture.layout.projectDirectory.dir("src/main/$sourceDir")
                        sources.from(
                            fixture.fileTree(sourceDirectory) {
                                include("**/*.$sourceExt")
                            },
                        )
                        compileClasspath.from(fixture.configurations.getByName("compileClasspath"))
                        if (extension == "kotlin") {
                            kotlinCompilerClasspath.from(fixture.configurations.getByName("kotlinCompilerClasspath"))
                        }
                    }
                consumerMarkerProviders.add(task)
            }
        }
    }

    companion object {
        /** 10.3c1-C8: unit conversions for per-family timing evidence. */
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val MILLIS_PER_SECOND = 1000.0
        private const val PERCENT_FACTOR = 100.0
    }
}
