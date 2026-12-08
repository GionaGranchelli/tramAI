export type WorkloadLifecycleState = 'ACTIVE' | 'SUSPENDED' | 'RETIRED'
export type QueryConsistency = 'AUTHORITATIVE' | 'PROJECTION'

export interface WorkloadRegistrationView {
  readonly workloadId: string
  readonly configurationId: string
  readonly configurationVersion: string
  readonly environmentId: string
  readonly deploymentId: string
  readonly owner: string
  readonly purpose: string
  readonly lifecycle: WorkloadLifecycleState
  readonly stateVersion: number
  readonly consistency: QueryConsistency
}

export interface UpdateWorkloadMetadataInput {
  readonly workloadId: string
  readonly environmentId: string
  readonly deploymentId: string
  readonly expectedVersion: number
  readonly owner: string
  readonly purpose: string
}

export interface TransitionWorkloadLifecycleInput {
  readonly workloadId: string
  readonly environmentId: string
  readonly deploymentId: string
  readonly expectedVersion: number
  readonly lifecycle: WorkloadLifecycleState
}
