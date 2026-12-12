<script setup lang="ts">
import { computed } from 'vue'
import type { SemanticTimeline, TraceSpanResponse } from '../../api'
import { buildWaterfallSpans, type StudioNodeData } from './buildExecutionGraph'

const props = defineProps<{
  timeline: SemanticTimeline
  spanResponse?: TraceSpanResponse | null
  selectedNodeId: string | null
}>()

const emit = defineEmits<{
  select: [node: StudioNodeData]
}>()

const spans = computed(() => buildWaterfallSpans(props.timeline, props.spanResponse))
</script>

<template>
  <div class="waterfall-shell studio-panel" aria-label="Span Waterfall">
    <div class="waterfall-header">
      <span>Span</span>
      <span>Timeline</span>
      <span class="right">Duration</span>
    </div>
    <ul class="waterfall-list">
      <li
        v-for="span in spans"
        :key="span.id"
        class="waterfall-row"
        :class="{ selected: selectedNodeId === span.nodeData.id }"
        role="button"
        tabindex="0"
        @click="emit('select', span.nodeData)"
        @keydown.enter="emit('select', span.nodeData)"
      >
        <div class="span-label" :style="{ paddingLeft: `${span.depth * 16 + 10}px` }">
          <span class="span-dot" :class="`dot-${span.tone}`" />
          <span class="span-title">{{ span.title }}</span>
          <span v-if="span.subtitle === 'RETRY'" class="studio-badge studio-badge-warn">RETRY</span>
        </div>

        <div class="span-track">
          <div
            class="span-bar"
            :class="`bar-${span.tone}`"
            :style="{ left: `${span.offsetPct}%`, width: `${span.widthPct}%` }"
          />
        </div>

        <div class="span-duration mono">
          {{ span.durationMillis !== undefined ? `${span.durationMillis} ms` : '—' }}
        </div>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.waterfall-shell {
  overflow: hidden;
}

.waterfall-header {
  display: grid;
  grid-template-columns: minmax(220px, 1.3fr) minmax(180px, 1fr) 88px;
  padding: 8px 12px;
  font-size: 11px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.05em;
  color: var(--text-muted);
  border-bottom: 1px solid var(--border-subtle);
  background: var(--bg-elevated);
}

.right {
  text-align: right;
}

.waterfall-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.waterfall-row {
  display: grid;
  grid-template-columns: minmax(220px, 1.3fr) minmax(180px, 1fr) 88px;
  align-items: center;
  padding: 7px 12px 7px 0;
  border-bottom: 1px solid var(--border-subtle);
  cursor: pointer;
  transition: background-color 0.12s ease;
}

.waterfall-row:last-child {
  border-bottom: none;
}

.waterfall-row:hover {
  background: var(--bg-elevated);
}

.waterfall-row.selected {
  background: var(--accent-soft);
}

.span-label {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  padding-right: 10px;
}

.span-dot {
  width: 7px;
  height: 7px;
  border-radius: 9999px;
  flex-shrink: 0;
}

.dot-accent { background: var(--accent-primary); }
.dot-llm { background: var(--sem-llm); }
.dot-allow { background: var(--sem-allow); }
.dot-warn { background: var(--sem-warn); }
.dot-deny { background: var(--sem-deny); }

.span-title {
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.span-track {
  position: relative;
  height: 14px;
  background: var(--bg-canvas);
  border-radius: 4px;
  overflow: hidden;
}

.span-bar {
  position: absolute;
  top: 2px;
  bottom: 2px;
  border-radius: 3px;
  min-width: 4px;
}

.bar-accent { background: var(--accent-primary); }
.bar-llm { background: var(--sem-llm); }
.bar-allow { background: var(--sem-allow); }
.bar-warn { background: var(--sem-warn); }
.bar-deny { background: var(--sem-deny); }

.span-duration {
  text-align: right;
  font-size: 11.5px;
  color: var(--text-secondary);
}
</style>
