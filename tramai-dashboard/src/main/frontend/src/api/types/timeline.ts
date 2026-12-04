import type { GovernanceProjectionView } from './governance'

export type AttemptHistoryState = 'RECORDED' | 'EMPTY' | 'UNINSTRUMENTED'
export type CorrelationEvidence = 'SAME_WORKFLOW_RUN' | 'NONE'

export interface ModelAttemptObservation {
  readonly invocationId: string
  readonly attempt: number
  readonly workflowRunId: string | null
  readonly correlationId: string | null
  readonly routeIndex: number | null
  readonly providerId: string
  readonly requestedModel: string
  readonly reportedModel: string | null
  readonly startedAt: string
  readonly completedAt: string
  readonly durationMillis: number
  readonly outcome: string
  readonly failureCategory: string | null
  readonly finishReason: string | null
  readonly finishReasonReported: boolean
  readonly inputTokens: number | null
  readonly outputTokens: number | null
  readonly thinkingTokens: number | null
  readonly provenance: 'OBSERVED_IN_PROCESS'
}

export interface InvocationTimeline {
  readonly invocationId: string
  readonly correlationId: string | null
  readonly attempts: readonly ModelAttemptObservation[]
  readonly finalOutcome: string
}

export interface ObservedUsage {
  readonly attemptsCounted: number
  readonly duplicatesIgnored: number
  readonly attemptsWithoutUsage: number
  readonly inputTokens: number | null
  readonly outputTokens: number | null
  readonly thinkingTokens: number | null
}

export type GovernanceSection =
  | { readonly type: 'NotQueried' | 'NotConfigured' | 'NotMaterialized' }
  | { readonly type: 'UnsupportedFormat' | 'InvalidStoredProjection'; readonly reason: string }
  | { readonly type: 'Snapshot'; readonly view: GovernanceProjectionView; readonly decisionKinds: readonly string[] }

export interface SemanticTimeline {
  readonly workflowRunId: string
  readonly history: AttemptHistoryState
  readonly invocations: readonly InvocationTimeline[]
  readonly usage: ObservedUsage | null
  readonly governance: GovernanceSection
  readonly correlation: CorrelationEvidence
  readonly firstAttemptAt: string | null
}

export interface SemanticTimelineResponse {
  readonly status: 'FOUND' | 'NOT_MATERIALIZED' | 'NOT_AVAILABLE' | 'UNSUPPORTED_FORMAT' | 'INVALID_STORED_PROJECTION' | 'SCOPE_MISMATCH'
  readonly workflowRunId: string
  readonly timeline?: SemanticTimeline
  readonly reasonCode?: string
}
