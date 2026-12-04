export interface GovernedRunScope {
  readonly workloadId: string
  readonly environmentId: string
  readonly deploymentId: string
  readonly configurationId: string
  readonly configurationVersion: string
}

export interface WorkloadDeploymentIdentity extends GovernedRunScope {}

export type ControlPlaneError =
  | { readonly kind: 'UNAUTHENTICATED'; readonly status: 401; readonly message: string }
  | { readonly kind: 'UNAUTHORIZED'; readonly status: 403; readonly reasonCode: string; readonly message: string }
  | { readonly kind: 'NOT_FOUND'; readonly status: 404; readonly reasonCode: string; readonly message: string }
  | {
      readonly kind: 'PRECONDITION_FAILED'
      readonly status: 400 | 409 | 412 | 428
      readonly reasonCode: 'STALE' | 'PRECONDITION_REQUIRED' | 'INVALID_PRECONDITION'
      readonly expectedVersion?: number
      readonly currentVersion?: number
      readonly expectedRevision?: number
      readonly currentRevision?: number
      readonly message: string
    }
  | { readonly kind: 'DOMAIN_CONFLICT'; readonly status: 409; readonly reasonCode: string; readonly message: string }
  | { readonly kind: 'BAD_REQUEST'; readonly status: 400; readonly reasonCode: string; readonly message: string }
  | { readonly kind: 'TRANSPORT_ERROR'; readonly status: number; readonly message: string }

export type ControlPlaneResult<T> =
  | { readonly ok: true; readonly data: T; readonly etag?: string }
  | { readonly ok: false; readonly error: ControlPlaneError }

export interface ProblemDetail {
  readonly type?: string
  readonly title?: string
  readonly status?: number
  readonly detail?: string
  readonly instance?: string
  readonly expectedVersion?: number
  readonly currentVersion?: number
  readonly expectedRevision?: number
  readonly currentRevision?: number
}
