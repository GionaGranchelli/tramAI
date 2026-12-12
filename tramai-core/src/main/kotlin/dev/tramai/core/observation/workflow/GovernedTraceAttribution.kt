package dev.tramai.core.observation.workflow

import dev.tramai.core.identity.GovernedRunIdentity

/** Reserved observation provenance keys written from the active governed execution, never from caller metadata. */
object GovernedTraceAttribution {
    private const val WORKLOAD = "tramai.governed.workload"
    private const val ENVIRONMENT = "tramai.governed.environment"
    private const val DEPLOYMENT = "tramai.governed.deployment"
    private const val CONFIGURATION = "tramai.governed.configuration"
    private const val CONFIGURATION_VERSION = "tramai.governed.configurationVersion"

    fun metadata(identity: GovernedRunIdentity): Map<String, String> =
        mapOf(
            WORKLOAD to identity.deployment.workloadId.value,
            ENVIRONMENT to identity.deployment.environmentId.value,
            DEPLOYMENT to identity.deployment.deploymentId.value,
            CONFIGURATION to identity.deployment.configuration.id.value,
            CONFIGURATION_VERSION to identity.deployment.configuration.version.value,
        )

    fun matches(
        event: WorkflowTraceEvent,
        identity: GovernedRunIdentity,
    ): Boolean {
        val runMatches = event.workflowRunId == identity.runId.value
        return runMatches && metadata(identity).all { (key, value) -> event.metadata[key] == value }
    }
}
