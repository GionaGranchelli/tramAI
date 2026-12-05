import type { ControlPlaneResult } from '../types/common'
import type {
  ApprovalControlPlaneResponse,
  ApprovalDecisionInput,
  ApprovalInboxListResponse,
  ApprovalStatusView,
  ApprovalWorkItemView,
} from '../types/approval'
import type { ControlPlaneTransport } from '../httpTransport'
import { projectObject, requireFields } from '../safeDecode'

const INBOX_ITEM_FIELDS = ['approvalId', 'workflowRunId', 'toolName', 'status', 'requestedBy', 'requestedAt', 'expiresAt', 'requiredRole', 'riskLevel', 'subjectType', 'subjectId', 'recommendationType', 'continuationStatus', 'version'] as const
const STATUS_FIELDS = ['approvalId', 'status', 'version', 'requestedBy', 'requestedAt', 'expiresAt', 'decidedBy', 'decidedAt', 'continuationStatus'] as const
const DECISION_FIELDS = ['status', 'approvalId', 'actorId', 'version', 'expectedVersion', 'currentVersion', 'message'] as const

const decodeInboxItem = (payload: unknown) => {
  requireFields(payload, ['approvalId', 'workflowRunId', 'toolName', 'status', 'requestedBy', 'requestedAt', 'expiresAt', 'version'])
  return projectObject(payload, INBOX_ITEM_FIELDS)
}

export interface ApprovalInboxQuery {
  readonly status?: string
  readonly requiredRole?: string
  readonly requestedBy?: string
  readonly expiresBefore?: string
  readonly limit?: number
  readonly cursor?: string
}

export function createApprovalsClient(transport: ControlPlaneTransport) {
  return {
    searchApprovalInbox(query: ApprovalInboxQuery = {}, signal?: AbortSignal): Promise<ControlPlaneResult<ApprovalInboxListResponse>> {
      const params = new URLSearchParams()
      for (const [key, value] of Object.entries(query)) {
        if (value !== undefined) params.set(key, String(value))
      }
      const suffix = params.size > 0 ? `?${params.toString()}` : ''
      return transport.request(`/tramai/sovereign/approvals${suffix}`, { signal, decode: payload => {
        requireFields(payload, ['items'])
        const page = projectObject(payload, ['items', 'nextCursor'])
        if (!Array.isArray(page.items)) throw new Error('response-has-invalid-array')
        return { ...page, items: page.items.map(decodeInboxItem) }
      } })
    },
    getApprovalWorkItem(approvalId: string, signal?: AbortSignal): Promise<ControlPlaneResult<ApprovalWorkItemView>> {
      return transport.request(`/tramai/sovereign/approvals/${encodeURIComponent(approvalId)}/work-item`, { signal, decode: decodeInboxItem })
    },
    getApprovalStatus(approvalId: string, signal?: AbortSignal): Promise<ControlPlaneResult<ApprovalStatusView>> {
      return transport.request(`/tramai/sovereign/approvals/${encodeURIComponent(approvalId)}`, { signal, decode: payload => { requireFields(payload, ['approvalId', 'status', 'version']); return projectObject(payload, STATUS_FIELDS) } })
    },
    approveRequest(approvalId: string, input: ApprovalDecisionInput, signal?: AbortSignal): Promise<ControlPlaneResult<ApprovalControlPlaneResponse>> {
      if (!Number.isInteger(input.expectedVersion) || input.expectedVersion < 0) {
        return Promise.resolve(invalidExpectedVersion())
      }
      return transport.request(`/tramai/sovereign/approvals/${encodeURIComponent(approvalId)}/approve`, {
        method: 'POST',
        body: input,
        signal,
        decode: payload => { requireFields(payload, ['status', 'approvalId']); return projectObject(payload, DECISION_FIELDS) },
      })
    },
    denyRequest(approvalId: string, input: ApprovalDecisionInput, signal?: AbortSignal): Promise<ControlPlaneResult<ApprovalControlPlaneResponse>> {
      if (!Number.isInteger(input.expectedVersion) || input.expectedVersion < 0) {
        return Promise.resolve(invalidExpectedVersion())
      }
      return transport.request(`/tramai/sovereign/approvals/${encodeURIComponent(approvalId)}/deny`, {
        method: 'POST',
        body: input,
        signal,
        decode: payload => { requireFields(payload, ['status', 'approvalId']); return projectObject(payload, DECISION_FIELDS) },
      })
    },
  }
}

function invalidExpectedVersion<T>(): ControlPlaneResult<T> {
  return {
    ok: false,
    error: {
      kind: 'PRECONDITION_FAILED',
      status: 400,
      reasonCode: 'INVALID_PRECONDITION',
      message: 'tramai-approval-invalid-expected-version',
    },
  }
}
