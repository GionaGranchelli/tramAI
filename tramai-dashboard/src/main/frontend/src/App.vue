<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getBearerToken, onBearerTokenChange, setBearerToken } from './api/authContext'
import {
  Activity,
  Box,
  CheckCircle2,
  Clock,
  Cpu,
  FileText,
  GitBranch,
  KeyRound,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  Search,
  Settings,
  ShieldAlert,
  Sun,
} from 'lucide-vue-next'

const route = useRoute()
const router = useRouter()

const sidebarCollapsed = ref(false)
const theme = ref<'dark' | 'light'>(
  typeof document !== 'undefined' && document.documentElement.getAttribute('data-theme') === 'light'
    ? 'light'
    : 'dark',
)
const commandOpen = ref(false)
const commandQuery = ref('')
const authModalOpen = ref(false)
const authTokenInput = ref('')
const hasOperatorToken = ref(Boolean(getBearerToken()))
const authGeneration = ref(0)
const authRequired = computed(() => Boolean(window.__TRAMAI__?.auth?.required))
const authProvider = computed(() => window.__TRAMAI__?.auth?.provider ?? 'none')

let unsubToken: (() => void) | null = null
onMounted(() => {
  unsubToken = onBearerTokenChange(token => {
    hasOperatorToken.value = Boolean(token)
    authTokenInput.value = ''
    authModalOpen.value = false
    commandQuery.value = ''
    commandOpen.value = false
    authGeneration.value++
  })
})
onUnmounted(() => {
  unsubToken?.()
})

function submitOperatorToken() {
  if (!authTokenInput.value.trim()) return
  setBearerToken(authTokenInput.value)
  authTokenInput.value = ''
  authModalOpen.value = false
}

function clearOperatorToken() {
  setBearerToken(null)
  authTokenInput.value = ''
  authModalOpen.value = false
}

function toggleTheme() {
  theme.value = theme.value === 'dark' ? 'light' : 'dark'
  if (typeof document !== 'undefined') {
    document.documentElement.setAttribute('data-theme', theme.value)
  }
}

const navGroups = [
  {
    label: 'Observe',
    items: [
      { to: { name: 'runs-explorer' }, label: 'Runs Explorer', icon: Activity, match: 'runs-explorer' },
      { to: '/', label: 'Workflows', icon: GitBranch, match: 'workflows' },
      { to: { name: 'timeline' }, label: 'Run Timeline', icon: Activity, match: 'timeline' },
      { to: { name: 'approvals' }, label: 'Approvals', icon: CheckCircle2, match: 'approvals' },
      { to: '/audit', label: 'Audit Log', icon: FileText, match: 'audit' },
    ],
  },
  {
    label: 'Govern',
    items: [
      { to: { name: 'workloads' }, label: 'Workloads', icon: Box, match: 'workloads' },
      { to: { name: 'run-cancellation' }, label: 'Run Controls', icon: ShieldAlert, match: 'run-cancellation' },
    ],
  },
  {
    label: 'Operate',
    items: [
      { to: '/workers', label: 'Workers', icon: Cpu, match: 'workers' },
      { to: '/schedules', label: 'Schedules', icon: Clock, match: 'schedules' },
      { to: '/settings', label: 'Settings', icon: Settings, match: 'settings' },
    ],
  },
] as const

const allNavItems = navGroups.flatMap(g => g.items.map(i => ({ ...i, group: g.label })))

const filteredCommands = computed(() => {
  const q = commandQuery.value.trim().toLowerCase()
  if (!q) return allNavItems
  return allNavItems.filter(item => item.label.toLowerCase().includes(q) || item.group.toLowerCase().includes(q))
})

const currentBreadcrumb = computed(() => {
  const matched = allNavItems.find(item => item.match === route.name)
  if (matched) return `${matched.group} / ${matched.label}`
  if (route.path.startsWith('/timeline')) return 'Observe / Run Timeline'
  if (route.path.startsWith('/approvals')) return 'Observe / Approvals'
  if (route.path.startsWith('/workloads')) return 'Govern / Workloads'
  if (route.path.startsWith('/runs/cancel')) return 'Govern / Run Controls'
  return `Studio / ${String(route.name ?? 'Overview')}`
})

function onKeyDown(e: KeyboardEvent) {
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    commandOpen.value = !commandOpen.value
    commandQuery.value = ''
  } else if (e.key === 'Escape' && commandOpen.value) {
    commandOpen.value = false
  }
}

function jumpTo(target: string | { name: string }) {
  commandOpen.value = false
  commandQuery.value = ''
  router.push(target)
}

onMounted(() => {
  window.addEventListener('keydown', onKeyDown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', onKeyDown)
})
</script>

<template>
  <div class="studio-shell">
    <aside class="studio-sidebar" :class="{ collapsed: sidebarCollapsed }">
      <div class="studio-brand">
        <div class="brand-mark">
          <span class="brand-dot" aria-hidden="true" />
          <span v-if="!sidebarCollapsed" class="brand-title">TramAI</span>
          <span v-if="!sidebarCollapsed" class="brand-pill">STUDIO</span>
        </div>
        <button
          type="button"
          class="icon-btn"
          :aria-label="sidebarCollapsed ? 'Expand sidebar' : 'Collapse sidebar'"
          @click="sidebarCollapsed = !sidebarCollapsed"
        >
          <PanelLeftOpen v-if="sidebarCollapsed" :size="15" />
          <PanelLeftClose v-else :size="15" />
        </button>
      </div>

      <nav class="studio-nav" aria-label="Primary">
        <div v-for="group in navGroups" :key="group.label" class="nav-group">
          <div v-if="!sidebarCollapsed" class="nav-group-label">{{ group.label }}</div>
          <router-link
            v-for="item in group.items"
            :key="item.label"
            :to="item.to"
            class="nav-link"
            :title="sidebarCollapsed ? item.label : undefined"
          >
            <component :is="item.icon" :size="16" class="nav-icon" />
            <span v-if="!sidebarCollapsed">{{ item.label }}</span>
          </router-link>
        </div>
      </nav>

      <div class="sidebar-footer">
        <span class="status-dot" aria-hidden="true" />
        <span v-if="!sidebarCollapsed" class="footer-text">Sovereign Control Plane</span>
      </div>
    </aside>

    <div class="studio-main-wrap">
      <header class="studio-topbar">
        <div class="topbar-left">
          <span class="breadcrumb mono">{{ currentBreadcrumb }}</span>
        </div>
        <div class="topbar-actions">
          <button
            type="button"
            class="studio-btn"
            :class="{ 'studio-badge-warn': authRequired && !hasOperatorToken }"
            @click="authModalOpen = true"
          >
            <KeyRound :size="13" />
            <span>{{ hasOperatorToken ? 'Operator Signed In' : authRequired ? 'Sign In Required' : 'Operator Token' }}</span>
          </button>
          <button
            type="button"
            class="studio-btn command-trigger"
            @click="commandOpen = true"
          >
            <Search :size="13" />
            <span>Jump to view...</span>
            <kbd class="kbd mono">Ctrl K</kbd>
          </button>
          <button
            type="button"
            class="icon-btn"
            :aria-label="theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'"
            @click="toggleTheme"
          >
            <Sun v-if="theme === 'dark'" :size="15" />
            <Moon v-else :size="15" />
          </button>
        </div>
      </header>

      <main class="studio-content">
        <router-view v-slot="{ Component }">
          <component :is="Component" :key="authGeneration" />
        </router-view>
      </main>
    </div>

    <div
      v-if="authModalOpen"
      class="command-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label="Operator authentication"
      @click.self="authModalOpen = false"
    >
      <div class="command-modal studio-panel" style="padding: 16px;">
        <h2 style="margin: 0 0 8px; font-size: 14px;">Operator Authentication ({{ authProvider }})</h2>
        <p style="margin: 0 0 12px; font-size: 12px; color: var(--text-secondary);">
          Token is kept strictly in memory (never saved to browser storage) and sent as a Bearer credential.
        </p>
        <form style="display: flex; gap: 8px;" @submit.prevent="submitOperatorToken">
          <input
            v-model="authTokenInput"
            type="password"
            class="studio-input mono"
            style="flex: 1;"
            placeholder="Paste operator Bearer token / JWT"
            aria-label="Operator Bearer token"
          />
          <button type="submit" class="studio-btn studio-btn-primary">Sign In</button>
          <button v-if="hasOperatorToken" type="button" class="studio-btn" @click="clearOperatorToken">
            Sign Out
          </button>
        </form>
      </div>
    </div>

    <div
      v-if="commandOpen"
      class="command-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label="Quick navigation"
      @click.self="commandOpen = false"
    >
      <div class="command-modal studio-panel">
        <div class="command-search-row">
          <Search :size="15" class="search-icon" />
          <input
            v-model="commandQuery"
            type="text"
            class="command-input"
            placeholder="Type a view name (Timeline, Approvals, Workloads...)"
            autofocus
          />
          <kbd class="kbd mono">ESC</kbd>
        </div>
        <ul class="command-list">
          <li v-for="item in filteredCommands" :key="item.label">
            <button type="button" class="command-item" @click="jumpTo(item.to)">
              <component :is="item.icon" :size="15" />
              <span>{{ item.label }}</span>
              <span class="command-group">{{ item.group }}</span>
            </button>
          </li>
        </ul>
      </div>
    </div>
  </div>
</template>

<style scoped>
.studio-shell {
  display: flex;
  min-height: 100vh;
  background: var(--bg-canvas);
  color: var(--text-primary);
}

.studio-sidebar {
  width: 216px;
  background: var(--bg-surface);
  border-right: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
  transition: width 0.15s ease;
}

.studio-sidebar.collapsed {
  width: 56px;
}

.studio-brand {
  height: 48px;
  padding: 0 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid var(--border-subtle);
}

.brand-mark {
  display: flex;
  align-items: center;
  gap: 8px;
}

.brand-dot {
  width: 9px;
  height: 9px;
  border-radius: 9999px;
  background: var(--accent-primary);
  box-shadow: 0 0 10px var(--accent-primary);
}

.brand-title {
  font-weight: 600;
  font-size: 14px;
  letter-spacing: -0.01em;
}

.brand-pill {
  font-size: 9.5px;
  font-weight: 600;
  letter-spacing: 0.08em;
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--accent-soft);
  color: var(--accent-hover);
}

.icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 6px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
}

.icon-btn:hover {
  background: var(--bg-elevated);
  border-color: var(--border-subtle);
  color: var(--text-primary);
}

.studio-nav {
  flex: 1;
  padding: 10px 8px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  overflow-y: auto;
}

.nav-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.nav-group-label {
  padding: 0 8px 4px;
  font-size: 10.5px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.06em;
  color: var(--text-muted);
}

.nav-link {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 7px 9px;
  border-radius: 6px;
  color: var(--text-secondary);
  text-decoration: none;
  font-size: 12.5px;
  font-weight: 500;
  transition: background-color 0.12s ease, color 0.12s ease;
}

.nav-link:hover {
  background: var(--bg-elevated);
  color: var(--text-primary);
}

.nav-link.router-link-active {
  background: var(--accent-soft);
  color: var(--accent-hover);
}

.nav-icon {
  flex-shrink: 0;
}

.sidebar-footer {
  height: 40px;
  padding: 0 14px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  gap: 8px;
}

.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 9999px;
  background: var(--sem-allow);
}

.footer-text {
  font-size: 11px;
  color: var(--text-muted);
}

.studio-main-wrap {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  height: 100vh;
}

.studio-topbar {
  height: 48px;
  padding: 0 20px;
  border-bottom: 1px solid var(--border-subtle);
  background: var(--bg-surface);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}

.breadcrumb {
  font-size: 12px;
  color: var(--text-secondary);
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.command-trigger {
  padding: 4px 10px;
  font-size: 12px;
  color: var(--text-secondary);
}

.kbd {
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  border: 1px solid var(--border-subtle);
  background: var(--bg-canvas);
  color: var(--text-muted);
}

.studio-content {
  flex: 1;
  padding: 20px 24px;
  overflow-y: auto;
}

.command-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.6);
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding-top: 14vh;
  z-index: 50;
}

.command-modal {
  width: min(520px, 92vw);
  overflow: hidden;
}

.command-search-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--border-subtle);
}

.search-icon {
  color: var(--text-muted);
}

.command-input {
  flex: 1;
  background: transparent;
  border: none;
  color: var(--text-primary);
  font-size: 13px;
  outline: none;
}

.command-list {
  list-style: none;
  margin: 0;
  padding: 6px;
  max-height: 300px;
  overflow-y: auto;
}

.command-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: var(--text-primary);
  font-size: 12.5px;
  cursor: pointer;
  text-align: left;
}

.command-item:hover {
  background: var(--bg-elevated);
}

.command-group {
  margin-left: auto;
  font-size: 11px;
  color: var(--text-muted);
}

@media (max-width: 768px) {
  .studio-shell {
    flex-direction: column;
  }
  .studio-sidebar {
    width: 100%;
    border-right: none;
    border-bottom: 1px solid var(--border-subtle);
  }
  .studio-nav {
    flex-direction: row;
    flex-wrap: wrap;
    gap: 6px;
  }
  .nav-group {
    flex-direction: row;
    flex-wrap: wrap;
  }
  .nav-group-label,
  .sidebar-footer {
    display: none;
  }
  .studio-main-wrap {
    height: auto;
  }
}
</style>
