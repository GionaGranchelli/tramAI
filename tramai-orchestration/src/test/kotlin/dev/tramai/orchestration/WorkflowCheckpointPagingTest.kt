package dev.tramai.orchestration

import kotlinx.coroutines.runBlocking
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

class WorkflowCheckpointPagingTest {
    @TempDir
    lateinit var tempDirectory: Path

    private fun stores(): List<WorkflowCheckpointStore> {
        val dataSource = JdbcDataSource().apply { setURL("jdbc:h2:mem:paging_${System.nanoTime()};DB_CLOSE_DELAY=-1") }
        val jdbc = JdbcWorkflowCheckpointStore(dataSource)
        dataSource.connection.use { connection ->
            connection.createStatement().use { it.execute(jdbc.createTableSql()) }
        }
        return listOf(
            InMemoryWorkflowCheckpointStore(),
            jdbc,
            FileWorkflowCheckpointStore(tempDirectory.resolve("checkpoints")),
        )
    }

    @Test
    fun `bounded stores filter order and paginate without changing exact totals`() =
        runBlocking<Unit> {
            for (store in stores()) {
                val required =
                    WorkflowRecoveryState.Required(
                        WorkflowRecoveryRecord(
                            WorkflowRecoveryReason.NON_REPLAYABLE_OUTCOME_UNKNOWN,
                            "step",
                            "attempt",
                            "worker",
                            1,
                        ),
                    )
                val checkpoints =
                    listOf(
                        WorkflowCheckpoint("expense", "run-a", 0, 0, null, "{}", savedAtEpochMillis = 100),
                        WorkflowCheckpoint(
                            "expense",
                            "run-b",
                            0,
                            0,
                            null,
                            "{}",
                            savedAtEpochMillis = 200,
                            recoveryState = required,
                        ),
                        WorkflowCheckpoint("claim_100%", "run-c", 0, 0, null, "{}", savedAtEpochMillis = 200),
                    )
                checkpoints.forEach { store.save(it, null) }
                val catalog = requireNotNull(boundedCheckpointCatalog(store as WorkflowCheckpointCatalog))
                val first = catalog.findCheckpointPage(WorkflowCheckpointPageQuery(limit = 2))
                assertEquals(3L, first.total)
                assertEquals(listOf("run-c", "run-b"), first.checkpoints.map { it.workflowId })
                val second = catalog.findCheckpointPage(WorkflowCheckpointPageQuery(offset = 2, limit = 2))
                assertEquals(3L, second.total)
                assertEquals(listOf("run-a"), second.checkpoints.map { it.workflowId })
                assertEquals(
                    listOf(
                        "run-b",
                    ),
                    catalog
                        .findCheckpointPage(
                            WorkflowCheckpointPageQuery(recoveryState = WorkflowCheckpointRecoveryFilter.REQUIRED),
                        ).checkpoints
                        .map {
                            it.workflowId
                        },
                )
                assertEquals(
                    listOf("run-c"),
                    catalog
                        .findCheckpointPage(
                            WorkflowCheckpointPageQuery(query = "_100%"),
                        ).checkpoints
                        .map { it.workflowId },
                )
                assertEquals(0L, catalog.findCheckpointPage(WorkflowCheckpointPageQuery(query = "missing")).total)
            }
        }

    @Test
    fun `empty JDBC page still reports matching total`() =
        runBlocking<Unit> {
            val store = stores()[1]
            store.save(WorkflowCheckpoint("expense", "run-a", 0, 0, null, "{}"), null)
            val catalog = requireNotNull(boundedCheckpointCatalog(store as WorkflowCheckpointCatalog))
            val page = catalog.findCheckpointPage(WorkflowCheckpointPageQuery(offset = 99))
            assertEquals(1L, page.total)
            assertEquals(emptyList<WorkflowCheckpoint>(), page.checkpoints)
        }

    @Test
    fun `file catalog refuses to scan beyond the entry safety limit`() {
        val buildDirectory = Path.of("build").toAbsolutePath()
        Files.createDirectories(buildDirectory)
        val root = Files.createTempDirectory(buildDirectory, "checkpoint-page-limit-")
        try {
            repeat(10_000) { Files.createDirectory(root.resolve("entry-$it")) }
            val store = FileWorkflowCheckpointStore(root)
            assertThrows(WorkflowCheckpointPageCapacityException::class.java) {
                runBlocking { store.findCheckpointPage(WorkflowCheckpointPageQuery()) }
            }
        } finally {
            Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
        }
    }

    @Test
    fun `page requests reject oversized offsets and limits`() {
        assertThrows(IllegalArgumentException::class.java) { WorkflowCheckpointPageQuery(limit = 101) }
        assertThrows(IllegalArgumentException::class.java) { WorkflowCheckpointPageQuery(offset = 10_001) }
        assertThrows(IllegalArgumentException::class.java) { WorkflowCheckpointPageQuery(query = "x".repeat(201)) }
    }
}
