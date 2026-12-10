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
.panel { background: var(--bg-surface); border: 1px solid var(--border-subtle); padding: 14px 16px; border-radius: 8px; margin-block: 12px; }
h2, h3 { margin: 0 0 8px; font-size: 13.5px; font-weight: 600; color: var(--text-primary); }
h3 { margin-top: 12px; font-size: 12.5px; color: var(--text-secondary); }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 6px 12px; margin-block: 6px; }
dt { font-size: 12px; color: var(--text-secondary); font-weight: 500; }
dd { margin: 0; font-size: 12px; color: var(--text-primary); font-family: 'JetBrains Mono', monospace; }
.badge { display: inline-block; padding: 2px 8px; border-radius: 9999px; background: var(--accent-soft); color: var(--accent-hover); font-size: 11px; font-weight: 500; }
.note { color: var(--text-muted); font-size: 12px; margin-top: 6px; }
</style>
