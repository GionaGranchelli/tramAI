import { ref } from 'vue'
import type { RunExplorerFilter, RunExplorerSummary, RunsClient } from '../api'
import { formatControlError } from './controlErrorMessage'

export function useRunExplorer(client: RunsClient) {
  const runs = ref<readonly RunExplorerSummary[]>([])
  const total = ref(0)
  const loading = ref(false)
  const error = ref<string | null>(null)
  let activeController: AbortController | null = null

  async function load(filter: RunExplorerFilter = {}) {
    activeController?.abort()
    const controller = new AbortController()
    activeController = controller
    loading.value = true
    error.value = null
    try {
      const result = await client.listRuns(filter, { signal: controller.signal })
      if (controller.signal.aborted) return
      if (result.ok) {
        runs.value = result.data.runs
        total.value = result.data.total
      } else {
        error.value = formatControlError(result.error, {
          action: 'inspect workflow runs',
          notFoundMessage: 'Run explorer endpoint is unavailable.',
        })
      }
    } catch {
      if (controller.signal.aborted) return
      error.value = 'Unable to load workflow runs.'
    } finally {
      if (activeController === controller) {
        loading.value = false
      }
    }
  }

  return {
    runs,
    total,
    loading,
    error,
    load,
  }
}
