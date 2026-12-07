<script setup lang="ts">
import type { AttemptHistoryState, InvocationTimeline } from '../api'
import { formatTokenCount } from './formatters'

defineProps<{
  invocations: readonly InvocationTimeline[]
  history: AttemptHistoryState
}>()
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

<style scoped>
.panel { background: white; padding: 1rem; border-radius: 0.35rem; margin-block: 0.75rem; }
.invocation-list { list-style: none; padding-left: 0; margin: 0; }
.invocation-card { border-top: 1px solid #e5e7eb; padding-top: 0.75rem; margin-top: 0.75rem; }
.invocation-header { display: flex; flex-wrap: wrap; align-items: center; gap: 0.4rem; }
.meta { color: #555; font-size: 0.875rem; }
.attempt-list { padding-left: 1.25rem; margin-top: 0.5rem; }
.attempt-row { margin-top: 0.5rem; }
.attempt-head { display: flex; flex-wrap: wrap; align-items: center; gap: 0.4rem; }
.badge { display: inline-block; padding: 0.1rem 0.45rem; border-radius: 0.25rem; background: #eef2ff; font-size: 0.8rem; }
.provenance { background: #f3f4f6; color: #374151; }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 0.35rem 1rem; margin-block: 0.5rem; }
dt { font-weight: 600; }
</style>
