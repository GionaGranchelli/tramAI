import { effectScope, nextTick } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { ControlPlaneError, ControlPlaneResult, ForensicReconstructionResponse, ReconstructionResult } from '../api'
import { useReconstructionRead } from './useReconstructionRead'

const scope = {
  workloadId: 'claims',
  environmentId: 'prod',
  deploymentId: 'east',
  configurationId: 'cfg',
  configurationVersion: '1',
}

const sampleReconstruction: ReconstructionResult = {
  request: {
    timeline: {
      workflowRunId: 'run-1',
      governanceScope: { workloadId: 'claims', environmentId: 'prod', deploymentId: 'east', workflowRunId: 'run-1' },
    },
    historicalConfiguration: { type: 'NotRecorded' },
  },
  timeline: {
    workflowRunId: 'run-1',
    history: 'UNINSTRUMENTED',
    invocations: [],
    usage: null,
    governance: { type: 'NotMaterialized' },
    correlation: 'NONE',
    firstAttemptAt: null,
  },
  governance: { type: 'NotMaterialized' },
  attempts: 'UNINSTRUMENTED',
  historicalConfiguration: {
    type: 'Recorded',
    configuration: { id: 'cfg', version: '1' },
    policyVersion: 'pol-2',
    workflowDigest: 'sha256:wf',
  },
  status: 'PARTIAL',
  limitations: ['ATTEMPTS_UNINSTRUMENTED', 'GOVERNANCE_NOT_OBSERVED'],
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

describe('useReconstructionRead', () => {
  it.each(['.', '..', ' .. ', '   '])('rejects invalid runId %j without calling getForensicReconstruction', async badId => {
    const getForensicReconstruction = vi.fn()
    const read = useReconstructionRead({ getForensicReconstruction })

    expect(await read.loadReconstruction({ workflowRunId: badId, scope })).toBe(false)
    expect(getForensicReconstruction).not.toHaveBeenCalled()
    expect(read.error.value).toBe('Invalid workflow run ID or governed workload scope.')
  })

  it('trims valid inputs, prevents concurrent calls, and populates reconstruction', async () => {
    const pending = deferred<ControlPlaneResult<ForensicReconstructionResponse>>()
    const getForensicReconstruction = vi.fn(() => pending.promise)
    const read = useReconstructionRead({ getForensicReconstruction })

    const first = read.loadReconstruction({
      workflowRunId: ' run-1 ',
      scope: {
        workloadId: ' claims ',
        environmentId: ' prod ',
        deploymentId: ' east ',
        configurationId: ' cfg ',
        configurationVersion: ' 1 ',
      },
    })
    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(getForensicReconstruction).toHaveBeenCalledTimes(1)
    expect(getForensicReconstruction).toHaveBeenCalledWith('run-1', scope, expect.any(AbortSignal))

    pending.resolve({ ok: true, data: { status: 'RECONSTRUCTED', workflowRunId: 'run-1', reconstruction: sampleReconstruction } })
    expect(await first).toBe(true)
    expect(read.reconstruction.value).toEqual(sampleReconstruction)
    expect(read.loading.value).toBe(false)
  })

  it('aborts in-flight request on reset() and ignores late resolution', async () => {
    const pending = deferred<ControlPlaneResult<ForensicReconstructionResponse>>()
    const signals: AbortSignal[] = []
    const getForensicReconstruction = vi.fn((_id, _scope, signal?: AbortSignal) => {
      if (signal) signals.push(signal)
      return pending.promise
    })
    const read = useReconstructionRead({ getForensicReconstruction })

    const inflight = read.loadReconstruction({ workflowRunId: 'run-1', scope })
    read.reset()

    expect(signals[0]?.aborted).toBe(true)
    expect(read.loading.value).toBe(false)
    expect(read.reconstruction.value).toBeUndefined()

    pending.resolve({ ok: true, data: { status: 'RECONSTRUCTED', workflowRunId: 'run-1', reconstruction: sampleReconstruction } })
    expect(await inflight).toBe(false)
    await nextTick()
    expect(read.reconstruction.value).toBeUndefined()
  })

  it.each([
    ['top-level workflowRunId', { ...sampleReconstruction }, 'run-other'],
    ['request.timeline.workflowRunId', { ...sampleReconstruction, request: { ...sampleReconstruction.request, timeline: { ...sampleReconstruction.request.timeline, workflowRunId: 'run-other' } } }, 'run-1'],
    ['timeline.workflowRunId', { ...sampleReconstruction, timeline: { ...sampleReconstruction.timeline, workflowRunId: 'run-other' } }, 'run-1'],
  ])('rejects mismatched %s', async (_label, rec, responseRunId) => {
    const read = useReconstructionRead({
      getForensicReconstruction: vi.fn(async () => ({
        ok: true as const,
        data: { status: 'RECONSTRUCTED' as const, workflowRunId: responseRunId, reconstruction: rec },
      })),
    })

    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(read.reconstruction.value).toBeUndefined()
    expect(read.error.value).toContain('different workflow run')
  })

  it.each<[ControlPlaneError, string]>([
    [{ kind: 'UNAUTHENTICATED', status: 401, message: 'Unauthorized' }, 'Sign in through the host application'],
    [{ kind: 'UNAUTHORIZED', status: 403, reasonCode: 'missing-capability', message: 'Denied' }, 'missing-capability'],
    [{ kind: 'NOT_FOUND', status: 404, reasonCode: 'NOT_AVAILABLE', message: 'missing' }, 'not available'],
    [{ kind: 'DOMAIN_CONFLICT', status: 409, reasonCode: 'SCOPE_MISMATCH', message: 'mismatch' }, 'SCOPE_MISMATCH'],
    [{ kind: 'TRANSPORT_ERROR', status: 503, message: 'down' }, 'unavailable'],
  ])('maps error %j cleanly', async (error, expectedText) => {
    const read = useReconstructionRead({
      getForensicReconstruction: vi.fn(async () => ({ ok: false as const, error })),
    })

    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(read.error.value).toContain(expectedText)
  })

  it('handles HTTP 200 non-RECONSTRUCTED status, missing payload, reasonCode filtering, and rejected promises', async () => {
    const getForensicReconstruction = vi.fn()
      .mockResolvedValueOnce({ ok: true as const, data: { status: 'NOT_AVAILABLE' as const, workflowRunId: 'run-1', reasonCode: 'custom-reason' } })
      .mockResolvedValueOnce({ ok: true as const, data: { status: 'RECONSTRUCTED' as const, workflowRunId: 'run-1' } })
      .mockResolvedValueOnce({ ok: true as const, data: { status: 'NOT_AVAILABLE' as const, workflowRunId: 'run-1', reasonCode: 'unsafe reason!' } })
      .mockRejectedValueOnce(new Error('network'))
    const read = useReconstructionRead({ getForensicReconstruction })

    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(read.error.value).toBe('Forensic reconstruction unavailable (custom-reason).')

    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(read.error.value).toBe('Forensic reconstruction unavailable (RECONSTRUCTED).')

    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(read.error.value).toBe('Forensic reconstruction unavailable.')

    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(read.error.value).toBe('Could not load forensic reconstruction.')
  })

  it('ignores aborted rejection in catch, disposes in effectScope, and clears prior reconstruction on invalid scope', async () => {
    const pending = deferred<ControlPlaneResult<ForensicReconstructionResponse>>()
    const signals: AbortSignal[] = []
    const getForensicReconstruction = vi.fn((_id, _scope, signal?: AbortSignal) => {
      if (signal) signals.push(signal)
      return pending.promise
    })
    const scopeHandle = effectScope()
    const read = scopeHandle.run(() => useReconstructionRead({ getForensicReconstruction }))!

    const inflight = read.loadReconstruction({ workflowRunId: 'run-1', scope })
    scopeHandle.stop()
    expect(signals[0]?.aborted).toBe(true)

    pending.reject(new DOMException('Aborted', 'AbortError'))
    expect(await inflight).toBe(false)
    expect(read.error.value).toBe('')

    const validRead = useReconstructionRead({
      getForensicReconstruction: vi.fn(async () => ({
        ok: true as const,
        data: { status: 'RECONSTRUCTED' as const, workflowRunId: 'run-1', reconstruction: sampleReconstruction },
      })),
    })
    expect(await validRead.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(true)
    expect(validRead.reconstruction.value).toEqual(sampleReconstruction)

    expect(await validRead.loadReconstruction({ workflowRunId: 'run-1', scope: { ...scope, deploymentId: '..' } })).toBe(false)
    expect(validRead.reconstruction.value).toBeUndefined()
    expect(validRead.error.value).toBe('Invalid workflow run ID or governed workload scope.')
  })

  it('rejects mismatched governanceScope deployment identity', async () => {
    const read = useReconstructionRead({
      getForensicReconstruction: vi.fn(async () => ({
        ok: true as const,
        data: {
          status: 'RECONSTRUCTED' as const,
          workflowRunId: 'run-1',
          reconstruction: {
            ...sampleReconstruction,
            request: {
              ...sampleReconstruction.request,
              timeline: {
                workflowRunId: 'run-1',
                governanceScope: { workloadId: 'other', environmentId: 'prod', deploymentId: 'east', workflowRunId: 'run-1' },
              },
            },
          },
        },
      })),
    })

    expect(await read.loadReconstruction({ workflowRunId: 'run-1', scope })).toBe(false)
    expect(read.error.value).toContain('different workflow run')
  })
})
