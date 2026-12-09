import type { ControlPlaneResult, GovernedRunScope } from '../types/common'
import type { ForensicReconstructionResponse } from '../types/reconstruction'
import type { SemanticTimelineResponse } from '../types/timeline'
import type { ControlPlaneTransport } from '../httpTransport'
import { scopeQuery, validGovernedScope } from './governanceClient'
import { projectObject, projectReconstruction, projectTimeline, requireFields } from '../safeDecode'

export function createTimelineClient(transport: ControlPlaneTransport) {
  return {
    getSemanticTimeline(workflowRunId: string, scope: GovernedRunScope, signal?: AbortSignal): Promise<ControlPlaneResult<SemanticTimelineResponse>> {
      if (!validGovernedScope(workflowRunId, scope)) return Promise.resolve(badScope())
      return transport.request(`/tramai/sovereign/governance/runs/${encodeURIComponent(workflowRunId)}/timeline?${scopeQuery(scope)}`, { signal, decode: payload => {
        requireFields(payload, ['status', 'workflowRunId'])
        const response = projectObject(payload, ['status', 'workflowRunId', 'timeline', 'reasonCode'])
        if (response.status === 'FOUND') requireFields(response, ['timeline'])
        return { ...response, ...(response.timeline !== undefined ? { timeline: projectTimeline(response.timeline) } : {}) }
      } })
    },
    getForensicReconstruction(workflowRunId: string, scope: GovernedRunScope, signal?: AbortSignal): Promise<ControlPlaneResult<ForensicReconstructionResponse>> {
      if (!validGovernedScope(workflowRunId, scope)) return Promise.resolve(badScope())
      return transport.request(`/tramai/sovereign/governance/runs/${encodeURIComponent(workflowRunId)}/reconstruction?${scopeQuery(scope)}`, { signal, decode: payload => {
        requireFields(payload, ['status', 'workflowRunId'])
        const response = projectObject(payload, ['status', 'workflowRunId', 'reconstruction', 'reasonCode'])
        if (response.status === 'RECONSTRUCTED') requireFields(response, ['reconstruction'])
        return { ...response, ...(response.reconstruction !== undefined ? { reconstruction: projectReconstruction(response.reconstruction) } : {}) }
      } })
    },
  }
}

function badScope<T>(): ControlPlaneResult<T> {
  return { ok: false, error: { kind: 'BAD_REQUEST', status: 400, reasonCode: 'invalid-governance-query-scope', message: 'invalid-governance-query-scope' } }
}
