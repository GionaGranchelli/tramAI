package dev.tramai.persistence.jdbc

import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.postgresql.ds.PGSimpleDataSource
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant
import javax.sql.DataSource

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JdbcWorkflowTraceEventStoreTest {
    private lateinit var postgres: PostgreSQLContainer
    private lateinit var dataSource: DataSource

    @BeforeAll
    fun setUpAll() {
        postgres =
            PostgreSQLContainer("postgres:17-alpine")
                .withDatabaseName("workflow_trace")
                .withUsername("test")
                .withPassword("test")
        postgres.start()
        dataSource =
            PGSimpleDataSource().apply {
                setUrl(postgres.jdbcUrl)
                user = postgres.username
                password = postgres.password
            }
        JdbcModelAttemptObservationStoreTest.executeSchema(dataSource)
    }

    @AfterAll
    fun tearDownAll() {
        runCatching { postgres.stop() }
    }

    @BeforeEach
    fun clean() {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("DELETE FROM workflow_trace_events")
            }
        }
    }

    private fun store() = JdbcWorkflowTraceEventStore(dataSource)

    @Test
    fun `identical event append is idempotent and conflicting event ID fails closed`() {
        val event = event("evt-1")
        store().append(event)
        store().append(event)

        assertThatThrownBy { store().append(event.copy(outcome = "FAILED")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Conflicting workflow trace event ID")
        assertThat(store().findByWorkflowRun("run-1")).containsExactly(event)
    }

    @Test
    fun `query is run scoped and preserves append order independently from timestamps`() {
        val first = event("evt-first", occurredAt = Instant.parse("2026-03-01T00:00:02.123456789Z"))
        val otherRun = event("evt-other", workflowRunId = "run-2")
        val second = event("evt-second", occurredAt = Instant.parse("2026-03-01T00:00:01.987654321Z"))
        store().append(first)
        store().append(otherRun)
        store().append(second)

        assertThat(store().findByWorkflowRun("run-1")).containsExactly(first, second)
        assertThat(store().findByWorkflowRun("run-2")).containsExactly(otherRun)
        assertThat(store().findByWorkflowRun("missing")).isEmpty()
    }

    @Test
    fun `step relationships and metadata survive a fresh store instance`() {
        val event =
            event("evt-step").copy(
                kind = WorkflowTraceEventKind.STEP_STARTED,
                stepName = "evaluate-policy",
                metadata =
                    mapOf(
                        "stepExecutionId" to "step-7",
                        "parentStepExecutionId" to "branch-2",
                        "predecessorExecutionIds" to "step-6",
                        "invocationId" to "inv-1",
                    ),
            )
        store().append(event)

        assertThat(store().findByWorkflowRun("run-1")).containsExactly(event)
    }

    private fun event(
        id: String,
        workflowRunId: String = "run-1",
        occurredAt: Instant = Instant.parse("2026-03-01T00:00:01.123456789Z"),
    ) = WorkflowTraceEvent(
        eventId = id,
        workflowRunId = workflowRunId,
        workflowName = "reimbursement",
        kind = WorkflowTraceEventKind.WORKFLOW_STARTED,
        occurredAt = occurredAt,
        metadata = mapOf("stepExecutionId" to "step-1"),
    )
}
