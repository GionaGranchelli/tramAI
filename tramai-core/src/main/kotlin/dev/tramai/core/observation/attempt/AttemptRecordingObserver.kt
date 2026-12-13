package dev.tramai.core.observation.attempt

import dev.tramai.core.identity.GovernedRunIdentity
import dev.tramai.core.identity.GovernedRunScope
import dev.tramai.core.model.ModelResponse
import dev.tramai.core.observation.AttemptIdentity
import dev.tramai.core.observation.NoOpOperationObservation
import dev.tramai.core.observation.NoOpOperationObserver
import dev.tramai.core.observation.OperationCallContext
import dev.tramai.core.observation.OperationObservation
import dev.tramai.core.observation.OperationObserver
import dev.tramai.core.observation.event.RuntimeEvent
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import dev.tramai.core.observation.secondary.SecondaryEffectAuthority
import dev.tramai.core.observation.secondary.SecondaryFailureDiagnostic
import dev.tramai.core.observation.workflow.WorkflowStepExecutionScope
import dev.tramai.core.time.defaultRuntimeClock
import kotlinx.coroutines.CancellationException
import java.time.Clock

/**
 * Decorating observer that persists exactly one content-free attempt record per provider attempt
 * (Epic 0.7.5b).
 *
 * [delegate] keeps its previous behaviour — pass the OpenTelemetry observer here and nothing about
 * existing observation changes. Persistence and delegation are isolated from each other and from the
 * governed operation: no failure in this observer can change an execution outcome.
 *
 * An attempt whose context carries no `invocationId` is not recorded. Two invocations must never
 * share an attempt identity, so an unidentified attempt is reported on the secondary-diagnostic
 * channel instead of being stored under a fabricated identity.
 */
@OptIn(ExperimentalTramaiInternalApi::class)
class AttemptRecordingObserver(
    private val store: AttemptObservationStore,
    /**
     * Identity of the invocation this attempt belongs to, supplied by the engine that created it.
     * Identity travels by construction because `OperationCallContext` is a stable API: extending it
     * would break `copy` and `componentN` for compiled consumers.
     */
    private val identity: AttemptIdentity = AttemptIdentity(),
    /**
     * The already-wrapped observation supplied by the composition wiring, as for every engine
     * coordinator: forwarded callbacks cross the failure-isolating boundary before they reach the
     * application's own observer. This class never wraps or invokes a raw observer itself.
     */
    private val delegate: OperationObserver = NoOpOperationObserver,
    private val clock: Clock = defaultRuntimeClock(),
) : OperationObserver,
    AttemptIdentifyingObserver {
    /** Observation itself is the delegate's: recording begins only when the engine asks for it. */
    override fun onCallStarted(context: OperationCallContext): OperationObservation = delegate.onCallStarted(context)

    override fun recording(
        context: OperationCallContext,
        observation: OperationObservation,
        identity: AttemptIdentity,
    ): OperationObservation {
        val startedAt = clock.instant()
        val invocationId = identity.invocationId
        val stepExecutionId =
            WorkflowStepExecutionScope
                .currentThreadIdentity()
                ?.takeIf { identity.workflowRunId == null || it.workflowRunId == identity.workflowRunId }
                ?.stepExecutionId
        if (invocationId.isNullOrBlank()) {
            SecondaryFailureDiagnostic.report(
                extensionPoint = "attempt_observation",
                callback = "onCallStarted",
                errorType = "MissingInvocationIdentity",
                failurePolicy = "FAIL_OPEN",
                authority = SecondaryEffectAuthority.NON_AUTHORITATIVE.name,
            )
            return observation
        }
        return RecordingObservation(
            recording =
                RecordingContext(
                    store = store,
                    context = context,
                    identity = identity,
                    startedAt = startedAt,
                    stepExecutionId = stepExecutionId,
                    governedIdentity =
                        GovernedRunScope.currentThreadIdentity()?.takeIf {
                            it.runId.value == identity.workflowRunId
                        },
                    clock = clock,
                ),
            delegate = observation,
        )
    }

    @OptIn(ExperimentalTramaiInternalApi::class)
    private class RecordingObservation(
        private val recording: RecordingContext,
        private val delegate: OperationObservation,
    ) : OperationObservation {
        private var response: ModelResponse? = null
        private var failure: Throwable? = null
        private var cancelled = false
        private var written = false

        override fun onProviderResponse(response: ModelResponse) {
            this.response = response
            forwarding("onProviderResponse") { delegate.onProviderResponse(response) }
        }

        override fun onProviderFailure(error: Throwable) {
            this.failure = error
            forwarding("onProviderFailure") { delegate.onProviderFailure(error) }
        }

        override fun onStructuredParseFailure(
            rawResponse: String,
            errorSummary: String,
        ) {
            // Diagnostic material stays on the delegate's privileged channel; it is never recorded.
            forwarding("onStructuredParseFailure") {
                delegate.onStructuredParseFailure(rawResponse, errorSummary)
            }
        }

        override fun onEngineEvent(
            name: String,
            attributes: Map<String, Any?>,
        ) {
            forwarding("onEngineEvent") { delegate.onEngineEvent(name, attributes) }
        }

        override fun onEngineEvent(event: RuntimeEvent) {
            forwarding("onEngineEvent") { delegate.onEngineEvent(event) }
        }

        override fun onCallCompleted(parseSuccess: Boolean?) {
            // Record first: a delegate that throws must not be able to drop the attempt.
            record()
            forwarding("onCallCompleted") { delegate.onCallCompleted(parseSuccess) }
        }

        override fun onCallCancelled() {
            cancelled = true
            record()
            forwarding("onCallCancelled") { delegate.onCallCancelled() }
        }

        /**
         * Writes at most one record per attempt. The engine may emit several terminal callbacks
         * (failure followed by completion), and a repeated write must not become a second attempt.
         */
        private fun record() {
            if (written) return
            written = true
            val completedAt = recording.clock.instant()
            val observation =
                try {
                    ModelAttemptObservation(
                        invocationId = recording.identity.invocationId.orEmpty(),
                        attempt = recording.context.attempt,
                        workflowRunId = recording.identity.workflowRunId,
                        correlationId = recording.identity.correlationId,
                        routeIndex = recording.identity.routeIndex,
                        providerId = recording.context.providerId,
                        requestedModel = recording.context.requestedModel,
                        reportedModel = response?.modelUsed,
                        startedAt = recording.startedAt,
                        completedAt = completedAt,
                        durationMillis =
                            java.time.Duration
                                .between(recording.startedAt, completedAt)
                                .toMillis(),
                        outcome = outcomeOf(),
                        failureCategory = failure?.javaClass?.simpleName,
                        finishReason = response?.finishReason?.name,
                        // ModelResponse defaults finishReason to STOP; a default is not a provider report.
                        finishReasonReported = false,
                        inputTokens = response?.inputTokens,
                        outputTokens = response?.outputTokens,
                        thinkingTokens = response?.thinkingTokens,
                        provenance = AttemptProvenance.OBSERVED_IN_PROCESS,
                    )
                } catch (error: IllegalArgumentException) {
                    contain("record", error)
                    return
                }
            runCatching {
                val governedStore = recording.store as? GovernedAttemptObservationStore
                val governedIdentity = recording.governedIdentity
                val attributedStore = recording.store as? StepAttributedAttemptObservationStore
                when {
                    governedStore != null && governedIdentity != null -> {
                        governedStore.appendGoverned(observation, recording.stepExecutionId, governedIdentity)
                    }

                    attributedStore != null -> {
                        attributedStore.appendAttributed(observation, recording.stepExecutionId)
                    }

                    else -> {
                        recording.store.append(observation)
                    }
                }
            }.onFailure { contain("persist", it) }
        }

        private fun outcomeOf(): AttemptOutcome =
            when {
                failure != null -> AttemptOutcome.FAILED
                cancelled -> AttemptOutcome.CANCELLED
                response != null -> AttemptOutcome.SUCCEEDED
                else -> AttemptOutcome.UNKNOWN
            }
    }

    private data class RecordingContext(
        val store: AttemptObservationStore,
        val context: OperationCallContext,
        val identity: AttemptIdentity,
        val startedAt: java.time.Instant,
        val stepExecutionId: String?,
        val governedIdentity: GovernedRunIdentity?,
        val clock: Clock,
    )
}

@OptIn(ExperimentalTramaiInternalApi::class)
private fun forwarding(
    callback: String,
    action: () -> Unit,
) {
    runCatching(action).onFailure { error -> contain(callback, error) }
}

/**
 * Contains a secondary-effect failure; cancellation always escapes unchanged.
 * Forwards one callback first and contains its failure, so recording is independent of the delegate.
 */
@OptIn(ExperimentalTramaiInternalApi::class)
private fun contain(
    callback: String,
    error: Throwable,
) {
    if (error is CancellationException) throw error
    SecondaryFailureDiagnostic.report(
        extensionPoint = "attempt_observation",
        callback = callback,
        errorType = error.javaClass.simpleName,
        failurePolicy = "FAIL_OPEN",
        authority = SecondaryEffectAuthority.NON_AUTHORITATIVE.name,
    )
}

private inline fun contain(
    callback: String,
    block: () -> Unit,
) = runCatching(block).onFailure { contain(callback, it) }
