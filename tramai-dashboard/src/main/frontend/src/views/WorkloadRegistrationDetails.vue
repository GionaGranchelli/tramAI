<script setup lang="ts">
import type { WorkloadRegistrationView } from '../api'

defineProps<{ workload: WorkloadRegistrationView }>()
</script>

<template>
  <h2>{{ workload.workloadId }}</h2>
  <dl>
    <dt>Environment</dt><dd>{{ workload.environmentId }}</dd>
    <dt>Deployment</dt><dd>{{ workload.deploymentId }}</dd>
    <dt>Configuration</dt><dd>{{ workload.configurationId }}</dd>
    <dt>Configuration version</dt><dd>{{ workload.configurationVersion }}</dd>
    <dt>Owner</dt><dd>{{ workload.owner }}</dd>
    <dt>Purpose</dt><dd>{{ workload.purpose }}</dd>
    <dt>Lifecycle</dt><dd>{{ workload.lifecycle }}</dd>
    <dt>Registration state version</dt><dd>{{ workload.stateVersion }}</dd>
    <dt>Registration read consistency</dt><dd>{{ workload.consistency }}</dd>
  </dl>
  <h2>Governance and operations</h2>
  <dl>
    <dt>Governance posture</dt><dd>Unavailable from workload registration</dd>
    <dt>Runtime and framework</dt><dd>Unavailable from workload registration</dd>
    <dt>Enforcement provenance</dt><dd>Unavailable from workload registration</dd>
    <dt>Recent operational state</dt><dd>Unavailable from workload registration</dd>
  </dl>
</template>
