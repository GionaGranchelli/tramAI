import { getCurrentScope, onScopeDispose, ref, shallowRef, watch } from 'vue'
import type { ApprovalControlPlaneResponse, ApprovalStatusView, ApprovalWorkItemView, createApprovalsClient } from '../api'
import { formatControlError } from './controlErrorMessage'
import { isValidScopeSegment } from './scopeValidation'

export interface ApprovalDecisionContext {
  readonly approvalId: string
  readonly inactive?: boolean
}

export function useApprovalDecision(
  context: () => ApprovalDecisionContext,
  approvals: Pick<ReturnType<typeof createApprovalsClient>, 'getApprovalWorkItem' | 'getApprovalStatus' | 'approveRequest' | 'denyRequest'>,
) {
  const workItem = shallowRef<ApprovalWorkItemView>()
  const statusView = shallowRef<ApprovalStatusView>()
  const loading = ref(false)
  const loadError = ref('')
  const submitting = ref(false)
  const decisionError = ref('')
  const decisionResult = shallowRef<ApprovalControlPlaneResponse>()
  const retry = ref(0)

  let activeSubmitController: AbortController | null = null

  function abortPendingSubmit() {
    if (activeSubmitController) {
      activeSubmitController.abort()
      activeSubmitController = null
    }
    submitting.value = false
  }

  if (getCurrentScope()) onScopeDispose(abortPendingSubmit)

  watch(
    [() => context().approvalId.trim(), () => Boolean(context().inactive)],
    () => {
      abortPendingSubmit()
      decisionError.value = ''
      decisionResult.value = undefined
    },
    { flush: 'sync' },
  )

  watch(
    [() => context().approvalId.trim(), () => Boolean(context().inactive), retry],
    async ([approvalId, inactive], _, onCleanup) => {
      if (inactive || !approvalId) {
        workItem.value = undefined
        statusView.value = undefined
        loadError.value = ''
        loading.value = false
        return
      }
      const request = new AbortController()
      onCleanup(() => request.abort())
      workItem.value = undefined
      statusView.value = undefined
      loadError.value = ''

      if (!isValidScopeSegment(approvalId)) {
        loading.value = false
        loadError.value = 'Invalid approval ID.'
        return
      }

      loading.value = true
      try {
        const [itemResult, statusResult] = await Promise.all([
          approvals.getApprovalWorkItem(approvalId, request.signal),
          approvals.getApprovalStatus(approvalId, request.signal),
        ])
        if (request.signal.aborted) return

        if (!itemResult.ok) {
          loadError.value = formatControlError(itemResult.error, {
            action: 'inspect approval work item',
            notFoundMessage: 'Approval request not found.',
          })
          return
        }
        if (!statusResult.ok) {
          loadError.value = formatControlError(statusResult.error, {
            action: 'inspect approval status',
            notFoundMessage: 'Approval request not found.',
          })
          return
        }
        if (itemResult.data.approvalId !== approvalId || statusResult.data.approvalId !== approvalId) {
          loadError.value = 'The server returned a different approval ID.'
          return
        }
        workItem.value = itemResult.data
        statusView.value = statusResult.data
      } catch {
        if (!request.signal.aborted) {
          loadError.value = 'Could not load approval details.'
        }
      } finally {
        if (!request.signal.aborted) loading.value = false
      }
    },
    { immediate: true, flush: 'sync' },
  )

  async function decide(
    action: 'approve' | 'deny',
    input: { readonly comment?: string; readonly correlationId?: string } = {},
  ): Promise<boolean> {
    if (submitting.value || loading.value) return false
    const approvalId = context().approvalId.trim()
    if (!isValidScopeSegment(approvalId)) {
      decisionError.value = 'Invalid approval ID.'
      return false
    }
    const expectedVersion = statusView.value?.version ?? workItem.value?.version
    if (typeof expectedVersion !== 'number' || !Number.isSafeInteger(expectedVersion) || expectedVersion < 0) {
      decisionError.value = 'Authoritative approval version is unavailable. Reload before deciding.'
      return false
    }

    const submitController = new AbortController()
    activeSubmitController = submitController
    submitting.value = true
    decisionError.value = ''
    decisionResult.value = undefined
    try {
      const payload = {
        expectedVersion,
        ...(input.comment?.trim() ? { comment: input.comment.trim() } : {}),
        ...(input.correlationId?.trim() ? { correlationId: input.correlationId.trim() } : {}),
      }
      const result = action === 'approve'
        ? await approvals.approveRequest(approvalId, payload, submitController.signal)
        : await approvals.denyRequest(approvalId, payload, submitController.signal)

      if (
        submitController.signal.aborted ||
        context().inactive ||
        context().approvalId.trim() !== approvalId
      ) {
        return false
      }

      if (result.ok) {
        decisionResult.value = result.data
        retry.value++
        return true
      }

      decisionError.value = formatControlError(result.error, {
        action: `${action} approval`,
        notFoundMessage: 'Approval request not found.',
        conflictLabel: 'Approval decision rejected',
      })
      if (result.error.kind === 'PRECONDITION_FAILED' && result.error.reasonCode === 'STALE') {
        retry.value++
      }
      return false
    } catch {
      if (!submitController.signal.aborted && !context().inactive && context().approvalId.trim() === approvalId) {
        decisionError.value = `Could not ${action} approval.`
      }
      return false
    } finally {
      if (activeSubmitController === submitController) {
        activeSubmitController = null
        submitting.value = false
      }
    }
  }

  return {
    workItem,
    statusView,
    loading,
    loadError,
    submitting,
    decisionError,
    decisionResult,
    retry,
    decide,
  }
}
