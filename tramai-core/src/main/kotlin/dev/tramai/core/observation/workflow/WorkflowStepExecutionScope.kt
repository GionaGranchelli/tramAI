package dev.tramai.core.observation.workflow

import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Observation-only identity for one actual step execution; never an admission authority. */
@ExperimentalTramaiInternalApi
public data class WorkflowStepExecutionIdentity(
    public val workflowRunId: String,
    public val stepExecutionId: String,
) {
    init {
        require(workflowRunId.isNotBlank()) { "workflowRunId must not be blank" }
        require(stepExecutionId.isNotBlank()) { "stepExecutionId must not be blank" }
    }
}

/** Transports step attribution across coroutine and blocking-proxy boundaries. */
@ExperimentalTramaiInternalApi
public class WorkflowStepExecutionScope(
    public val identity: WorkflowStepExecutionIdentity,
) : AbstractCoroutineContextElement(Key),
    ThreadContextElement<WorkflowStepExecutionIdentity?> {
    override fun updateThreadContext(context: CoroutineContext): WorkflowStepExecutionIdentity? =
        threadIdentity.get().also { threadIdentity.set(identity) }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: WorkflowStepExecutionIdentity?,
    ) {
        if (oldState == null) threadIdentity.remove() else threadIdentity.set(oldState)
    }

    @ExperimentalTramaiInternalApi
    public companion object Key : CoroutineContext.Key<WorkflowStepExecutionScope> {
        private val threadIdentity: ThreadLocal<WorkflowStepExecutionIdentity?> = ThreadLocal()

        public fun resolve(context: CoroutineContext): WorkflowStepExecutionIdentity? =
            if (WorkflowStepAttributionSuppressionScope.isSuppressed(context)) {
                null
            } else {
                context[Key]?.identity ?: threadIdentity.get()
            }

        public fun currentThreadIdentity(): WorkflowStepExecutionIdentity? =
            if (WorkflowStepAttributionSuppressionScope.isThreadSuppressed()) null else threadIdentity.get()
    }
}

/** Temporarily prevents an enclosing workflow's identity from being attributed to another run. */
@ExperimentalTramaiInternalApi
public class WorkflowStepAttributionSuppressionScope(
    public val suppressed: Boolean,
) : AbstractCoroutineContextElement(Key),
    ThreadContextElement<Boolean?> {
    override fun updateThreadContext(context: CoroutineContext): Boolean? =
        threadSuppression.get().also { threadSuppression.set(suppressed) }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: Boolean?,
    ) {
        if (oldState == null) threadSuppression.remove() else threadSuppression.set(oldState)
    }

    @ExperimentalTramaiInternalApi
    public companion object Key : CoroutineContext.Key<WorkflowStepAttributionSuppressionScope> {
        private val threadSuppression = ThreadLocal<Boolean?>()

        public fun isThreadSuppressed(): Boolean = threadSuppression.get() == true

        internal fun isSuppressed(context: CoroutineContext): Boolean = context[Key]?.suppressed ?: isThreadSuppressed()
    }
}
