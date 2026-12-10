<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { createControlPlaneClient, type WorkloadRegistrationView } from '../api'

import { useWorkloadRead } from '../composables/useWorkloadRead'

import WorkloadRegistrationDetails from './WorkloadRegistrationDetails.vue'

const route = useRoute()
const heading = ref<HTMLHeadingElement>()
const { workloads } = createControlPlaneClient()
const { rows, detail, loading, error, retry } = useWorkloadRead(() => ({
  path: route.path,
  params: route.params,
  scoped: route.name === 'workload-detail',
  inactive: route.name !== "workloads" && route.name !== "workload-detail",
}), workloads)
const lastDeploymentScopeKey = ref("")
const inventory = ref<HTMLUListElement>()

onMounted(() => {
  if (route.name === 'workloads' || route.name === 'workload-detail') {
    heading.value?.focus()
  }
})

watch(() => ({ name: route.name, path: route.path, params: { ...route.params } }), (current, previous) => {
  if (
    current.name === "workloads" &&
    previous?.name === "workload-detail" &&
    typeof previous.params.workloadId === "string" &&
    typeof previous.params.environmentId === "string" &&
    typeof previous.params.deploymentId === "string"
  ) {
    lastDeploymentScopeKey.value = scopeKey({
      workloadId: previous.params.workloadId,
      environmentId: previous.params.environmentId,
      deploymentId: previous.params.deploymentId,
    })
  } else {
    lastDeploymentScopeKey.value = ""
    heading.value?.focus()
  }
}, { flush: "post" })

watch(loading, pending => {
  if (pending || route.name !== "workloads" || !lastDeploymentScopeKey.value) return
  const link = Array.from(inventory.value?.querySelectorAll<HTMLAnchorElement>("a[data-scope-key]") ?? [])
    .find(anchor => anchor.dataset.scopeKey === lastDeploymentScopeKey.value)
  lastDeploymentScopeKey.value = ""
  if (link) link.focus()
  else heading.value?.focus()
}, { flush: "post" })

const search = ref("")
const visibleRows = computed(() => {
  const query = search.value.trim().toLowerCase()
  return rows.value.filter(workload =>
    [workload.workloadId, workload.environmentId, workload.deploymentId, workload.owner, workload.lifecycle]
      .some(value => value.toLowerCase().includes(query)),
  )
})

function scope(workload: Pick<WorkloadRegistrationView, 'workloadId' | 'environmentId' | 'deploymentId'>) {
  return {
    workloadId: workload.workloadId,
    environmentId: workload.environmentId,
    deploymentId: workload.deploymentId,
  }
}

function scopeKey(workload: Pick<WorkloadRegistrationView, 'workloadId' | 'environmentId' | 'deploymentId'>): string {
  return JSON.stringify(scope(workload))
}
</script>

<template>
  <section class="workloads" aria-labelledby="workloads-title">
    <h1 ref="heading" tabindex="-1" id="workloads-title">{{ route.name === 'workload-detail' ? 'Workload detail' : 'Workloads' }}</h1>
    <nav v-if="route.name === 'workload-detail'" aria-label="Breadcrumb">
      <router-link :to="{ name: 'workloads' }">Back to workloads</router-link>
    </nav>
    <button type="button" :aria-disabled="loading" @click="!loading && retry++">
      {{ route.name === "workload-detail" ? "Refresh detail" : "Refresh inventory" }}
    </button>
    <p v-if="loading" role="status">Loading workload data…</p>
    <div v-else-if="error">
      <p role="alert">{{ error }}</p>
    </div>
    <template v-else-if="detail">
      <WorkloadRegistrationDetails :workload="detail" />
      <p>
        <router-link
          :to="{
            path: '/timeline',
            query: {
              workloadId: detail.workloadId,
              environmentId: detail.environmentId,
              deploymentId: detail.deploymentId,
              configurationId: detail.configurationId,
              configurationVersion: detail.configurationVersion,
            },
          }"
        >
          Inspect run timeline for this deployment
        </router-link>
      </p>
    </template>
    <template v-else>
      <label for="workload-filter">Filter workloads</label>
      <input id="workload-filter" v-model="search" type="search" />
      <p v-if="rows.length === 0" role="status">No workload deployments are registered.</p>
      <p v-else-if="visibleRows.length === 0" role="status">No workloads match the filter.</p>
    <ul v-else ref="inventory" class="inventory">
      <li v-for="workload in visibleRows" :key="scopeKey(workload)">
        <router-link :to="{ name: 'workload-detail', params: scope(workload) }" :data-scope-key="scopeKey(workload)">
          {{ workload.workloadId }} · {{ workload.environmentId }} · {{ workload.deploymentId }}
        </router-link>
        <p>{{ workload.lifecycle }} · {{ workload.owner }} · {{ workload.consistency }} · State version {{ workload.stateVersion }}</p>
      </li>
    </ul>
    </template>
  </section>
</template>

<style scoped>
.workloads { max-width: 1200px; overflow-wrap: anywhere; }
.workloads h1 { margin: 0 0 12px; font-size: 18px; font-weight: 600; color: var(--text-primary); }
.workloads :deep(h2) { margin: 0 0 10px; font-size: 14px; font-weight: 600; color: var(--text-primary); }
.workloads :deep(dl) { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 6px 12px; }
.workloads :deep(dt) { font-size: 12px; color: var(--text-secondary); font-weight: 500; }
.workloads :deep(dd) { margin: 0; font-size: 12px; color: var(--text-primary); font-family: 'JetBrains Mono', monospace; }
.inventory { list-style: none; padding: 0; margin: 0; display: grid; gap: 10px; }
.inventory li { background: var(--bg-surface); border: 1px solid var(--border-subtle); padding: 14px 16px; border-radius: 8px; }
.inventory li a { color: var(--accent-hover); font-weight: 600; text-decoration: none; }
.inventory li a:hover { text-decoration: underline; }
.workloads button { margin-top: 10px; padding: 6px 12px; border-radius: 6px; border: 1px solid var(--border-subtle); background: var(--bg-elevated); color: var(--text-primary); font-size: 12.5px; font-weight: 500; cursor: pointer; }
.workloads button:hover { border-color: var(--border-strong); background: var(--bg-subtle); }
.workloads :focus-visible { outline: 2px solid var(--accent-primary); outline-offset: 2px; }
</style>
