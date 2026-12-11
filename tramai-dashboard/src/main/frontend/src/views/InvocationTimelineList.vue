<script setup lang="ts">
import type { AttemptHistoryState, InvocationTimeline } from '../api'
import { formatTokenCount } from './formatters'

defineProps<{
  invocations: readonly InvocationTimeline[]
  history: AttemptHistoryState
}>()
</script>

<template>
  <section class="studio-panel panel" aria-labelledby="invocations-title">
    <h2 id="invocations-title">Model Invocations &amp; Attempts</h2>
    <p v-if="invocations.length === 0" role="status" class="empty-msg">
      {{
        history === 'UNINSTRUMENTED'
          ? 'Execution attempts are uninstrumented for this run.'
          : 'No model invocation attempts recorded for this run.'
      }}
    </p>
    <ul v-else class="invocation-list">
      <li v-for="invocation in invocations" :key="invocation.invocationId" class="invocation-card">
        <div class="invocation-header">
          <strong class="mono">Invocation {{ invocation.invocationId }}</strong>
          <span class="studio-badge studio-badge-llm">{{ invocation.finalOutcome }}</span>
          <span class="meta mono">Correlation: {{ invocation.correlationId ?? 'None' }}</span>
        </div>
        <ol class="attempt-list">
          <li
            v-for="attempt in invocation.attempts"
            :key="`${attempt.invocationId}:${attempt.attempt}`"
            class="attempt-row"
          >
            <div class="attempt-head">
              <strong class="mono">Attempt #{{ attempt.attempt }}</strong>
              <span v-if="attempt.attempt > 1" class="studio-badge studio-badge-warn">RETRY</span>
              <span
                class="studio-badge"
                :class="
                  attempt.outcome.includes('FAIL') || attempt.outcome.includes('DENY')
                    ? 'studio-badge-deny'
                    : attempt.outcome.includes('SUSPEND') || attempt.outcome.includes('RETRY')
                      ? 'studio-badge-warn'
                      : 'studio-badge-allow'
                "
              >
                {{ attempt.outcome }}
              </span>
              <span class="studio-badge mono">{{ attempt.provenance }}</span>
            </div>
            <dl>
              <dt>Provider</dt>
              <dd class="mono">{{ attempt.providerId }}</dd>
              <dt>Requested model</dt>
              <dd class="mono">{{ attempt.requestedModel }}</dd>
              <dt>Reported model</dt>
              <dd class="mono">{{ attempt.reportedModel ?? 'Unavailable' }}</dd>
              <dt>Route index</dt>
              <dd class="mono">{{ attempt.routeIndex ?? 'Unavailable' }}</dd>
              <dt>Duration</dt>
              <dd class="mono">{{ attempt.durationMillis }} ms ({{ attempt.startedAt }} → {{ attempt.completedAt }})</dd>
              <dt>Finish reason</dt>
              <dd class="mono">
                {{ attempt.finishReason ?? (attempt.finishReasonReported ? 'Reported (empty)' : 'Not reported') }}
              </dd>
              <dt v-if="attempt.failureCategory">Failure category</dt>
              <dd v-if="attempt.failureCategory" class="mono">{{ attempt.failureCategory }}</dd>
              <dt>Tokens</dt>
              <dd class="mono">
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
.panel {
  padding: 16px;
  margin-block: 12px;
}

h2 {
  margin: 0 0 10px;
  font-size: 14px;
  font-weight: 600;
}

.empty-msg {
  color: var(--text-muted);
  font-size: 12.5px;
}

.invocation-list {
  list-style: none;
  padding-left: 0;
  margin: 0;
}

.invocation-card {
  border-top: 1px solid var(--border-subtle);
  padding-top: 12px;
  margin-top: 12px;
}

.invocation-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.meta {
  color: var(--text-secondary);
  font-size: 11.5px;
}

.attempt-list {
  padding-left: 18px;
  margin-top: 8px;
}

.attempt-row {
  margin-top: 10px;
  padding: 10px 12px;
  border-radius: 6px;
  background: var(--bg-elevated);
  border: 1px solid var(--border-subtle);
}

.attempt-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

dl {
  display: grid;
  grid-template-columns: minmax(10rem, 13rem) minmax(0, 1fr);
  gap: 5px 12px;
  margin: 8px 0 0;
}

dt {
  font-size: 12px;
  color: var(--text-secondary);
}

dd {
  margin: 0;
  font-size: 12px;
  color: var(--text-primary);
}
</style>
