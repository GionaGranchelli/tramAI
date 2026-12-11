package dev.tramai.persistence.jdbc

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import dev.tramai.core.observation.workflow.WorkflowTraceEvent
import dev.tramai.core.observation.workflow.WorkflowTraceEventKind
import dev.tramai.core.observation.workflow.WorkflowTraceEventStore
import java.sql.ResultSet
import javax.sql.DataSource

/** Durable, append-ordered storage for content-free workflow execution evidence. */
public class JdbcWorkflowTraceEventStore(
    private val dataSource: DataSource,
) : WorkflowTraceEventStore {
    private val mapper = jacksonObjectMapper()

    override fun append(event: WorkflowTraceEvent) {
        val durationMillis = event.durationMillis
        require(event.eventId.isNotBlank()) { "workflow-trace-blank-event-id" }
        require(event.workflowRunId.isNotBlank()) { "workflow-trace-blank-run-id" }
        require(durationMillis == null || durationMillis >= 0) { "workflow-trace-negative-duration" }

        dataSource.connection.use { connection ->
            val inserted =
                connection
                    .prepareStatement(
                        """
                        INSERT INTO workflow_trace_events (
                            event_id, workflow_run_id, workflow_name, kind, step_name, step_kind,
                            parent_step_id, branch_target, outcome, reason_code, occurred_at,
                            duration_millis, metadata
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                        ON CONFLICT (event_id) DO NOTHING
                        """.trimIndent(),
                    ).use { statement ->
                        statement.setString(EVENT_ID_INDEX, event.eventId)
                        statement.setString(WORKFLOW_RUN_ID_INDEX, event.workflowRunId)
                        statement.setString(WORKFLOW_NAME_INDEX, event.workflowName)
                        statement.setString(KIND_INDEX, event.kind.name)
                        statement.setString(STEP_NAME_INDEX, event.stepName)
                        statement.setString(STEP_KIND_INDEX, event.stepKind)
                        statement.setString(PARENT_STEP_ID_INDEX, event.parentStepId)
                        statement.setString(BRANCH_TARGET_INDEX, event.branchTarget)
                        statement.setString(OUTCOME_INDEX, event.outcome)
                        statement.setString(REASON_CODE_INDEX, event.reasonCode)
                        statement.setString(OCCURRED_AT_INDEX, event.occurredAt.toString())
                        if (durationMillis == null) {
                            statement.setNull(DURATION_MILLIS_INDEX, java.sql.Types.BIGINT)
                        } else {
                            statement.setLong(DURATION_MILLIS_INDEX, durationMillis)
                        }
                        statement.setString(METADATA_INDEX, mapper.writeValueAsString(event.metadata))
                        statement.executeUpdate() == 1
                    }
            if (!inserted) {
                val retained = readByEventId(connection, event.eventId)
                check(retained == event) { "Conflicting workflow trace event ID: ${event.eventId}" }
            }
        }
    }

    override fun findByWorkflowRun(workflowRunId: String): List<WorkflowTraceEvent> =
        dataSource.connection.use { connection ->
            connection
                .prepareStatement(
                    "SELECT * FROM workflow_trace_events WHERE workflow_run_id = ? ORDER BY append_sequence",
                ).use { statement ->
                    statement.setString(WORKFLOW_RUN_QUERY_INDEX, workflowRunId)
                    statement.executeQuery().use { rows ->
                        buildList {
                            while (rows.next()) add(rows.toWorkflowTraceEvent())
                        }
                    }
                }
        }

    private fun readByEventId(
        connection: java.sql.Connection,
        eventId: String,
    ): WorkflowTraceEvent =
        connection
            .prepareStatement("SELECT * FROM workflow_trace_events WHERE event_id = ?")
            .use { statement ->
                statement.setString(EVENT_ID_INDEX, eventId)
                statement.executeQuery().use { rows ->
                    check(rows.next()) { "Workflow trace event disappeared after duplicate append: $eventId" }
                    rows.toWorkflowTraceEvent()
                }
            }

    private fun ResultSet.toWorkflowTraceEvent(): WorkflowTraceEvent =
        WorkflowTraceEvent(
            eventId = getString("event_id"),
            workflowRunId = getString("workflow_run_id"),
            workflowName = getString("workflow_name"),
            kind = WorkflowTraceEventKind.valueOf(getString("kind")),
            stepName = getString("step_name"),
            stepKind = getString("step_kind"),
            parentStepId = getString("parent_step_id"),
            branchTarget = getString("branch_target"),
            outcome = getString("outcome"),
            reasonCode = getString("reason_code"),
            occurredAt = java.time.Instant.parse(getString("occurred_at")),
            durationMillis = getLong("duration_millis").let { if (wasNull()) null else it },
            metadata = mapper.readValue(getString("metadata"), STRING_MAP_TYPE),
        )

    private companion object {
        private const val EVENT_ID_INDEX = 1
        private const val WORKFLOW_RUN_ID_INDEX = 2
        private const val WORKFLOW_RUN_QUERY_INDEX = 1
        private const val WORKFLOW_NAME_INDEX = 3
        private const val KIND_INDEX = 4
        private const val STEP_NAME_INDEX = 5
        private const val STEP_KIND_INDEX = 6
        private const val PARENT_STEP_ID_INDEX = 7
        private const val BRANCH_TARGET_INDEX = 8
        private const val OUTCOME_INDEX = 9
        private const val REASON_CODE_INDEX = 10
        private const val OCCURRED_AT_INDEX = 11
        private const val DURATION_MILLIS_INDEX = 12
        private const val METADATA_INDEX = 13

        val STRING_MAP_TYPE = object : TypeReference<Map<String, String>>() {}
    }
}
