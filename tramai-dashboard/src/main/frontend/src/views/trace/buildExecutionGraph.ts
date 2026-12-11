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

  const rawNodes: Array<{ id: string; data: StudioNodeData }> = []
  const rawEdges: StudioGraphEdge[] = []

  const runStartId = 'run-start'
  rawNodes.push({
    id: runStartId,
    data: {
      id: runStartId,
      kind: 'run',
      title: 'Workflow Run',
      subtitle: timeline.workflowRunId,
      status: timeline.history,
      tone: 'accent',
      badge: timeline.correlation,
    },
  })

  if (timeline.governance.type === 'Snapshot') {
    const govId = 'gov-gate'
    const kinds = timeline.governance.decisionKinds
    const govInfo = governanceTone(timeline.governance)
    rawNodes.push({
      id: govId,
      data: {
        id: govId,
        kind: 'governance',
        title: 'Governance Policy Gate',
        subtitle: kinds.length > 0 ? kinds.join(', ') : 'Evaluated',
        status: govInfo.statusLabel,
        tone: govInfo.tone,
        badge: `${timeline.governance.view.decisions.length} decision(s)`,
        governance: timeline.governance,
      },
    })
    rawEdges.push({
      id: `edge-${runStartId}-${govId}`,
      source: runStartId,
      target: govId,
    })
  }

  for (const inv of timeline.invocations) {
    let invPrevId = runStartId
    for (const attempt of inv.attempts) {
      const attemptId = `attempt-${inv.invocationId}-${attempt.attempt}`
      const isRetry = attempt.attempt > 1
      rawNodes.push({
        id: attemptId,
        data: {
          id: attemptId,
          kind: 'llm',
          title: `${attempt.providerId} · ${attempt.requestedModel}`,
          subtitle: `Invocation ${inv.invocationId} · Attempt #${attempt.attempt}`,
          status: attempt.outcome,
          tone: attemptTone(attempt.outcome),
          durationMillis: attempt.durationMillis,
          tokensLabel: formatCompactTokens(attempt),
          badge: isRetry ? 'RETRY' : attempt.provenance,
          invocation: inv,
          attempt,
        },
      })
      rawEdges.push({
        id: `edge-${invPrevId}-${attemptId}`,
        source: invPrevId,
        target: attemptId,
        label: isRetry ? `retry #${attempt.attempt - 1}` : undefined,
        animated: isRetry,
        style: isRetry ? { stroke: 'var(--status-warn)', strokeDasharray: '5 4' } : undefined,
      })
      invPrevId = attemptId
    }
  }

  return layoutGraph(rawNodes, rawEdges)
}

export function buildWaterfallSpans(
  timeline: SemanticTimeline,
  spanResponse?: TraceSpanResponse | null,
): WaterfallSpan[] {
  const workflowSpan = spanResponse?.spans.find(s => s.kind === 'WORKFLOW_RUN')
  const workflowDuration = workflowSpan?.durationMillis ?? undefined
  const attempts = timeline.invocations.flatMap(inv => inv.attempts)
  const stepSpans = spanResponse?.spans.filter(s => s.kind === 'WORKFLOW_STEP' || s.kind === 'BRANCH') ?? []

  const startTimes = [
    ...attempts.map(a => parseIsoMillis(a.startedAt)),
    ...stepSpans.map(s => parseIsoMillis(s.startedAt)),
    parseIsoMillis(workflowSpan?.startedAt),
    parseIsoMillis(timeline.firstAttemptAt),
  ].filter((v): v is number => v !== null)
  const endTimes = [
    ...attempts.map(a => parseIsoMillis(a.completedAt)),
    ...stepSpans.map(s => parseIsoMillis(s.completedAt)),
    parseIsoMillis(workflowSpan?.completedAt),
  ].filter((v): v is number => v !== null)

  const minStart = startTimes.length > 0 ? Math.min(...startTimes) : 0
  const maxEnd = endTimes.length > 0 ? Math.max(...endTimes) : minStart
  const scaleDuration = Math.max(
    1,
    workflowDuration ??
      (maxEnd > minStart ? maxEnd - minStart : attempts.reduce((acc, a) => acc + Math.max(1, a.durationMillis), 0)),
  )

  const spans: WaterfallSpan[] = []

  spans.push({
    id: 'run-start',
    depth: 0,
    kind: 'run',
    title: `WorkflowRun ${timeline.workflowRunId}`,
    subtitle: timeline.correlation,
    status: workflowSpan?.status ?? timeline.history,
    tone: 'accent',
    offsetPct: 0,
    widthPct: 100,
    durationMillis: workflowDuration,
    nodeData: {
      id: 'run-start',
      kind: 'run',
      title: 'Workflow Run',
      subtitle: timeline.workflowRunId,
      status: workflowSpan?.status ?? timeline.history,
      tone: 'accent',
      durationMillis: workflowDuration,
      badge: timeline.correlation,
    },
  })

  if (timeline.governance.type === 'Snapshot') {
    const kinds = timeline.governance.decisionKinds
    const govInfo = governanceTone(timeline.governance)
    spans.push({
      id: 'gov-gate',
      depth: 1,
      kind: 'governance',
      title: 'Governance Policy Gate',
      subtitle: kinds.length > 0 ? kinds.join(', ') : 'Evaluated',
      status: govInfo.statusLabel,
      tone: govInfo.tone,
      offsetPct: 0,
      widthPct: 8,
      durationMillis: undefined,
      nodeData: {
        id: 'gov-gate',
        kind: 'governance',
        title: 'Governance Policy Gate',
        subtitle: kinds.length > 0 ? kinds.join(', ') : 'Evaluated',
        status: govInfo.statusLabel,
        tone: govInfo.tone,
        badge: `${timeline.governance.view.decisions.length} decision(s)`,
        governance: timeline.governance,
      },
    })
  }

  for (const stepSpan of stepSpans) {
    const sStart = parseIsoMillis(stepSpan.startedAt)
    const offsetMs = sStart !== null && maxEnd > minStart ? Math.max(0, sStart - minStart) : 0
    const offsetPct = Math.min(98, (offsetMs / scaleDuration) * 100)
    const dur = stepSpan.durationMillis ?? undefined
    const widthPct =
      dur !== undefined ? Math.max(3, Math.min(100 - offsetPct, (Math.max(1, dur) / scaleDuration) * 100)) : 6
    const kind = spanKindToStudioKind(stepSpan.kind)
    const tone = outcomeTone(stepSpan.status)
    spans.push({
      id: stepSpan.spanId,
      depth: stepSpan.kind === 'BRANCH' ? 2 : 1,
      kind,
      title: stepSpan.name,
      subtitle: stepSpan.kind,
      status: stepSpan.status,
      tone,
      offsetPct,
      widthPct,
      durationMillis: dur,
      nodeData: {
        id: stepSpan.spanId,
        kind,
        title: stepSpan.name,
        subtitle: stepSpan.kind,
        status: stepSpan.status,
        tone,
        durationMillis: dur,
      },
    })
  }

  let runningOffsetMs = 0
  for (const inv of timeline.invocations) {
    const invDuration = inv.attempts.reduce((sum, a) => sum + Math.max(0, a.durationMillis), 0)
    const invStart = parseIsoMillis(inv.attempts[0]?.startedAt)
    const invOffsetMs = invStart !== null && maxEnd > minStart ? Math.max(0, invStart - minStart) : runningOffsetMs
    const invOffsetPct = Math.min(98, (invOffsetMs / scaleDuration) * 100)
    const invWidthPct = Math.max(4, Math.min(100 - invOffsetPct, (Math.max(1, invDuration) / scaleDuration) * 100))

    spans.push({
      id: `inv-${inv.invocationId}`,
      depth: 1,
      kind: 'llm',
      title: `Invocation ${inv.invocationId}`,
      subtitle: `${inv.attempts.length} attempt(s)`,
      status: inv.finalOutcome,
      tone: outcomeTone(inv.finalOutcome),
      offsetPct: invOffsetPct,
      widthPct: invWidthPct,
      durationMillis: invDuration,
      nodeData: {
        id: `attempt-${inv.invocationId}-${inv.attempts[0]?.attempt ?? 1}`,
        kind: 'llm',
        title: `Invocation ${inv.invocationId}`,
        subtitle: `${inv.attempts.length} attempt(s)`,
        status: inv.finalOutcome,
        tone: outcomeTone(inv.finalOutcome),
        durationMillis: invDuration,
        invocation: inv,
        attempt: inv.attempts[0],
      },
    })

    for (const attempt of inv.attempts) {
      const aStart = parseIsoMillis(attempt.startedAt)
      const aOffsetMs = aStart !== null && maxEnd > minStart ? Math.max(0, aStart - minStart) : runningOffsetMs
      const aOffsetPct = Math.min(98, (aOffsetMs / scaleDuration) * 100)
      const aWidthPct = Math.max(
        3,
        Math.min(100 - aOffsetPct, (Math.max(1, attempt.durationMillis) / scaleDuration) * 100),
      )
      runningOffsetMs += Math.max(1, attempt.durationMillis)

      spans.push({
        id: `attempt-${inv.invocationId}-${attempt.attempt}`,
        depth: 2,
        kind: 'llm',
        title: `Attempt #${attempt.attempt} · ${attempt.providerId} / ${attempt.requestedModel}`,
        subtitle: attempt.attempt > 1 ? 'RETRY' : attempt.provenance,
        status: attempt.outcome,
        tone: attemptTone(attempt.outcome),
        offsetPct: aOffsetPct,
        widthPct: aWidthPct,
        durationMillis: attempt.durationMillis,
        tokensLabel: formatCompactTokens(attempt),
        nodeData: {
          id: `attempt-${inv.invocationId}-${attempt.attempt}`,
          kind: 'llm',
          title: `${attempt.providerId} · ${attempt.requestedModel}`,
          subtitle: `Invocation ${inv.invocationId} · Attempt #${attempt.attempt}`,
          status: attempt.outcome,
          tone: attemptTone(attempt.outcome),
          durationMillis: attempt.durationMillis,
          tokensLabel: formatCompactTokens(attempt),
          badge: attempt.attempt > 1 ? 'RETRY' : attempt.provenance,
          invocation: inv,
          attempt,
        },
      })
    }
  }

  return spans
}
