import { nextTick, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { ControlPlaneError, ControlPlaneResult, SemanticTimelineResponse } from '../api'
import { type TimelineReadContext, type TimelineReadStatus, useTimelineRead } from './useTimelineRead'

const scope = {
  workloadId: 'claims',
  environmentId: 'prod',
  deploymentId: 'east',
  configurationId: 'cfg',
  configurationVersion: '1',
}

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(r => { resolve = r })
  return { promise, resolve }
}

describe('useTimelineRead', () => {
  it('stays IDLE without querying when target is null and hasPartialInput is false', () => {
    const getSemanticTimeline = vi.fn()
    const state = ref<TimelineReadContext>({ path: '/timeline', target: null, hasPartialInput: false })
    const read = useTimelineRead(() => state.value, { getSemanticTimeline })

    expect(getSemanticTimeline).not.toHaveBeenCalled()
    expect(read.loading.value).toBe(false)
    expect(read.status.value).toBe('IDLE')
    expect(read.error.value).toBe('')
  })

  it('reports validation error when only partial scope input is supplied', () => {
    const getSemanticTimeline = vi.fn()
    const state = ref<TimelineReadContext>({ path: '/timeline', target: null, hasPartialInput: true })
    const read = useTimelineRead(() => state.value, { getSemanticTimeline })

    expect(getSemanticTimeline).not.toHaveBeenCalled()
    expect(read.status.value).toBe('ERROR')
    expect(read.error.value).toContain('Provide a workflow run ID and complete governed workload scope')
  })

  it('aborts in-flight request when target changes and discards stale responses', async () => {
    const first = deferred<ControlPlaneResult<SemanticTimelineResponse>>()
    const second = deferred<ControlPlaneResult<SemanticTimelineResponse>>()
    const signals: AbortSignal[] = []
    const getSemanticTimeline = vi.fn((runId: string, _scope, signal?: AbortSignal) => {
      if (signal) signals.push(signal)
      return runId === 'run-1' ? first.promise : second.promise
    })
    const state = ref<TimelineReadContext>({
      path: '/timeline?run=1',
      target: { workflowRunId: 'run-1', scope },
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    expect(read.loading.value).toBe(true)

    state.value = {
      path: '/timeline?run=2',
      target: { workflowRunId: 'run-2', scope },
    }
    await nextTick()

    expect(signals[0]?.aborted).toBe(true)
    expect(signals[1]?.aborted).toBe(false)

    first.resolve({
      ok: true,
      data: {
        status: 'FOUND',
        workflowRunId: 'run-1',
        timeline: {
          workflowRunId: 'run-1',
          history: 'EMPTY',
          invocations: [],
          usage: null,
          governance: { type: 'NotQueried' },
          correlation: 'NONE',
          firstAttemptAt: null,
        },
      },
    })
    await nextTick()
    expect(read.timeline.value).toBeUndefined()

    second.resolve({
      ok: true,
      data: {
        status: 'FOUND',
        workflowRunId: 'run-2',
        timeline: {
          workflowRunId: 'run-2',
          history: 'EMPTY',
          invocations: [],
          usage: null,
          governance: { type: 'NotMaterialized' },
          correlation: 'SAME_WORKFLOW_RUN',
          firstAttemptAt: null,
        },
      },
    })
    await vi.waitFor(() => expect(read.loading.value).toBe(false))
    expect(read.status.value).toBe('FOUND')
    expect(read.timeline.value?.workflowRunId).toBe('run-2')
  })

  it('rejects responses whose workflowRunId mismatches the requested run', async () => {
    const getSemanticTimeline = vi.fn(async () => ({
      ok: true as const,
      data: {
        status: 'FOUND' as const,
        workflowRunId: 'run-other',
        timeline: {
          workflowRunId: 'run-other',
          history: 'EMPTY' as const,
          invocations: [],
          usage: null,
          governance: { type: 'NotQueried' as const },
          correlation: 'NONE' as const,
          firstAttemptAt: null,
        },
      },
    }))
    const state = ref<TimelineReadContext>({
      path: '/timeline',
      target: { workflowRunId: 'run-1', scope },
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    await vi.waitFor(() => expect(read.loading.value).toBe(false))

    expect(read.status.value).toBe('SCOPE_MISMATCH')
    expect(read.timeline.value).toBeUndefined()
    expect(read.error.value).toContain('different workflow run')
  })

  it.each<{
    error: ControlPlaneError
    expectedStatus: TimelineReadStatus
    expectedText: string
  }>([
    {
      error: { kind: 'UNAUTHENTICATED', status: 401, message: 'HTTP_ERROR' },
      expectedStatus: 'ERROR',
      expectedText: 'Sign in through the host application',
    },
    {
      error: { kind: 'UNAUTHORIZED', status: 403, reasonCode: 'missing-capability', message: 'missing-capability' },
      expectedStatus: 'ERROR',
      expectedText: 'missing-capability',
    },
    {
      error: { kind: 'BAD_REQUEST', status: 400, reasonCode: 'INVALID_SCOPE', message: 'bad-request' },
      expectedStatus: 'ERROR',
      expectedText: 'Invalid workflow run ID or governed workload scope',
    },
    {
      error: { kind: 'NOT_FOUND', status: 404, reasonCode: 'NOT_MATERIALIZED', message: 'NOT_MATERIALIZED' },
      expectedStatus: 'NOT_MATERIALIZED',
      expectedText: 'not materialized',
    },
    {
      error: { kind: 'NOT_FOUND', status: 404, reasonCode: 'NOT_AVAILABLE', message: 'NOT_AVAILABLE' },
      expectedStatus: 'NOT_AVAILABLE',
      expectedText: 'unavailable',
    },
    {
      error: { kind: 'DOMAIN_CONFLICT', status: 409, reasonCode: 'SCOPE_MISMATCH', message: 'SCOPE_MISMATCH' },
      expectedStatus: 'SCOPE_MISMATCH',
      expectedText: 'does not match',
    },
    {
      error: { kind: 'DOMAIN_CONFLICT', status: 409, reasonCode: 'UNSUPPORTED_FORMAT', message: 'UNSUPPORTED_FORMAT' },
      expectedStatus: 'UNSUPPORTED_FORMAT',
      expectedText: 'unsupported format',
    },
    {
      error: { kind: 'DOMAIN_CONFLICT', status: 409, reasonCode: 'INVALID_STORED_PROJECTION', message: 'INVALID_STORED_PROJECTION' },
      expectedStatus: 'INVALID_STORED_PROJECTION',
      expectedText: 'failed validation',
    },
    {
      error: { kind: 'TRANSPORT_ERROR', status: 501, message: 'not-implemented' },
      expectedStatus: 'NOT_AVAILABLE',
      expectedText: 'unavailable',
    },
    {
      error: { kind: 'TRANSPORT_ERROR', status: 503, message: 'service-unavailable' },
      expectedStatus: 'NOT_AVAILABLE',
      expectedText: 'unavailable',
    },
    {
      error: { kind: 'TRANSPORT_ERROR', status: 500, message: 'internal-error' },
      expectedStatus: 'ERROR',
      expectedText: 'Could not load semantic run timeline',
    },
  ])('maps $error.kind HTTP $error.status to $expectedStatus', async ({ error: transportError, expectedStatus, expectedText }) => {
    const getSemanticTimeline = vi.fn(async () => ({
      ok: false as const,
      error: transportError,
    }))
    const state = ref<TimelineReadContext>({
      path: '/timeline',
      target: { workflowRunId: 'run-1', scope },
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    await vi.waitFor(() => expect(read.loading.value).toBe(false))

    expect(read.status.value).toBe(expectedStatus)
    expect(read.error.value).toContain(expectedText)
  })

  it.each([
    { label: 'dot workflowRunId', target: { workflowRunId: '.', scope } },
    { label: 'dotdot workflowRunId', target: { workflowRunId: '..', scope } },
    { label: 'whitespace-padded dotdot workflowRunId', target: { workflowRunId: ' .. ', scope } },
    { label: 'blank workflowRunId', target: { workflowRunId: '   ', scope } },
    { label: 'dot workloadId', target: { workflowRunId: 'run-1', scope: { ...scope, workloadId: '.' } } },
    { label: 'dotdot environmentId', target: { workflowRunId: 'run-1', scope: { ...scope, environmentId: '..' } } },
    { label: 'whitespace-padded dotdot deploymentId', target: { workflowRunId: 'run-1', scope: { ...scope, deploymentId: ' .. ' } } },
    { label: 'blank configurationId', target: { workflowRunId: 'run-1', scope: { ...scope, configurationId: '   ' } } },
    { label: 'empty configurationVersion', target: { workflowRunId: 'run-1', scope: { ...scope, configurationVersion: '' } } },
  ])('rejects $label without calling getSemanticTimeline', ({ target }) => {
    const getSemanticTimeline = vi.fn()
    const state = ref<TimelineReadContext>({ path: '/timeline', target })
    const read = useTimelineRead(() => state.value, { getSemanticTimeline })

    expect(getSemanticTimeline).not.toHaveBeenCalled()
    expect(read.loading.value).toBe(false)
    expect(read.status.value).toBe('ERROR')
    expect(read.error.value).toBe('Invalid workflow run ID or governed workload scope.')
  })

  it('trims valid whitespace-padded workflowRunId and scope segments before querying', async () => {
    const getSemanticTimeline = vi.fn(async () => ({
      ok: true as const,
      data: {
        status: 'FOUND' as const,
        workflowRunId: 'run-1',
        timeline: {
          workflowRunId: 'run-1',
          history: 'EMPTY' as const,
          invocations: [],
          usage: null,
          governance: { type: 'NotQueried' as const },
          correlation: 'NONE' as const,
          firstAttemptAt: null,
        },
      },
    }))
    const state = ref<TimelineReadContext>({
      path: '/timeline',
      target: {
        workflowRunId: '  run-1  ',
        scope: {
          workloadId: ' claims ',
          environmentId: ' prod ',
          deploymentId: ' east ',
          configurationId: ' cfg ',
          configurationVersion: ' 1 ',
        },
      },
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    await vi.waitFor(() => expect(read.loading.value).toBe(false))

    expect(getSemanticTimeline).toHaveBeenCalledWith('run-1', scope, expect.any(AbortSignal))
    expect(read.status.value).toBe('FOUND')
    expect(read.timeline.value?.workflowRunId).toBe('run-1')
  })

  it('rejects nested timeline.workflowRunId mismatch even when top-level response.workflowRunId matches', async () => {
    const getSemanticTimeline = vi.fn(async () => ({
      ok: true as const,
      data: {
        status: 'FOUND' as const,
        workflowRunId: 'run-1',
        timeline: {
          workflowRunId: 'run-other',
          history: 'EMPTY' as const,
          invocations: [],
          usage: null,
          governance: { type: 'NotQueried' as const },
          correlation: 'NONE' as const,
          firstAttemptAt: null,
        },
      },
    }))
    const state = ref<TimelineReadContext>({
      path: '/timeline',
      target: { workflowRunId: 'run-1', scope },
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    await vi.waitFor(() => expect(read.loading.value).toBe(false))

    expect(read.status.value).toBe('SCOPE_MISMATCH')
    expect(read.timeline.value).toBeUndefined()
    expect(read.error.value).toContain('different workflow run')
  })

  it('re-triggers fetch when retry.value increments', async () => {
    const getSemanticTimeline = vi.fn()
      .mockResolvedValueOnce({
        ok: false as const,
        error: { kind: 'TRANSPORT_ERROR' as const, status: 503, message: 'service-unavailable' },
      })
      .mockResolvedValueOnce({
        ok: true as const,
        data: {
          status: 'FOUND' as const,
          workflowRunId: 'run-1',
          timeline: {
            workflowRunId: 'run-1',
            history: 'EMPTY' as const,
            invocations: [],
            usage: null,
            governance: { type: 'NotQueried' as const },
            correlation: 'NONE' as const,
            firstAttemptAt: null,
          },
        },
      })
    const state = ref<TimelineReadContext>({
      path: '/timeline',
      target: { workflowRunId: 'run-1', scope },
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    await vi.waitFor(() => expect(read.loading.value).toBe(false))
    expect(read.status.value).toBe('NOT_AVAILABLE')

    read.retry.value++
    await vi.waitFor(() => expect(read.loading.value).toBe(false))

    expect(getSemanticTimeline).toHaveBeenCalledTimes(2)
    expect(read.status.value).toBe('FOUND')
    expect(read.timeline.value?.workflowRunId).toBe('run-1')
  })

  it('prevents fetch and clears loading when inactive is true', async () => {
    const pending = deferred<ControlPlaneResult<SemanticTimelineResponse>>()
    const getSemanticTimeline = vi.fn(() => pending.promise)
    const state = ref<TimelineReadContext>({
      path: '/timeline',
      target: { workflowRunId: 'run-1', scope },
      inactive: false,
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    expect(getSemanticTimeline).toHaveBeenCalledTimes(1)
    expect(read.loading.value).toBe(true)

    state.value = {
      path: '/timeline',
      target: { workflowRunId: 'run-1', scope },
      inactive: true,
    }
    await nextTick()

    expect(read.loading.value).toBe(false)
    expect(getSemanticTimeline).toHaveBeenCalledTimes(1)
  })

  it('handles HTTP 200 non-FOUND status (NOT_MATERIALIZED) and rejected getSemanticTimeline promise', async () => {
    const getSemanticTimeline = vi.fn()
      .mockResolvedValueOnce({
        ok: true as const,
        data: {
          status: 'NOT_MATERIALIZED' as const,
          workflowRunId: 'run-1',
          timeline: null,
          reasonCode: 'NO_EVENTS',
        },
      })
      .mockRejectedValueOnce(new Error('network down'))
    const state = ref<TimelineReadContext>({
      path: '/timeline',
      target: { workflowRunId: 'run-1', scope },
    })

    const read = useTimelineRead(() => state.value, { getSemanticTimeline })
    await vi.waitFor(() => expect(read.loading.value).toBe(false))

    expect(read.status.value).toBe('NOT_MATERIALIZED')
    expect(read.timeline.value).toBeUndefined()
    expect(read.error.value).toContain('not materialized')
    expect(read.error.value).toContain('NO_EVENTS')

    read.retry.value++
    await vi.waitFor(() => expect(read.loading.value).toBe(false))

    expect(read.status.value).toBe('ERROR')
    expect(read.timeline.value).toBeUndefined()
    expect(read.error.value).toBe('Could not load semantic run timeline.')
  })
})
