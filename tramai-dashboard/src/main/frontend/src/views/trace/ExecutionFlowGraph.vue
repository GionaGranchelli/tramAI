<script setup lang="ts">
import { computed } from 'vue'
import { VueFlow, Handle, Position } from '@vue-flow/core'
import { Background } from '@vue-flow/background'
import { Controls } from '@vue-flow/controls'
import { MiniMap } from '@vue-flow/minimap'
import { Cpu, GitBranch, Play, ShieldCheck } from 'lucide-vue-next'
import type { SemanticTimeline, TraceSpanResponse } from '../../api'
import { buildExecutionGraph, type StudioNodeData } from './buildExecutionGraph'

const props = defineProps<{
  timeline: SemanticTimeline
  spanResponse?: TraceSpanResponse | null
  selectedNodeId: string | null
}>()

const emit = defineEmits<{
  select: [node: StudioNodeData]
}>()

const graph = computed(() => buildExecutionGraph(props.timeline, props.spanResponse))

function onNodeClick(event: { node: { data?: StudioNodeData } }) {
  if (event.node.data) {
    emit('select', event.node.data)
  }
}
</script>

<template>
  <div class="flow-shell studio-panel" aria-label="Execution Flow Graph">
    <VueFlow
      :nodes="graph.nodes"
      :edges="graph.edges"
      fit-view-on-init
      :nodes-draggable="false"
      :nodes-connectable="false"
      @node-click="onNodeClick"
    >
      <Background :gap="18" :size="1" pattern-color="var(--border-subtle)" />
      <Controls :show-interactive="false" />
      <MiniMap pannable zoomable />

      <template #node-studio="{ data }">
        <div
          class="studio-node"
          :class="[`tone-${data.tone}`, { selected: selectedNodeId === data.id }]"
          role="button"
          tabindex="0"
          @keydown.enter="emit('select', data)"
        >
          <Handle type="target" :position="Position.Left" class="node-handle" />
          <div class="node-head">
            <span class="node-icon">
              <Play v-if="data.kind === 'run'" :size="13" />
              <ShieldCheck v-else-if="data.kind === 'governance'" :size="13" />
              <Cpu v-else-if="data.kind === 'llm'" :size="13" />
              <GitBranch v-else :size="13" />
            </span>
            <span class="node-title">{{ data.title }}</span>
          </div>
          <div class="node-subtitle mono">{{ data.subtitle }}</div>
          <div class="node-footer">
            <span class="studio-badge" :class="`studio-badge-${data.tone === 'neutral' ? 'accent' : data.tone}`">
              {{ data.status }}
            </span>
            <span v-if="data.durationMillis !== undefined" class="node-meta mono">
              {{ data.durationMillis }} ms
            </span>
            <span v-if="data.badge" class="node-meta mono">
              {{ data.badge }}
            </span>
          </div>
          <Handle type="source" :position="Position.Right" class="node-handle" />
        </div>
      </template>
    </VueFlow>
  </div>
</template>

<style scoped>
.flow-shell {
  height: 380px;
  width: 100%;
  overflow: hidden;
  position: relative;
}

.studio-node {
  width: 248px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  border-left-width: 3px;
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.studio-node:hover {
  background: var(--bg-elevated);
  border-color: var(--border-strong);
}

.studio-node.selected {
  border-color: var(--accent-primary);
  box-shadow: 0 0 0 2px var(--accent-soft);
}

.tone-llm {
  border-left-color: var(--sem-llm);
}

.tone-allow {
  border-left-color: var(--sem-allow);
}

.tone-warn {
  border-left-color: var(--sem-warn);
}

.tone-deny {
  border-left-color: var(--sem-deny);
}

.tone-accent {
  border-left-color: var(--accent-primary);
}

.node-head {
  display: flex;
  align-items: center;
  gap: 6px;
}

.node-icon {
  color: var(--text-secondary);
  display: inline-flex;
  flex-shrink: 0;
}

.node-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.node-subtitle {
  margin-top: 3px;
  font-size: 11px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.node-footer {
  margin-top: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.node-meta {
  font-size: 11px;
  color: var(--text-muted);
}

.node-handle {
  width: 7px;
  height: 7px;
  background: var(--border-strong);
  border: 1px solid var(--bg-surface);
}
</style>
