package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.controlplane.WorkloadControlPlaneQueries
import dev.tramai.core.observation.attempt.AttemptPayloadRecord
import dev.tramai.core.observation.attempt.TracePayloadStore
import dev.tramai.core.operator.OperatorCapability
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

/**
 * Unregistered payload handler retained for future work on separate payload authorization.
 *
 * Disabled by default (`tramai.sovereign.ops.trace-payloads.enabled=false`). When disabled,
 * refuses payload reads with HTTP 404 `DISABLED` so sensitive prompt/completion content
 * never leaks unintentionally.
 */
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
) {
    private val payloadStore = payloadStores.ifAvailable
    private val workloadQueries = workloadQueries.ifAvailable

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
        val scope =
            inspectionController.validateScope(
                workflowRunId,
                ValidatedGovernedScope(workloadId, environmentId, deploymentId, configurationId, configurationVersion),
            )
                ?: return inspectionController.invalidScope(workflowRunId)
        if (invocationId.isBlank() || attempt < 0) {
            return inspectionController.invalidScope(workflowRunId)
        }
        if (!authority.holds(OperatorCapability.INSPECT_GOVERNANCE)) {
            return inspectionController.denied(workflowRunId)
        }
        val scopeBinding = scope.authoritativeWorkloadBinding(workloadQueries)
        if (scopeBinding.match == ScopeMatch.UNAVAILABLE) return inspectionController.unavailable(workflowRunId)
        if (scopeBinding.match == ScopeMatch.MISMATCH) return inspectionController.scopeMismatch(workflowRunId)

        if (!tracePayloadsEnabled) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                TracePayloadResponse(
                    status = "DISABLED",
                    workflowRunId = workflowRunId,
                    invocationId = invocationId,
                    attempt = attempt,
                    reasonCode = "trace-payloads-disabled",
                ),
            )
        }

        val store =
            payloadStore
                ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    TracePayloadResponse(
                        status = "NOT_RECORDED",
                        workflowRunId = workflowRunId,
                        invocationId = invocationId,
                        attempt = attempt,
                        reasonCode = "trace-payload-store-unavailable",
                    ),
                )

        val raw =
            store.findAttemptPayload(workflowRunId, invocationId, attempt)
                ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    TracePayloadResponse(
                        status = "NOT_RECORDED",
                        workflowRunId = workflowRunId,
                        invocationId = invocationId,
                        attempt = attempt,
                        reasonCode = "trace-payload-not-recorded",
                    ),
                )

        return ResponseEntity.ok(
            TracePayloadResponse(
                status = "FOUND",
                workflowRunId = workflowRunId,
                invocationId = invocationId,
                attempt = attempt,
                payload = TracePayloadRedactor.redact(raw.toDto()),
            ),
        )
    }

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
