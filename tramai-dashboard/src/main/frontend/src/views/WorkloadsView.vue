<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { createControlPlaneClient, type WorkloadRegistrationView } from '../api'

import { useWorkloadRead } from '../composables/useWorkloadRead'

import WorkloadRegistrationDetails from './WorkloadRegistrationDetails.vue'

const route = useRoute()
const heading = ref<HTMLHeadingElement>()
watch(() => route.path, () => heading.value?.focus?.(), { flush: "post" })
const { workloads } = createControlPlaneClient()
const { rows, detail, loading, error, retry } = useWorkloadRead(() => route, workloads)

const search = ref("")
const visibleRows = computed(() => {
  const query = search.value.trim().toLowerCase()
  return rows.value.filter(workload =>
    [workload.workloadId, workload.environmentId, workload.deploymentId, workload.owner, workload.lifecycle]
      .some(value => value.toLowerCase().includes(query)),
  )
})

function scope(workload: WorkloadRegistrationView) {
  return {
    workloadId: workload.workloadId,
    environmentId: workload.environmentId,
    deploymentId: workload.deploymentId,
  }
}
</script>

<template>
  <section class="workloads" aria-labelledby="workloads-title">
    <router-link v-if="route.name === 'workload-detail'" :to="{ name: 'workloads' }">Back to workloads</router-link>
    <h1 ref="heading" tabindex="-1" id="workloads-title">{{ route.name === 'workload-detail' ? 'Workload detail' : 'Workloads' }}</h1>
    <p v-if="loading" role="status">Loading workload data…</p>
    <div v-else-if="error">
      <p role="alert">{{ error }}</p>
      <button type="button" @click="retry++">Retry</button>
    </div>
    <template v-else-if="detail">
      <WorkloadRegistrationDetails :workload="detail" />
    </template>
    <template v-else>
      <label for="workload-filter">Filter workloads</label>
      <input id="workload-filter" v-model="search" type="search" />
      <button type="button" @click="retry++">Refresh inventory</button>
      <p v-if="rows.length === 0" role="status">No workload deployments are registered.</p>
      <p v-else-if="visibleRows.length === 0" role="status">No workloads match the filter.</p>
    <ul v-else class="inventory">
      <li v-for="workload in visibleRows" :key="JSON.stringify(scope(workload))">
        <router-link :to="{ name: 'workload-detail', params: scope(workload) }">
          {{ workload.workloadId }} · {{ workload.environmentId }} · {{ workload.deploymentId }}
        </router-link>
        <p>{{ workload.lifecycle }} · {{ workload.owner }} · {{ workload.consistency }} · State version {{ workload.stateVersion }}</p>
      </li>
    </ul>
    </template>
  </section>
</template>

<style scoped>
.workloads { max-width: 70rem; overflow-wrap: anywhere; }
.workloads h1, .workloads :deep(h2) { margin-block: 0.75rem; }
.workloads :deep(dl) { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 2fr); gap: 0.5rem 1rem; }
.workloads :deep(dt) { font-weight: 600; }
.inventory { list-style: none; }
.inventory li { background: white; margin-block: 0.5rem; padding: 1rem; border-radius: 0.35rem; }
.workloads button { margin-top: 0.75rem; padding: 0.4rem 0.75rem; }
.workloads :focus-visible { outline: 2px solid currentColor; outline-offset: 3px; }
</style>
