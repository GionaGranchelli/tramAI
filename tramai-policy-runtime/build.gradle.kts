plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
    id("tramai.kotlin-library")
    id("tramai.testing")
}

// PAC-4 experimental adapter: depends only on the standalone policy module and the existing
// security module (which itself carries tramai-core). No TramAI engine/security/core module may
// acquire a production dependency on this module; this edge direction is one-way only.
dependencies {
    api(project(":tramai-policy"))
    api(project(":tramai-security"))

    testImplementation(project(":tramai-engine"))
    testImplementation("org.junit.jupiter:junit-jupiter")
}