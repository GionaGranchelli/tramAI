import { nextTick, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { ApprovalControlPlaneResponse, ControlPlaneError, ControlPlaneResult } from '../api'
import { useApprovalDecision } from './useApprovalDecision'

const baseItem = {
  approvalId: 'apr-1',
  workflowRunId: 'run-1',
  toolName: 'wire-transfer',
  status: 'PENDING',
  requestedBy: 'alice',
  requestedAt: '2026-12-07T00:00:00Z',
  expiresAt: '2026-12-07T01:00:00Z',
  requiredRole: 'RISK_OFFICER',
  riskLevel: 'HIGH',
  subjectType: 'WIRE',
  subjectId: 'w-9',
  recommendationType: 'ESCALATE',
  continuationStatus: 'SUSPENDED',
  version: 0,
}

const baseStatus = {
  approvalId: 'apr-1',
  status: 'PENDING',
  version: 0,
  requestedBy: 'alice',
  requestedAt: '2026-12-07T00:00:00Z',
  expiresAt: '2026-12-07T01:00:00Z',
  decidedBy: null,
  decidedAt: null,
  continuationStatus: 'SUSPENDED',
}

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(r => { resolve = r })
  return { promise, resolve }
}

describe('useApprovalDecision', () => {
  it.each(['.', '..', ' .. '])('rejects invalid approvalId %j without fetching', id => {
    const getApprovalWorkItem = vi.fn()
    const getApprovalStatus = vi.fn()
    const state = ref({ approvalId: id, inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem,
      getApprovalStatus,
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })
    expect(getApprovalWorkItem).not.toHaveBeenCalled()
    expect(decision.loadError.value).toBe('Invalid approval ID.')
  })

  it('rejects mismatched approvalId responses', async () => {
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: true as const, data: { ...baseItem, approvalId: 'apr-other' } })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: baseStatus })),
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))
    expect(decision.loadError.value).toContain('different approval ID')
  })

  it('supports version 0, guards concurrent submits, and reloads after 409 STALE', async () => {
    let version = 0
    const getApprovalWorkItem = vi.fn(async () => ({ ok: true as const, data: { ...baseItem, version } }))
    const getApprovalStatus = vi.fn(async () => ({ ok: true as const, data: { ...baseStatus, version } }))
    const pendingApprove = deferred<ControlPlaneResult<ApprovalControlPlaneResponse>>()
    const approveRequest = vi.fn()
      .mockImplementationOnce(() => pendingApprove.promise)
      .mockResolvedValueOnce({
        ok: true,
        data: { status: 'APPROVED', approvalId: 'apr-1', actorId: 'bob', version: 2, expectedVersion: 1, currentVersion: 2, message: null },
      })

    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem,
      getApprovalStatus,
      approveRequest,
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    const firstCall = decision.decide('approve', { comment: '  looks good  ' })
    const duplicateCall = await decision.decide('approve', { comment: 'duplicate' })
    expect(duplicateCall).toBe(false)
    expect(approveRequest).toHaveBeenCalledTimes(1)
    expect(approveRequest).toHaveBeenCalledWith('apr-1', { expectedVersion: 0, comment: 'looks good' }, expect.any(AbortSignal))

    version = 1
    pendingApprove.resolve({
      ok: false,
      error: { kind: 'PRECONDITION_FAILED', status: 409, reasonCode: 'STALE', expectedVersion: 0, currentVersion: 1, message: 'stale' },
    })
    expect(await firstCall).toBe(false)
    expect(decision.decisionError.value).toContain('expected 0, current 1')
    await vi.waitFor(() => expect(decision.statusView.value?.version).toBe(1))

    version = 2
    expect(await decision.decide('approve', { correlationId: 'corr-1' })).toBe(true)
    expect(approveRequest).toHaveBeenLastCalledWith('apr-1', { expectedVersion: 1, correlationId: 'corr-1' }, expect.any(AbortSignal))
    expect(decision.decisionResult.value?.status).toBe('APPROVED')
  })

  it('refuses decision dispatch when authoritative version is unavailable or negative', async () => {
    const approveRequest = vi.fn()
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: true as const, data: { ...baseItem, version: -1 } })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: { ...baseStatus, version: -1 } })),
      approveRequest,
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    expect(await decision.decide('deny')).toBe(false)
    expect(approveRequest).not.toHaveBeenCalled()
    expect(decision.decisionError.value).toContain('Authoritative approval version is unavailable')
  })

  it.each<[ControlPlaneError, string]>([
    [{ kind: 'UNAUTHORIZED', status: 403, reasonCode: 'role-not-permitted', message: 'Forbidden' }, 'role-not-permitted'],
    [{ kind: 'UNAUTHORIZED', status: 403, reasonCode: 'approval-policy-unavailable', message: 'Forbidden' }, 'approval-policy-unavailable'],
  ])('preserves backend refusal reasonCode %s', async (error, expectedText) => {
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: true as const, data: baseItem })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: baseStatus })),
      approveRequest: vi.fn(),
      denyRequest: vi.fn(async () => ({ ok: false as const, error })),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    expect(await decision.decide('deny')).toBe(false)
    expect(decision.decisionError.value).toContain(expectedText)
  })

  it('supports deny happy path with trimmed comment and correlationId and reloads on success', async () => {
    const getApprovalWorkItem = vi.fn(async () => ({ ok: true as const, data: { ...baseItem, version: 3 } }))
    const getApprovalStatus = vi.fn(async () => ({ ok: true as const, data: { ...baseStatus, version: 3 } }))
    const denyRequest = vi.fn(async () => ({
      ok: true as const,
      data: { status: 'DENIED', approvalId: 'apr-1', actorId: 'bob', version: 4, expectedVersion: 3, currentVersion: 4, message: null },
    }))
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem,
      getApprovalStatus,
      approveRequest: vi.fn(),
      denyRequest,
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    expect(await decision.decide('deny', { comment: '  too risky  ', correlationId: '  corr-deny  ' })).toBe(true)
    expect(denyRequest).toHaveBeenCalledWith(
      'apr-1',
      { expectedVersion: 3, comment: 'too risky', correlationId: 'corr-deny' },
      expect.any(AbortSignal),
    )
    expect(decision.decisionResult.value?.status).toBe('DENIED')
    expect(decision.retry.value).toBe(1)
    await vi.waitFor(() => expect(getApprovalWorkItem).toHaveBeenCalledTimes(2))
  })

  it.each<[ControlPlaneError, string]>([
    [{ kind: 'UNAUTHENTICATED', status: 401, message: 'Unauthorized' }, 'Sign in through the host application'],
    [{ kind: 'NOT_FOUND', status: 404, reasonCode: 'NOT_FOUND', message: 'Missing' }, 'Approval request not found.'],
  ])('maps %s on load and on decide', async (error, expectedText) => {
    const stateLoad = ref({ approvalId: 'apr-1', inactive: false })
    const loadFail = useApprovalDecision(() => stateLoad.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: false as const, error })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: baseStatus })),
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(loadFail.loading.value).toBe(false))
    expect(loadFail.loadError.value).toContain(expectedText)

    const stateDecide = ref({ approvalId: 'apr-1', inactive: false })
    const decideFail = useApprovalDecision(() => stateDecide.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: true as const, data: baseItem })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: baseStatus })),
      approveRequest: vi.fn(async () => ({ ok: false as const, error })),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decideFail.loading.value).toBe(false))
    expect(await decideFail.decide('approve')).toBe(false)
    expect(decideFail.decisionError.value).toContain(expectedText)
  })

  it.each(['EXPIRED', 'CONFLICT'])('maps 409 DOMAIN_CONFLICT (%s) without incrementing retry', async reasonCode => {
    const getApprovalWorkItem = vi.fn(async () => ({ ok: true as const, data: baseItem }))
    const getApprovalStatus = vi.fn(async () => ({ ok: true as const, data: baseStatus }))
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem,
      getApprovalStatus,
      approveRequest: vi.fn(async () => ({
        ok: false as const,
        error: { kind: 'DOMAIN_CONFLICT' as const, status: 409 as const, reasonCode, message: 'conflict' },
      })),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    expect(await decision.decide('approve')).toBe(false)
    expect(decision.decisionError.value).toContain('Approval decision rejected')
    expect(decision.decisionError.value).toContain(reasonCode)
    expect(decision.retry.value).toBe(0)
    expect(getApprovalWorkItem).toHaveBeenCalledTimes(1)
  })

  it('rejects mismatched statusResult approvalId', async () => {
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: true as const, data: baseItem })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: { ...baseStatus, approvalId: 'apr-other' } })),
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))
    expect(decision.loadError.value).toContain('different approval ID')
    expect(decision.workItem.value).toBeUndefined()
    expect(decision.statusView.value).toBeUndefined()
  })

  it('blocks decide() while loading is true', async () => {
    const pendingItem = deferred<ControlPlaneResult<typeof baseItem>>()
    const approveRequest = vi.fn()
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(() => pendingItem.promise),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: baseStatus })),
      approveRequest,
      denyRequest: vi.fn(),
    })
    expect(decision.loading.value).toBe(true)
    expect(await decision.decide('approve')).toBe(false)
    expect(approveRequest).not.toHaveBeenCalled()

    pendingItem.resolve({ ok: true, data: baseItem })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))
  })

  it.each([Number.NaN, undefined])('refuses decision dispatch when version is %s', async badVersion => {
    const approveRequest = vi.fn()
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: true as const, data: { ...baseItem, version: badVersion as number } })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: { ...baseStatus, version: badVersion as number } })),
      approveRequest,
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    expect(await decision.decide('approve')).toBe(false)
    expect(approveRequest).not.toHaveBeenCalled()
    expect(decision.decisionError.value).toContain('Authoritative approval version is unavailable')
  })

  it('short-circuits on inactive or empty approvalId', () => {
    const getApprovalWorkItem = vi.fn()
    const getApprovalStatus = vi.fn()
    const emptyState = ref({ approvalId: '   ', inactive: false })
    const emptyDecision = useApprovalDecision(() => emptyState.value, {
      getApprovalWorkItem,
      getApprovalStatus,
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })
    expect(emptyDecision.loading.value).toBe(false)
    expect(emptyDecision.loadError.value).toBe('')

    const inactiveState = ref({ approvalId: 'apr-1', inactive: true })
    const inactiveDecision = useApprovalDecision(() => inactiveState.value, {
      getApprovalWorkItem,
      getApprovalStatus,
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })
    expect(inactiveDecision.loading.value).toBe(false)
    expect(inactiveDecision.loadError.value).toBe('')
    expect(getApprovalWorkItem).not.toHaveBeenCalled()
    expect(getApprovalStatus).not.toHaveBeenCalled()
  })

  it('aborts in-flight load when approvalId changes and ignores stale resolution', async () => {
    const firstItem = deferred<ControlPlaneResult<typeof baseItem>>()
    const signals: AbortSignal[] = []
    let call = 0
    const getApprovalWorkItem = vi.fn((_id: string, signal?: AbortSignal) => {
      if (signal) signals.push(signal)
      call++
      if (call === 1) return firstItem.promise
      return Promise.resolve({ ok: true as const, data: { ...baseItem, approvalId: 'apr-2' } })
    })
    const getApprovalStatus = vi.fn(async (id: string) => ({ ok: true as const, data: { ...baseStatus, approvalId: id } }))

    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem,
      getApprovalStatus,
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })

    state.value = { approvalId: 'apr-2', inactive: false }
    await nextTick()
    expect(signals[0]?.aborted).toBe(true)
    expect(signals[1]?.aborted).toBe(false)

    firstItem.resolve({ ok: true, data: baseItem })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))
    expect(decision.workItem.value?.approvalId).toBe('apr-2')
  })

  it('clears decisionError and decisionResult when switching approvalId or becoming inactive', async () => {
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(async (id: string) => ({ ok: true as const, data: { ...baseItem, approvalId: id } })),
      getApprovalStatus: vi.fn(async (id: string) => ({ ok: true as const, data: { ...baseStatus, approvalId: id } })),
      approveRequest: vi.fn()
        .mockResolvedValueOnce({
          ok: true,
          data: { status: 'APPROVED', approvalId: 'apr-1', actorId: 'bob', version: 1, expectedVersion: 0, currentVersion: 1, message: null },
        })
        .mockResolvedValueOnce({
          ok: false,
          error: { kind: 'DOMAIN_CONFLICT', status: 409, reasonCode: 'CONFLICT', message: 'conflict' },
        }),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    expect(await decision.decide('approve')).toBe(true)
    expect(decision.decisionResult.value).toBeDefined()

    state.value = { approvalId: 'apr-2', inactive: false }
    expect(decision.decisionResult.value).toBeUndefined()
    expect(decision.decisionError.value).toBe('')
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    expect(await decision.decide('approve')).toBe(false)
    expect(decision.decisionError.value).not.toBe('')

    state.value = { approvalId: 'apr-2', inactive: true }
    expect(decision.decisionError.value).toBe('')
    expect(decision.decisionResult.value).toBeUndefined()
  })

  it('aborts in-flight submit signal and ignores late resolution on approvalId change', async () => {
    const pendingApprove = deferred<ControlPlaneResult<ApprovalControlPlaneResponse>>()
    let submitSignal: AbortSignal | undefined
    const approveRequest = vi.fn((_id: string, _payload: unknown, signal?: AbortSignal) => {
      submitSignal = signal
      return pendingApprove.promise
    })
    const state = ref({ approvalId: 'apr-1', inactive: false })
    const decision = useApprovalDecision(() => state.value, {
      getApprovalWorkItem: vi.fn(async (id: string) => ({ ok: true as const, data: { ...baseItem, approvalId: id } })),
      getApprovalStatus: vi.fn(async (id: string) => ({ ok: true as const, data: { ...baseStatus, approvalId: id } })),
      approveRequest,
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(decision.loading.value).toBe(false))

    const submitPromise = decision.decide('approve')
    expect(decision.submitting.value).toBe(true)
    expect(submitSignal?.aborted).toBe(false)

    state.value = { approvalId: 'apr-2', inactive: false }
    expect(submitSignal?.aborted).toBe(true)
    expect(decision.submitting.value).toBe(false)

    pendingApprove.resolve({
      ok: true,
      data: { status: 'APPROVED', approvalId: 'apr-1', actorId: 'bob', version: 1, expectedVersion: 0, currentVersion: 1, message: null },
    })
    expect(await submitPromise).toBe(false)
    expect(decision.decisionResult.value).toBeUndefined()
    expect(decision.decisionError.value).toBe('')
    expect(decision.retry.value).toBe(0)
  })

  it('handles rejected getApprovalWorkItem and approveRequest promises', async () => {
    const loadRejectState = ref({ approvalId: 'apr-1', inactive: false })
    const loadReject = useApprovalDecision(() => loadRejectState.value, {
      getApprovalWorkItem: vi.fn(async () => {
        throw new Error('load network error')
      }),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: baseStatus })),
      approveRequest: vi.fn(),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(loadReject.loading.value).toBe(false))
    expect(loadReject.loadError.value).toBe('Could not load approval details.')

    const submitRejectState = ref({ approvalId: 'apr-1', inactive: false })
    const submitReject = useApprovalDecision(() => submitRejectState.value, {
      getApprovalWorkItem: vi.fn(async () => ({ ok: true as const, data: baseItem })),
      getApprovalStatus: vi.fn(async () => ({ ok: true as const, data: baseStatus })),
      approveRequest: vi.fn(async () => {
        throw new Error('submit network error')
      }),
      denyRequest: vi.fn(),
    })
    await vi.waitFor(() => expect(submitReject.loading.value).toBe(false))

    expect(await submitReject.decide('approve')).toBe(false)
    expect(submitReject.submitting.value).toBe(false)
    expect(submitReject.decisionError.value).toBe('Could not approve approval.')
  })
})
