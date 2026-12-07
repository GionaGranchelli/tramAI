import { describe, expect, it, vi } from 'vitest'
import type { ControlPlaneResult, WorkflowCancellationResponse } from '../api'
import { useRunCancellation } from './useRunCancellation'

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(r => { resolve = r })
  return { promise, resolve }
}

describe('useRunCancellation', () => {
  it('rejects blank targets, path traversal, negative/null revisions, and blank reason locally', async () => {
    const cancelWorkflowRun = vi.fn()
    const cancel = useRunCancellation({ cancelWorkflowRun })

    expect(await cancel.submitCancellation({ workflowName: '  ', runId: 'run-1', expectedRevision: 0, reason: 'stop' })).toBe(false)
    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: '..', expectedRevision: 0, reason: 'stop' })).toBe(false)
    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: null, reason: 'stop' })).toBe(false)
    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: -1, reason: 'stop' })).toBe(false)
    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 0, reason: '   ' })).toBe(false)
    expect(cancelWorkflowRun).not.toHaveBeenCalled()
  })

  it('prevents concurrent duplicate submissions and trims fields', async () => {
    const pending = deferred<ControlPlaneResult<WorkflowCancellationResponse>>()
    const cancelWorkflowRun = vi.fn(() => pending.promise)
    const cancel = useRunCancellation({ cancelWorkflowRun })

    const first = cancel.submitCancellation({
      workflowName: ' claims-flow ',
      runId: ' run-7 ',
      expectedRevision: 3,
      reason: ' Operator requested halt ',
      correlationId: ' corr-9 ',
    })
    expect(await cancel.submitCancellation({
      workflowName: 'claims-flow',
      runId: 'run-7',
      expectedRevision: 3,
      reason: 'dup',
    })).toBe(false)
    expect(cancelWorkflowRun).toHaveBeenCalledTimes(1)
    expect(cancelWorkflowRun).toHaveBeenCalledWith({
      workflowName: 'claims-flow',
      runId: 'run-7',
      expectedRevision: 3,
      reason: 'Operator requested halt',
      correlationId: 'corr-9',
    })

    pending.resolve({
      ok: true,
      data: {
        status: 'CANCELLED',
        workflowName: 'claims-flow',
        runId: 'run-7',
        revision: 4,
        expectedRevision: 3,
        currentRevision: 4,
        cancelledBy: 'op@example.com',
        cancelledAtEpochMillis: 1700000000000,
        alreadyCancelled: true,
        message: null,
      },
    })
    expect(await first).toBe(true)
    expect(cancel.result.value?.alreadyCancelled).toBe(true)
  })

  it('surfaces STALE revisions, 403 refusal codes, and 404', async () => {
    const cancelWorkflowRun = vi.fn()
      .mockResolvedValueOnce({
        ok: false,
        error: { kind: 'PRECONDITION_FAILED', status: 409, reasonCode: 'STALE', expectedRevision: 2, currentRevision: 5, message: 'stale' },
      })
      .mockResolvedValueOnce({
        ok: false,
        error: { kind: 'UNAUTHORIZED', status: 403, reasonCode: 'workflow-policy-unavailable', message: 'Forbidden' },
      })
      .mockResolvedValueOnce({
        ok: false,
        error: { kind: 'NOT_FOUND', status: 404, reasonCode: 'NOT_FOUND', message: 'missing' },
      })

    const cancel = useRunCancellation({ cancelWorkflowRun })
    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 2, reason: 'halt' })).toBe(false)
    expect(cancel.error.value).toContain('expected 2, current 5')

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 5, reason: 'halt' })).toBe(false)
    expect(cancel.error.value).toContain('workflow-policy-unavailable')

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 5, reason: 'halt' })).toBe(false)
    expect(cancel.error.value).toBe('Workflow run not found.')
  })

  it.each([1.5, Number.NaN, Number.MAX_SAFE_INTEGER + 1])(
    'rejects non-integer or unsafe expectedRevision %s locally',
    async expectedRevision => {
      const cancelWorkflowRun = vi.fn()
      const cancel = useRunCancellation({ cancelWorkflowRun })

      expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision, reason: 'halt' })).toBe(false)
      expect(cancelWorkflowRun).not.toHaveBeenCalled()
      expect(cancel.error.value).toBe('Provide a non-negative integer expected revision.')
    },
  )

  it('omits blank or undefined correlationId from payload', async () => {
    const cancelWorkflowRun = vi.fn(async (_input: unknown) => ({
      ok: true as const,
      data: {
        status: 'CANCELLED',
        workflowName: 'wf',
        runId: 'run-1',
        revision: 1,
        expectedRevision: 0,
        currentRevision: 1,
        cancelledBy: 'op@example.com',
        cancelledAtEpochMillis: 1700000000000,
        alreadyCancelled: false,
        message: null,
      },
    }))
    const cancel = useRunCancellation({ cancelWorkflowRun })

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 0, reason: 'halt', correlationId: '   ' })).toBe(true)
    expect(cancelWorkflowRun).toHaveBeenCalledWith({
      workflowName: 'wf',
      runId: 'run-1',
      expectedRevision: 0,
      reason: 'halt',
    })
    expect(cancelWorkflowRun.mock.calls[0]?.[0]).not.toHaveProperty('correlationId')

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 1, reason: 'halt' })).toBe(true)
    expect(cancelWorkflowRun.mock.calls[1]?.[0]).not.toHaveProperty('correlationId')
  })

  it('maps 401, 409 DOMAIN_CONFLICT, and 503 errors', async () => {
    const cancelWorkflowRun = vi.fn()
      .mockResolvedValueOnce({
        ok: false,
        error: { kind: 'UNAUTHENTICATED', status: 401, message: 'Unauthorized' },
      })
      .mockResolvedValueOnce({
        ok: false,
        error: { kind: 'DOMAIN_CONFLICT', status: 409, reasonCode: 'ALREADY_COMPLETED', message: 'conflict' },
      })
      .mockResolvedValueOnce({
        ok: false,
        error: { kind: 'TRANSPORT_ERROR', status: 503, message: 'Down' },
      })

    const cancel = useRunCancellation({ cancelWorkflowRun })

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 0, reason: 'halt' })).toBe(false)
    expect(cancel.error.value).toBe('Sign in through the host application to continue.')

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 0, reason: 'halt' })).toBe(false)
    expect(cancel.error.value).toBe('Workflow run cancellation rejected (ALREADY_COMPLETED).')

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 0, reason: 'halt' })).toBe(false)
    expect(cancel.error.value).toBe('Control-plane service is unavailable.')
  })

  it('handles rejected cancelWorkflowRun promise', async () => {
    const cancelWorkflowRun = vi.fn(async () => {
      throw new Error('network error')
    })
    const cancel = useRunCancellation({ cancelWorkflowRun })

    expect(await cancel.submitCancellation({ workflowName: 'wf', runId: 'run-1', expectedRevision: 0, reason: 'halt' })).toBe(false)
    expect(cancel.submitting.value).toBe(false)
    expect(cancel.error.value).toBe('Could not cancel workflow run.')
  })
})
