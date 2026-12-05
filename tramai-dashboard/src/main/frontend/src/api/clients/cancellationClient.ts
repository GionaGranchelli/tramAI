import type { ControlPlaneResult } from '../types/common'
import type { CancelWorkflowRunInput, WorkflowCancellationResponse } from '../types/cancellation'
import type { ControlPlaneTransport } from '../httpTransport'
import { projectObject, requireFields } from '../safeDecode'

export function createCancellationClient(transport: ControlPlaneTransport) {
  return {
    cancelWorkflowRun(input: CancelWorkflowRunInput, signal?: AbortSignal): Promise<ControlPlaneResult<WorkflowCancellationResponse>> {
      if (!input.workflowName.trim() || !input.runId.trim()) {
        return Promise.resolve(badRequest('tramai-cancellation-blank-target'))
      }
      if (!Number.isInteger(input.expectedRevision) || input.expectedRevision < 0) {
        return Promise.resolve(invalidRevision())
      }
      if (!input.reason || input.reason.trim().length === 0) {
        return Promise.resolve(badRequest('tramai-cancellation-blank-reason'))
      }
      const { workflowName, runId, expectedRevision, reason, correlationId } = input
      return transport.request(`/tramai/sovereign/workflows/${encodeURIComponent(workflowName)}/runs/${encodeURIComponent(runId)}/cancel`, {
        method: 'POST',
        body: { expectedRevision, reason, correlationId },
        signal,
        decode: payload => (requireFields(payload, ['status', 'workflowName', 'runId', 'alreadyCancelled']), projectObject(payload, ['status', 'workflowName', 'runId', 'revision', 'expectedRevision', 'currentRevision', 'cancelledBy', 'cancelledAtEpochMillis', 'alreadyCancelled', 'message'])),
      })
    },
  }
}

function invalidRevision<T>(): ControlPlaneResult<T> {
  return {
    ok: false,
    error: {
      kind: 'PRECONDITION_FAILED',
      status: 400,
      reasonCode: 'INVALID_PRECONDITION',
      message: 'tramai-cancellation-invalid-expected-revision',
    },
  }
}

function badRequest<T>(reasonCode: string): ControlPlaneResult<T> {
  return { ok: false, error: { kind: 'BAD_REQUEST', status: 400, reasonCode, message: reasonCode } }
}
