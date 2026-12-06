<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { createControlPlaneClient } from '../api'
import { type TimelineQueryTarget, useTimelineRead } from '../composables/useTimelineRead'
import GovernanceSnapshotPanel from './GovernanceSnapshotPanel.vue'
import InvocationTimelineList from './InvocationTimelineList.vue'
import TimelineSummaryPanel from './TimelineSummaryPanel.vue'

const route = useRoute()
const router = useRouter()
const heading = ref<HTMLHeadingElement>()

function firstString(value: unknown): string {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return ''
}

const routeFields = computed(() => ({
  workflowRunId: firstString(route.params.workflowRunId) || firstString(route.query.workflowRunId),
  workloadId: firstString(route.params.workloadId) || firstString(route.query.workloadId),
  environmentId: firstString(route.params.environmentId) || firstString(route.query.environmentId),
  deploymentId: firstString(route.params.deploymentId) || firstString(route.query.deploymentId),
  configurationId: firstString(route.query.configurationId),
  configurationVersion: firstString(route.query.configurationVersion),
}))

const form = reactive({
  workflowRunId: '',
  workloadId: '',
  environmentId: '',
  deploymentId: '',
  configurationId: '',
  configurationVersion: '',
})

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
  const all = [f.workflowRunId, f.workloadId, f.environmentId, f.deploymentId, f.configurationId, f.configurationVersion]
  if (all.some(value => value.trim().length === 0)) return null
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
  const all = [f.workflowRunId, f.workloadId, f.environmentId, f.deploymentId, f.configurationId, f.configurationVersion]
  return activeTarget.value === null && all.some(value => value.trim().length > 0)
})

const isTimelineRoute = computed(() => route.name === 'timeline' || route.name === 'workload-run-timeline')

const { timeline: timelineClient } = createControlPlaneClient()
const { timeline, loading, error, retry } = useTimelineRead(
  () => ({
    path: route.fullPath,
    target: activeTarget.value,
    hasPartialInput: hasPartialInput.value,
    inactive: !isTimelineRoute.value,
  }),
  timelineClient,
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
  router.push({
    name: 'timeline',
    query: {
      workflowRunId: form.workflowRunId.trim(),
      workloadId: form.workloadId.trim(),
      environmentId: form.environmentId.trim(),
      deploymentId: form.deploymentId.trim(),
      configurationId: form.configurationId.trim(),
      configurationVersion: form.configurationVersion.trim(),
    },
  })
}
</script>

<template>
  <section class="timeline-page" aria-labelledby="timeline-title">
    <h1 ref="heading" id="timeline-title" tabindex="-1">Semantic Run Timeline</h1>

    <form class="scope-form" @submit.prevent="submitScope">
      <label for="timeline-run-id">Workflow run ID</label>
      <input id="timeline-run-id" v-model="form.workflowRunId" type="text" required />

      <label for="timeline-workload-id">Workload ID</label>
      <input id="timeline-workload-id" v-model="form.workloadId" type="text" required />

      <label for="timeline-environment-id">Environment ID</label>
      <input id="timeline-environment-id" v-model="form.environmentId" type="text" required />

      <label for="timeline-deployment-id">Deployment ID</label>
      <input id="timeline-deployment-id" v-model="form.deploymentId" type="text" required />

      <label for="timeline-config-id">Configuration ID</label>
      <input id="timeline-config-id" v-model="form.configurationId" type="text" required />

      <label for="timeline-config-version">Configuration version</label>
      <input id="timeline-config-version" v-model="form.configurationVersion" type="text" required />

      <div class="form-actions">
        <button type="submit">Load timeline</button>
        <button v-if="activeTarget" type="button" :aria-disabled="loading" @click="!loading && retry++">
          Refresh timeline
        </button>
      </div>
    </form>

    <p v-if="loading" role="status">Loading semantic run timeline…</p>
    <p v-else-if="error" role="alert" class="error-banner">{{ error }}</p>
    <template v-else-if="timeline">
      <TimelineSummaryPanel :timeline="timeline" />
      <InvocationTimelineList :invocations="timeline.invocations" :history="timeline.history" />
      <GovernanceSnapshotPanel :governance="timeline.governance" />
    </template>
    <p v-else role="status">Enter a workflow run ID and governed workload scope to inspect its semantic timeline.</p>
  </section>
</template>

<style scoped>
.timeline-page { max-width: 72rem; overflow-wrap: anywhere; }
.timeline-page h1 { margin-block: 0.75rem; }
.scope-form {
  display: grid;
  grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr);
  gap: 0.5rem 1rem;
  background: white;
  padding: 1rem;
  border-radius: 0.35rem;
  margin-bottom: 1rem;
}
.form-actions { grid-column: 1 / -1; display: flex; gap: 0.75rem; margin-top: 0.25rem; }
.timeline-page :deep(.panel) { background: white; padding: 1rem; border-radius: 0.35rem; margin-block: 0.75rem; }
.timeline-page :deep(dl) { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 0.35rem 1rem; margin-block: 0.5rem; }
.timeline-page :deep(dt) { font-weight: 600; }
.timeline-page :deep(.invocation-list), .timeline-page :deep(.decision-list) { list-style: none; }
.timeline-page :deep(.attempt-list) { padding-left: 1.25rem; margin-top: 0.5rem; }
.timeline-page :deep(.invocation-card), .timeline-page :deep(.decision-card) { border-top: 1px solid #e5e7eb; padding-top: 0.75rem; margin-top: 0.75rem; }
.timeline-page :deep(.badge) { display: inline-block; padding: 0.1rem 0.45rem; border-radius: 0.25rem; background: #eef2ff; font-size: 0.8rem; margin-left: 0.4rem; }
.timeline-page :deep(.note) { color: #555; font-size: 0.9rem; margin-top: 0.5rem; }
.error-banner { background: #fee2e2; color: #991b1b; padding: 0.75rem; border-radius: 0.35rem; }
.timeline-page :focus-visible { outline: 2px solid currentColor; outline-offset: 3px; }
</style>
