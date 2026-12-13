import type { SemanticTimeline } from './timeline'

export type ReconstructionStatus = 'SUPPORTED' | 'PARTIAL' | 'UNSUPPORTED'
export type ReconstructionLimitation =
  | 'GOVERNANCE_NOT_OBSERVED'
  | 'GOVERNANCE_SOURCE_REFUSED'
  | 'ATTEMPTS_UNINSTRUMENTED'
  | 'HISTORICAL_CONFIGURATION_NOT_RECORDED'
  | 'HISTORICAL_CONFIGURATION_SCOPE_UNAVAILABLE'
  | 'HISTORICAL_CONFIGURATION_UNVERIFIED'
  | 'EXECUTION_NOT_ESTABLISHED'
  | 'USAGE_UNKNOWN'
  | 'CORRELATION_UNRESOLVED'

export type HistoricalConfigurationReference =
  | { readonly type: 'NotRecorded' }
  | { readonly type: 'Unavailable' }
  | {
      readonly type: 'Recorded'
      readonly configuration: { readonly id: string; readonly version: string } | null
      readonly policyVersion: string | null
      readonly workflowDigest: string | null
    }

export interface ReconstructionRequest {
  readonly timeline: {
    readonly workflowRunId: string
    readonly governanceScope: {
      readonly workloadId: string
      readonly environmentId: string
      readonly deploymentId: string
      readonly workflowRunId: string | null
    } | null
  }
  readonly historicalConfiguration: HistoricalConfigurationReference
}

export interface ReconstructionResult {
  readonly request: ReconstructionRequest
  readonly timeline: SemanticTimeline
  readonly governance: SemanticTimeline['governance']
  readonly attempts: SemanticTimeline['history']
  readonly historicalConfiguration: HistoricalConfigurationReference
  readonly status: ReconstructionStatus
  readonly limitations: readonly ReconstructionLimitation[]
}

export interface ForensicReconstructionResponse {
  readonly status: 'RECONSTRUCTED' | 'SCOPE_MISMATCH' | 'NOT_AVAILABLE' | 'UNSUPPORTED_FORMAT' | 'INVALID_STORED_PROJECTION'
  readonly workflowRunId: string
  readonly reconstruction?: ReconstructionResult
  readonly reasonCode?: string
}
