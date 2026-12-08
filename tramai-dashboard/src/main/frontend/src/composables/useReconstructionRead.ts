import { getCurrentScope, onScopeDispose, ref, shallowRef } from 'vue'
import type { createTimelineClient, ReconstructionResult } from '../api'
import { formatControlError } from './controlErrorMessage'
import { isValidScopeSegment, safeReasonSuffix } from './scopeValidation'
import type { TimelineQueryTarget } from './useTimelineRead'

export function useReconstructionRead(
  timelineClient: Pick<ReturnType<typeof createTimelineClient>, 'getForensicReconstruction'>,
) {
  const reconstruction = shallowRef<ReconstructionResult>()
  const loading = ref(false)
  const error = ref('')
  let activeController: AbortController | null = null

  function reset() {
    if (activeController) {
      activeController.abort()
      activeController = null
    }
    loading.value = false
    error.value = ''
    reconstruction.value = undefined
  }

  if (getCurrentScope()) onScopeDispose(reset)

  async function loadReconstruction(target: TimelineQueryTarget): Promise<boolean> {
    if (loading.value) return false

    const trimmed: TimelineQueryTarget = {
      workflowRunId: target.workflowRunId.trim(),
      scope: {
        workloadId: target.scope.workloadId.trim(),
        environmentId: target.scope.environmentId.trim(),
        deploymentId: target.scope.deploymentId.trim(),
        configurationId: target.scope.configurationId.trim(),
        configurationVersion: target.scope.configurationVersion.trim(),
      },
    }
    const segments = [
      trimmed.workflowRunId,
      trimmed.scope.workloadId,
      trimmed.scope.environmentId,
      trimmed.scope.deploymentId,
      trimmed.scope.configurationId,
      trimmed.scope.configurationVersion,
    ]
    if (!segments.every(isValidScopeSegment)) {
      error.value = 'Invalid workflow run ID or governed workload scope.'
      reconstruction.value = undefined
      return false
    }

    const controller = new AbortController()
    activeController = controller
    loading.value = true
    error.value = ''
    reconstruction.value = undefined

    try {
      const result = await timelineClient.getForensicReconstruction(
        trimmed.workflowRunId,
        trimmed.scope,
        controller.signal,
      )
      if (controller.signal.aborted) return false

      if (!result.ok) {
        error.value = formatControlError(result.error, {
          action: 'load forensic reconstruction',
          notFoundMessage: 'Forensic reconstruction is not available for this run.',
          conflictLabel: 'Forensic reconstruction unavailable',
        })
        return false
      }

      const data = result.data
      if (data.status === 'RECONSTRUCTED' && data.reconstruction) {
        const rec = data.reconstruction
        const gs = rec.request.timeline.governanceScope
        const scopeMismatch =
          gs !== null &&
          (gs.workloadId !== trimmed.scope.workloadId ||
            gs.environmentId !== trimmed.scope.environmentId ||
            gs.deploymentId !== trimmed.scope.deploymentId ||
            (gs.workflowRunId !== null && gs.workflowRunId !== trimmed.workflowRunId))
        if (
          data.workflowRunId !== trimmed.workflowRunId ||
          rec.request.timeline.workflowRunId !== trimmed.workflowRunId ||
          rec.timeline.workflowRunId !== trimmed.workflowRunId ||
          scopeMismatch
        ) {
          error.value = 'The server returned a reconstruction for a different workflow run.'
          return false
        }
        reconstruction.value = rec
        return true
      }

      const suffix = safeReasonSuffix(data.reasonCode ?? data.status)
      error.value = `Forensic reconstruction unavailable${suffix}.`
      return false
    } catch {
      if (!controller.signal.aborted) {
        error.value = 'Could not load forensic reconstruction.'
      }
      return false
    } finally {
      if (activeController === controller) {
        activeController = null
        loading.value = false
      }
    }
  }

  return {
    reconstruction,
    loading,
    error,
    loadReconstruction,
    reset,
  }
}
