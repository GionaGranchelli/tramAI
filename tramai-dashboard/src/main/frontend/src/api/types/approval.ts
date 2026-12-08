export interface ApprovalInboxItemView {
  readonly approvalId: string
  readonly workflowRunId: string
  readonly toolName: string
  readonly status: string
  readonly requestedBy: string
  readonly requestedAt: string
  readonly expiresAt: string
  readonly requiredRole: string | null
  readonly riskLevel: string | null
  readonly subjectType: string | null
  readonly subjectId: string | null
  readonly recommendationType: string | null
  readonly continuationStatus: string | null
  readonly version: number
}

export interface ApprovalInboxListResponse {
  readonly items: readonly ApprovalInboxItemView[]
  readonly nextCursor: string | null
}

export interface ApprovalWorkItemView extends ApprovalInboxItemView {}

export interface ApprovalStatusView {
  readonly approvalId: string
  readonly status: string
  readonly version: number
  readonly requestedBy: string
  readonly requestedAt: string
  readonly expiresAt: string
  readonly decidedBy: string | null
  readonly decidedAt: string | null
  readonly continuationStatus: string | null
}

export interface ApprovalDecisionInput {
  readonly expectedVersion: number
  readonly comment?: string
  readonly correlationId?: string
}

export interface ApprovalControlPlaneResponse {
  readonly status: string
  readonly approvalId: string
  readonly actorId: string | null
  readonly version: number | null
  readonly expectedVersion: number | null
  readonly currentVersion: number | null
  readonly message: string | null
}
