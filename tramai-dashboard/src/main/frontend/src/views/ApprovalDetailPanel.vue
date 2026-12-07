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
.panel { background: white; padding: 1rem; border-radius: 0.35rem; margin-block: 0.75rem; }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 0.35rem 1rem; margin-block: 0.5rem; }
dt { font-weight: 600; }
.badge { display: inline-block; padding: 0.1rem 0.45rem; border-radius: 0.25rem; background: #eef2ff; font-size: 0.85rem; }
.decision-box { border-top: 1px solid #e5e7eb; margin-top: 1rem; padding-top: 1rem; }
.decision-fields { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 0.5rem 1rem; margin-block: 0.5rem; }
.actions { display: flex; gap: 0.75rem; margin-top: 0.5rem; }
.actions button { padding: 0.4rem 0.8rem; }
[aria-disabled='true'] { opacity: 0.6; cursor: not-allowed; }
.note { color: #555; font-size: 0.9rem; margin-block: 0.35rem; }
.error-banner { background: #fee2e2; color: #991b1b; padding: 0.75rem; border-radius: 0.35rem; margin-top: 0.75rem; }
.success-banner { background: #dcfce7; color: #166534; padding: 0.75rem; border-radius: 0.35rem; margin-top: 0.75rem; }
.panel :focus-visible { outline: 2px solid currentColor; outline-offset: 3px; }
</style>
