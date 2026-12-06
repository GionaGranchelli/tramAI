import { nextTick, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { ControlPlaneResult, SemanticTimelineResponse } from '../api'
import { type TimelineReadContext, useTimelineRead } from './useTimelineRead'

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

  it.each([
    [401, 'UNAUTHENTICATED', 'HTTP_ERROR', 'ERROR', 'Sign in through the host application'],
    [403, 'UNAUTHORIZED', 'missing-capability', 'ERROR', 'missing-capability'],
    [404, 'NOT_FOUND', 'NOT_MATERIALIZED', 'NOT_MATERIALIZED', 'not materialized'],
    [404, 'NOT_FOUND', 'NOT_AVAILABLE', 'NOT_AVAILABLE', 'unavailable'],
    [409, 'DOMAIN_CONFLICT', 'SCOPE_MISMATCH', 'SCOPE_MISMATCH', 'does not match'],
    [409, 'DOMAIN_CONFLICT', 'UNSUPPORTED_FORMAT', 'UNSUPPORTED_FORMAT', 'unsupported format'],
  ] as const)('maps HTTP %i (%s / %s) to explicit status and error message', async (status, kind, reasonCode, expectedStatus, expectedText) => {
    const getSemanticTimeline = vi.fn(async () => ({
      ok: false as const,
      error: { kind, status, reasonCode, message: reasonCode } as never,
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
})
