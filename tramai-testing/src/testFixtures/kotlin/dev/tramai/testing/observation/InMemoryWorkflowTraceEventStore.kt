package dev.tramai.testing.observation

import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import java.util.Collections

/** Process-local test fixture. Production storage implementations belong in persistence modules. */
public class InMemoryWorkflowTraceEventStore : WorkflowTraceEventStore {
    private val events = LinkedHashMap<String, WorkflowTraceEvent>()

    override fun append(event: WorkflowTraceEvent) {
        val snapshot = event.copy(metadata = Collections.unmodifiableMap(event.metadata.toMap()))
        synchronized(events) {
            val existing = events[snapshot.eventId]
            check(existing == null || existing == snapshot) {
                "Conflicting workflow trace event ID: ${snapshot.eventId}"
            }
            if (existing == null) events[snapshot.eventId] = snapshot
        }
    }

    override fun findByWorkflowRun(workflowRunId: String): List<WorkflowTraceEvent> =
        synchronized(events) { events.values.filter { it.workflowRunId == workflowRunId } }
}
