import com.github.gradle.node.npm.task.NpxTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    id("com.github.node-gradle.node") version "7.1.0"
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget("21"))
    }
}

node {
    version.set("22.12.0")
    npmVersion.set("10.9.2")
    download.set(true)
    nodeProjectDir.set(file("src/main/frontend"))
}

val buildDashboard by tasks.registering(NpxTask::class) {
    val tramaiDev = providers.gradleProperty("tramai.dev")
        .map(String::toBooleanStrictOrNull)
        .orElse(false)

    command.set("vite")
    args.set(listOf("build", "--emptyOutDir"))
    dependsOn("npmInstall")
    inputs.dir("src/main/frontend/src")
    inputs.file("src/main/frontend/index.html")
    inputs.file("src/main/frontend/vite.config.ts")
    inputs.file("src/main/frontend/tsconfig.json")
    inputs.file("src/main/frontend/package.json")
    inputs.file("src/main/frontend/package-lock.json")
    outputs.dir("src/main/frontend/dist")
    environment.set(mapOf("TRAMAI_DEV" to tramaiDev.get().toString()))
}

val dashboardTypecheck by tasks.registering(NpxTask::class) {
    command.set("vue-tsc")
    args.set(listOf("--noEmit", "-p", "tsconfig.json"))
    dependsOn("npmInstall")
    inputs.dir("src/main/frontend/src")
    inputs.file("src/main/frontend/tsconfig.json")
    inputs.file("src/main/frontend/tsconfig.node.json")
    inputs.file("src/main/frontend/package.json")
}

val dashboardFrontendTest by tasks.registering(NpxTask::class) {
    command.set("vitest")
    args.set(listOf("run"))
    dependsOn("npmInstall")
    inputs.dir("src/main/frontend/src")
    inputs.file("src/main/frontend/vitest.config.ts")
    inputs.file("src/main/frontend/package.json")
}

// Gradle tracks the scanner input tree at src/main, which also contains frontend outputs.
val installDashboardDependencies = tasks.named("npmInstall")
rootProject.tasks.named("verifyCancellationSafety") {
    mustRunAfter(installDashboardDependencies, buildDashboard)
}

tasks.named("check") {
    dependsOn(dashboardTypecheck, dashboardFrontendTest)
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(buildDashboard)
    from("src/main/frontend/dist") {
        into("META-INF/tramai-dashboard")
    }
}

dependencies {
    implementation(libs.spring.boot.starter.web)
    compileOnly(libs.spring.boot.autoconfigure)
    testImplementation(libs.spring.boot.starter.test)
    testRuntimeOnly(libs.kotlin.test.junit5)
}
