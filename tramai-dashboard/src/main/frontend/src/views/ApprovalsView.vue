<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { createControlPlaneClient } from '../api'
import { useApprovalDecision } from '../composables/useApprovalDecision'
import { useApprovalInbox } from '../composables/useApprovalInbox'
import ApprovalDetailPanel from './ApprovalDetailPanel.vue'

const route = useRoute()
const heading = ref<HTMLHeadingElement>()

function firstParam(value: unknown): string {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return ''
}

const isDetail = computed(() => route.name === 'approval-detail')
const isInbox = computed(() => route.name === 'approvals')
const approvalId = computed(() => firstParam(route.params.approvalId))

const { approvals } = createControlPlaneClient()
const inbox = useApprovalInbox(
  () => ({ inactive: !isInbox.value }),
  approvals,
)
const detail = useApprovalDecision(
  () => ({ approvalId: approvalId.value, inactive: !isDetail.value }),
  approvals,
)

const filters = reactive({
  status: 'PENDING',
  requiredRole: '',
  requestedBy: '',
  limit: '50',
})

onMounted(() => {
  if (isInbox.value || isDetail.value) heading.value?.focus()
})

watch(
  () => [route.name, route.params.approvalId],
  () => {
    if (isInbox.value || isDetail.value) heading.value?.focus()
  },
  { flush: 'post' },
)

function submitFilters() {
  if (inbox.loading.value) return
  const limitText = String(filters.limit ?? '').trim()
  const parsedLimit = Number(limitText)
  inbox.applyFilters({
    status: filters.status,
    requiredRole: filters.requiredRole,
    requestedBy: filters.requestedBy,
    limit: limitText ? parsedLimit : undefined,
  })
}
</script>

<template>
  <section class="approvals-page" aria-labelledby="approvals-title">
    <h1 ref="heading" id="approvals-title" tabindex="-1">
      {{ isDetail ? 'Approval Detail' : 'Approvals Inbox' }}
    </h1>

    <nav v-if="isDetail" aria-label="Breadcrumb">
      <router-link :to="{ name: 'approvals' }">Back to approvals</router-link>
    </nav>

    <template v-if="isDetail">
      <p v-if="detail.loading.value" role="status">Loading approval details…</p>
      <p v-else-if="detail.loadError.value" role="alert" class="error-banner">{{ detail.loadError.value }}</p>
      <ApprovalDetailPanel
        v-else-if="detail.workItem.value && detail.statusView.value"
        :key="detail.workItem.value.approvalId"
        :work-item="detail.workItem.value"
        :status-view="detail.statusView.value"
        :submitting="detail.submitting.value"
        :decision-error="detail.decisionError.value"
        :decision-result="detail.decisionResult.value"
        @decide="detail.decide"
        @refresh="detail.retry.value++"
      />
    </template>

    <template v-else>
      <form class="filter-form" @submit.prevent="submitFilters">
        <label for="inbox-status">Status</label>
        <select id="inbox-status" v-model="filters.status">
          <option value="PENDING">PENDING</option>
          <option value="APPROVED">APPROVED</option>
          <option value="DENIED">DENIED</option>
          <option value="TIMED_OUT">TIMED_OUT</option>
        </select>

        <label for="inbox-role">Required role</label>
        <input id="inbox-role" v-model="filters.requiredRole" type="text" />

        <label for="inbox-requested-by">Requested by</label>
        <input id="inbox-requested-by" v-model="filters.requestedBy" type="text" />

        <label for="inbox-limit">Limit</label>
        <input id="inbox-limit" v-model="filters.limit" type="number" min="1" max="100" />

        <div class="actions">
          <button type="submit" :aria-disabled="inbox.loading.value">Apply filters</button>
          <button type="button" :aria-disabled="inbox.loading.value" @click="!inbox.loading.value && inbox.retry.value++">
            Refresh inbox
          </button>
        </div>
      </form>

      <p v-if="inbox.loading.value" role="status">Loading approvals…</p>
      <p v-else-if="inbox.error.value" role="alert" class="error-banner">{{ inbox.error.value }}</p>
      <p v-else-if="inbox.items.value.length === 0" role="status">No approvals match the current filter.</p>
      <ul v-else class="approval-list">
        <li v-for="item in inbox.items.value" :key="item.approvalId" class="approval-card">
          <router-link :to="{ name: 'approval-detail', params: { approvalId: item.approvalId } }">
            {{ item.approvalId }} · {{ item.toolName }}
          </router-link>
          <p>
            {{ item.status }} · Version {{ item.version }} · Run {{ item.workflowRunId }} ·
            Required role {{ item.requiredRole ?? 'None' }}
          </p>
        </li>
      </ul>

      <div v-if="inbox.nextCursor.value" class="pagination">
        <button type="button" :aria-disabled="inbox.loading.value" @click="inbox.loadNextPage()">
          Next page
        </button>
        <button type="button" :aria-disabled="inbox.loading.value" @click="inbox.resetPagination()">
          First page
        </button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.approvals-page { max-width: 1200px; overflow-wrap: anywhere; }
.approvals-page h1 { margin: 0 0 12px; font-size: 18px; font-weight: 600; color: var(--text-primary); }
.filter-form {
  display: grid;
  grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr);
  gap: 8px 12px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  padding: 14px 16px;
  border-radius: 8px;
  margin-bottom: 14px;
}
.filter-form label { font-size: 12px; color: var(--text-secondary); align-self: center; }
.filter-form input, .filter-form select { background: var(--bg-canvas); border: 1px solid var(--border-subtle); color: var(--text-primary); border-radius: 6px; padding: 6px 10px; font-size: 12.5px; }
.actions { grid-column: 1 / -1; display: flex; gap: 8px; margin-top: 6px; }
.actions button, .pagination button { padding: 6px 12px; border-radius: 6px; border: 1px solid var(--border-subtle); background: var(--bg-elevated); color: var(--text-primary); font-size: 12.5px; font-weight: 500; cursor: pointer; }
.actions button[type="submit"] { background: var(--accent-primary); border-color: var(--accent-primary); color: #fff; }
.approval-list { list-style: none; padding: 0; margin: 0; display: grid; gap: 10px; }
.approval-card { background: var(--bg-surface); border: 1px solid var(--border-subtle); padding: 14px 16px; border-radius: 8px; }
.approval-card a { color: var(--accent-hover); font-weight: 600; text-decoration: none; }
.approval-card a:hover { text-decoration: underline; }
.pagination { display: flex; gap: 8px; margin-top: 12px; }
.error-banner { background: var(--sem-deny-soft); border: 1px solid rgba(239, 68, 68, 0.35); color: var(--sem-deny); padding: 10px 12px; border-radius: 6px; }
[aria-disabled='true'] { opacity: 0.45; cursor: not-allowed; }
.approvals-page :focus-visible { outline: 2px solid var(--accent-primary); outline-offset: 2px; }
</style>
