plugins {
    kotlin("jvm")
    application
}

application {
    mainClass.set("dev.tramai.examples.springaiboundary.SpringAiBoundaryMain")
}

group = "dev.tramai.examples"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// XR1-0001: Spring AI is the *external* runtime being governed. It is deliberately an example-module
// dependency only — the checkpoint excludes a production starter, and no shipped TramAI module may
// depend on Spring AI.
val springAiVersion = "1.0.9"
val kotlinxCoroutinesVersion = "1.10.2"
val junitJupiterVersion = "5.11.4"

// Keep the in-process external runtime on the same dependency families as Tramai.
val sharedJackson = libs.versions.jackson.get()
val sharedSpring = libs.versions.spring.context.get()
val sharedMicrometer = libs.versions.micrometer.get()

configurations.configureEach {
    resolutionStrategy.eachDependency {
        val version = when {
            requested.group == "com.fasterxml.jackson" || requested.group.startsWith("com.fasterxml.jackson.") -> sharedJackson
            requested.group == "org.springframework" -> sharedSpring
            requested.group == "io.micrometer" && requested.name in setOf("micrometer-commons", "micrometer-core", "micrometer-observation") -> sharedMicrometer
            requested.group == "com.fasterxml" && requested.name == "classmate" -> "1.5.1"
            requested.group == "org.slf4j" && requested.name == "slf4j-api" -> "2.0.17"
            else -> null
        }
        if (version != null) useVersion(version)
    }
}

dependencies {
    implementation(platform(project(":tramai-bom")))
    implementation(project(":tramai-engine"))
    implementation(project(":tramai-security"))

    implementation(platform("org.springframework.ai:spring-ai-bom:$springAiVersion"))
    // ToolCallback (the interception point) and the tool-calling dispatch live here.
    implementation("org.springframework.ai:spring-ai-model")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$kotlinxCoroutinesVersion")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:$junitJupiterVersion")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$kotlinxCoroutinesVersion")
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }
}
