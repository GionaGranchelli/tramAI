import dagre from '@dagrejs/dagre'
import type {
  GovernanceSection,
  InvocationTimeline,
  ModelAttemptObservation,
  SemanticTimeline,
  TraceSpan,
  TraceSpanResponse,
} from '../../api'

export type StudioNodeKind = 'run' | 'governance' | 'step' | 'branch' | 'llm' | 'outcome'

export interface StudioNodeData {
  readonly id: string
  readonly kind: StudioNodeKind
  readonly title: string
  readonly subtitle: string
  readonly status: string
  readonly tone: 'allow' | 'warn' | 'deny' | 'llm' | 'accent' | 'neutral'
  readonly durationMillis?: number
  readonly tokensLabel?: string
  readonly badge?: string
  readonly invocation?: InvocationTimeline
  readonly attempt?: ModelAttemptObservation
  readonly governance?: GovernanceSection
}

export interface StudioGraphNode {
  readonly id: string
  readonly type: 'studio'
  readonly position: { readonly x: number; readonly y: number }
  readonly data: StudioNodeData
}

export interface StudioGraphEdge {
  readonly id: string
  readonly source: string
  readonly target: string
  readonly label?: string
  readonly kind?: string
  readonly animated?: boolean
  readonly style?: Record<string, string>
}

export interface WaterfallSpan {
  readonly id: string
  readonly depth: number
  readonly kind: StudioNodeKind
  readonly title: string
  readonly subtitle: string
  readonly status: string
  readonly tone: StudioNodeData['tone']
  readonly offsetPct: number
  readonly widthPct: number
  readonly durationMillis?: number
  readonly tokensLabel?: string
  readonly nodeData: StudioNodeData
}

function outcomeTone(outcome: string): StudioNodeData['tone'] {
  const upper = outcome.toUpperCase()
  if (upper.includes('SUCCEED') || upper === 'ALLOW' || upper === 'COMPLETED') return 'allow'
  if (upper.includes('APPROVAL') || upper.includes('REVIEW') || upper.includes('SUSPEND') || upper.includes('RETRY')) {
    return 'warn'
  }
  if (
    upper.includes('FAIL') ||
    upper.includes('DENY') ||
    upper.includes('REJECT') ||
    upper.includes('BLOCK') ||
    upper.includes('CANCEL') ||
    upper.includes('ERROR')
  ) {
    return 'deny'
  }
  return 'llm'
}

function governanceTone(gov: Extract<GovernanceSection, { readonly type: 'Snapshot' }>): {
  readonly tone: StudioNodeData['tone']
  readonly statusLabel: string
} {
  const verdicts = gov.view.decisions.map(d => (d.decision ?? '').toUpperCase()).filter(Boolean)
  if (verdicts.some(v => v.includes('DENY') || v.includes('REJECT') || v.includes('BLOCK'))) {
    return { tone: 'deny', statusLabel: 'DENY' }
  }
  if (verdicts.some(v => v.includes('APPROVAL') || v.includes('REVIEW'))) {
    return { tone: 'warn', statusLabel: 'REQUIRE_APPROVAL' }
  }
  if (verdicts.length > 0) {
    return {
      tone: 'allow',
      statusLabel: gov.view.decisions[gov.view.decisions.length - 1].decision ?? gov.view.currency.registration,
    }
  }
  return { tone: 'allow', statusLabel: gov.view.currency.registration }
}

function attemptTone(outcome: string): StudioNodeData['tone'] {
  const tone = outcomeTone(outcome)
  return tone === 'llm' ? 'llm' : tone
}

function traceEdgeStyle(kind: string, isRetry: boolean): Record<string, string> | undefined {
  if (isRetry) return { stroke: 'var(--status-warn)', strokeDasharray: '5 4' }
  if (kind === 'CONTAINS') return { stroke: 'var(--border-strong)', strokeDasharray: '3 5' }
  if (kind === 'PREDECESSOR') return { stroke: 'var(--accent-primary)' }
  if (kind === 'BRANCH' || kind === 'BRANCH_PATH') return { stroke: 'var(--status-allow)' }
  return undefined
}

function formatCompactTokens(attempt: ModelAttemptObservation): string {
  const parts: string[] = []
  if (attempt.inputTokens !== null) parts.push(`${attempt.inputTokens} in`)
  if (attempt.outputTokens !== null) parts.push(`${attempt.outputTokens} out`)
  if (attempt.thinkingTokens !== null) parts.push(`${attempt.thinkingTokens} think`)
  return parts.length > 0 ? parts.join(' · ') : 'Tokens unavailable'
}

function parseIsoMillis(iso: string | null | undefined): number | null {
  if (!iso) return null
  const ms = Date.parse(iso)
  return Number.isFinite(ms) ? ms : null
}

function spanKindToStudioKind(kind: TraceSpan['kind']): StudioNodeKind {
  switch (kind) {
    case 'WORKFLOW_RUN':
      return 'run'
    case 'GOVERNANCE_GATE':
      return 'governance'
    case 'WORKFLOW_STEP':
      return 'step'
    case 'BRANCH':
      return 'branch'
    case 'LLM_INVOCATION':
    case 'LLM_ATTEMPT':
      return 'llm'
    default:
      return 'step'
  }
}

function layoutGraph(
  rawNodes: Array<{ id: string; data: StudioNodeData }>,
  rawEdges: StudioGraphEdge[],
): { readonly nodes: StudioGraphNode[]; readonly edges: StudioGraphEdge[] } {
  const g = new dagre.graphlib.Graph()
  g.setDefaultEdgeLabel(() => ({}))
  g.setGraph({ rankdir: 'LR', nodesep: 42, ranksep: 68, marginx: 24, marginy: 24 })

  const nodeWidth = 248
  const nodeHeight = 88

  for (const n of rawNodes) {
    g.setNode(n.id, { width: nodeWidth, height: nodeHeight })
  }
  const predecessorTargets = new Set(rawEdges.filter(e => e.kind === 'PREDECESSOR' || e.kind === 'BRANCH_PATH').map(e => e.target))
  const layoutEdges = rawEdges.filter(e => e.kind !== 'CONTAINS' || !predecessorTargets.has(e.target))
  for (const e of layoutEdges) {
    g.setEdge(e.source, e.target)
  }

  dagre.layout(g)

  const nodes: StudioGraphNode[] = rawNodes.map(n => {
    const pos = g.node(n.id)
    return {
      id: n.id,
      type: 'studio',
      position: {
        x: Math.round((pos?.x ?? 0) - nodeWidth / 2),
        y: Math.round((pos?.y ?? 0) - nodeHeight / 2),
      },
      data: n.data,
    }
  })

  return { nodes, edges: rawEdges }
}

export function buildExecutionGraph(
  timeline: SemanticTimeline,
  spanResponse?: TraceSpanResponse | null,
): {
  readonly nodes: StudioGraphNode[]
  readonly edges: StudioGraphEdge[]
} {
  if (spanResponse && spanResponse.spans.length > 0) {
    const attemptByKey = new Map<string, { inv: InvocationTimeline; attempt: ModelAttemptObservation }>()
    const invById = new Map<string, InvocationTimeline>()
    for (const inv of timeline.invocations) {
      invById.set(`inv:${inv.invocationId}`, inv)
      for (const attempt of inv.attempts) {
        attemptByKey.set(`attempt:${inv.invocationId}:${attempt.attempt}`, { inv, attempt })
      }
    }

    const rawNodes: Array<{ id: string; data: StudioNodeData }> = spanResponse.spans.map(span => {
      const attemptMatch = attemptByKey.get(span.spanId)
      const invMatch = invById.get(span.spanId)
      const kind = spanKindToStudioKind(span.kind)
      let tone: StudioNodeData['tone'] =
        kind === 'run' ? 'accent' : kind === 'llm' ? attemptTone(span.status) : outcomeTone(span.status)
      let status = span.status
      let badge: string | undefined
      let subtitle = span.kind

      if (kind === 'governance' && timeline.governance.type === 'Snapshot') {
        const govInfo = governanceTone(timeline.governance)
        tone = govInfo.tone
        status = govInfo.statusLabel
        badge = `${timeline.governance.view.decisions.length} decision(s)`
        subtitle =
          timeline.governance.decisionKinds.length > 0 ? timeline.governance.decisionKinds.join(', ') : 'Evaluated'
      } else if (attemptMatch) {
        const isRetry = attemptMatch.attempt.attempt > 1
        badge = isRetry ? 'RETRY' : attemptMatch.attempt.provenance
        subtitle = `Invocation ${attemptMatch.inv.invocationId} · Attempt #${attemptMatch.attempt.attempt}`
      } else if (span.kind === 'WORKFLOW_RUN') {
        badge = timeline.correlation
        subtitle = timeline.workflowRunId
      } else if (span.kind === 'BRANCH') {
        badge = 'BRANCH'
        subtitle = span.metadata.stepName ? `From ${span.metadata.stepName}` : 'Branch'
      } else if (span.kind === 'WORKFLOW_STEP') {
        subtitle = span.metadata.stepExecutionId ? `Execution ${span.metadata.stepExecutionId}` : 'Execution identity unavailable'
        if (span.metadata.evidenceStatus) badge = span.metadata.evidenceStatus
      }
      if (!badge && span.metadata.evidenceStatus) badge = span.metadata.evidenceStatus

      return {
        id: span.spanId,
        data: {
          id: span.spanId,
          kind,
          title: span.name,
          subtitle,
          status,
          tone,
          durationMillis: span.durationMillis ?? undefined,
          tokensLabel: attemptMatch ? formatCompactTokens(attemptMatch.attempt) : undefined,
          badge,
          invocation: attemptMatch?.inv ?? invMatch,
          attempt: attemptMatch?.attempt,
          governance: kind === 'governance' ? timeline.governance : undefined,
        },
      }
    })

    const rawEdges: StudioGraphEdge[] = spanResponse.edges.map((edge, idx) => {
      const isRetry = edge.kind === 'RETRY'
      return {
        id: `edge-${idx}-${edge.fromSpanId}-${edge.toSpanId}`,
        source: edge.fromSpanId,
        target: edge.toSpanId,
        label: edge.label ?? undefined,
        kind: edge.kind,
        animated: isRetry,
        style: traceEdgeStyle(edge.kind, isRetry),
      }
    })

    return layoutGraph(rawNodes, rawEdges)
  }

  return { nodes: [], edges: [] }
}

export function buildWaterfallSpans(
  timeline: SemanticTimeline,
  spanResponse?: TraceSpanResponse | null,
): WaterfallSpan[] {
  if (!spanResponse) return []
  const nodes = new Map(buildExecutionGraph(timeline, spanResponse).nodes.map(node => [node.id, node.data]))
  const byId = new Map(spanResponse.spans.map(span => [span.spanId, span]))
  const starts = spanResponse.spans.map(span => parseIsoMillis(span.startedAt)).filter((value): value is number => value !== null)
  const ends = spanResponse.spans.map(span => parseIsoMillis(span.completedAt)).filter((value): value is number => value !== null)
  const minStart = starts.length ? Math.min(...starts) : 0
  const maxEnd = ends.length ? Math.max(...ends) : minStart
  const scale = Math.max(1, maxEnd - minStart)

  function depthOf(span: TraceSpan): number {
    let depth = 0
    let parent = span.parentSpanId
    const seen = new Set([span.spanId])
    while (parent && !seen.has(parent)) {
      const ancestor = byId.get(parent)
      if (!ancestor) break
      seen.add(parent)
      depth++
      parent = ancestor.parentSpanId
    }
    return depth
  }

  return spanResponse.spans.map(span => {
    const data = nodes.get(span.spanId)!
    const start = parseIsoMillis(span.startedAt)
    const offsetPct = start === null ? 0 : Math.min(98, Math.max(0, ((start - minStart) / scale) * 100))
    const widthPct = span.durationMillis === null
      ? 6
      : Math.max(3, Math.min(100 - offsetPct, (Math.max(1, span.durationMillis) / scale) * 100))
    return {
      id: span.spanId, depth: depthOf(span), kind: data.kind, title: data.title,
      subtitle: data.subtitle, status: data.status, tone: data.tone, offsetPct, widthPct,
      durationMillis: data.durationMillis, tokensLabel: data.tokensLabel, nodeData: data,
    }
  })
}
