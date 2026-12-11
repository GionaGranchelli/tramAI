<template>
  <div class="page">
    <h1>Settings</h1>
    <div class="settings-section studio-panel" style="padding: 16px;">
      <h2>Operator Authentication</h2>
      <p class="placeholder">
        Auth required: <strong class="mono">{{ authConfig.required }}</strong> · Provider:
        <strong class="mono">{{ authConfig.provider }}</strong> · Session:
        <strong class="mono">{{ hasToken ? 'Authenticated (in-memory)' : 'Not signed in' }}</strong>
      </p>
      <form class="auth-form" @submit.prevent="applyToken">
        <input
          v-model="tokenInput"
          type="password"
          class="studio-input mono"
          placeholder="Paste operator Bearer JWT / token (stored in memory only)"
          aria-label="Operator Bearer token"
        />
        <button type="submit" class="studio-btn studio-btn-primary">Set Token</button>
        <button v-if="hasToken" type="button" class="studio-btn" @click="clearToken">Sign Out</button>
      </form>
    </div>
    <div class="settings-section">
      <h2>Feature Flags</h2>
      <pre class="config-preview">{{ features }}</pre>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { getBearerToken, onBearerTokenChange, setBearerToken } from '../api/authContext'

const tokenInput = ref('')
const hasToken = ref(Boolean(getBearerToken()))
const unsubscribe = onBearerTokenChange(token => {
  hasToken.value = Boolean(token)
})
onUnmounted(() => unsubscribe())

const authConfig = computed(() => window.__TRAMAI__?.auth ?? { required: false, provider: 'none' })
const features = computed(() =>
  JSON.stringify(window.__TRAMAI__?.features ?? {}, null, 2)
)

function applyToken() {
  if (!tokenInput.value.trim()) return
  setBearerToken(tokenInput.value)
  tokenInput.value = ''
}

function clearToken() {
  setBearerToken(null)
  tokenInput.value = ''
}
</script>

<style scoped>
.settings-section {
  margin-bottom: 24px;
}
.settings-section h2 {
  font-size: 1.1rem;
  margin-bottom: 8px;
}
.placeholder {
  color: #888;
  font-style: italic;
}
.config-preview {
  background: #f0f0f0;
  padding: 12px;
  border-radius: 4px;
  font-size: 0.9rem;
}
</style>
