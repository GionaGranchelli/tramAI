
plugins {
    `java-library`
    id("tramai.test-fixtures")
    id("tramai.testing")
    alias(libs.plugins.kotlin.jvm)
    id("tramai.kotlin-library")
}


dependencies {
    api(project(":tramai-core"))
    implementation(project(":tramai-security"))
    testFixturesImplementation(project(":tramai-security"))

    implementation(libs.coroutines.core)
    implementation(libs.kotlin.reflect)

                testImplementation(project(":tramai-structured"))
    testImplementation(testFixtures(project(":tramai-testing")))
    // PAC-4 experimental integration: test-scoped only, so the adapter never enters the engine's
    // production classpath or published metadata. The engine must not acquire a production
    // dependency on tramai-policy or tramai-policy-runtime.
    testImplementation(project(":tramai-policy-runtime"))
    testImplementation(libs.coroutines.test)
    testImplementation(libs.jackson.databind)
}

