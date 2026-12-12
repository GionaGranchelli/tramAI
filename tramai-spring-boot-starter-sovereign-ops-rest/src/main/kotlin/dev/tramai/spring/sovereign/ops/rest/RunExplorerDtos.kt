package dev.tramai.spring.sovereign.ops.rest

/** Summary projection of one workflow run for the Studio Run Explorer. */
internal data class RunExplorerSummaryDto(
    val workflowRunId: String,
    val workflowName: String,
    val recoveryState: String,
    val nextStepIndex: Int,
    val stepExecutions: Int,
    val lastCompletedStepName: String?,
    val savedAtEpochMillis: Long,
    val workloadId: String? = null,
    val environmentId: String? = null,
    val deploymentId: String? = null,
    val configurationId: String? = null,
    val configurationVersion: String? = null,
)

/** Response envelope for `GET /tramai/sovereign/runs`. */
internal data class RunExplorerResponse(
    val status: String,
    val runs: List<RunExplorerSummaryDto>,
    val total: Long,
    val offset: Int = 0,
)
