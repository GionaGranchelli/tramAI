import { ref, shallowRef, watch } from 'vue'
import type { ApprovalInboxItemView, ApprovalInboxQuery, createApprovalsClient } from '../api'
import { formatControlError } from './controlErrorMessage'

export interface ApprovalInboxContext {
  readonly inactive?: boolean
}

export function useApprovalInbox(
  context: () => ApprovalInboxContext,
  approvals: Pick<ReturnType<typeof createApprovalsClient>, 'searchApprovalInbox'>,
) {
  const query = ref<ApprovalInboxQuery>({ status: 'PENDING', limit: 50 })
  const items = shallowRef<readonly ApprovalInboxItemView[]>([])
  const nextCursor = ref<string | null>(null)
  const loading = ref(true)
  const error = ref('')
  const retry = ref(0)

  watch(
    [() => Boolean(context().inactive), query, retry],
    async (_, __, onCleanup) => {
      if (context().inactive) {
        loading.value = false
        return
      }
      const request = new AbortController()
      onCleanup(() => request.abort())
      items.value = []
      nextCursor.value = null
      error.value = ''

      const currentQuery = query.value
      if (currentQuery.limit !== undefined && (!Number.isInteger(currentQuery.limit) || currentQuery.limit < 1 || currentQuery.limit > 100)) {
        loading.value = false
        error.value = 'Page limit must be an integer between 1 and 100.'
        return
      }

      loading.value = true
      try {
        const result = await approvals.searchApprovalInbox(currentQuery, request.signal)
        if (request.signal.aborted) return
        if (result.ok) {
          items.value = result.data.items
          nextCursor.value = result.data.nextCursor
        } else {
          error.value = formatControlError(result.error, {
            action: 'view approval inbox',
            notFoundMessage: 'Approval inbox is unavailable.',
          })
        }
      } catch {
        if (!request.signal.aborted) {
          error.value = 'Could not load approval inbox.'
        }
      } finally {
        if (!request.signal.aborted) loading.value = false
      }
    },
    { immediate: true, flush: 'sync' },
  )

  function applyFilters(next: Omit<ApprovalInboxQuery, 'cursor'>) {
    query.value = {
      ...(next.status?.trim() ? { status: next.status.trim() } : {}),
      ...(next.requiredRole?.trim() ? { requiredRole: next.requiredRole.trim() } : {}),
      ...(next.requestedBy?.trim() ? { requestedBy: next.requestedBy.trim() } : {}),
      ...(next.expiresBefore?.trim() ? { expiresBefore: next.expiresBefore.trim() } : {}),
      ...(next.limit !== undefined ? { limit: next.limit } : {}),
    }
  }

  function loadNextPage() {
    if (!nextCursor.value || loading.value) return
    query.value = { ...query.value, cursor: nextCursor.value }
  }

  function resetPagination() {
    if (loading.value) return
    const { cursor: _discarded, ...withoutCursor } = query.value
    query.value = withoutCursor
  }

  return {
    query,
    items,
    nextCursor,
    loading,
    error,
    retry,
    applyFilters,
    loadNextPage,
    resetPagination,
  }
}
