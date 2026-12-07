import { nextTick, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { ApprovalInboxListResponse, ControlPlaneError, ControlPlaneResult } from '../api'
import { useApprovalInbox } from './useApprovalInbox'

const sampleItem = {
  approvalId: 'apr-1',
  workflowRunId: 'run-1',
  toolName: 'transfer',
  status: 'PENDING',
  requestedBy: 'alice',
  requestedAt: '2026-12-07T00:00:00Z',
  expiresAt: '2026-12-07T01:00:00Z',
  requiredRole: 'SENIOR_APPROVER',
  riskLevel: 'HIGH',
  subjectType: 'ACCOUNT',
  subjectId: 'acct-9',
  recommendationType: 'REVIEW',
  continuationStatus: 'SUSPENDED',
  version: 2,
}

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(r => { resolve = r })
  return { promise, resolve }
}

describe('useApprovalInbox', () => {
  it('aborts in-flight search when filters change and supports cursor pagination', async () => {
    const first = deferred<ControlPlaneResult<ApprovalInboxListResponse>>()
    const second = deferred<ControlPlaneResult<ApprovalInboxListResponse>>()
    const signals: AbortSignal[] = []
    let call = 0
    const searchApprovalInbox = vi.fn((_query, signal?: AbortSignal) => {
      if (signal) signals.push(signal)
      call++
      if (call === 1) return first.promise
      if (call === 2) return second.promise
      return Promise.resolve({
        ok: true as const,
        data: { items: [{ ...sampleItem, approvalId: 'apr-2' }], nextCursor: null },
      })
    })

    const state = ref({ inactive: false })
    const inbox = useApprovalInbox(() => state.value, { searchApprovalInbox })
    expect(inbox.loading.value).toBe(true)

    inbox.applyFilters({ status: 'APPROVED', requiredRole: 'AUDITOR', limit: 25 })
    await nextTick()

    expect(signals[0]?.aborted).toBe(true)
    expect(signals[1]?.aborted).toBe(false)

    first.resolve({ ok: true, data: { items: [sampleItem], nextCursor: 'cur-stale' } })
    await nextTick()
    expect(inbox.items.value).toEqual([])

    second.resolve({ ok: true, data: { items: [sampleItem], nextCursor: 'cur-2' } })
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))
    expect(inbox.nextCursor.value).toBe('cur-2')

    inbox.loadNextPage()
    await vi.waitFor(() => expect(inbox.items.value[0]?.approvalId).toBe('apr-2'))
    expect(searchApprovalInbox).toHaveBeenLastCalledWith(
      { status: 'APPROVED', requiredRole: 'AUDITOR', limit: 25, cursor: 'cur-2' },
      expect.any(AbortSignal),
    )
  })

  it.each([0, 101, 1.5])('rejects invalid page limit %s without calling searchApprovalInbox', limit => {
    const searchApprovalInbox = vi.fn(async () => ({ ok: true as const, data: { items: [], nextCursor: null } }))
    const inbox = useApprovalInbox(() => ({ inactive: false }), { searchApprovalInbox })
    searchApprovalInbox.mockClear()

    inbox.applyFilters({ status: 'PENDING', limit })

    expect(searchApprovalInbox).not.toHaveBeenCalled()
    expect(inbox.error.value).toContain('between 1 and 100')
  })

  it.each<[ControlPlaneError, string]>([
    [{ kind: 'UNAUTHENTICATED', status: 401, message: 'Unauthorized' }, 'Sign in through the host application'],
    [{ kind: 'UNAUTHORIZED', status: 403, reasonCode: 'missing-capability', message: 'Denied' }, 'missing-capability'],
    [{ kind: 'NOT_FOUND', status: 404, reasonCode: 'NOT_FOUND', message: 'Missing' }, 'Approval inbox is unavailable.'],
    [{ kind: 'TRANSPORT_ERROR', status: 503, message: 'Down' }, 'unavailable'],
  ])('maps error status cleanly', async (error, expectedText) => {
    const searchApprovalInbox = vi.fn(async () => ({ ok: false as const, error }))
    const inbox = useApprovalInbox(() => ({ inactive: false }), { searchApprovalInbox })
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))
    expect(inbox.error.value).toContain(expectedText)
  })

  it('resets pagination cursor and ignores resetPagination/loadNextPage while guarded', async () => {
    const third = deferred<ControlPlaneResult<ApprovalInboxListResponse>>()
    const searchApprovalInbox = vi.fn()
      .mockResolvedValueOnce({ ok: true, data: { items: [sampleItem], nextCursor: 'cur-2' } })
      .mockResolvedValueOnce({ ok: true, data: { items: [{ ...sampleItem, approvalId: 'apr-2' }], nextCursor: null } })
      .mockImplementationOnce(() => third.promise)

    const inbox = useApprovalInbox(() => ({ inactive: false }), { searchApprovalInbox })
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))

    inbox.loadNextPage()
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))
    expect(inbox.nextCursor.value).toBeNull()

    // Guarded when nextCursor === null
    inbox.loadNextPage()
    expect(searchApprovalInbox).toHaveBeenCalledTimes(2)

    // resetPagination clears cursor and re-fetches
    inbox.resetPagination()
    expect(inbox.loading.value).toBe(true)
    expect(searchApprovalInbox).toHaveBeenCalledTimes(3)
    expect(searchApprovalInbox).toHaveBeenLastCalledWith(
      { status: 'PENDING', limit: 50 },
      expect.any(AbortSignal),
    )

    // Guarded while loading === true
    inbox.nextCursor.value = 'cur-ignored'
    inbox.loadNextPage()
    inbox.resetPagination()
    expect(searchApprovalInbox).toHaveBeenCalledTimes(3)

    third.resolve({ ok: true, data: { items: [sampleItem], nextCursor: null } })
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))
  })

  it('short-circuits when inactive is true and fetches when activated', async () => {
    const searchApprovalInbox = vi.fn(async () => ({ ok: true as const, data: { items: [sampleItem], nextCursor: null } }))
    const state = ref({ inactive: true })
    const inbox = useApprovalInbox(() => state.value, { searchApprovalInbox })

    expect(inbox.loading.value).toBe(false)
    expect(searchApprovalInbox).not.toHaveBeenCalled()

    inbox.applyFilters({ status: 'APPROVED', limit: 10 })
    expect(searchApprovalInbox).not.toHaveBeenCalled()

    state.value = { inactive: false }
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))
    expect(searchApprovalInbox).toHaveBeenCalledTimes(1)
    expect(searchApprovalInbox).toHaveBeenCalledWith(
      { status: 'APPROVED', limit: 10 },
      expect.any(AbortSignal),
    )
  })

  it('trims expiresBefore and requestedBy and omits blank fields in applyFilters', async () => {
    const searchApprovalInbox = vi.fn(async () => ({ ok: true as const, data: { items: [], nextCursor: null } }))
    const inbox = useApprovalInbox(() => ({ inactive: false }), { searchApprovalInbox })
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))

    inbox.applyFilters({
      status: '   ',
      requiredRole: '  ',
      requestedBy: '  alice  ',
      expiresBefore: '  2026-12-08T00:00:00Z  ',
      limit: 20,
    })
    await vi.waitFor(() => expect(searchApprovalInbox).toHaveBeenCalledTimes(2))
    expect(searchApprovalInbox).toHaveBeenLastCalledWith(
      { requestedBy: 'alice', expiresBefore: '2026-12-08T00:00:00Z', limit: 20 },
      expect.any(AbortSignal),
    )
  })

  it('handles rejected searchApprovalInbox promise', async () => {
    const searchApprovalInbox = vi.fn(async () => {
      throw new Error('network down')
    })
    const inbox = useApprovalInbox(() => ({ inactive: false }), { searchApprovalInbox })
    await vi.waitFor(() => expect(inbox.loading.value).toBe(false))
    expect(inbox.error.value).toBe('Could not load approval inbox.')
  })
})
