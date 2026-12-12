<script setup lang="ts">
import { computed, ref } from 'vue'
import { Check, Copy, Info, Lock, ShieldCheck, Sparkles, Terminal, Wrench } from 'lucide-vue-next'
import type { LlmInteractionPayload } from '../../api'
import { formatTokenCount } from '../formatters'
import type { StudioNodeData } from './buildExecutionGraph'

const props = defineProps<{
  node: StudioNodeData | null
  payload?: LlmInteractionPayload | null
  payloadStatus?: 'IDLE' | 'LOADING' | 'FOUND' | 'DISABLED' | 'NOT_RECORDED' | 'ERROR'
  payloadError?: string | null
}>()

defineEmits<{ 'load-payload': [] }>()

type InspectorTab = 'interaction' | 'tools' | 'governance' | 'telemetry' | 'raw'
const activeTab = ref<InspectorTab>('interaction')
const copied = ref(false)

const rawJson = computed(() => {
  if (!props.node) return '{}'
  const data = props.payload
    ? { span: props.node.attempt ?? props.node, payload: props.payload }
    : props.node.attempt ?? props.node.governance ?? props.node
  return JSON.stringify(data, null, 2)
})

async function copyJson() {
  if (typeof navigator !== 'undefined' && navigator.clipboard) {
    await navigator.clipboard.writeText(rawJson.value)
    copied.value = true
    setTimeout(() => {
      copied.value = false
    }, 1500)
  }
}
</script>

<template>
  <aside class="inspector-shell studio-panel" aria-label="Span Detail Inspector">
    <div v-if="!node" class="inspector-empty">
      <Sparkles :size="20" class="empty-icon" />
      <p>Select any node in the Flow Graph or Waterfall to inspect AI call telemetry, governance provenance, and retry details.</p>
    </div>

    <template v-else>
      <header class="inspector-head">
        <div>
          <div class="head-title-row">
            <h3>{{ node.title }}</h3>
            <span class="studio-badge" :class="`studio-badge-${node.tone === 'neutral' ? 'accent' : node.tone}`">
              {{ node.status }}
            </span>
            <span v-if="payload?.redacted" class="studio-badge studio-badge-warn">
              <Lock :size="10" />
              REDACTED
            </span>
          </div>
          <p class="head-sub mono">{{ node.subtitle }}</p>
        </div>
        <div class="head-metrics mono" v-if="node.attempt">
          <span>{{ node.attempt.durationMillis }} ms</span>
          <span>{{ node.attempt.provenance }}</span>
        </div>
      </header>

      <div class="tab-bar" role="tablist">
        <button
          type="button"
          role="tab"
          :aria-selected="activeTab === 'interaction'"
          class="tab-btn"
          :class="{ active: activeTab === 'interaction' }"
          @click="activeTab = 'interaction'"
        >
          <Sparkles :size="13" />
          AI Interaction
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="activeTab === 'tools'"
          class="tab-btn"
          :class="{ active: activeTab === 'tools' }"
          @click="activeTab = 'tools'"
        >
          <Wrench :size="13" />
          Tool Calls
          <span v-if="payload?.toolCalls.length" class="count-pill mono">{{ payload.toolCalls.length }}</span>
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="activeTab === 'governance'"
          class="tab-btn"
          :class="{ active: activeTab === 'governance' }"
          @click="activeTab = 'governance'"
        >
          <ShieldCheck :size="13" />
          Governance
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="activeTab === 'telemetry'"
          class="tab-btn"
          :class="{ active: activeTab === 'telemetry' }"
          @click="activeTab = 'telemetry'"
        >
          <Terminal :size="13" />
          Telemetry
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="activeTab === 'raw'"
          class="tab-btn"
          :class="{ active: activeTab === 'raw' }"
          @click="activeTab = 'raw'"
        >
          Raw JSON
        </button>
      </div>

      <div class="tab-body">
        <section v-if="activeTab === 'interaction'" class="tab-section">
          <template v-if="node.attempt">
            <button v-if="!payloadStatus || payloadStatus === 'IDLE'" type="button" @click="$emit('load-payload')">Load interaction payload</button>
            <p v-if="payloadStatus === 'LOADING'" role="status" class="muted">Loading LLM interaction payload…</p>

            <template v-else-if="payload">
              <div v-if="payload.systemPrompt" class="msg-block">
                <div class="msg-role mono">SYSTEM PROMPT</div>
                <pre class="msg-pre mono">{{ payload.systemPrompt }}</pre>
              </div>

              <div v-if="payload.inputMessages.length" class="msg-thread">
                <div v-for="(msg, idx) in payload.inputMessages" :key="idx" class="msg-block">
                  <div class="msg-role mono">{{ msg.role.toUpperCase() }}</div>
                  <pre class="msg-pre mono">{{ msg.content }}</pre>
                </div>
              </div>

              <div v-if="payload.rawOutput" class="msg-block">
                <div class="msg-role msg-role-out mono">MODEL OUTPUT</div>
                <pre class="msg-pre mono">{{ payload.rawOutput }}</pre>
              </div>

              <div v-if="payload.parsedStructuredOutput" class="msg-block">
                <div class="msg-role msg-role-allow mono">PARSED STRUCTURED OUTPUT</div>
                <pre class="msg-pre mono">{{ payload.parsedStructuredOutput }}</pre>
              </div>

              <div v-if="payload.structuredValidationError" class="studio-alert">
                <strong>Structured Validation Error:</strong>
                <span class="mono">{{ payload.structuredValidationError }}</span>
              </div>
            </template>

            <div v-else class="payload-notice">
              <Info :size="15" class="notice-icon" />
              <div>
                <strong>LLM Interaction Metadata</strong>
                <p>
                  Provider <span class="mono">{{ node.attempt.providerId }}</span> · Requested
                  <span class="mono">{{ node.attempt.requestedModel }}</span> · Reported
                  <span class="mono">{{ node.attempt.reportedModel ?? 'Unavailable' }}</span>.
                </p>
                <p class="muted">
                  {{
                    payloadStatus === 'DISABLED'
                      ? 'Trace payload capture is disabled (tramai.sovereign.ops.trace-payloads.enabled=false).'
                      : payloadStatus === 'ERROR'
                        ? payloadError || 'Failed to load prompt/completion payload.'
                        : payloadStatus === 'NOT_RECORDED'
                          ? 'No prompt/completion payload recorded for this attempt.'
                          : 'Payload has not been requested.'
                  }}
                </p>
              </div>
            </div>

            <dl class="kv-grid">
              <dt>Finish reason</dt>
              <dd class="mono">
                {{ node.attempt.finishReason ?? (node.attempt.finishReasonReported ? 'Reported (empty)' : 'Not reported') }}
              </dd>
              <dt>Tokens</dt>
              <dd class="mono">
                In {{ formatTokenCount(node.attempt.inputTokens) }} ·
                Out {{ formatTokenCount(node.attempt.outputTokens) }} ·
                Think {{ formatTokenCount(node.attempt.thinkingTokens) }}
              </dd>
              <dt>Failure category</dt>
              <dd class="mono">{{ node.attempt.failureCategory ?? 'None' }}</dd>
            </dl>
          </template>

          <p v-else class="muted">
            Select an LLM attempt node to view model interaction details.
          </p>
        </section>

        <section v-else-if="activeTab === 'tools'" class="tab-section">
          <p v-if="payloadStatus === 'LOADING'" class="muted">Loading tool call payloads…</p>
          <p v-else-if="payloadStatus === 'DISABLED'" class="muted">
            Tool call payload capture is disabled (tramai.sovereign.ops.trace-payloads.enabled=false).
          </p>
          <p v-else-if="payloadStatus === 'ERROR'" class="muted">
            {{ payloadError || 'Failed to load tool call payloads.' }}
          </p>
          <div v-else-if="payload && payload.toolCalls.length" class="tool-list">
            <div v-for="(tc, idx) in payload.toolCalls" :key="idx" class="tool-card">
              <div class="tool-head">
                <strong class="mono">{{ tc.name }}</strong>
                <span
                  v-if="tc.policyVerdict"
                  class="studio-badge"
                  :class="tc.policyVerdict === 'ALLOW' ? 'studio-badge-allow' : tc.policyVerdict === 'DENY' ? 'studio-badge-deny' : 'studio-badge-warn'"
                >
                  {{ tc.policyVerdict }}
                </span>
              </div>
              <div class="msg-role mono">ARGUMENTS</div>
              <pre class="msg-pre mono">{{ tc.argumentsJson }}</pre>
              <template v-if="tc.resultJson">
                <div class="msg-role msg-role-allow mono">RESULT</div>
                <pre class="msg-pre mono">{{ tc.resultJson }}</pre>
              </template>
            </div>
          </div>
          <p v-else class="muted">No tool calls recorded for this span.</p>
        </section>

        <section v-else-if="activeTab === 'governance'" class="tab-section">
          <template v-if="node.governance?.type === 'Snapshot'">
            <dl class="kv-grid">
              <dt>Registration authority</dt>
              <dd class="mono">{{ node.governance.view.registration.authority }}</dd>
              <dt>Audit head</dt>
              <dd class="mono">
                #{{ node.governance.view.provenance.auditHeadPosition }} ({{ node.governance.view.provenance.auditHeadHash }})
              </dd>
              <dt>Decision kinds</dt>
              <dd class="mono">{{ node.governance.decisionKinds.join(', ') || 'None' }}</dd>
              <dt>Currency</dt>
              <dd>{{ node.governance.view.currency.note }}</dd>
            </dl>
          </template>
          <template v-else-if="node.attempt">
            <dl class="kv-grid">
              <dt>Provenance</dt>
              <dd class="mono">{{ node.attempt.provenance }}</dd>
              <dt>Correlation ID</dt>
              <dd class="mono">{{ node.attempt.correlationId ?? 'None' }}</dd>
              <dt>Workflow Run ID</dt>
              <dd class="mono">{{ node.attempt.workflowRunId ?? 'None' }}</dd>
            </dl>
          </template>
          <p v-else class="muted">
            No governance snapshot attached to this node.
          </p>
        </section>

        <section v-else-if="activeTab === 'telemetry'" class="tab-section">
          <dl v-if="node.attempt" class="kv-grid">
            <dt>Invocation ID</dt>
            <dd class="mono">{{ node.attempt.invocationId }}</dd>
            <dt>Attempt</dt>
            <dd class="mono">#{{ node.attempt.attempt }}</dd>
            <dt>Route index</dt>
            <dd class="mono">{{ node.attempt.routeIndex ?? 'Unavailable' }}</dd>
            <dt>Started</dt>
            <dd class="mono">{{ node.attempt.startedAt }}</dd>
            <dt>Completed</dt>
            <dd class="mono">{{ node.attempt.completedAt }}</dd>
            <dt>Duration</dt>
            <dd class="mono">{{ node.attempt.durationMillis }} ms</dd>
          </dl>
          <p v-else class="muted">
            {{ node.subtitle }}
          </p>
        </section>

        <section v-else class="tab-section">
          <div class="raw-head">
            <span class="mono">span.json</span>
            <button type="button" class="studio-btn" @click="copyJson">
              <Check v-if="copied" :size="12" />
              <Copy v-else :size="12" />
              {{ copied ? 'Copied' : 'Copy' }}
            </button>
          </div>
          <pre class="raw-pre mono">{{ rawJson }}</pre>
        </section>
      </div>
    </template>
  </aside>
</template>

<style scoped>
.inspector-shell {
  display: flex;
  flex-direction: column;
  min-height: 380px;
  overflow: hidden;
}

.inspector-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 24px;
  text-align: center;
  color: var(--text-muted);
}

.empty-icon {
  color: var(--accent-hover);
}

.inspector-head {
  padding: 12px 14px;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: flex-start;
}

.head-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.head-title-row h3 {
  margin: 0;
  font-size: 13.5px;
  font-weight: 600;
}

.head-sub {
  margin: 3px 0 0;
  font-size: 11px;
  color: var(--text-secondary);
}

.head-metrics {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  font-size: 11px;
  color: var(--text-secondary);
}

.tab-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 2px;
  padding: 6px 10px 0;
  border-bottom: 1px solid var(--border-subtle);
  background: var(--bg-elevated);
}

.tab-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 7px 9px;
  border: none;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}

.tab-btn:hover {
  color: var(--text-primary);
}

.tab-btn.active {
  color: var(--accent-hover);
  border-bottom-color: var(--accent-primary);
}

.count-pill {
  font-size: 10px;
  padding: 0 5px;
  border-radius: 9999px;
  background: var(--sem-tool-soft);
  color: var(--sem-tool);
}

.tab-body {
  padding: 14px;
  overflow-y: auto;
  flex: 1;
}

.msg-thread {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 10px;
}

.msg-block {
  margin-bottom: 10px;
}

.msg-role {
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--text-muted);
  margin-bottom: 4px;
}

.msg-role-out {
  color: var(--sem-llm);
}

.msg-role-allow {
  color: var(--sem-allow);
}

.msg-pre {
  margin: 0;
  padding: 9px 11px;
  border-radius: 6px;
  background: var(--bg-canvas);
  border: 1px solid var(--border-subtle);
  font-size: 11.5px;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 180px;
  overflow-y: auto;
}

.tool-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.tool-card {
  padding: 10px 12px;
  border-radius: 6px;
  background: var(--bg-elevated);
  border: 1px solid var(--border-subtle);
}

.tool-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.payload-notice {
  display: flex;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 6px;
  background: var(--accent-soft);
  border: 1px solid rgba(99, 102, 241, 0.3);
  margin-bottom: 14px;
  font-size: 12px;
}

.payload-notice p {
  margin: 4px 0 0;
}

.notice-icon {
  color: var(--accent-hover);
  flex-shrink: 0;
  margin-top: 2px;
}

.muted {
  color: var(--text-muted);
  font-size: 12px;
}

.kv-grid {
  display: grid;
  grid-template-columns: 140px minmax(0, 1fr);
  gap: 8px 12px;
  margin: 0;
}

.kv-grid dt {
  font-size: 12px;
  color: var(--text-secondary);
}

.kv-grid dd {
  margin: 0;
  font-size: 12px;
  color: var(--text-primary);
  word-break: break-word;
}

.raw-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
  font-size: 11.5px;
  color: var(--text-secondary);
}

.raw-pre {
  margin: 0;
  padding: 12px;
  border-radius: 6px;
  background: var(--bg-canvas);
  border: 1px solid var(--border-subtle);
  font-size: 11.5px;
  overflow-x: auto;
  max-height: 280px;
}
</style>
