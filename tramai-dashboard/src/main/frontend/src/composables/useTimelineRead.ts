import { ref, shallowRef, watch } from 'vue'
import type { ControlPlaneError, createTimelineClient, GovernedRunScope, SemanticTimeline } from '../api'
import { isValidScopeSegment, safeReasonSuffix } from './scopeValidation'

export interface TimelineQueryTarget {
  readonly workflowRunId: string
  readonly scope: GovernedRunScope
}

export type TimelineReadStatus =
  | 'IDLE'
  | 'FOUND'
  | 'NOT_MATERIALIZED'
  | 'NOT_AVAILABLE'
  | 'SCOPE_MISMATCH'
  | 'UNSUPPORTED_FORMAT'
  | 'INVALID_STORED_PROJECTION'
  | 'ERROR'

export interface TimelineReadContext {
  readonly path: string
  readonly target: TimelineQueryTarget | null
  readonly hasPartialInput?: boolean
  readonly inactive?: boolean
}

export function useTimelineRead(
  context: () => TimelineReadContext,
  timelineClient: Pick<ReturnType<typeof createTimelineClient>, 'getSemanticTimeline'>,
) {
  const timeline = shallowRef<SemanticTimeline>()
  const status = ref<TimelineReadStatus>('IDLE')
  const loading = ref(false)
  const error = ref('')
  const retry = ref(0)

  watch(
    [() => context().path, () => targetKey(context().target), () => Boolean(context().hasPartialInput), () => Boolean(context().inactive), retry],
    async (_, __, onCleanup) => {
      const current = context()
      if (current.inactive) {
        loading.value = false
        return
      }
      const request = new AbortController()
      onCleanup(() => request.abort())
      timeline.value = undefined
      error.value = ''

      if (!current.target) {
        loading.value = false
        if (current.hasPartialInput) {
          status.value = 'ERROR'
          error.value = 'Provide a workflow run ID and complete governed workload scope.'
        } else {
          status.value = 'IDLE'
        }
        return
      }

      const trimmedTarget: TimelineQueryTarget = {
        workflowRunId: current.target.workflowRunId.trim(),
        scope: {
          workloadId: current.target.scope.workloadId.trim(),
          environmentId: current.target.scope.environmentId.trim(),
          deploymentId: current.target.scope.deploymentId.trim(),
          configurationId: current.target.scope.configurationId.trim(),
          configurationVersion: current.target.scope.configurationVersion.trim(),
        },
      }

      if (!hasValidScope(trimmedTarget)) {
        loading.value = false
        status.value = 'ERROR'
        error.value = 'Invalid workflow run ID or governed workload scope.'
        return
      }

      status.value = 'IDLE'
      loading.value = true

      try {
        const result = await timelineClient.getSemanticTimeline(trimmedTarget.workflowRunId, trimmedTarget.scope, request.signal)
        if (request.signal.aborted) return
        if (!result.ok) {
          const mapped = mapTransportError(result.error)
          status.value = mapped.status
          error.value = mapped.message
        } else if (
          result.data.workflowRunId !== trimmedTarget.workflowRunId ||
          (result.data.timeline && result.data.timeline.workflowRunId !== trimmedTarget.workflowRunId)
        ) {
          status.value = 'SCOPE_MISMATCH'
          error.value = 'The server returned a timeline for a different workflow run.'
        } else if (result.data.status === 'FOUND') {
          if (result.data.timeline) {
            status.value = 'FOUND'
            timeline.value = result.data.timeline
          } else {
            status.value = 'ERROR'
            error.value = 'Semantic timeline payload was missing.'
          }
        } else {
          status.value = result.data.status
          error.value = statusMessage(result.data.status, result.data.reasonCode)
        }
      } catch {
        if (!request.signal.aborted) {
          status.value = 'ERROR'
          error.value = 'Could not load semantic run timeline.'
        }
      } finally {
        if (!request.signal.aborted) loading.value = false
      }
    },
    { immediate: true, flush: 'sync' },
  )

  return { timeline, status, loading, error, retry }
}

function scopeSegments(target: TimelineQueryTarget): readonly string[] {
  return [
    target.workflowRunId,
    target.scope.workloadId,
    target.scope.environmentId,
    target.scope.deploymentId,
    target.scope.configurationId,
    target.scope.configurationVersion,
  ]
}

function targetKey(target: TimelineQueryTarget | null): string {
  if (!target) return ''
  return JSON.stringify(scopeSegments(target))
}

function hasValidScope(target: TimelineQueryTarget): boolean {
  return scopeSegments(target).every(isValidScopeSegment)
}

function statusMessage(status: Exclude<TimelineReadStatus, 'IDLE' | 'FOUND' | 'ERROR'>, reasonCode?: string): string {
  const suffix = safeReasonSuffix(reasonCode)
  switch (status) {
    case 'NOT_MATERIALIZED':
      return `Semantic timeline is not materialized for this workflow run${suffix}.`
    case 'NOT_AVAILABLE':
      return `Semantic timeline query service is unavailable for this run${suffix}.`
    case 'SCOPE_MISMATCH':
      return `Run timeline does not match the requested governed workload scope${suffix}.`
    case 'UNSUPPORTED_FORMAT':
      return `Stored timeline projection uses an unsupported format${suffix}.`
    case 'INVALID_STORED_PROJECTION':
      return `Stored timeline projection failed validation${suffix}.`
  }
}

function mapTransportError(error: ControlPlaneError): { status: TimelineReadStatus; message: string } {
  const reasonCode = 'reasonCode' in error ? error.reasonCode : undefined
  const suffix = safeReasonSuffix(reasonCode)
  if (error.status === 401) return { status: 'ERROR', message: 'Sign in through the host application to view run timelines.' }
  if (error.status === 403) {
    return { status: 'ERROR', message: `Your account does not have permission to inspect run timelines${suffix}.` }
  }
  if (error.status === 400) return { status: 'ERROR', message: 'Invalid workflow run ID or governed workload scope.' }
  if (error.status === 404) {
    const mappedStatus: TimelineReadStatus = reasonCode === 'NOT_AVAILABLE' ? 'NOT_AVAILABLE' : 'NOT_MATERIALIZED'
    return { status: mappedStatus, message: statusMessage(mappedStatus, reasonCode) }
  }
  if (error.status === 409) {
    if (reasonCode === 'UNSUPPORTED_FORMAT') return { status: 'UNSUPPORTED_FORMAT', message: statusMessage('UNSUPPORTED_FORMAT', reasonCode) }
    if (reasonCode === 'INVALID_STORED_PROJECTION') {
      return { status: 'INVALID_STORED_PROJECTION', message: statusMessage('INVALID_STORED_PROJECTION', reasonCode) }
    }
    return { status: 'SCOPE_MISMATCH', message: statusMessage('SCOPE_MISMATCH', reasonCode) }
  }
  if (error.status === 501 || error.status === 503) {
    return { status: 'NOT_AVAILABLE', message: 'Semantic timeline service is unavailable.' }
  }
  return { status: 'ERROR', message: 'Could not load semantic run timeline.' }
}
