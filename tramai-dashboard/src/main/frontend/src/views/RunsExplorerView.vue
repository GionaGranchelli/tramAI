<script setup lang="ts">
import { onMounted, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { Activity, RefreshCw, Search } from 'lucide-vue-next'
import { createControlPlaneClient, type RunExplorerSummary } from '../api'
import { useRunExplorer } from '../composables/useRunExplorer'

const router = useRouter()
const { runs: runsClient } = createControlPlaneClient()
const { runs, total, loading, error, load } = useRunExplorer(runsClient)

const filter = reactive({
  query: '',
  status: '',
  limit: 50,
  offset: 0,
})

function loadPage() {
  load({ query: filter.query, status: filter.status, limit: filter.limit, offset: filter.offset })
}

function refresh() {
  filter.offset = 0
  loadPage()
}

function previousPage() {
  filter.offset = Math.max(0, filter.offset - filter.limit)
  loadPage()
}

function nextPage() {
  if (filter.offset + filter.limit <= 10_000 && filter.offset + filter.limit < total.value) {
    filter.offset += filter.limit
    loadPage()
  }
}

function hasBoundScope(run: RunExplorerSummary): boolean {
  return [run.workloadId, run.environmentId, run.deploymentId, run.configurationId, run.configurationVersion]
    .every(value => typeof value === 'string' && value.trim().length > 0)
}

function openRun(run: RunExplorerSummary) {
  if (!hasBoundScope(run)) return
  router.push({
    name: 'timeline',
    query: {
      workflowRunId: run.workflowRunId,
      workloadId: run.workloadId ?? '',
      environmentId: run.environmentId ?? '',
      deploymentId: run.deploymentId ?? '',
      configurationId: run.configurationId ?? '',
      configurationVersion: run.configurationVersion ?? '',
    },
  })
}

function formatTime(epochMillis: number): string {
  if (!epochMillis || epochMillis <= 0) return 'Unavailable'
  return new Date(epochMillis).toISOString().replace('T', ' ').slice(0, 19) + 'Z'
}

onMounted(() => {
  refresh()
})
</script>

<template>
  <section class="runs-page" aria-labelledby="runs-explorer-title">
    <div class="page-head">
      <div>
        <h1 id="runs-explorer-title">Runs Explorer</h1>
        <p class="page-sub">Browse governed workflow runs and click any row to inspect its flow graph and AI telemetry.</p>
      </div>
      <span class="studio-badge mono">{{ total }} run(s)</span>
    </div>

    <form class="filter-bar studio-panel" @submit.prevent="refresh">
      <div class="search-field">
        <Search :size="14" class="search-icon" />
        <input
          v-model="filter.query"
          type="text"
          class="studio-input mono search-input"
          placeholder="Search run ID or workflow name..."
          aria-label="Search runs"
        />
      </div>
      <select v-model="filter.status" class="studio-input" aria-label="Filter by recovery state">
        <option value="">All states</option>
        <option value="Normal">Normal</option>
        <option value="Required">Recovery Required</option>
      </select>
      <button type="submit" class="studio-btn studio-btn-primary" :aria-disabled="loading">
        <RefreshCw :size="13" />
        Refresh runs
      </button>
    </form>

    <div class="pagination" aria-label="Run pages">
      <button type="button" class="studio-btn" :disabled="loading || filter.offset === 0" @click="previousPage">Previous</button>
      <span>Showing {{ total === 0 ? 0 : filter.offset + 1 }}–{{ Math.min(filter.offset + runs.length, total) }} of {{ total }}</span>
      <button type="button" class="studio-btn" :disabled="loading || filter.offset + filter.limit >= total || filter.offset + filter.limit > 10_000" @click="nextPage">Next</button>
      <span v-if="filter.offset + filter.limit > 10_000 && filter.offset + filter.limit < total">Refine the search to browse additional runs.</span>
    </div>

    <p v-if="loading" role="status" class="status-note">Loading runs…</p>
    <p v-else-if="error" role="alert" class="studio-alert">{{ error }}</p>
    <p v-else-if="runs.length === 0" role="status" class="status-note">No persisted workflow runs found.</p>

    <div v-else class="table-wrap studio-panel">
      <table class="runs-table">
        <thead>
          <tr>
            <th>Run ID</th>
            <th>Workflow</th>
            <th>State</th>
            <th>Steps</th>
            <th>Last Step</th>
            <th>Workload Scope</th>
            <th>Updated</th>
            <th />
          </tr>
        </thead>
        <tbody>
          <tr v-for="run in runs" :key="run.workflowRunId" class="run-row" @click="openRun(run)">
            <td class="mono run-id">{{ run.workflowRunId }}</td>
            <td>{{ run.workflowName }}</td>
            <td>
              <span
                class="studio-badge"
                :class="run.recoveryState === 'Normal' ? 'studio-badge-allow' : 'studio-badge-warn'"
              >
                {{ run.recoveryState }}
              </span>
            </td>
            <td class="mono">{{ run.stepExecutions }} (next #{{ run.nextStepIndex }})</td>
            <td class="mono">{{ run.lastCompletedStepName ?? '—' }}</td>
            <td class="mono scope-cell">
              {{ hasBoundScope(run) ? `${run.workloadId}/${run.environmentId}/${run.deploymentId}` : 'Unbound' }}
            </td>
            <td class="mono">{{ formatTime(run.savedAtEpochMillis) }}</td>
            <td class="action-cell">
              <button type="button" class="studio-btn" :disabled="!hasBoundScope(run)" @click.stop="openRun(run)">
                <Activity :size="12" />
                Inspect
              </button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
.runs-page {
  max-width: 1440px;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.page-head h1 {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
}

.page-sub {
  margin: 3px 0 0;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.filter-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  padding: 12px;
  margin-bottom: 14px;
  align-items: center;
}

.search-field {
  position: relative;
  flex: 1;
  min-width: 240px;
  display: flex;
  align-items: center;
}

.search-icon {
  position: absolute;
  left: 10px;
  color: var(--text-muted);
  pointer-events: none;
}

.search-input {
  width: 100%;
  padding-left: 30px;
}

.status-note {
  color: var(--text-secondary);
  font-size: 12.5px;
  margin: 12px 0;
}

.table-wrap {
  overflow-x: auto;
}

.runs-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
}

.runs-table th {
  text-align: left;
  padding: 10px 12px;
  font-size: 11px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.05em;
  color: var(--text-muted);
  background: var(--bg-elevated);
  border-bottom: 1px solid var(--border-subtle);
}

.runs-table td {
  padding: 10px 12px;
  border-bottom: 1px solid var(--border-subtle);
  color: var(--text-primary);
}

.run-row {
  cursor: pointer;
  transition: background-color 0.12s ease;
}

.run-row:hover {
  background: var(--bg-elevated);
}

.run-id {
  color: var(--accent-hover);
  font-weight: 500;
}

.scope-cell {
  color: var(--text-secondary);
  font-size: 11.5px;
}

.action-cell {
  text-align: right;
}
</style>
