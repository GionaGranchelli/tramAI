package dev.tramai.observability

import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore

/**
 * [WorkflowTraceEventStore] decorator that records the same content-free execution
 * identities and relationships as timestamped events on the workflow's OpenTelemetry span.
 */
public class OpenTelemetryWorkflowTraceEventStore(
    private val delegate: WorkflowTraceEventStore,
    private val observer: OpenTelemetryWorkflowObserver,
) : WorkflowTraceEventStore {
    override fun append(event: WorkflowTraceEvent) {
        delegate.append(event)
        observer.recordWorkflowTraceEvent(event)
    }

    override fun findByWorkflowRun(workflowRunId: String): List<WorkflowTraceEvent> {
        val events = delegate.findByWorkflowRun(workflowRunId)
        return events
    }
}
