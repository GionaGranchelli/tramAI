package dev.tramai.orchestration

import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.testing.observation.InMemoryWorkflowTraceEventStore
import kotlinx.coroutines.CancellationException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test

class WorkflowTraceRecordingObserverTest {
    @Test
    fun `delegate cancellation escapes unchanged`() {
        val cancellation = CancellationException("cancelled")
        val delegate =
            object : WorkflowObserver {
                override fun onStepStarted(
                    workflowName: String,
                    stepName: String,
                    context: WorkflowContext,
                ): Unit = throw cancellation
            }
        val recorder = WorkflowTraceRecordingObserver(InMemoryWorkflowTraceEventStore(), delegate = delegate)
        assertThatThrownBy { recorder.onStepStarted("workflow", "step", WorkflowContext(workflowId = "run")) }
            .isSameAs(cancellation)
    }

    @Test
    fun `a failing delegate cannot suppress recorded evidence or escape the recorder`() {
        val store = InMemoryWorkflowTraceEventStore()
        val delegate =
            object : WorkflowObserver {
                override fun onStepStarted(
                    workflowName: String,
                    stepName: String,
                    context: WorkflowContext,
                ) {
                    error("observer failure")
                }
            }
        val recorder = WorkflowTraceRecordingObserver(store, delegate = delegate)
        recorder.onStepStarted("workflow", "step", WorkflowContext(workflowId = "run"))
        assertThat(store.findByWorkflowRun("run").map { it.stepName }).containsExactly("step")
    }

    @Test
    fun `recorders for the same run create distinct event identities`() {
        val store = InMemoryWorkflowTraceEventStore()
        val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
        val context = WorkflowContext(workflowId = "run")
        WorkflowTraceRecordingObserver(store, clock).onWorkflowStarted("workflow", context)
        WorkflowTraceRecordingObserver(store, clock).onWorkflowStarted("workflow", context)

        assertThat(store.findByWorkflowRun("run").map { it.eventId }).hasSize(2).doesNotHaveDuplicates()
    }

    @Test
    fun `steps without execution identity do not receive invented durations`() {
        val store = InMemoryWorkflowTraceEventStore()
        val observer = WorkflowTraceRecordingObserver(store)
        val context = WorkflowContext(workflowId = "run")
        observer.onWorkflowStarted("workflow", context)
        observer.onStepStarted("workflow", "first", context)
        observer.onStepStarted("workflow", "second", context)
        observer.onStepCompleted("workflow", "first", context)
        observer.onStepCompleted("workflow", "second", context)
        observer.onWorkflowCompleted("workflow", context)
        val events = store.findByWorkflowRun("run")
        assertThat(events.filter { it.stepName != null }).allSatisfy { assertThat(it.parentStepId).isNull() }
        assertThat(events.filter { it.kind == WorkflowTraceEventKind.STEP_COMPLETED })
            .allSatisfy { assertThat(it.durationMillis).isNull() }
        assertThat(events.last().durationMillis).isNotNull()
    }

    @Test
    fun `ambiguous concurrent steps do not get an invented duration`() {
        val store = InMemoryWorkflowTraceEventStore()
        val observer = WorkflowTraceRecordingObserver(store)
        val context = WorkflowContext(workflowId = "run")
        observer.onStepStarted("workflow", "same", context)
        observer.onStepStarted("workflow", "same", context)
        observer.onStepCompleted("workflow", "same", context)
        val completion = store.findByWorkflowRun("run").single { it.kind == WorkflowTraceEventKind.STEP_COMPLETED }
        assertThat(completion.durationMillis).isNull()
    }
}
