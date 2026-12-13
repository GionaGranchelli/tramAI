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
      <dd v-else-if="reconstruction.historicalConfiguration.type === 'Unavailable'">Unavailable (governed provenance not established)</dd>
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
.panel { background: var(--bg-surface); border: 1px solid var(--border-subtle); padding: 14px 16px; border-radius: 8px; margin-block: 12px; }
h2 { margin: 0 0 8px; font-size: 13.5px; font-weight: 600; color: var(--text-primary); }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 6px 12px; margin-block: 6px; }
dt { font-size: 12px; color: var(--text-secondary); font-weight: 500; }
dd { margin: 0; font-size: 12px; color: var(--text-primary); font-family: 'JetBrains Mono', monospace; }
.badge { display: inline-block; padding: 2px 8px; border-radius: 9999px; background: var(--accent-soft); color: var(--accent-hover); font-size: 11px; font-weight: 500; }
.note { color: var(--text-muted); font-size: 12px; margin-top: 4px; }
.limitation-list { padding-left: 18px; margin: 0; }
</style>
