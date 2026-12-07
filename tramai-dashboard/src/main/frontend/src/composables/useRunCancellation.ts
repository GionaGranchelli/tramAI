import { ref, shallowRef } from 'vue'
import type { createCancellationClient, WorkflowCancellationResponse } from '../api'
import { formatControlError } from './controlErrorMessage'
import { isValidScopeSegment } from './scopeValidation'

export interface RunCancellationSubmission {
  readonly workflowName: string
  readonly runId: string
  readonly expectedRevision: number | null
  readonly reason: string
  readonly correlationId?: string
}

export function useRunCancellation(
  cancellation: Pick<ReturnType<typeof createCancellationClient>, 'cancelWorkflowRun'>,
) {
  const submitting = ref(false)
  const error = ref('')
  const result = shallowRef<WorkflowCancellationResponse>()

  async function submitCancellation(input: RunCancellationSubmission): Promise<boolean> {
    if (submitting.value) return false

    const workflowName = input.workflowName.trim()
    const runId = input.runId.trim()
    const reason = input.reason.trim()

    if (!isValidScopeSegment(workflowName) || !isValidScopeSegment(runId)) {
      error.value = 'Provide a valid workflow name and run ID.'
      return false
    }
    if (input.expectedRevision === null || !Number.isSafeInteger(input.expectedRevision) || input.expectedRevision < 0) {
      error.value = 'Provide a non-negative integer expected revision.'
      return false
    }
    if (!reason) {
      error.value = 'Provide a non-blank cancellation reason.'
      return false
    }

    submitting.value = true
    error.value = ''
    result.value = undefined
    try {
      const response = await cancellation.cancelWorkflowRun({
        workflowName,
        runId,
        expectedRevision: input.expectedRevision,
        reason,
        ...(input.correlationId?.trim() ? { correlationId: input.correlationId.trim() } : {}),
      })
      if (response.ok) {
        result.value = response.data
        return true
      }
      error.value = formatControlError(response.error, {
        action: 'cancel workflow run',
        notFoundMessage: 'Workflow run not found.',
        conflictLabel: 'Workflow run cancellation rejected',
      })
      return false
    } catch {
      error.value = 'Could not cancel workflow run.'
      return false
    } finally {
      submitting.value = false
    }
  }

  return {
    submitting,
    error,
    result,
    submitCancellation,
  }
}
