import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.springframework.boot") version "3.4.5"
    id("io.spring.dependency-management") version "1.1.7"
    kotlin("jvm") version "2.3.0"
    kotlin("plugin.spring") version "2.3.0"
}

springBoot {
    mainClass.set("dev.tramai.examples.spring.SpringSovereignStarterApplicationKt")
}

group = "dev.tramai.examples"
version = "0.6.0"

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

repositories {
    mavenLocal()
    mavenCentral()
}

val kotlinxCoroutinesVersion = libs.versions.coroutines.get()

// Keep Boot dependency management aligned with the Kotlin libraries used by Tramai.
extra["kotlin-coroutines.version"] = kotlinxCoroutinesVersion
extra["kotlin-serialization.version"] = libs.versions.serialization.get()

dependencies {
    // Unified starter — sovereign is selected via tramai.profile
    implementation(project(":tramai-spring-boot-starter"))
    implementation(project(":tramai-spring"))

    // JDBC sovereign persistence
    implementation(project(":tramai-spring-boot-starter-sovereign-persistence-jdbc"))
    implementation(project(":tramai-spring-boot-starter-sovereign-ops"))

    // REST control plane (for sovereign-lab profile)
    implementation(project(":tramai-spring-boot-starter-sovereign-ops-rest"))

    // Dashboard 2.0 SPA (served at /dashboard/**)
    implementation(project(":tramai-dashboard"))

    // Operator security: the sovereign-lab profile enables the REST control plane, which 0.7.6e refuses to
    // publish without verified operator identity. The REST starter keeps Spring Security optional, so the
    // application supplies it - exactly what a consumer adding the control plane has to do.
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // OpenAI provider (for sovereign-lab local model endpoint)
    implementation(project(":tramai-openai"))

    // Auto-configure OpenAI-compatible providers from tramai.providers YAML
    implementation(project(":tramai-spring-boot-starter-local-provider-openai"))

    // Spring Boot
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$kotlinxCoroutinesVersion")

    // PostgreSQL driver (runtime only)
    runtimeOnly("org.postgresql:postgresql")

    // Test
    testImplementation(project(":tramai-orchestration"))
    testImplementation(project(":tramai-control-plane"))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-web")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$kotlinxCoroutinesVersion")
    testImplementation("io.zonky.test:embedded-postgres:2.0.7")
    testImplementation(testFixtures(project(":tramai-engine")))
    testImplementation(testFixtures(project(":tramai-testing")))
    testImplementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    testImplementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
}

tasks.test {
    useJUnitPlatform {
        excludeTags("e2e", "local-model", "local-benchmark")
    }
    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }
}

val e2eTest by tasks.registering(Test::class) {
    description = "Runs end-to-end tests (uses embedded PostgreSQL, no Docker required)."
    group = LifecycleBasePlugin.VERIFICATION_GROUP

    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath

    useJUnitPlatform {
        includeTags("e2e")
        excludeTags("local-model", "local-benchmark")
    }

    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }

    shouldRunAfter(tasks.test)
}

val localModelTest by tasks.registering(Test::class) {
    description = "Runs opt-in local model tests against a real OpenAI-compatible endpoint."
    group = LifecycleBasePlugin.VERIFICATION_GROUP

    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath

    useJUnitPlatform {
        includeTags("local-model")
        excludeTags("local-benchmark")
    }

    onlyIf {
        System.getenv("TRAMAI_ENABLE_LOCAL_MODEL_TEST") == "true"
    }

    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }

    shouldRunAfter(tasks.test)
}

val localModelBenchmark by tasks.registering(Test::class) {
    description = "Runs opt-in local model benchmark diagnostics against a real OpenAI-compatible endpoint."
    group = LifecycleBasePlugin.VERIFICATION_GROUP

    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath

    useJUnitPlatform {
        includeTags("local-benchmark")
    }

    onlyIf {
        System.getenv("TRAMAI_ENABLE_LOCAL_MODEL_BENCHMARK") == "true"
    }

    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }

    shouldRunAfter(tasks.test)
}

tasks.check {
    dependsOn(e2eTest)
}
