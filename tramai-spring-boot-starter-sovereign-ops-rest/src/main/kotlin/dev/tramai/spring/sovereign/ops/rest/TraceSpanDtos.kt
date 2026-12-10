package dev.tramai.spring.sovereign.ops.rest

/** Single execution span in the hierarchical run trace. */
internal data class TraceSpanDto(
    val spanId: String,
    val parentSpanId: String?,
    val kind: String,
    val name: String,
    val status: String,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val durationMillis: Long? = null,
    val metadata: Map<String, String> = emptyMap(),
)

/** Causal or retry edge between two trace spans. */
internal data class TraceEdgeDto(
    val fromSpanId: String,
    val toSpanId: String,
    val kind: String,
    val label: String? = null,
)

/** Response envelope for `GET /tramai/sovereign/governance/runs/{workflowRunId}/spans`. */
internal data class TraceSpanResponse(
    val status: String,
    val workflowRunId: String,
    val spans: List<TraceSpanDto> = emptyList(),
    val edges: List<TraceEdgeDto> = emptyList(),
    val reasonCode: String? = null,
)
