export interface CancelWorkflowRunInput {
  readonly workflowName: string
  readonly runId: string
  readonly expectedRevision: number
  readonly reason: string
  readonly correlationId?: string
}

export interface WorkflowCancellationResponse {
  readonly status: string
  readonly workflowName: string
  readonly runId: string
  readonly revision: number | null
  readonly expectedRevision: number | null
  readonly currentRevision: number | null
  readonly cancelledBy: string | null
  readonly cancelledAtEpochMillis: number | null
  readonly alreadyCancelled: boolean
  readonly message: string | null
}
