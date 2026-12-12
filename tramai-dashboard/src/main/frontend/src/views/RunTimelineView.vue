<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Activity, GitBranch, Layers, RefreshCw, ShieldCheck } from 'lucide-vue-next'
import { createControlPlaneClient, type LlmInteractionPayload, type TraceSpanResponse } from '../api'
import { useReconstructionRead } from '../composables/useReconstructionRead'
import { type TimelineQueryTarget, useTimelineRead } from '../composables/useTimelineRead'
import GovernanceSnapshotPanel from './GovernanceSnapshotPanel.vue'
import InvocationTimelineList from './InvocationTimelineList.vue'
import ReconstructionEvidencePanel from './ReconstructionEvidencePanel.vue'
import TimelineSummaryPanel from './TimelineSummaryPanel.vue'
import ExecutionFlowGraph from './trace/ExecutionFlowGraph.vue'
import ExecutionWaterfall from './trace/ExecutionWaterfall.vue'
import SpanInspectorDrawer from './trace/SpanInspectorDrawer.vue'
import { buildExecutionGraph, type StudioNodeData } from './trace/buildExecutionGraph'

const route = useRoute()
const router = useRouter()
const heading = ref<HTMLHeadingElement>()

function firstString(value: unknown): string {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return ''
}

type ScopeFields = {
  workflowRunId: string
  workloadId: string
  environmentId: string
  deploymentId: string
  configurationId: string
  configurationVersion: string
}

function allScopeFields(f: ScopeFields): readonly string[] {
  return [f.workflowRunId, f.workloadId, f.environmentId, f.deploymentId, f.configurationId, f.configurationVersion]
}

const routeFields = computed(() => ({
  workflowRunId: firstString(route.params.workflowRunId).trim() || firstString(route.query.workflowRunId).trim(),
  workloadId: firstString(route.params.workloadId).trim() || firstString(route.query.workloadId).trim(),
  environmentId: firstString(route.params.environmentId).trim() || firstString(route.query.environmentId).trim(),
  deploymentId: firstString(route.params.deploymentId).trim() || firstString(route.query.deploymentId).trim(),
  configurationId: firstString(route.query.configurationId).trim(),
  configurationVersion: firstString(route.query.configurationVersion).trim(),
}))

const form = reactive<ScopeFields>({
  workflowRunId: '',
  workloadId: '',
  environmentId: '',
  deploymentId: '',
  configurationId: '',
  configurationVersion: '',
})
const formError = ref('')

watch(
  () => route.fullPath,
  () => {
    formError.value = ''
  },
)

watch(
  routeFields,
  fields => {
    form.workflowRunId = fields.workflowRunId
    form.workloadId = fields.workloadId
    form.environmentId = fields.environmentId
    form.deploymentId = fields.deploymentId
    form.configurationId = fields.configurationId
    form.configurationVersion = fields.configurationVersion
  },
  { immediate: true },
)

const activeTarget = computed<TimelineQueryTarget | null>(() => {
  const f = routeFields.value
  if (allScopeFields(f).some(value => value.trim().length === 0)) return null
  return {
    workflowRunId: f.workflowRunId,
    scope: {
      workloadId: f.workloadId,
      environmentId: f.environmentId,
      deploymentId: f.deploymentId,
      configurationId: f.configurationId,
      configurationVersion: f.configurationVersion,
    },
  }
})

const hasPartialInput = computed(() => {
  const f = routeFields.value
  return activeTarget.value === null && allScopeFields(f).some(value => value.trim().length > 0)
})

const isTimelineRoute = computed(() => route.name === 'timeline' || route.name === 'workload-run-timeline')

const { timeline: timelineClient, runs: runsClient } = createControlPlaneClient()
const { timeline, loading, error, retry } = useTimelineRead(
  () => ({
    path: route.fullPath,
    target: activeTarget.value,
    hasPartialInput: hasPartialInput.value,
    inactive: !isTimelineRoute.value,
  }),
  timelineClient,
)
const {
  reconstruction,
  loading: reconstructionLoading,
  error: reconstructionError,
  loadReconstruction,
  reset: resetReconstruction,
} = useReconstructionRead(timelineClient)

const traceMode = ref<'graph' | 'waterfall'>('graph')
const selectedNode = ref<StudioNodeData | null>(null)
const spanResponse = ref<TraceSpanResponse | null>(null)
const spanError = ref<string | null>(null)
const attemptPayload = ref<LlmInteractionPayload | null>(null)
const payloadStatus = ref<'IDLE' | 'LOADING' | 'FOUND' | 'DISABLED' | 'NOT_RECORDED' | 'ERROR'>('IDLE')
const payloadError = ref<string | null>(null)
let payloadAbortController: AbortController | null = null
let spansAbortController: AbortController | null = null

watch(
  [activeTarget, isTimelineRoute],
  async ([target, active]) => {
    spansAbortController?.abort()
    spanResponse.value = null
    spanError.value = null
    if (!target || !active) return
    const controller = new AbortController()
    spansAbortController = controller
    try {
      const res = await runsClient.getRunSpans(target.workflowRunId, target.scope, { signal: controller.signal })
      if (controller.signal.aborted) return
      if (res.ok && res.data.status === 'FOUND') {
        spanResponse.value = res.data
      } else {
        spanError.value = res.ok ? 'Span projection is unavailable.' : res.error.message
      }
    } catch (err) {
      if (!controller.signal.aborted) spanError.value = err instanceof Error ? err.message : 'Span projection is unavailable.'
    }
  },
  { immediate: true },
)

watch([selectedNode, activeTarget], () => {
  payloadAbortController?.abort()
  attemptPayload.value = null
  payloadError.value = null
  payloadStatus.value = 'IDLE'
})

async function loadPayload() {
  const node = selectedNode.value
  const target = activeTarget.value
  if (!node?.attempt || !target) return
  payloadAbortController?.abort()
  const controller = new AbortController()
  payloadAbortController = controller
  payloadStatus.value = 'LOADING'
  payloadError.value = null
  try {
    const res = await runsClient.getAttemptPayload(
      target.workflowRunId, node.attempt.invocationId, node.attempt.attempt, target.scope,
      { signal: controller.signal },
    )
    if (controller.signal.aborted) return
    if (res.ok && res.data.status === 'FOUND' && res.data.payload) {
      attemptPayload.value = res.data.payload
      payloadStatus.value = 'FOUND'
    } else if (!res.ok && res.error.kind === 'NOT_FOUND' && res.error.reasonCode === 'trace-payloads-disabled') {
      payloadStatus.value = 'DISABLED'
    } else if (!res.ok && res.error.kind === 'NOT_FOUND' && res.error.reasonCode === 'trace-payload-not-recorded') {
      payloadStatus.value = 'NOT_RECORDED'
    } else {
      payloadError.value = res.ok ? 'Unexpected payload response.' : res.error.message
      payloadStatus.value = 'ERROR'
    }
  } catch (err) {
    if (!controller.signal.aborted) {
      payloadError.value = err instanceof Error ? err.message : 'Network error loading payload.'
      payloadStatus.value = 'ERROR'
    }
  }
}

watch(
  [timeline, spanResponse],
  ([value, spans]) => {
    if (!value) {
      selectedNode.value = null
      return
    }
    const graph = buildExecutionGraph(value, spans)
    selectedNode.value = graph.nodes.find(n => n.data.kind === 'run')?.data ?? null
  },
  { immediate: true },
)

watch(
  () => route.fullPath,
  () => resetReconstruction(),
)

onMounted(() => {
  if (isTimelineRoute.value) heading.value?.focus()
})

watch(
  () => route.name,
  name => {
    if (name === 'timeline' || name === 'workload-run-timeline') heading.value?.focus()
  },
  { flush: 'post' },
)

function submitScope() {
  const trimmed: ScopeFields = {
    workflowRunId: form.workflowRunId.trim(),
    workloadId: form.workloadId.trim(),
    environmentId: form.environmentId.trim(),
    deploymentId: form.deploymentId.trim(),
    configurationId: form.configurationId.trim(),
    configurationVersion: form.configurationVersion.trim(),
  }
  if (allScopeFields(trimmed).some(value => value.length === 0)) {
    formError.value = 'Provide a workflow run ID and complete governed workload scope.'
    return
  }
  formError.value = ''
  router.push({
    name: 'timeline',
    query: trimmed,
  })
}
</script>

<template>
  <section class="timeline-page" aria-labelledby="timeline-title">
    <div class="page-header">
      <div>
        <h1 ref="heading" id="timeline-title" tabindex="-1">Semantic Run Timeline</h1>
        <p class="page-sub">Inspect causal execution flow, LLM invocations, retries, and governed provenance.</p>
      </div>
    </div>

    <form class="scope-form studio-panel" @submit.prevent="submitScope">
      <div class="scope-grid">
        <div class="field">
          <label for="timeline-run-id">Workflow run ID</label>
          <input id="timeline-run-id" v-model="form.workflowRunId" type="text" class="studio-input mono" required />
        </div>
        <div class="field">
          <label for="timeline-workload-id">Workload ID</label>
          <input id="timeline-workload-id" v-model="form.workloadId" type="text" class="studio-input mono" required />
        </div>
        <div class="field">
          <label for="timeline-environment-id">Environment ID</label>
          <input id="timeline-environment-id" v-model="form.environmentId" type="text" class="studio-input mono" required />
        </div>
        <div class="field">
          <label for="timeline-deployment-id">Deployment ID</label>
          <input id="timeline-deployment-id" v-model="form.deploymentId" type="text" class="studio-input mono" required />
        </div>
        <div class="field">
          <label for="timeline-config-id">Configuration ID</label>
          <input id="timeline-config-id" v-model="form.configurationId" type="text" class="studio-input mono" required />
        </div>
        <div class="field">
          <label for="timeline-config-version">Configuration version</label>
          <input id="timeline-config-version" v-model="form.configurationVersion" type="text" class="studio-input mono" required />
        </div>
      </div>

      <div class="form-actions">
        <button type="submit" class="studio-btn studio-btn-primary">
          <Activity :size="13" />
          Load timeline
        </button>
        <button v-if="activeTarget" type="button" class="studio-btn" :aria-disabled="loading" @click="!loading && retry++">
          <RefreshCw :size="13" />
          Refresh timeline
        </button>
        <button
          v-if="activeTarget"
          type="button"
          class="studio-btn"
          :aria-disabled="reconstructionLoading"
          @click="!reconstructionLoading && activeTarget && loadReconstruction(activeTarget)"
        >
          <ShieldCheck :size="13" />
          Load forensic reconstruction
        </button>
      </div>
    </form>

    <p v-if="loading" role="status" class="status-note">Loading semantic run timeline…</p>
    <p v-else-if="formError || error" role="alert" class="studio-alert">{{ formError || error }}</p>
    <template v-else-if="timeline">
      <TimelineSummaryPanel :timeline="timeline" />

      <div class="studio-trace-section">
        <div class="trace-toolbar">
          <div class="trace-title">
            <GitBranch :size="15" />
            <span>Execution Flow &amp; Trace Studio</span>
          </div>
          <div class="mode-switch" role="group" aria-label="Trace visualization mode">
            <button
              type="button"
              class="mode-btn"
              :class="{ active: traceMode === 'graph' }"
              @click="traceMode = 'graph'"
            >
              <GitBranch :size="13" />
              Flow Graph
            </button>
            <button
              type="button"
              class="mode-btn"
              :class="{ active: traceMode === 'waterfall' }"
              @click="traceMode = 'waterfall'"
            >
              <Layers :size="13" />
              Waterfall
            </button>
          </div>
        </div>

        <p v-if="spanError" role="status" class="studio-alert">{{ spanError }}</p>
        <p v-else-if="!spanResponse" role="status">Loading span projection…</p>
        <div v-if="spanResponse" class="trace-split">
          <div class="trace-canvas">
            <ExecutionFlowGraph
              v-if="traceMode === 'graph'"
              :timeline="timeline"
              :span-response="spanResponse"
              :selected-node-id="selectedNode?.id ?? null"
              @select="selectedNode = $event"
            />
            <ExecutionWaterfall
              v-else
              :timeline="timeline"
              :span-response="spanResponse"
              :selected-node-id="selectedNode?.id ?? null"
              @select="selectedNode = $event"
            />
          </div>
          <SpanInspectorDrawer
            :node="selectedNode"
            :payload="attemptPayload"
            :payload-status="payloadStatus"
            :payload-error="payloadError"
            @load-payload="loadPayload"
          />
        </div>
      </div>

      <InvocationTimelineList :invocations="timeline.invocations" :history="timeline.history" />
      <GovernanceSnapshotPanel :governance="timeline.governance" />
      <section class="studio-panel logs-separation-note" aria-label="Application Logs">
        <h3>Application Logs</h3>
        <p class="status-note">
          Application logs are not exposed by the Sovereign Governance API and remain strictly distinct from
          the hash-chained audit &amp; policy evidence shown above.
        </p>
      </section>
    </template>
    <p v-else role="status" class="status-note">
      Enter a workflow run ID and governed workload scope to inspect its semantic timeline.
    </p>

    <p v-if="reconstructionLoading" role="status" class="status-note">Loading forensic reconstruction…</p>
    <p v-else-if="reconstructionError" role="alert" class="studio-alert">{{ reconstructionError }}</p>
    <ReconstructionEvidencePanel v-else-if="reconstruction" :reconstruction="reconstruction" />
  </section>
</template>

<style scoped>
.timeline-page {
  max-width: 1440px;
  overflow-wrap: anywhere;
}

.page-header {
  margin-bottom: 14px;
}

.page-header h1 {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.page-sub {
  margin: 3px 0 0;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.scope-form {
  padding: 14px;
  margin-bottom: 16px;
}

.scope-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 10px 12px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.field label {
  font-size: 11px;
  font-weight: 500;
  color: var(--text-secondary);
}

.form-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
}

.status-note {
  color: var(--text-secondary);
  font-size: 12.5px;
  margin: 12px 0;
}

.studio-trace-section {
  margin: 14px 0;
}

.trace-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.trace-title {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13.5px;
  font-weight: 600;
}

.mode-switch {
  display: inline-flex;
  padding: 2px;
  border-radius: 7px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
}

.mode-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 10px;
  border: none;
  border-radius: 5px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}

.mode-btn.active {
  background: var(--accent-soft);
  color: var(--accent-hover);
}

.trace-split {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(320px, 1fr);
  gap: 12px;
  align-items: stretch;
}

.trace-canvas {
  min-width: 0;
}

.timeline-page :focus-visible {
  outline: 2px solid var(--accent-primary);
  outline-offset: 2px;
}

@media (max-width: 1080px) {
  .trace-split {
    grid-template-columns: 1fr;
  }
}
</style>
