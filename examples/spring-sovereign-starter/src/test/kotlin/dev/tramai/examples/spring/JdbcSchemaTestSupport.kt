package dev.tramai.examples.spring

import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource

/**
 * Test-only support for applying TramAI JDBC schema migrations to a
 * PostgreSQL test database.
 *
 * Reads the SQL migration resources from `tramai-persistence-jdbc` and
 * executes their statements sequentially in one transaction per resource
 * on the given [DataSource]. This is intentionally kept as test support
 * only — production migration execution is a separate concern
 * (Flyway/Liquibase integration, runbook).
 */
object JdbcSchemaTestSupport {
    private val MIGRATION_RESOURCES: List<String> =
        listOf(
            "/tramai/persistence/jdbc/postgres/V1__sovereign_persistence.sql",
            "/tramai/persistence/jdbc/postgres/V2__approval_continuations.sql",
            "/tramai/persistence/jdbc/postgres/V3__audit_events_hardening.sql",
            "/tramai/persistence/jdbc/postgres/V4__audit_outbox_hardening.sql",
            "/tramai/persistence/jdbc/postgres/V5__worker_leases_hardening.sql",
            "/tramai/persistence/jdbc/postgres/V6__approval_resume_credential_custody.sql",
            "/tramai/persistence/jdbc/postgres/V7__approval_continuations_resume_retry.sql",
            "/tramai/persistence/jdbc/postgres/V8__control_plane_workload_registration.sql",
            "/tramai/persistence/jdbc/postgres/V9__model_attempt_observations.sql",
            "/tramai/persistence/jdbc/postgres/V10__approval_actor_provenance.sql",
            "/tramai/persistence/jdbc/postgres/V11__model_attempt_step_attribution.sql",
            "/tramai/persistence/jdbc/postgres/V12__workflow_trace_events.sql",
            "/tramai/persistence/jdbc/postgres/V13__model_attempt_governed_scope.sql",
        )

    /**
     * Applies all TramAI JDBC schema migrations to the given [dataSource].
     * Each migration is read from the classpath and its statements are
     * executed sequentially in one transaction.
     *
     * @throws IllegalStateException if any migration fails.
     */
    fun applyMigrations(dataSource: DataSource) {
        applyMigrations(dataSource, fromVersion = 1, throughVersion = MIGRATION_RESOURCES.size)
    }

    /**
     * Applies an inclusive migration range. This allows release qualification
     * to construct the prior released schema before exercising an upgrade.
     */
    fun applyMigrations(
        dataSource: DataSource,
        fromVersion: Int,
        throughVersion: Int,
    ) {
        require(fromVersion in 1..MIGRATION_RESOURCES.size) {
            "fromVersion must be between 1 and ${MIGRATION_RESOURCES.size}"
        }
        require(throughVersion in fromVersion..MIGRATION_RESOURCES.size) {
            "throughVersion must be between $fromVersion and ${MIGRATION_RESOURCES.size}"
        }

        for (resource in MIGRATION_RESOURCES.subList(fromVersion - 1, throughVersion)) {
            executeResource(dataSource, resource)
        }
    }

    private fun executeResource(
        dataSource: DataSource,
        resource: String,
    ) {
        val sql = readResource(resource)
        if (sql.isBlank()) return

        dataSource.connection.use { conn ->
            val previousAutoCommit = conn.autoCommit
            conn.autoCommit = false
            try {
                executeStatements(conn, sql)
                conn.commit()
            } catch (e: SQLException) {
                conn.rollback()
                throw IllegalStateException(
                    "Migration failed on resource [$resource]: ${e.message}",
                    e,
                )
            } finally {
                conn.autoCommit = previousAutoCommit
            }
        }
    }

    private fun executeStatements(
        conn: Connection,
        sql: String,
    ) {
        conn.createStatement().use { stmt ->
            for (statement in splitStatements(sql)) {
                if (statement.isNotBlank()) stmt.execute(statement)
            }
        }
    }

    private fun readResource(resource: String): String {
        val inputStream =
            JdbcSchemaTestSupport::class.java.getResourceAsStream(resource)
                ?: throw IllegalStateException("Migration resource not found: $resource")

        return inputStream.bufferedReader().use { reader ->
            reader.readText()
        }
    }

    /**
     * Splits a SQL script into individual statements on semicolons,
     * skipping comment lines and blank lines, and handling DO $$ ... END $$ blocks
     * as indivisible statements.
     */
    private fun splitStatements(sql: String): List<String> {
        val statements = mutableListOf<String>()
        val current = StringBuilder()
        var inDollarQuote = false

        for (line in sql.lines()) {
            val trimmed = line.trim()

            // Detect start/end of DO $$ ... END $$ blocks
            if (!inDollarQuote && trimmed.startsWith("DO $$ BEGIN")) {
                inDollarQuote = true
            }

            // Skip comments and blank lines (but NOT inside dollar-quoted blocks)
            if (!inDollarQuote && (trimmed.isEmpty() || trimmed.startsWith("--"))) continue

            current.append(line).append("\n")

            if (inDollarQuote && trimmed == "END $$;") {
                inDollarQuote = false
                statements.add(current.toString())
                current.clear()
            } else if (!inDollarQuote && trimmed.endsWith(";")) {
                statements.add(current.toString())
                current.clear()
            }
        }

        if (current.isNotBlank()) {
            statements.add(current.toString())
        }
        return statements
    }
}
