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
.cancellation-page { max-width: 70rem; overflow-wrap: anywhere; }
.cancellation-page h1 { margin-block: 0.75rem; }
.note { color: #555; font-size: 0.9rem; margin-bottom: 0.75rem; }
.cancel-form {
  display: grid;
  grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr);
  gap: 0.5rem 1rem;
  background: white;
  padding: 1rem;
  border-radius: 0.35rem;
  margin-bottom: 1rem;
}
.actions { grid-column: 1 / -1; margin-top: 0.25rem; }
.actions button { padding: 0.4rem 0.75rem; }
.panel { background: white; padding: 1rem; border-radius: 0.35rem; }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 0.35rem 1rem; margin-top: 0.5rem; }
dt { font-weight: 600; }
.error-banner { background: #fee2e2; color: #991b1b; padding: 0.75rem; border-radius: 0.35rem; }
[aria-disabled='true'] { opacity: 0.6; cursor: not-allowed; }
.cancellation-page :focus-visible { outline: 2px solid currentColor; outline-offset: 3px; }
</style>
