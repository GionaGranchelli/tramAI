package dev.tramai.orchestration

import dev.tramai.core.observation.event.RuntimeAttributes
import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal data class WorkflowExecutionEvidence(
    val runId: String,
    val executionId: String,
    val parentExecutionId: String?,
    val predecessorExecutionIds: List<String>,
    val selectedBranch: String? = null,
    val persistedStepAttemptId: String? = null,
    val retryOfStepAttemptId: String? = null,
    val resumeFromExecutionId: String? = null,
) {
    fun metadata(): Map<String, String> =
        buildMap {
            put("stepExecutionId", executionId)
            parentExecutionId?.let { put("parentStepExecutionId", it) }
            if (predecessorExecutionIds.isNotEmpty()) {
                put("predecessorExecutionIds", predecessorExecutionIds.joinToString(","))
            }
            persistedStepAttemptId?.let { put("persistedStepAttemptId", it) }
            retryOfStepAttemptId?.let { put("retryOfStepAttemptId", it) }
            resumeFromExecutionId?.let { put("resumeFromStepExecutionId", it) }
        }
}

internal data class WorkflowExecutionLineage(
    val parentExecutionId: String?,
    val predecessorExecutionIds: List<String>,
    val resumeFromExecutionId: String? = null,
)

internal val LAST_COMPLETED_STEP_EXECUTION_ID_METADATA_KEY = RuntimeAttributes.LAST_COMPLETED_STEP_EXECUTION_ID.name
internal val SUSPENDED_STEP_EXECUTION_ID_METADATA_KEY = RuntimeAttributes.SUSPENDED_STEP_EXECUTION_ID.name

@OptIn(ExperimentalTramaiInternalApi::class)
internal fun WorkflowObserver.needsExecutionEvidence(): Boolean =
    when (this) {
        NoOpWorkflowObserver -> false
        is FailureIsolatingWorkflowObserver -> delegate.needsExecutionEvidence()
        else -> true
    }

/** Identity failure makes this observation unavailable; it never becomes a workflow failure. */
@OptIn(ExperimentalTramaiInternalApi::class)
internal fun newWorkflowExecutionEvidence(
    runId: String,
    lineage: WorkflowExecutionLineage,
    observer: WorkflowObserver = NoOpWorkflowObserver,
    source: WorkflowObservationIdentitySource = DefaultWorkflowObservationIdentitySource,
): WorkflowExecutionEvidence? {
    val boundary = observer as? FailureIsolatingWorkflowObserver ?: FailureIsolatingWorkflowObserver(observer)
    return boundary.isolateEvidence {
        require(runId.isNotBlank()) { "Workflow run identity must not be blank" }
        val id = source.newId()
        require(id.isNotBlank()) { "Observation identity must not be blank" }
        require(',' !in id) { "Observation identity must not contain a comma" }
        WorkflowExecutionEvidence(
            runId,
            id,
            lineage.parentExecutionId,
            lineage.predecessorExecutionIds,
            resumeFromExecutionId = lineage.resumeFromExecutionId,
        )
    }
}

/** Carries immutable execution relationships to synchronous observer callbacks. */
internal class WorkflowEvidenceScope(
    val evidence: WorkflowExecutionEvidence?,
) : AbstractCoroutineContextElement(Key),
    ThreadContextElement<WorkflowExecutionEvidence?> {
    override fun updateThreadContext(context: CoroutineContext): WorkflowExecutionEvidence? =
        active.get().also { if (evidence == null) active.remove() else active.set(evidence) }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: WorkflowExecutionEvidence?,
    ) {
        if (oldState == null) active.remove() else active.set(oldState)
    }

    companion object Key : CoroutineContext.Key<WorkflowEvidenceScope> {
        private val active = ThreadLocal<WorkflowExecutionEvidence?>()

        fun current(): WorkflowExecutionEvidence? = active.get()
    }
}
