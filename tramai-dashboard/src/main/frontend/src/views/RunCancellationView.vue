<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { createControlPlaneClient } from '../api'
import { useRunCancellation } from '../composables/useRunCancellation'

const route = useRoute()
const heading = ref<HTMLHeadingElement>()

function firstQuery(value: unknown): string {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return ''
}

const form = reactive({
  workflowName: '',
  runId: '',
  expectedRevision: '',
  reason: '',
  correlationId: '',
})

const { cancellation } = createControlPlaneClient()
const { submitting, error, result, submitCancellation } = useRunCancellation(cancellation)

watch(
  () => route.fullPath,
  () => {
    if (route.name !== 'run-cancellation') return
    form.workflowName = firstQuery(route.query.workflowName).trim()
    form.runId = firstQuery(route.query.runId).trim()
    form.expectedRevision = firstQuery(route.query.expectedRevision).trim()
    form.reason = ''
    form.correlationId = ''
    error.value = ''
    result.value = undefined
  },
  { immediate: true },
)

onMounted(() => {
  if (route.name === 'run-cancellation') heading.value?.focus()
})

watch(
  () => route.name,
  name => {
    if (name === 'run-cancellation') heading.value?.focus()
  },
  { flush: 'post' },
)

async function submit() {
  const revText = form.expectedRevision.trim()
  const parsedRevision = /^\d+$/.test(revText) ? Number(revText) : null
  await submitCancellation({
    workflowName: form.workflowName,
    runId: form.runId,
    expectedRevision: parsedRevision !== null && Number.isSafeInteger(parsedRevision) ? parsedRevision : null,
    reason: form.reason,
    correlationId: form.correlationId,
  })
}
</script>

<template>
  <section class="cancellation-page" aria-labelledby="cancellation-title">
    <h1 ref="heading" id="cancellation-title" tabindex="-1">Authoritative Run Cancellation</h1>
    <p class="note">
      Executes checkpoint-checked cancellation through the sovereign control plane with mandatory expected revision.
    </p>

    <form class="cancel-form" @submit.prevent="submit">
      <label for="cancel-workflow-name">Workflow name</label>
      <input id="cancel-workflow-name" v-model="form.workflowName" type="text" required />

      <label for="cancel-run-id">Run ID</label>
      <input id="cancel-run-id" v-model="form.runId" type="text" required />

      <label for="cancel-expected-revision">Expected revision</label>
      <input id="cancel-expected-revision" v-model="form.expectedRevision" type="text" inputmode="numeric" required />

      <label for="cancel-reason">Cancellation reason</label>
      <input id="cancel-reason" v-model="form.reason" type="text" required />

      <label for="cancel-correlation">Correlation ID (optional)</label>
      <input id="cancel-correlation" v-model="form.correlationId" type="text" />

      <div class="actions">
        <button type="submit" :aria-disabled="submitting">Cancel workflow run</button>
      </div>
    </form>

    <p v-if="submitting" role="status">Submitting cancellation request…</p>
    <p v-else-if="error" role="alert" class="error-banner">{{ error }}</p>
    <section v-else-if="result" class="panel" aria-labelledby="cancel-result-title">
      <h2 id="cancel-result-title">Cancellation Outcome</h2>
      <dl>
        <dt>Status</dt>
        <dd>{{ result.status }}</dd>
        <dt>Workflow / Run</dt>
        <dd>{{ result.workflowName }} / {{ result.runId }}</dd>
        <dt>Revision</dt>
        <dd>{{ result.revision ?? 'Unavailable' }}</dd>
        <dt>Cancelled by</dt>
        <dd>{{ result.cancelledBy ?? 'Unavailable' }}</dd>
        <dt>Already cancelled</dt>
        <dd>{{ result.alreadyCancelled ? 'Yes' : 'No' }}</dd>
        <dt v-if="result.message">Message</dt>
        <dd v-if="result.message">{{ result.message }}</dd>
      </dl>
    </section>
  </section>
</template>

<style scoped>
.cancellation-page { max-width: 1200px; overflow-wrap: anywhere; }
.cancellation-page h1 { margin: 0 0 8px; font-size: 18px; font-weight: 600; color: var(--text-primary); }
.note { color: var(--text-secondary); font-size: 12.5px; margin-bottom: 12px; }
.cancel-form {
  display: grid;
  grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr);
  gap: 8px 12px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  padding: 14px 16px;
  border-radius: 8px;
  margin-bottom: 14px;
}
.cancel-form label { font-size: 12px; color: var(--text-secondary); align-self: center; }
.cancel-form input { background: var(--bg-canvas); border: 1px solid var(--border-subtle); color: var(--text-primary); border-radius: 6px; padding: 6px 10px; font-size: 12.5px; }
.actions { grid-column: 1 / -1; margin-top: 6px; }
.actions button { padding: 6px 12px; border-radius: 6px; border: 1px solid var(--sem-deny); background: var(--sem-deny-soft); color: var(--sem-deny); font-size: 12.5px; font-weight: 500; cursor: pointer; }
.panel { background: var(--bg-surface); border: 1px solid var(--border-subtle); padding: 14px 16px; border-radius: 8px; }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 6px 12px; margin-top: 8px; }
dt { font-size: 12px; color: var(--text-secondary); font-weight: 500; }
dd { margin: 0; font-size: 12px; color: var(--text-primary); font-family: 'JetBrains Mono', monospace; }
.error-banner { background: var(--sem-deny-soft); border: 1px solid rgba(239, 68, 68, 0.35); color: var(--sem-deny); padding: 10px 12px; border-radius: 6px; }
[aria-disabled='true'] { opacity: 0.45; cursor: not-allowed; }
.cancellation-page :focus-visible { outline: 2px solid var(--accent-primary); outline-offset: 2px; }
</style>
