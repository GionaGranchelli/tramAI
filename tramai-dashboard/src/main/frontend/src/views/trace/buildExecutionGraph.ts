import dagre from '@dagrejs/dagre'
import type {
  GovernanceSection,
  InvocationTimeline,
  ModelAttemptObservation,
  SemanticTimeline,
} from '../../api'

export type StudioNodeKind = 'run' | 'governance' | 'llm' | 'outcome'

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
  readonly durationMillis: number
  readonly tokensLabel?: string
  readonly nodeData: StudioNodeData
}

function outcomeTone(outcome: string): StudioNodeData['tone'] {
  const upper = outcome.toUpperCase()
  if (upper.includes('SUCCEED') || upper === 'ALLOW' || upper === 'COMPLETED') return 'allow'
  if (upper.includes('APPROVAL') || upper.includes('SUSPEND') || upper.includes('RETRY')) return 'warn'
  if (upper.includes('FAIL') || upper.includes('DENY') || upper.includes('CANCEL') || upper.includes('ERROR')) return 'deny'
  return 'llm'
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

export function buildExecutionGraph(timeline: SemanticTimeline): {
  readonly nodes: StudioGraphNode[]
  readonly edges: StudioGraphEdge[]
} {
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

  let prevId = runStartId

  if (timeline.governance.type === 'Snapshot') {
    const govId = 'gov-gate'
    const kinds = timeline.governance.decisionKinds
    const hasDeny = kinds.some(k => k.toUpperCase().includes('DENY'))
    const hasApproval = kinds.some(k => k.toUpperCase().includes('APPROVAL'))
    const tone: StudioNodeData['tone'] = hasDeny ? 'deny' : hasApproval ? 'warn' : 'allow'
    rawNodes.push({
      id: govId,
      data: {
        id: govId,
        kind: 'governance',
        title: 'Governance Policy Gate',
        subtitle: kinds.length > 0 ? kinds.join(', ') : 'Evaluated',
        status: timeline.governance.view.currency.registration,
        tone,
        badge: `${timeline.governance.view.decisions.length} decision(s)`,
        governance: timeline.governance,
      },
    })
    rawEdges.push({
      id: `edge-${prevId}-${govId}`,
      source: prevId,
      target: govId,
    })
    prevId = govId
  }

  for (const inv of timeline.invocations) {
    let invPrevId = prevId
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
          tone: outcomeTone(attempt.outcome) === 'deny' ? 'deny' : 'llm',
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
        label: isRetry ? `retry #${attempt.attempt}` : undefined,
        animated: isRetry,
        style: isRetry ? { stroke: '#f59e0b', strokeDasharray: '5 4' } : undefined,
      })
      invPrevId = attemptId
    }
    prevId = invPrevId
  }

  const lastInvocation = timeline.invocations[timeline.invocations.length - 1]
  const finalStatus = lastInvocation ? lastInvocation.finalOutcome : timeline.history
  const endId = 'run-outcome'
  rawNodes.push({
    id: endId,
    data: {
      id: endId,
      kind: 'outcome',
      title: 'Run Outcome',
      subtitle: `${timeline.invocations.length} invocation(s)`,
      status: finalStatus,
      tone: outcomeTone(finalStatus),
    },
  })
  rawEdges.push({
    id: `edge-${prevId}-${endId}`,
    source: prevId,
    target: endId,
  })

  const g = new dagre.graphlib.Graph()
  g.setDefaultEdgeLabel(() => ({}))
  g.setGraph({ rankdir: 'LR', nodesep: 42, ranksep: 68, marginx: 24, marginy: 24 })

  const nodeWidth = 248
  const nodeHeight = 88

  for (const n of rawNodes) {
    g.setNode(n.id, { width: nodeWidth, height: nodeHeight })
  }
  for (const e of rawEdges) {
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

export function buildWaterfallSpans(timeline: SemanticTimeline): WaterfallSpan[] {
  const attempts = timeline.invocations.flatMap(inv => inv.attempts)
  const startTimes = attempts.map(a => parseIsoMillis(a.startedAt)).filter((v): v is number => v !== null)
  const endTimes = attempts.map(a => parseIsoMillis(a.completedAt)).filter((v): v is number => v !== null)

  const firstAttemptMs = parseIsoMillis(timeline.firstAttemptAt)
  const minStart = startTimes.length > 0 ? Math.min(...startTimes, firstAttemptMs ?? Infinity) : 0
  const maxEnd = endTimes.length > 0 ? Math.max(...endTimes) : minStart
  const totalDuration = Math.max(
    1,
    maxEnd > minStart ? maxEnd - minStart : attempts.reduce((acc, a) => acc + Math.max(1, a.durationMillis), 0),
  )

  const spans: WaterfallSpan[] = []

  spans.push({
    id: 'run-start',
    depth: 0,
    kind: 'run',
    title: `WorkflowRun ${timeline.workflowRunId}`,
    subtitle: timeline.correlation,
    status: timeline.history,
    tone: 'accent',
    offsetPct: 0,
    widthPct: 100,
    durationMillis: totalDuration,
    nodeData: {
      id: 'run-start',
      kind: 'run',
      title: 'Workflow Run',
      subtitle: timeline.workflowRunId,
      status: timeline.history,
      tone: 'accent',
      badge: timeline.correlation,
    },
  })

  if (timeline.governance.type === 'Snapshot') {
    const kinds = timeline.governance.decisionKinds
    const hasDeny = kinds.some(k => k.toUpperCase().includes('DENY'))
    const hasApproval = kinds.some(k => k.toUpperCase().includes('APPROVAL'))
    const tone: StudioNodeData['tone'] = hasDeny ? 'deny' : hasApproval ? 'warn' : 'allow'
    spans.push({
      id: 'gov-gate',
      depth: 1,
      kind: 'governance',
      title: 'Governance Policy Gate',
      subtitle: kinds.length > 0 ? kinds.join(', ') : 'Evaluated',
      status: timeline.governance.view.currency.registration,
      tone,
      offsetPct: 0,
      widthPct: 8,
      durationMillis: 0,
      nodeData: {
        id: 'gov-gate',
        kind: 'governance',
        title: 'Governance Policy Gate',
        subtitle: kinds.length > 0 ? kinds.join(', ') : 'Evaluated',
        status: timeline.governance.view.currency.registration,
        tone,
        badge: `${timeline.governance.view.decisions.length} decision(s)`,
        governance: timeline.governance,
      },
    })
  }

  let runningOffsetMs = 0
  for (const inv of timeline.invocations) {
    const invDuration = inv.attempts.reduce((sum, a) => sum + Math.max(0, a.durationMillis), 0)
    const invStart = parseIsoMillis(inv.attempts[0]?.startedAt)
    const invOffsetMs = invStart !== null && maxEnd > minStart ? Math.max(0, invStart - minStart) : runningOffsetMs
    const invOffsetPct = Math.min(98, (invOffsetMs / totalDuration) * 100)
    const invWidthPct = Math.max(4, Math.min(100 - invOffsetPct, (Math.max(1, invDuration) / totalDuration) * 100))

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
      const aOffsetPct = Math.min(98, (aOffsetMs / totalDuration) * 100)
      const aWidthPct = Math.max(
        3,
        Math.min(100 - aOffsetPct, (Math.max(1, attempt.durationMillis) / totalDuration) * 100),
      )
      runningOffsetMs += Math.max(1, attempt.durationMillis)

      spans.push({
        id: `attempt-${inv.invocationId}-${attempt.attempt}`,
        depth: 2,
        kind: 'llm',
        title: `Attempt #${attempt.attempt} · ${attempt.providerId} / ${attempt.requestedModel}`,
        subtitle: attempt.attempt > 1 ? 'RETRY' : attempt.provenance,
        status: attempt.outcome,
        tone: outcomeTone(attempt.outcome) === 'deny' ? 'deny' : 'llm',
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
          tone: outcomeTone(attempt.outcome) === 'deny' ? 'deny' : 'llm',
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
