<script setup lang="ts">
import type { SemanticTimeline } from '../api'
import { formatTokenCount } from './formatters'

defineProps<{ timeline: SemanticTimeline }>()
</script>

<template>
  <section class="panel" aria-labelledby="timeline-summary-title">
    <h2 id="timeline-summary-title">Execution Summary</h2>
    <dl>
      <dt>Workflow run ID</dt>
      <dd>{{ timeline.workflowRunId }}</dd>
      <dt>Attempt history</dt>
      <dd>
        <span class="badge">{{ timeline.history }}</span>
        <span v-if="timeline.history === 'UNINSTRUMENTED'" class="note">
          Runtime invocation telemetry was not instrumented; absence of attempts does not mean zero calls.
        </span>
        <span v-else-if="timeline.history === 'EMPTY'" class="note">
          No model invocation attempts were recorded.
        </span>
      </dd>
      <dt>Correlation evidence</dt>
      <dd>{{ timeline.correlation }}</dd>
      <dt>First observed attempt</dt>
      <dd>{{ timeline.firstAttemptAt ?? 'Unavailable' }}</dd>
    </dl>

    <h3>Observed Usage</h3>
    <p v-if="!timeline.usage" role="status">Usage summary: Unavailable</p>
    <dl v-else>
      <dt>Attempts counted</dt>
      <dd>{{ timeline.usage.attemptsCounted }}</dd>
      <dt>Duplicates ignored</dt>
      <dd>{{ timeline.usage.duplicatesIgnored }}</dd>
      <dt>Attempts without usage</dt>
      <dd>{{ timeline.usage.attemptsWithoutUsage }}</dd>
      <dt>Input tokens</dt>
      <dd>{{ formatTokenCount(timeline.usage.inputTokens) }}</dd>
      <dt>Output tokens</dt>
      <dd>{{ formatTokenCount(timeline.usage.outputTokens) }}</dd>
      <dt>Thinking tokens</dt>
      <dd>{{ formatTokenCount(timeline.usage.thinkingTokens) }}</dd>
    </dl>
    <p class="note">TTFT and billed cost are not instrumented in 0.7.0. Thinking tokens are reported separately and never added to output tokens.</p>
  </section>
</template>

<style scoped>
.panel { background: white; padding: 1rem; border-radius: 0.35rem; margin-block: 0.75rem; }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 0.35rem 1rem; margin-block: 0.5rem; }
dt { font-weight: 600; }
.badge { display: inline-block; padding: 0.1rem 0.45rem; border-radius: 0.25rem; background: #eef2ff; font-size: 0.8rem; }
.note { color: #555; font-size: 0.9rem; margin-top: 0.5rem; }
</style>
