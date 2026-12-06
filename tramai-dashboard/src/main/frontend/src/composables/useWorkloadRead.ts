import { ref, shallowRef, watch } from 'vue'
import type { createWorkloadsClient, WorkloadRegistrationView } from '../api'

export function useWorkloadRead(
  context: () => { path: string; params: Record<string, unknown>; inactive?: boolean },
  workloads: Pick<ReturnType<typeof createWorkloadsClient>, 'listWorkloads' | 'getWorkloadAuthoritative'>,
) {
  const rows = shallowRef<readonly WorkloadRegistrationView[]>([])
  const detail = shallowRef<WorkloadRegistrationView>()
  const loading = ref(true)
  const error = ref('')
  const retry = ref(0)

  watch([() => context().path, retry], async (_, __, onCleanup) => {
    if (context().inactive) return
    const request = new AbortController()
    onCleanup(() => request.abort())
    rows.value = []
    detail.value = undefined
    error.value = ''
    loading.value = true

    const { workloadId, environmentId, deploymentId } = context().params
    if (typeof workloadId === 'string' && typeof environmentId === 'string' && typeof deploymentId === 'string') {
      const result = await workloads.getWorkloadAuthoritative({ workloadId, environmentId, deploymentId }, request.signal)
      if (request.signal.aborted) return
      if (!result.ok) error.value = readError(result.error.status, true)
      else if (result.data.workloadId !== workloadId || result.data.environmentId !== environmentId ||
        result.data.deploymentId !== deploymentId) error.value = 'The server returned a different deployment scope.'
      else detail.value = result.data
    } else {
      const result = await workloads.listWorkloads(request.signal)
      if (request.signal.aborted) return
      if (result.ok) rows.value = result.data
      else error.value = readError(result.error.status, false)
    }
    loading.value = false
  }, { immediate: true, flush: 'sync' })

  return { rows, detail, loading, error, retry }
}

function readError(status: number, scoped: boolean): string {
  if (status === 401) return 'Sign in through the host application to view workloads.'
  if (status === 403) return 'Your account does not have permission to view workloads.'
  if (status === 404) return scoped ? 'Workload deployment not found or unavailable.' : 'Workload inventory is unavailable.'
  if (status === 501 || status === 503) return 'Workload data is unavailable.'
  return 'Could not load workload data.'
}
