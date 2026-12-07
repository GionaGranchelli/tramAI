<script setup lang="ts">
import type { ReconstructionResult } from '../api'

defineProps<{ reconstruction: ReconstructionResult }>()
</script>

<template>
  <section class="panel" aria-labelledby="reconstruction-title">
    <h2 id="reconstruction-title">Forensic Reconstruction (Read-Only)</h2>
    <p class="note">
      Side-effect-free historical reconstruction — performs no workflow rerun or provider call.
    </p>
    <dl>
      <dt>Reconstruction status</dt>
      <dd><span class="badge">{{ reconstruction.status }}</span></dd>
      <dt>Attempt history</dt>
      <dd>{{ reconstruction.attempts }}</dd>
      <dt>Correlation evidence</dt>
      <dd>{{ reconstruction.timeline.correlation }}</dd>
      <dt>Governance evidence</dt>
      <dd>
        <template v-if="reconstruction.governance.type === 'Snapshot'">
          Snapshot ({{ reconstruction.governance.decisionKinds.length ? reconstruction.governance.decisionKinds.join(', ') : 'No decision kinds' }})
        </template>
        <template v-else>{{ reconstruction.governance.type }}</template>
      </dd>
      <dt>Historical configuration</dt>
      <dd v-if="reconstruction.historicalConfiguration.type === 'NotRecorded'">Not recorded</dd>
      <dd v-else>
        Config:
        {{
          reconstruction.historicalConfiguration.configuration
            ? `${reconstruction.historicalConfiguration.configuration.id}@${reconstruction.historicalConfiguration.configuration.version}`
            : 'Unavailable'
        }}
        · Policy: {{ reconstruction.historicalConfiguration.policyVersion ?? 'Unavailable' }}
        · Workflow digest: {{ reconstruction.historicalConfiguration.workflowDigest ?? 'Unavailable' }}
      </dd>
      <dt>Limitations</dt>
      <dd>
        <span v-if="reconstruction.limitations.length === 0">None</span>
        <ul v-else class="limitation-list">
          <li v-for="limitation in reconstruction.limitations" :key="limitation">{{ limitation }}</li>
        </ul>
      </dd>
    </dl>
  </section>
</template>

<style scoped>
.panel { background: white; padding: 1rem; border-radius: 0.35rem; margin-block: 0.75rem; }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 0.35rem 1rem; margin-block: 0.5rem; }
dt { font-weight: 600; }
.badge { display: inline-block; padding: 0.1rem 0.45rem; border-radius: 0.25rem; background: #eef2ff; font-size: 0.8rem; }
.note { color: #555; font-size: 0.9rem; margin-top: 0.35rem; }
.limitation-list { padding-left: 1.25rem; }
</style>
