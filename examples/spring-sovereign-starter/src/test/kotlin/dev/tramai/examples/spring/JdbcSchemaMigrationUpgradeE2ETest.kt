package dev.tramai.examples.spring

import com.zaxxer.hikari.HikariDataSource
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Release upgrade smoke from the JDBC schema shipped in 0.6.0 (V1–V7) to
 * the current schema (V1–V13). It seeds released state before applying the
 * newer migrations so this proves preservation as well as schema creation.
 */
@Tag("e2e")
class JdbcSchemaMigrationUpgradeE2ETest {
    @Test
    fun `0_6_0 schema upgrade preserves existing approval and enables current observations`() {
        val socketDirectory = System.getProperty("java.io.tmpdir")
        val postgres =
            EmbeddedPostgres
                .builder()
                .setServerConfig("unix_socket_directories", "'$socketDirectory'")
                .start()

        try {
            HikariDataSource()
                .apply {
                    jdbcUrl = postgres.getJdbcUrl("postgres", "postgres")
                    username = "postgres"
                    password = "postgres"
                    maximumPoolSize = 2
                }.use { dataSource ->
                    JdbcSchemaTestSupport.applyMigrations(dataSource, fromVersion = 1, throughVersion = 7)
                    seed060Approval(dataSource)

                    JdbcSchemaTestSupport.applyMigrations(dataSource, fromVersion = 8, throughVersion = 13)

                    assertThat(
                        queryString(
                            dataSource,
                            "SELECT status FROM approvals WHERE approval_id = 'release-upgrade-approval'",
                        ),
                    ).isEqualTo("PENDING")
                    assertThat(
                        queryString(
                            dataSource,
                            "SELECT decision_actor_issuer FROM approvals " +
                                "WHERE approval_id = 'release-upgrade-approval'",
                        ),
                    ).isNull()

                    insertCurrentAttemptAndScope(dataSource)
                    insertCurrentWorkloadRegistration(dataSource)
                    insertCurrentWorkflowTrace(dataSource)

                    assertThat(queryLong(dataSource, "SELECT count(*) FROM model_attempt_governed_scope")).isEqualTo(1)
                    assertThat(queryLong(dataSource, "SELECT count(*) FROM tramai_workload_registration")).isEqualTo(1)
                    assertThat(queryLong(dataSource, "SELECT count(*) FROM workflow_trace_events")).isEqualTo(1)
                }
        } finally {
            postgres.close()
        }
    }

    private fun seed060Approval(dataSource: HikariDataSource) {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    "INSERT INTO approvals (approval_id, status) " +
                        "VALUES ('release-upgrade-approval', 'PENDING')",
                )
            }
        }
    }

    private fun insertCurrentAttemptAndScope(dataSource: HikariDataSource) {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    INSERT INTO model_attempt_observations (
                        invocation_id, attempt, provider_id, requested_model,
                        started_at, completed_at, duration_millis, outcome,
                        finish_reason_reported, provenance
                    ) VALUES (
                        'upgrade-invocation', 0, 'local-provider', 'local-model',
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 'SUCCESS', false, 'PROVIDER'
                    )
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    INSERT INTO model_attempt_governed_scope (
                        invocation_id, attempt, workload_id, environment_id,
                        deployment_id, configuration_id, configuration_version
                    ) VALUES (
                        'upgrade-invocation', 0, 'workload', 'production',
                        'deployment', 'configuration', '1'
                    )
                    """.trimIndent(),
                )
            }
        }
    }

    private fun insertCurrentWorkloadRegistration(dataSource: HikariDataSource) {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    INSERT INTO tramai_configuration_revision (configuration_id, configuration_version, fingerprint)
                    VALUES ('configuration', '1', 'sha256:upgrade-smoke')
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    INSERT INTO tramai_workload_registration (
                        workload_id, environment_id, deployment_id, configuration_id,
                        configuration_version, owner, purpose, lifecycle_state, state_version
                    ) VALUES (
                        'workload', 'production', 'deployment', 'configuration',
                        '1', 'release-smoke', 'schema upgrade qualification', 'ACTIVE', 1
                    )
                    """.trimIndent(),
                )
            }
        }
    }

    private fun insertCurrentWorkflowTrace(dataSource: HikariDataSource) {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    INSERT INTO workflow_trace_events (event_id, workflow_run_id, workflow_name, kind, occurred_at)
                    VALUES ('upgrade-trace', 'upgrade-run', 'release-smoke', 'WORKFLOW_STARTED', CURRENT_TIMESTAMP::text)
                    """.trimIndent(),
                )
            }
        }
    }

    private fun queryString(
        dataSource: HikariDataSource,
        sql: String,
    ): String? =
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { resultSet ->
                    check(resultSet.next()) { "Expected one row for query: $sql" }
                    resultSet.getString(1)
                }
            }
        }

    private fun queryLong(
        dataSource: HikariDataSource,
        sql: String,
    ): Long =
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { resultSet ->
                    check(resultSet.next()) { "Expected one row for query: $sql" }
                    resultSet.getLong(1)
                }
            }
        }
}
