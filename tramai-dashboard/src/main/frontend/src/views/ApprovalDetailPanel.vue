<script setup lang="ts">
import { computed, ref } from 'vue'
import type { ApprovalControlPlaneResponse, ApprovalStatusView, ApprovalWorkItemView } from '../api'

const props = defineProps<{
  workItem: ApprovalWorkItemView
  statusView: ApprovalStatusView
  submitting: boolean
  decisionError: string
  decisionResult?: ApprovalControlPlaneResponse
}>()

const emit = defineEmits<{
  decide: [action: 'approve' | 'deny', payload: { comment?: string; correlationId?: string }]
  refresh: []
}>()

const comment = ref('')
const correlationId = ref('')
const isPending = computed(() => props.statusView.status === 'PENDING')
const actionLocked = computed(() => props.submitting || !isPending.value)

function trigger(action: 'approve' | 'deny') {
  if (actionLocked.value) return
  emit('decide', action, {
    comment: comment.value,
    correlationId: correlationId.value,
  })
}
</script>

<template>
  <section class="panel" aria-labelledby="approval-detail-heading">
    <h2 id="approval-detail-heading">Approval {{ workItem.approvalId }}</h2>
    <dl>
      <dt>Status</dt>
      <dd><span class="badge">{{ statusView.status }}</span></dd>
      <dt>Authoritative version</dt>
      <dd>{{ statusView.version }}</dd>
      <dt>Workflow run ID</dt>
      <dd>{{ workItem.workflowRunId }}</dd>
      <dt>Tool</dt>
      <dd>{{ workItem.toolName }}</dd>
      <dt>Risk level</dt>
      <dd>{{ workItem.riskLevel ?? 'Unavailable' }}</dd>
      <dt>Required role</dt>
      <dd>{{ workItem.requiredRole ?? 'None' }}</dd>
      <dt>Requested by</dt>
      <dd>{{ statusView.requestedBy }}</dd>
      <dt>Requested at</dt>
      <dd>{{ statusView.requestedAt }}</dd>
      <dt>Expires at</dt>
      <dd>{{ statusView.expiresAt }}</dd>
      <dt>Subject</dt>
      <dd>
        {{ workItem.subjectType && workItem.subjectId ? `${workItem.subjectType}:${workItem.subjectId}` : 'Unavailable' }}
      </dd>
      <dt>Recommendation</dt>
      <dd>{{ workItem.recommendationType ?? 'None' }}</dd>
      <dt>Continuation status</dt>
      <dd>{{ statusView.continuationStatus ?? workItem.continuationStatus ?? 'Unavailable' }}</dd>
      <dt v-if="statusView.decidedBy">Decided by</dt>
      <dd v-if="statusView.decidedBy">{{ statusView.decidedBy }}</dd>
      <dt v-if="statusView.decidedAt">Decided at</dt>
      <dd v-if="statusView.decidedAt">{{ statusView.decidedAt }}</dd>
    </dl>

    <div class="decision-box">
      <h3>Operator Decision</h3>
      <p v-if="!isPending" role="status" class="note">
        Approval is terminal ({{ statusView.status }}); decision actions are locked.
      </p>
      <div class="decision-fields">
        <label for="approval-comment">Decision comment (optional)</label>
        <input id="approval-comment" v-model="comment" type="text" />

        <label for="approval-correlation">Correlation ID (optional)</label>
        <input id="approval-correlation" v-model="correlationId" type="text" />
      </div>
      <div class="actions">
        <button type="button" :aria-disabled="actionLocked" @click="trigger('approve')">
          Approve
        </button>
        <button type="button" :aria-disabled="actionLocked" @click="trigger('deny')">
          Deny
        </button>
        <button type="button" :aria-disabled="submitting" @click="!submitting && emit('refresh')">
          Refresh approval
        </button>
      </div>
      <p v-if="decisionError" role="alert" class="error-banner">{{ decisionError }}</p>
      <p v-if="decisionResult" role="status" class="success-banner">
        Decision recorded: {{ decisionResult.status }} (version {{ decisionResult.version ?? 'unknown' }}, actor {{ decisionResult.actorId ?? 'verified' }}).
      </p>
    </div>
  </section>
</template>

<style scoped>
.panel { background: var(--bg-surface); border: 1px solid var(--border-subtle); padding: 16px; border-radius: 8px; margin-block: 12px; }
.panel h2, .panel h3 { margin: 0 0 8px; font-size: 14px; font-weight: 600; color: var(--text-primary); }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 6px 12px; margin-block: 8px; }
dt { font-size: 12px; color: var(--text-secondary); font-weight: 500; }
dd { margin: 0; font-size: 12px; color: var(--text-primary); font-family: 'JetBrains Mono', monospace; }
.badge { display: inline-block; padding: 2px 8px; border-radius: 9999px; background: var(--accent-soft); color: var(--accent-hover); font-size: 11px; font-weight: 500; }
.decision-box { border-top: 1px solid var(--border-subtle); margin-top: 14px; padding-top: 14px; }
.decision-fields { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 8px 12px; margin-block: 8px; }
.decision-fields label { font-size: 12px; color: var(--text-secondary); align-self: center; }
.decision-fields input, .decision-fields textarea { background: var(--bg-canvas); border: 1px solid var(--border-subtle); color: var(--text-primary); border-radius: 6px; padding: 6px 10px; font-size: 12.5px; }
.actions { display: flex; gap: 8px; margin-top: 10px; }
.actions button { padding: 6px 12px; border-radius: 6px; border: 1px solid var(--border-subtle); background: var(--bg-elevated); color: var(--text-primary); font-size: 12.5px; font-weight: 500; cursor: pointer; }
[aria-disabled='true'] { opacity: 0.45; cursor: not-allowed; }
.note { color: var(--text-muted); font-size: 12px; margin-block: 6px; }
.error-banner { background: var(--sem-deny-soft); border: 1px solid rgba(239, 68, 68, 0.35); color: var(--sem-deny); padding: 10px 12px; border-radius: 6px; margin-top: 10px; }
.success-banner { background: var(--sem-allow-soft); border: 1px solid rgba(16, 185, 129, 0.35); color: var(--sem-allow); padding: 10px 12px; border-radius: 6px; margin-top: 10px; }
.panel :focus-visible { outline: 2px solid var(--accent-primary); outline-offset: 2px; }
</style>
