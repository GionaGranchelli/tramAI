<script setup lang="ts">
import type { AttemptHistoryState, InvocationTimeline } from '../api'

defineProps<{
  invocations: readonly InvocationTimeline[]
  history: AttemptHistoryState
}>()

function formatTokenCount(value: number | null): string {
  return value === null ? 'Unavailable' : String(value)
}
</script>

<template>
  <section class="panel" aria-labelledby="invocations-title">
    <h2 id="invocations-title">Model Invocations &amp; Attempts</h2>
    <p v-if="invocations.length === 0" role="status">
      {{
        history === 'UNINSTRUMENTED'
          ? 'Execution attempts are uninstrumented for this run.'
          : 'No model invocation attempts recorded for this run.'
      }}
    </p>
    <ul v-else class="invocation-list">
      <li v-for="invocation in invocations" :key="invocation.invocationId" class="invocation-card">
        <div class="invocation-header">
          <strong>Invocation {{ invocation.invocationId }}</strong>
          <span class="badge">{{ invocation.finalOutcome }}</span>
          <span class="meta">Correlation: {{ invocation.correlationId ?? 'None' }}</span>
        </div>
        <ol class="attempt-list">
          <li
            v-for="attempt in invocation.attempts"
            :key="`${attempt.invocationId}:${attempt.attempt}`"
            class="attempt-row"
          >
            <div class="attempt-head">
              <strong>Attempt #{{ attempt.attempt }}</strong>
              <span v-if="attempt.attempt > 1" class="badge">RETRY</span>
              <span class="badge">{{ attempt.outcome }}</span>
              <span class="badge provenance">{{ attempt.provenance }}</span>
            </div>
            <dl>
              <dt>Provider</dt>
              <dd>{{ attempt.providerId }}</dd>
              <dt>Requested model</dt>
              <dd>{{ attempt.requestedModel }}</dd>
              <dt>Reported model</dt>
              <dd>{{ attempt.reportedModel ?? 'Unavailable' }}</dd>
              <dt>Route index</dt>
              <dd>{{ attempt.routeIndex ?? 'Unavailable' }}</dd>
              <dt>Duration</dt>
              <dd>{{ attempt.durationMillis }} ms ({{ attempt.startedAt }} → {{ attempt.completedAt }})</dd>
              <dt>Finish reason</dt>
              <dd>
                {{ attempt.finishReason ?? (attempt.finishReasonReported ? 'Reported (empty)' : 'Not reported') }}
              </dd>
              <dt v-if="attempt.failureCategory">Failure category</dt>
              <dd v-if="attempt.failureCategory">{{ attempt.failureCategory }}</dd>
              <dt>Tokens</dt>
              <dd>
                Input: {{ formatTokenCount(attempt.inputTokens) }} ·
                Output: {{ formatTokenCount(attempt.outputTokens) }} ·
                Thinking: {{ formatTokenCount(attempt.thinkingTokens) }}
              </dd>
            </dl>
          </li>
        </ol>
      </li>
    </ul>
  </section>
</template>
