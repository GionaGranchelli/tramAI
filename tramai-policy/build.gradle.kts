import org.gradle.api.artifacts.component.ProjectComponentIdentifier

plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
    id("tramai.kotlin-library")
    id("tramai.testing")
}

// PAC-1 is deliberately independent: no TramAI project may enter either production classpath.
val policyProjectPath = project.path

tasks.register("verifyTramaiPolicyDependencyIsolation") {
    group = "verification"
    description = "Verifies tramai-policy has no TramAI project dependency on its production classpaths."

    doLast {
        val productionClasspathNames = listOf("compileClasspath", "runtimeClasspath")
        val projectDependencies = productionClasspathNames.flatMap { configurationName ->
            configurations.getByName(configurationName)
                .incoming.resolutionResult.allComponents
                .mapNotNull { component ->
                    (component.id as? ProjectComponentIdentifier)?.projectPath?.let { projectPath ->
                        if (projectPath == policyProjectPath) null else "$projectPath via $configurationName"
                    }
                }
        }.distinct().sorted()

        check(projectDependencies.isEmpty()) {
            "tramai-policy must not depend on TramAI projects; found: ${projectDependencies.joinToString()}"
        }
    }
}

tasks.named("check") {
    dependsOn("verifyTramaiPolicyDependencyIsolation")
}

tasks.named("test") {
    dependsOn("verifyTramaiPolicyDependencyIsolation")
}
