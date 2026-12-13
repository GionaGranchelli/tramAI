package dev.tramai.orchestration

import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.Locale
import javax.sql.DataSource

internal suspend fun queryJdbcCheckpointPage(
    dataSource: DataSource,
    table: JdbcWorkflowCheckpointTable,
    query: WorkflowCheckpointPageQuery,
    observer: PersistenceFailureDiagnosticObserver,
    decode: (ResultSet) -> WorkflowCheckpoint,
): WorkflowCheckpointPage =
    persistenceBoundary(
        PersistenceResourceKind.CHECKPOINT,
        PersistenceOperation.LIST,
        observer,
        classify = ::classifyCheckpointFailure,
    ) {
        executeJdbcCancellable(dataSource) { conn ->
            val search =
                query.query
                    ?.trim()
                    ?.takeIf(String::isNotEmpty)
                    ?.lowercase(Locale.ROOT)
            val where = checkpointPageWhere(table, query.recoveryState, search != null)
            val pattern =
                search
                    ?.replace("!", "!!")
                    ?.replace("%", "!%")
                    ?.replace("_", "!_")
                    ?.let { "%$it%" }
            val order =
                " ORDER BY ${table.savedAtEpochMillisColumn} DESC, " +
                    "${table.workflowNameColumn}, ${table.workflowIdColumn} LIMIT ? OFFSET ?"
            val pageSql = jdbcCheckpointListSql(table).substringBefore("ORDER BY") + where + order
            val sql =
                "SELECT page.*, totals.page_total FROM " +
                    "(SELECT COUNT(*) AS page_total FROM ${table.tableName}$where) totals " +
                    "LEFT JOIN ($pageSql) page ON 1 = 1"
            conn.prepareStatement(sql).use { statement ->
                var index = bindCheckpointSearch(statement, pattern, 1)
                index = bindCheckpointSearch(statement, pattern, index)
                statement.setInt(index, query.limit)
                statement.setInt(index + 1, query.offset)
                statement.executeQuery().use { result ->
                    var total = 0L
                    val checkpoints =
                        buildList {
                            while (result.next()) {
                                total = result.getLong("page_total")
                                if (result.getString(table.workflowNameColumn) != null) add(decode(result))
                            }
                        }
                    WorkflowCheckpointPage(checkpoints, total)
                }
            }
        }
    }

private fun bindCheckpointSearch(
    statement: PreparedStatement,
    pattern: String?,
    start: Int,
): Int {
    if (pattern == null) return start
    statement.setString(start, pattern)
    statement.setString(start + 1, pattern)
    return start + 2
}

private fun checkpointPageWhere(
    table: JdbcWorkflowCheckpointTable,
    recovery: WorkflowCheckpointRecoveryFilter?,
    hasSearch: Boolean,
): String {
    val conditions =
        buildList {
            if (hasSearch) {
                add(
                    "(LOWER(${table.workflowNameColumn}) LIKE ? ESCAPE '!' OR " +
                        "LOWER(${table.workflowIdColumn}) LIKE ? ESCAPE '!')",
                )
            }
            when (recovery) {
                WorkflowCheckpointRecoveryFilter.NORMAL -> {
                    add("(${table.recoveryStateColumn} IS NULL OR TRIM(${table.recoveryStateColumn}) = '')")
                }

                WorkflowCheckpointRecoveryFilter.REQUIRED -> {
                    add("(${table.recoveryStateColumn} IS NOT NULL AND TRIM(${table.recoveryStateColumn}) <> '')")
                }

                null -> {
                    Unit
                }
            }
        }
    return if (conditions.isEmpty()) "" else " WHERE " + conditions.joinToString(" AND ")
}

internal fun jdbcCheckpointListSql(table: JdbcWorkflowCheckpointTable): String =
    """
    SELECT
        ${table.workflowNameColumn},
        ${table.workflowIdColumn},
        ${table.nextStepIndexColumn},
        ${table.stepExecutionsColumn},
        ${table.lastCompletedStepNameColumn},
        ${table.statePayloadColumn},
        ${table.revisionColumn},
        ${table.metadataColumn},
        ${table.savedAtEpochMillisColumn},
        ${table.recoveryStateColumn},
        ${table.checkpointGenerationColumn}
    FROM ${table.tableName}
    ORDER BY ${table.workflowNameColumn}, ${table.workflowIdColumn}
    """.trimIndent()

internal fun jdbcCheckpointSelectSql(table: JdbcWorkflowCheckpointTable): String =
    """
    SELECT
        ${table.workflowNameColumn},
        ${table.workflowIdColumn},
        ${table.nextStepIndexColumn},
        ${table.stepExecutionsColumn},
        ${table.lastCompletedStepNameColumn},
        ${table.statePayloadColumn},
        ${table.revisionColumn},
        ${table.metadataColumn},
        ${table.savedAtEpochMillisColumn},
        ${table.recoveryStateColumn},
        ${table.checkpointGenerationColumn}
    FROM ${table.tableName}
    WHERE ${table.workflowNameColumn} = ?
        AND ${table.workflowIdColumn} = ?
    """.trimIndent()
