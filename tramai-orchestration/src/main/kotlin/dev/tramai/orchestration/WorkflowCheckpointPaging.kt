package dev.tramai.orchestration

/** A bounded, deterministic search over checkpoint storage. */
data class WorkflowCheckpointPageQuery(
    val query: String? = null,
    val recoveryState: WorkflowCheckpointRecoveryFilter? = null,
    val offset: Int = 0,
    val limit: Int = 50,
) {
    init {
        require(offset in 0..MAX_PAGE_OFFSET) { "checkpoint page offset out of range" }
        require(limit in 1..MAX_PAGE_SIZE) { "checkpoint page limit out of range" }
        require(query == null || query.length <= MAX_QUERY_LENGTH) { "checkpoint search query is too long" }
    }
}

enum class WorkflowCheckpointRecoveryFilter { NORMAL, REQUIRED }

data class WorkflowCheckpointPage(
    val checkpoints: List<WorkflowCheckpoint>,
    val total: Long,
)

/** Optional indexed or otherwise bounded catalog query, separate from worker-wide scans. */
interface BoundedWorkflowCheckpointCatalog {
    suspend fun findCheckpointPage(query: WorkflowCheckpointPageQuery): WorkflowCheckpointPage
}

/** Returns a bounded catalog only when the backing store supports bounded reads. */
fun boundedCheckpointCatalog(catalog: WorkflowCheckpointCatalog?): BoundedWorkflowCheckpointCatalog? =
    when (catalog) {
        is BoundedWorkflowCheckpointCatalog -> {
            catalog
        }

        is JdbcWorkflowCheckpointStore -> {
            object : BoundedWorkflowCheckpointCatalog {
                override suspend fun findCheckpointPage(query: WorkflowCheckpointPageQuery): WorkflowCheckpointPage =
                    catalog.findCheckpointPage(query)
            }
        }

        else -> {
            null
        }
    }

internal val checkpointPageOrder =
    compareByDescending<WorkflowCheckpoint> { it.savedAtEpochMillis }
        .thenBy { it.workflowName }
        .thenBy { it.workflowId }

internal fun WorkflowCheckpoint.matchesPageQuery(query: WorkflowCheckpointPageQuery): Boolean {
    val search = query.query?.trim().orEmpty()
    val nameMatches = search.isEmpty() || workflowName.contains(search, ignoreCase = true)
    val idMatches = workflowId.contains(search, ignoreCase = true)
    return (nameMatches || idMatches) &&
        when (query.recoveryState) {
            null -> true
            WorkflowCheckpointRecoveryFilter.NORMAL -> recoveryState == WorkflowRecoveryState.Normal
            WorkflowCheckpointRecoveryFilter.REQUIRED -> recoveryState is WorkflowRecoveryState.Required
        }
}

/** The file catalog is too large to scan safely without an index. */
class WorkflowCheckpointPageCapacityException : IllegalStateException("checkpoint-page-capacity-exceeded")

internal class CheckpointPageCollector(
    private val query: WorkflowCheckpointPageQuery,
) {
    private val capacity = query.offset + query.limit
    private val selected = java.util.PriorityQueue<WorkflowCheckpoint>(capacity, checkpointPageOrder.reversed())
    private var total = 0L

    fun accept(checkpoint: WorkflowCheckpoint) {
        if (!checkpoint.matchesPageQuery(query)) return
        total++
        if (selected.size < capacity) {
            selected.add(checkpoint)
        } else if (checkpointPageOrder.compare(checkpoint, selected.peek()) < 0) {
            selected.remove()
            selected.add(checkpoint)
        }
    }

    fun page(): WorkflowCheckpointPage =
        WorkflowCheckpointPage(
            selected.toList().sortedWith(checkpointPageOrder).drop(query.offset),
            total,
        )
}

private const val MAX_PAGE_OFFSET = 10_000
private const val MAX_PAGE_SIZE = 100
private const val MAX_QUERY_LENGTH = 200
