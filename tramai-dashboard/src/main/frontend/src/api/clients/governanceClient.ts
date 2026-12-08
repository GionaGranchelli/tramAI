import type { ControlPlaneResult, GovernedRunScope } from '../types/common'
import type { GovernanceInspectionResponse } from '../types/governance'
import type { ControlPlaneTransport } from '../httpTransport'
import { projectGovernanceProjection, projectObject, requireFields } from '../safeDecode'

export function createGovernanceClient(transport: ControlPlaneTransport) {
  return {
    getGovernanceProjection(workflowRunId: string, scope: GovernedRunScope, signal?: AbortSignal): Promise<ControlPlaneResult<GovernanceInspectionResponse>> {
      if (!validGovernedScope(workflowRunId, scope)) return Promise.resolve(badScope())
      return transport.request(`/tramai/sovereign/governance/runs/${encodeURIComponent(workflowRunId)}?${scopeQuery(scope)}`, { signal, decode: payload => {
        requireFields(payload, ['status', 'workflowRunId'])
        const response = projectObject(payload, ['status', 'workflowRunId', 'projection', 'reasonCode'])
        if (response.status === 'FOUND') requireFields(response, ['projection'])
        return { ...response, ...(response.projection !== undefined ? { projection: projectGovernanceProjection(response.projection) } : {}) }
      } })
    },
  }
}

export function validGovernedScope(workflowRunId: string, scope: GovernedRunScope): boolean {
  return [workflowRunId, scope.workloadId, scope.environmentId, scope.deploymentId, scope.configurationId, scope.configurationVersion]
    .every(value => value.trim().length > 0)
}

export function scopeQuery(scope: GovernedRunScope): string {
  const params = new URLSearchParams({
    workloadId: scope.workloadId,
    environmentId: scope.environmentId,
    deploymentId: scope.deploymentId,
    configurationId: scope.configurationId,
    configurationVersion: scope.configurationVersion,
  })
  return params.toString()
}

function badScope<T>(): ControlPlaneResult<T> {
  return { ok: false, error: { kind: 'BAD_REQUEST', status: 400, reasonCode: 'invalid-governance-query-scope', message: 'invalid-governance-query-scope' } }
}
