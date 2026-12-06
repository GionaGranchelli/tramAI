<script setup lang="ts">
import type { SemanticTimeline } from '../api'

defineProps<{ timeline: SemanticTimeline }>()

function formatTokenCount(value: number | null): string {
  return value === null ? 'Unavailable' : String(value)
}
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
