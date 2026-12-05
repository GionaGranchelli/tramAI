export type FactAuthority =
  | 'AUTHORITATIVE_PERSISTED'
  | 'POLICY_AUTHORIZATION_RECORD'
  | 'PRODUCER_DECLARED'
  | 'TELEMETRY'
  | 'NOT_OBSERVED'
  | 'NOT_PRODUCED'
export type FactFreshness = 'CURRENT_AT_VERSION' | 'HISTORICAL' | 'EVENTUAL_KNOWN_LAG' | 'STALE_OR_UNKNOWN' | 'ABSENT'
export type Completeness = 'COMPLETE' | 'GAPS_PRESENT' | 'UNKNOWN'

export interface GovernanceProjectionIdentity {
  readonly workloadId: string
  readonly environmentId: string
  readonly deploymentId: string
  readonly workflowRunId: string | null
}

export interface GovernanceSourceProvenance {
  readonly registrationVersion: number
  readonly auditHeadPosition: number
  readonly auditHeadHash: string | null
  readonly classificationRevision: string
  readonly readConsistency: 'INDEPENDENT_SOURCES'
}

export interface GovernanceCurrencyAssessment {
  readonly registration: 'CURRENT' | 'STALE' | 'UNKNOWN'
  readonly audit: 'CURRENT' | 'STALE' | 'UNKNOWN'
  readonly note: string
}

export interface GovernanceFactSummary {
  readonly authority: FactAuthority
  readonly freshness: FactFreshness
  readonly established: string
  readonly mustNotInfer: readonly string[]
  readonly valuePresent: boolean
  readonly observedVersion: number | null
  readonly sourceVersion: number | null
  readonly watermark: number | null
}

export interface VerifiedStreamRange {
  readonly firstPosition: number
  readonly lastPosition: number
  readonly span: number
}

export interface RawStreamCoverage {
  readonly verifiedRange: VerifiedStreamRange | null
  readonly observedHeadHash: string | null
}

export interface DecisionRecordCoverage {
  readonly completeness: Completeness
  readonly accountedPositions: number
  readonly unrecordedDecisionPositions: readonly number[]
  readonly unclassifiedPositions: readonly number[]
  readonly classificationRevision: string
}

export interface GovernanceDecisionFact {
  readonly kind: string
  readonly fact: GovernanceFactSummary
  readonly rawCoverage: RawStreamCoverage
  readonly recordCoverage: DecisionRecordCoverage
  readonly decision: string | null
  readonly reasonCode: string | null
  readonly boundaryId: string | null
  readonly boundaryStrength: string | null
  readonly duplicatesIgnored: number
  readonly staleIgnored: number
  readonly reasonExposure: 'EXPOSED' | 'NOT_RECORDED' | 'WITHHELD'
}

export interface GovernanceProjectionView {
  readonly identity: GovernanceProjectionIdentity
  readonly formatVersion: string
  readonly materializedAt: string
  readonly provenance: GovernanceSourceProvenance
  readonly currency: GovernanceCurrencyAssessment
  readonly registration: GovernanceFactSummary
  readonly declaredRunIdentity: GovernanceFactSummary
  readonly decisions: readonly GovernanceDecisionFact[]
  readonly telemetry: GovernanceFactSummary
}

export interface GovernanceInspectionResponse {
  readonly status: 'FOUND' | 'NOT_MATERIALIZED' | 'UNSUPPORTED_FORMAT' | 'INVALID_STORED_PROJECTION' | 'SCOPE_MISMATCH'
  readonly workflowRunId: string
  readonly projection?: GovernanceProjectionView
  readonly reasonCode?: string
}
