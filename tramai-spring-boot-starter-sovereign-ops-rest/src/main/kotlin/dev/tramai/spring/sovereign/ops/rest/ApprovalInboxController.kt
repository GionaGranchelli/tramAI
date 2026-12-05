package dev.tramai.spring.sovereign.ops.rest

import dev.tramai.core.operator.OperatorCapability
import dev.tramai.spring.sovereign.ops.OperatorAuthority
import dev.tramai.spring.sovereign.ops.inbox.ApprovalInboxPage
import dev.tramai.spring.sovereign.ops.inbox.ApprovalInboxQuery
import dev.tramai.spring.sovereign.ops.inbox.ApprovalInboxQueryService
import dev.tramai.spring.sovereign.ops.inbox.ApprovalInboxWorkItem
import kotlinx.coroutines.runBlocking
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.time.Instant

/**
 * Preview REST inbox API for approval work queues.
 *
 * Disabled by default — enable via `tramai.sovereign.ops.rest-control-plane-enabled=true`.
 */
@RestController
@RequestMapping("\${tramai.sovereign.ops.rest.base-path:/tramai/sovereign/approvals}")
@ConditionalOnProperty(
    prefix = "tramai.sovereign.ops",
    name = ["rest-control-plane-enabled"],
    havingValue = "true",
)
@ConditionalOnBean(ApprovalInboxQueryService::class)
class ApprovalInboxController(
    private val queryService: ApprovalInboxQueryService,
) {
    @GetMapping
    @Suppress("LongParameterList") // Spring binds these query parameters independently.
    fun search(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) requiredRole: String?,
        @RequestParam(required = false) requestedBy: String?,
        @RequestParam(required = false) expiresBefore: Instant?,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(required = false) cursor: String?,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> =
        runBlocking {
            if (!authority.mayInspectApprovals()) return@runBlocking capabilityDenied()
            if (limit < 1 || limit > 100) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "approval-inbox-limit-out-of-range")
            }
            val query =
                ApprovalInboxQuery(
                    status =
                        try {
                            status?.let {
                                dev.tramai.core.approval.ApprovalStatus
                                    .valueOf(it)
                            }
                                ?: dev.tramai.core.approval.ApprovalStatus.PENDING
                        } catch (e: IllegalArgumentException) {
                            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid-approval-inbox-status")
                        },
                    requiredRole =
                        requiredRole?.let {
                            try {
                                dev.tramai.core.approval.gateway
                                    .ApproverRole(it)
                            } catch (e: IllegalArgumentException) {
                                throw ResponseStatusException(
                                    HttpStatus.BAD_REQUEST,
                                    "invalid-approval-inbox-required-role",
                                )
                            }
                        },
                    requestedBy = requestedBy,
                    expiresBefore = expiresBefore,
                    limit = limit,
                    cursor = cursor,
                )
            try {
                ResponseEntity.ok(queryService.search(query).toListResponse())
            } catch (e: IllegalArgumentException) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid-approval-inbox-request", e)
            }
        }

    @GetMapping("/{approvalId}/work-item")
    fun getWorkItem(
        @PathVariable approvalId: String,
        authority: OperatorAuthority,
    ): ResponseEntity<Any> =
        runBlocking {
            if (!authority.mayInspectApprovals()) return@runBlocking capabilityDenied()
            val item =
                queryService.getWorkItem(
                    parseOrBadRequest {
                        dev.tramai.core.approval.gateway
                            .ApprovalId(approvalId)
                    },
                ) ?: return@runBlocking ResponseEntity.notFound().build()
            ResponseEntity.ok<Any>(item.toWorkItemResponse())
        }
}

private fun OperatorAuthority.mayInspectApprovals(): Boolean =
    holds(OperatorCapability.INSPECT_GOVERNANCE) || holds(OperatorCapability.DECIDE_APPROVAL)

private fun capabilityDenied(): ResponseEntity<Any> =
    ResponseEntity.status(HttpStatus.FORBIDDEN).body(CapabilityDeniedResponse("UNAUTHORIZED", "missing-capability"))

internal data class CapabilityDeniedResponse(
    val status: String,
    val message: String,
)

private fun ApprovalInboxPage.toListResponse(): ApprovalInboxListResponse =
    ApprovalInboxListResponse(
        items = items.map(ApprovalInboxWorkItem::toItemResponse),
        nextCursor = nextCursor,
    )

private fun ApprovalInboxWorkItem.toItemResponse(): ApprovalInboxItemResponse =
    ApprovalInboxItemResponse(
        approvalId = approvalId.value,
        workflowRunId = workflowRunId,
        toolName = toolName,
        status = status.name,
        requestedBy = requestedBy,
        requestedAt = requestedAt,
        expiresAt = expiresAt,
        requiredRole = requiredRole?.value,
        riskLevel = riskLevel,
        subjectType = subjectType,
        subjectId = subjectId,
        recommendationType = recommendationType,
        continuationStatus = continuationStatus?.name,
        version = version,
    )

private fun ApprovalInboxWorkItem.toWorkItemResponse(): ApprovalWorkItemResponse =
    ApprovalWorkItemResponse(
        approvalId = approvalId.value,
        workflowRunId = workflowRunId,
        toolName = toolName,
        status = status.name,
        requestedBy = requestedBy,
        requestedAt = requestedAt,
        expiresAt = expiresAt,
        requiredRole = requiredRole?.value,
        riskLevel = riskLevel,
        subjectType = subjectType,
        subjectId = subjectId,
        recommendationType = recommendationType,
        continuationStatus = continuationStatus?.name,
        version = version,
    )
