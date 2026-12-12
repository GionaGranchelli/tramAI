package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.observation.attempt.AttemptPayloadRecord
import dev.tramai.core.observation.attempt.ScopedAttemptPayloadRecord
import dev.tramai.core.observation.attempt.ScopedTracePayloadStore
import dev.tramai.core.observation.attempt.TracePayloadStore
import dev.tramai.core.operator.OperatorCapability
import dev.tramai.security.timeline.GovernanceSection
import dev.tramai.security.timeline.SemanticTimeline
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Opt-in payload handler requiring separate authorization, capture provenance and disclosure policy.
 *
 * Disabled by default (`tramai.sovereign.ops.trace-payloads.enabled=false`). When disabled,
 * refuses payload reads with HTTP 404 `DISABLED` so sensitive prompt/completion content
 * never leaks unintentionally.
 */
@RestController
@RequestMapping(
    "/tramai/sovereign/governance/runs/{workflowRunId}/invocations/{invocationId}/attempts/{attempt}/payload",
)
@ConditionalOnProperty(prefix = "tramai.sovereign.ops", name = ["rest-control-plane-enabled"], havingValue = "true")
internal class TracePayloadController(
    private val inspectionController: GovernanceInspectionRestController,
    payloadStores: ObjectProvider<TracePayloadStore>,
    workloadQueries: ObjectProvider<WorkloadControlPlaneQueries>,
    @param:Value("\${tramai.sovereign.ops.trace-payloads.enabled:false}")
    private val tracePayloadsEnabled: Boolean = false,
    disclosurePolicies: ObjectProvider<TracePayloadDisclosurePolicy>? = null,
) {
    private val payloadStore = payloadStores.ifAvailable
    private val workloadQueries = workloadQueries.ifAvailable
    private val disclosurePolicy = disclosurePolicies?.ifAvailable

    @GetMapping
    @Suppress("LongParameterList", "ReturnCount")
    fun attemptPayload(
        @PathVariable workflowRunId: String,
        @PathVariable invocationId: String,
        @PathVariable attempt: Int,
        @RequestParam workloadId: String,
        @RequestParam environmentId: String,
        @RequestParam deploymentId: String,
        @RequestParam configurationId: String,
        @RequestParam configurationVersion: String,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> {
        if (!tracePayloadsEnabled) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                TracePayloadResponse(
                    "DISABLED",
                    workflowRunId,
                    invocationId,
                    attempt,
                    reasonCode = "trace-payloads-disabled",
                ),
            )
        }
        if (!authority.holds(OperatorCapability.INSPECT_PAYLOAD)) return inspectionController.denied(workflowRunId)
        if (invocationId.isBlank() || attempt < 0) return inspectionController.invalidScope(workflowRunId)
        val response =
            inspectionController.timeline(
                workflowRunId,
                workloadId,
                environmentId,
                deploymentId,
                configurationId,
                configurationVersion,
                authority,
            )
        if (!response.statusCode.is2xxSuccessful) return response
        val timeline =
            (response.body as? SemanticTimelineResponse)?.timeline
                ?: return inspectionController.unavailable(workflowRunId)
        val scope =
            inspectionController.validateScope(
                workflowRunId,
                ValidatedGovernedScope(workloadId, environmentId, deploymentId, configurationId, configurationVersion),
            ) ?: return inspectionController.invalidScope(workflowRunId)
        return discloseBoundPayload(scope, workflowRunId, invocationId, attempt, authority, timeline)
    }

    @Suppress("LongParameterList", "ReturnCount")
    private fun discloseBoundPayload(
        scope: ValidatedGovernedScope,
        runId: String,
        invocationId: String,
        attempt: Int,
        authority: OperatorAuthority,
        timeline: SemanticTimeline,
    ): ResponseEntity<Any> {
        val observed = timeline.hasObservedAttempt(invocationId, attempt)
        if (!observed) return inspectionController.scopeMismatch(runId)
        val binding = scope.authoritativeWorkloadBinding(workloadQueries)
        if (binding.match == ScopeMatch.UNAVAILABLE) return inspectionController.unavailable(runId)
        if (binding.match != ScopeMatch.MATCH) return inspectionController.scopeMismatch(runId)
        val snapshot =
            timeline.governance as? GovernanceSection.Snapshot
                ?: return inspectionController.scopeMismatch(runId)
        if (!scope.matchesProjection(snapshot.view, runId, binding.registrationVersion)) {
            return inspectionController.scopeMismatch(runId)
        }
        val policy = disclosurePolicy ?: return inspectionController.denied(runId)
        val store = payloadStore as? ScopedTracePayloadStore ?: return inspectionController.unavailable(runId)
        val record =
            store.findScopedAttemptPayload(runId, invocationId, attempt)
                ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    TracePayloadResponse(
                        "NOT_RECORDED",
                        runId,
                        invocationId,
                        attempt,
                        reasonCode = "trace-payload-not-recorded",
                    ),
                )
        if (!record.matches(scope, runId, invocationId, attempt, binding.registrationVersion)) {
            return inspectionController.scopeMismatch(runId)
        }
        val disclosed = policy.disclose(authority.principal, record) ?: return inspectionController.denied(runId)
        if (!disclosed.matchesIdentity(runId, invocationId, attempt)) return inspectionController.scopeMismatch(runId)
        val finalBinding = scope.authoritativeWorkloadBinding(workloadQueries)
        if (finalBinding.match == ScopeMatch.UNAVAILABLE) return inspectionController.unavailable(runId)
        if (!finalBinding.current(binding.registrationVersion)) {
            return inspectionController.scopeMismatch(runId)
        }
        return ResponseEntity.ok(
            TracePayloadResponse(
                "FOUND",
                runId,
                invocationId,
                attempt,
                payload = TracePayloadRedactor.redact(disclosed.toDto()),
            ),
        )
    }

    private fun WorkloadScopeBinding.current(version: Long?): Boolean {
        val sameVersion = registrationVersion == version
        return match == ScopeMatch.MATCH && sameVersion
    }

    private fun SemanticTimeline.hasObservedAttempt(
        invocationId: String,
        attempt: Int,
    ): Boolean =
        invocations.any { invocation ->
            invocation.invocationId == invocationId && invocation.attempts.any { it.attempt == attempt }
        }

    @Suppress("LongParameterList")
    private fun ScopedAttemptPayloadRecord.matches(
        expected: ValidatedGovernedScope,
        runId: String,
        invocationId: String,
        attempt: Int,
        version: Long?,
    ): Boolean {
        val deploymentMatches =
            scope.workloadId.value == expected.workloadId &&
                scope.environmentId.value == expected.environmentId && scope.deploymentId.value == expected.deploymentId
        val configurationMatches =
            scope.configuration.id.value == expected.configurationId &&
                scope.configuration.version.value == expected.configurationVersion
        return deploymentMatches && configurationMatches && registrationVersion == version &&
            payload.matchesIdentity(runId, invocationId, attempt)
    }

    private fun AttemptPayloadRecord.matchesIdentity(
        runId: String,
        invocationId: String,
        attempt: Int,
    ): Boolean = workflowRunId == runId && this.invocationId == invocationId && this.attempt == attempt

    private fun AttemptPayloadRecord.toDto(): LlmInteractionPayloadDto =
        LlmInteractionPayloadDto(
            invocationId = invocationId,
            attempt = attempt,
            systemPrompt = systemPrompt,
            inputMessages = inputMessages.map { TraceMessageDto(it.role, it.content) },
            rawOutput = rawOutput,
            parsedStructuredOutput = parsedStructuredOutput,
            structuredValidationError = structuredValidationError,
            toolCalls =
                toolCalls.map {
                    TraceToolCallDto(
                        name = it.name,
                        argumentsJson = it.argumentsJson,
                        resultJson = it.resultJson,
                        policyVerdict = it.policyVerdict,
                    )
                },
            redacted = redacted,
        )
}
