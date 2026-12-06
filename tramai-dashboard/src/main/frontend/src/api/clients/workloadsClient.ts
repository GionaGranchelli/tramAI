import type { ControlPlaneResult } from '../types/common'
import type { UpdateWorkloadMetadataInput, TransitionWorkloadLifecycleInput, WorkloadRegistrationView } from '../types/workload'
import type { ControlPlaneTransport } from '../httpTransport'
import { projectObject, requireFields } from '../safeDecode'

const WORKLOAD_FIELDS = ['workloadId', 'configurationId', 'configurationVersion', 'environmentId', 'deploymentId', 'owner', 'purpose', 'lifecycle', 'stateVersion', 'consistency'] as const
const decodeWorkload = (payload: unknown) => {
  requireFields(payload, WORKLOAD_FIELDS)
  const workload = projectObject(payload, WORKLOAD_FIELDS)
  const { lifecycle, stateVersion, consistency, ...textFields } = workload
  if (
    !Object.values(textFields).every(value => typeof value === "string") ||
    (lifecycle !== "ACTIVE" && lifecycle !== "SUSPENDED" && lifecycle !== "RETIRED") ||
    typeof stateVersion !== "number" || !Number.isSafeInteger(stateVersion) || stateVersion < 1 ||
    (consistency !== "AUTHORITATIVE" && consistency !== "PROJECTION")
  ) {
    throw new Error("response-has-invalid-workload-fields")
  }
  return workload
}

export function createWorkloadsClient(transport: ControlPlaneTransport) {
  return {
    listWorkloads(signal?: AbortSignal): Promise<ControlPlaneResult<readonly WorkloadRegistrationView[]>> {
      return transport.request('/control-plane/workloads', { signal, decode: payload => {
        if (!Array.isArray(payload)) throw new Error('response-has-invalid-array')
        return payload.map(decodeWorkload)
      } })
    },
    getWorkloadAuthoritative(
      input: Pick<WorkloadRegistrationView, 'workloadId' | 'environmentId' | 'deploymentId'>,
      signal?: AbortSignal,
    ): Promise<ControlPlaneResult<WorkloadRegistrationView>> {
      return transport.request(workloadPath(input), { signal, decode: decodeWorkload })
    },
    updateWorkloadMetadata(input: UpdateWorkloadMetadataInput, signal?: AbortSignal): Promise<ControlPlaneResult<WorkloadRegistrationView>> {
      if (!Number.isInteger(input.expectedVersion) || input.expectedVersion < 1) {
        return Promise.resolve(preconditionRequired('Valid positive expectedVersion is required'))
      }
      return transport.request(`${workloadPath(input)}/metadata`, {
        method: 'PUT',
        headers: { 'If-Match': `"${input.expectedVersion}"` },
        body: { owner: input.owner, purpose: input.purpose },
        signal,
        decode: decodeWorkload,
      })
    },
    transitionWorkloadLifecycle(input: TransitionWorkloadLifecycleInput, signal?: AbortSignal): Promise<ControlPlaneResult<WorkloadRegistrationView>> {
      if (!Number.isInteger(input.expectedVersion) || input.expectedVersion < 1) {
        return Promise.resolve(preconditionRequired('Valid positive expectedVersion is required'))
      }
      return transport.request(`${workloadPath(input)}/lifecycle`, {
        method: 'PUT',
        headers: { 'If-Match': `"${input.expectedVersion}"` },
        body: { target: input.lifecycle },
        signal,
        decode: decodeWorkload,
      })
    },
  }
}

function workloadPath(input: Pick<WorkloadRegistrationView, 'workloadId' | 'environmentId' | 'deploymentId'>): string {
  return `/control-plane/workloads/${segment(input.workloadId)}/environments/${segment(input.environmentId)}/deployments/${segment(input.deploymentId)}`
}

function segment(value: string): string {
  return encodeURIComponent(value)
}

function preconditionRequired<T>(message: string): ControlPlaneResult<T> {
  return { ok: false, error: { kind: 'PRECONDITION_FAILED', status: 428, reasonCode: 'PRECONDITION_REQUIRED', message } }
}
