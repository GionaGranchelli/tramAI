package dev.tramai.observability

import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.orchestration.WorkflowContext
import dev.tramai.orchestration.WorkflowTraceRecordingObserver
import dev.tramai.orchestration.workflow
import dev.tramai.testing.observation.InMemoryWorkflowTraceEventStore
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.`export`.SimpleSpanProcessor
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.time.Instant

class OpenTelemetryWorkflowTraceEventStoreTest {
    private val exporter = InMemorySpanExporter.create()
    private val tracerProvider =
        SdkTracerProvider
            .builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build()
    private val openTelemetry = OpenTelemetrySdk.builder().setTracerProvider(tracerProvider).build()

    @AfterEach
    fun tearDown() {
        exporter.reset()
        tracerProvider.shutdown()
    }

    @Test
    fun `exports explicit execution relationships and forwards event without exporting arbitrary metadata`() {
        val backingStore = InMemoryWorkflowTraceEventStore()
        val observer = OpenTelemetryWorkflowObserver(openTelemetry)
        val context = WorkflowContext("run-1")
        observer.onWorkflowStarted("reimbursement", context)
        val store = OpenTelemetryWorkflowTraceEventStore(backingStore, observer)
        val event =
            WorkflowTraceEvent(
                eventId = "event-1",
                workflowRunId = "run-1",
                workflowName = "reimbursement",
                kind = WorkflowTraceEventKind.STEP_COMPLETED,
                stepName = "summarize-expense",
                outcome = "COMPLETED",
                occurredAt = Instant.parse("2026-12-10T12:00:00Z"),
                durationMillis = 125,
                metadata =
                    mapOf(
                        "stepExecutionId" to "step-2",
                        "parentStepExecutionId" to "branch-1",
                        "predecessorExecutionIds" to "step-1",
                        "invocationId" to "invocation-7",
                        "expenseDescription" to "private expense description",
                    ),
            )

        store.append(event)
        observer.onWorkflowCompleted("reimbursement", context)

        assertThat(store.findByWorkflowRun("run-1")).containsExactly(event)
        val span = exporter.finishedSpanItems.single()
        assertThat(span.name).isEqualTo("workflow.reimbursement")
        val traceEvent = span.events.single()
        assertThat(traceEvent.name).isEqualTo("tramai.workflow.trace.step_completed")
        assertThat(traceEvent.attributes.asMap())
            .containsEntry(AttributeKey.stringKey("tramai.workflow.id"), "run-1")
            .containsEntry(AttributeKey.stringKey("tramai.workflow.step.execution.id"), "step-2")
            .containsEntry(AttributeKey.stringKey("tramai.workflow.step.parent_execution.id"), "branch-1")
            .containsEntry(AttributeKey.stringKey("tramai.workflow.step.predecessor_execution.ids"), "step-1")
            .containsEntry(AttributeKey.stringKey("tramai.workflow.invocation.id"), "invocation-7")
            .doesNotContainKey(AttributeKey.stringKey("expenseDescription"))
            .doesNotContainValue("private expense description")
        assertThat(traceEvent.epochNanos).isEqualTo(event.occurredAt.toEpochMilli() * 1_000_000L)
    }

    @Test
    fun `recorded workflow step events share the workflow span and execution identity`() {
        val backingStore = InMemoryWorkflowTraceEventStore()
        val observer = OpenTelemetryWorkflowObserver(openTelemetry)
        val store = OpenTelemetryWorkflowTraceEventStore(backingStore, observer)
        val recordingObserver = WorkflowTraceRecordingObserver(store, delegate = observer)
        val workflow =
            workflow<WorkflowTraceTestState>("otel-trace-workflow") {
                localStep(
                    name = "summarize",
                    transform = { state, _ -> state.copy(answer = "summary:${state.request}") },
                )
            }.build { it.answer ?: error("answer must exist") }

        assertThat(
            runBlocking {
                workflow.run(
                    initialState = WorkflowTraceTestState(request = "receipt"),
                    context = WorkflowContext(workflowId = "otel-trace-run"),
                    observer = recordingObserver,
                )
            },
        ).isEqualTo("summary:receipt")

        val span = exporter.finishedSpanItems.single()
        assertThat(span.name).isEqualTo("workflow.otel-trace-workflow")
        val stepEvents = span.events.filter { it.name.startsWith("tramai.workflow.trace.step_") }
        assertThat(stepEvents.map { it.name })
            .containsExactly("tramai.workflow.trace.step_started", "tramai.workflow.trace.step_completed")
        val executionIds =
            stepEvents.map { it.attributes.get(AttributeKey.stringKey("tramai.workflow.step.execution.id")) }
        assertThat(executionIds).hasSize(2).allMatch { !it.isNullOrBlank() }
        assertThat(executionIds[0]).isEqualTo(executionIds[1])
    }
}

private data class WorkflowTraceTestState(
    val request: String,
    val answer: String? = null,
)
