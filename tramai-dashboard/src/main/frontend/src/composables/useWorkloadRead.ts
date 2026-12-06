import { ref, shallowRef, watch } from 'vue'
import type { ControlPlaneError, createWorkloadsClient, WorkloadRegistrationView } from '../api'

export function useWorkloadRead(
  context: () => { path: string; params: Record<string, unknown>; scoped?: boolean; inactive?: boolean },
  workloads: Pick<ReturnType<typeof createWorkloadsClient>, 'listWorkloads' | 'getWorkloadAuthoritative'>,
) {
  const rows = shallowRef<readonly WorkloadRegistrationView[]>([])
  const detail = shallowRef<WorkloadRegistrationView>()
  const loading = ref(true)
  const error = ref('')
  const retry = ref(0)

  watch([() => context().path, () => Boolean(context().inactive), retry], async (_, __, onCleanup) => {
    const current = context()
    if (current.inactive) {
      loading.value = false
      return
    }
    const request = new AbortController()
    onCleanup(() => request.abort())
    rows.value = []
    detail.value = undefined
    error.value = ''
    loading.value = true

    const { workloadId, environmentId, deploymentId } = current.params
    const isScoped = current.scoped ?? (
      typeof workloadId === 'string' && typeof environmentId === 'string' && typeof deploymentId === 'string'
    )

    try {
      if (isScoped) {
        if (!isValidScopeSegment(workloadId) || !isValidScopeSegment(environmentId) || !isValidScopeSegment(deploymentId)) {
          error.value = 'Invalid workload deployment scope.'
        } else {
          const result = await workloads.getWorkloadAuthoritative({ workloadId, environmentId, deploymentId }, request.signal)
          if (request.signal.aborted) return
          if (!result.ok) error.value = readError(result.error, true)
          else if (result.data.workloadId !== workloadId || result.data.environmentId !== environmentId ||
            result.data.deploymentId !== deploymentId) error.value = 'The server returned a different deployment scope.'
          else detail.value = result.data
        }
      } else {
        const result = await workloads.listWorkloads(request.signal)
        if (request.signal.aborted) return
        if (result.ok) rows.value = result.data
        else error.value = readError(result.error, false)
      }
    } catch {
      if (!request.signal.aborted) error.value = 'Could not load workload data.'
    } finally {
      if (!request.signal.aborted) loading.value = false
    }
  }, { immediate: true, flush: 'sync' })

  return { rows, detail, loading, error, retry }
}

function isValidScopeSegment(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0 && value !== '.' && value !== '..'
}

function readError(error: ControlPlaneError, scoped: boolean): string {
  if (error.status === 401) return 'Sign in through the host application to view workloads.'
  if (error.status === 403) {
    if (error.kind === 'UNAUTHORIZED' && error.reasonCode !== 'HTTP_ERROR' && /^[a-z0-9][a-z0-9._-]*$/i.test(error.reasonCode)) {
      return `Your account does not have permission to view workloads (${error.reasonCode}).`
    }
    return 'Your account does not have permission to view workloads.'
  }
  if (error.status === 400) return scoped ? 'Invalid workload deployment scope.' : 'Could not load workload data.'
  if (error.status === 404) return scoped ? 'Workload deployment not found or unavailable.' : 'Workload inventory is unavailable.'
  if (error.status === 501 || error.status === 503) return 'Workload data is unavailable.'
  return 'Could not load workload data.'
}
