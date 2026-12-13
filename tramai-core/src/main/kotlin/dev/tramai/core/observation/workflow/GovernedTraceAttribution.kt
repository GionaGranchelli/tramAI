package dev.tramai.core.observation.workflow

import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.observation.event.RuntimeAttributes

/** Reserved observation provenance keys written from the active governed execution, never from caller metadata. */
object GovernedTraceAttribution {
    fun metadata(identity: GovernedRunIdentity): Map<String, String> =
        mapOf(
            RuntimeAttributes.GOVERNED_TRACE_WORKLOAD.name to identity.deployment.workloadId.value,
            RuntimeAttributes.GOVERNED_TRACE_ENVIRONMENT.name to identity.deployment.environmentId.value,
            RuntimeAttributes.GOVERNED_TRACE_DEPLOYMENT.name to identity.deployment.deploymentId.value,
            RuntimeAttributes.GOVERNED_TRACE_CONFIGURATION.name to identity.deployment.configuration.id.value,
            RuntimeAttributes.GOVERNED_TRACE_CONFIGURATION_VERSION.name to
                identity.deployment.configuration.version.value,
        )

    fun matches(
        event: WorkflowTraceEvent,
        identity: GovernedRunIdentity,
    ): Boolean {
        val runMatches = event.workflowRunId == identity.runId.value
        return runMatches && metadata(identity).all { (key, value) -> event.metadata[key] == value }
    }
}
