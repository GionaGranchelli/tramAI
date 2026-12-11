// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import type { SemanticTimeline } from '../../api'
import { buildExecutionGraph, buildWaterfallSpans } from './buildExecutionGraph'

function sampleTimeline(): SemanticTimeline {
  return {
    workflowRunId: 'run-studio-1',
    history: 'RECORDED',
    correlation: 'SAME_WORKFLOW_RUN',
    firstAttemptAt: '2026-12-10T00:00:00.000Z',
    usage: {
      attemptsCounted: 2,
      duplicatesIgnored: 0,
      attemptsWithoutUsage: 0,
      inputTokens: 400,
      outputTokens: 150,
      thinkingTokens: 40,
    },
    governance: {
      type: 'Snapshot',
      decisionKinds: ['REQUIRE_APPROVAL'],
      view: {
        identity: { workloadId: 'claims', environmentId: 'prod', deploymentId: 'east', workflowRunId: 'run-studio-1' },
        formatVersion: '1',
        materializedAt: '2026-12-10T00:00:05.000Z',
        provenance: {
          registrationVersion: 2,
          auditHeadPosition: 12,
          auditHeadHash: 'sha256:head',
          classificationRevision: 'rev-1',
          readConsistency: 'INDEPENDENT_SOURCES',
        },
        currency: { registration: 'CURRENT', audit: 'CURRENT', note: 'Fresh' },
        registration: {
          authority: 'AUTHORITATIVE_PERSISTED',
          freshness: 'CURRENT_AT_VERSION',
          established: 'Registered',
          mustNotInfer: [],
          valuePresent: true,
          observedVersion: 2,
          sourceVersion: 2,
          watermark: null,
        },
        declaredRunIdentity: {
          authority: 'PRODUCER_DECLARED',
          freshness: 'HISTORICAL',
          established: 'Declared',
          mustNotInfer: [],
          valuePresent: true,
          observedVersion: null,
          sourceVersion: null,
          watermark: null,
        },
        telemetry: {
          authority: 'TELEMETRY',
          freshness: 'EVENTUAL_KNOWN_LAG',
          established: 'Observed',
          mustNotInfer: [],
          valuePresent: true,
          observedVersion: null,
          sourceVersion: null,
          watermark: null,
        },
        decisions: [
          {
            kind: 'POLICY_DECISION',
            fact: {
              authority: 'AUTHORITATIVE_PERSISTED',
              freshness: 'CURRENT_AT_VERSION',
              established: 'Policy evaluated',
              mustNotInfer: [],
              valuePresent: true,
              observedVersion: 1,
              sourceVersion: 1,
              watermark: null,
            },
            rawCoverage: {
              verifiedRange: null,
              observedHeadHash: null,
            },
            recordCoverage: {
              completeness: 'COMPLETE',
              accountedPositions: 1,
              unrecordedDecisionPositions: [],
              unclassifiedPositions: [],
              classificationRevision: 'rev-1',
            },
            decision: 'REQUIRE_APPROVAL',
            reasonCode: 'HIGH_AMOUNT',
            boundaryId: null,
            boundaryStrength: null,
            duplicatesIgnored: 0,
            staleIgnored: 0,
            reasonExposure: 'EXPOSED',
          },
        ],
      },
    },
    invocations: [
      {
        invocationId: 'inv-1',
        correlationId: 'corr-1',
        finalOutcome: 'SUCCEEDED',
        attempts: [
          {
            invocationId: 'inv-1',
            attempt: 1,
            workflowRunId: 'run-studio-1',
            correlationId: 'corr-1',
            routeIndex: 0,
            providerId: 'openai',
            requestedModel: 'gpt-4o',
            reportedModel: 'gpt-4o-2024-08-06',
            startedAt: '2026-12-10T00:00:00.100Z',
            completedAt: '2026-12-10T00:00:00.600Z',
            durationMillis: 500,
            outcome: 'FAILED',
            failureCategory: 'RATE_LIMIT',
            finishReason: null,
            finishReasonReported: false,
            inputTokens: 150,
            outputTokens: 0,
            thinkingTokens: null,
            provenance: 'OBSERVED_IN_PROCESS',
          },
          {
            invocationId: 'inv-1',
            attempt: 2,
            workflowRunId: 'run-studio-1',
            correlationId: 'corr-1',
            routeIndex: 1,
            providerId: 'anthropic',
            requestedModel: 'claude-3-7-sonnet',
            reportedModel: 'claude-3-7-sonnet',
            startedAt: '2026-12-10T00:00:00.700Z',
            completedAt: '2026-12-10T00:00:01.200Z',
            durationMillis: 500,
            outcome: 'SUCCEEDED',
            failureCategory: null,
            finishReason: 'stop',
            finishReasonReported: true,
            inputTokens: 250,
            outputTokens: 150,
            thinkingTokens: 40,
            provenance: 'OBSERVED_IN_PROCESS',
          },
        ],
      },
    ],
  }
}

describe('buildExecutionGraph & buildWaterfallSpans', () => {
  it('builds a dagre-laid-out DAG with governance gate and retry edge labeled retry #1', () => {
    const { nodes, edges } = buildExecutionGraph(sampleTimeline())

    expect(nodes.map(n => n.id)).toEqual([
      'run-start',
      'gov-gate',
      'attempt-inv-1-1',
      'attempt-inv-1-2',
    ])

    const govNode = nodes.find(n => n.id === 'gov-gate')!
    expect(govNode.data.tone).toBe('warn')

    const retryNode = nodes.find(n => n.id === 'attempt-inv-1-2')!
    expect(retryNode.data.badge).toBe('RETRY')
    expect(retryNode.data.tokensLabel).toBe('250 in · 150 out · 40 think')

    const retryEdge = edges.find(e => e.target === 'attempt-inv-1-2')!
    expect(retryEdge.animated).toBe(true)
    expect(retryEdge.label).toBe('retry #1')

    for (const node of nodes) {
      expect(Number.isFinite(node.position.x)).toBe(true)
      expect(Number.isFinite(node.position.y)).toBe(true)
    }
  })

  it('computes hierarchical waterfall spans without fabricating workflow duration from model attempts', () => {
    const spans = buildWaterfallSpans(sampleTimeline())
    expect(spans.map(s => s.id)).toEqual([
      'run-start',
      'gov-gate',
      'inv-inv-1',
      'attempt-inv-1-1',
      'attempt-inv-1-2',
    ])
    expect(spans[0]!.depth).toBe(0)
    expect(spans[0]!.durationMillis).toBeUndefined()
    expect(spans[3]!.depth).toBe(2)
    expect(spans[3]!.offsetPct).toBeGreaterThan(0)
    expect(spans[4]!.offsetPct).toBeGreaterThan(spans[3]!.offsetPct)
  })

  it('uses backend TraceSpanResponse for workflow duration, steps, branches, and actual DENY policy verdict', () => {
    const timeline = sampleTimeline()
    const deniedTimeline: SemanticTimeline = {
      ...timeline,
      governance: {
        type: 'Snapshot',
        decisionKinds: ['POLICY_DECISION'],
        view: {
          ...(timeline.governance as Extract<SemanticTimeline['governance'], { type: 'Snapshot' }>).view,
          decisions: [
            {
              kind: 'POLICY_DECISION',
              fact: {
                authority: 'AUTHORITATIVE_PERSISTED',
                freshness: 'CURRENT_AT_VERSION',
                established: 'Policy evaluated',
                mustNotInfer: [],
                valuePresent: true,
                observedVersion: 1,
                sourceVersion: 1,
                watermark: null,
              },
              rawCoverage: {
                verifiedRange: null,
                observedHeadHash: null,
              },
              recordCoverage: {
                completeness: 'COMPLETE',
                accountedPositions: 1,
                unrecordedDecisionPositions: [],
                unclassifiedPositions: [],
                classificationRevision: 'rev-1',
              },
              decision: 'DENY',
              reasonCode: 'MISSING_RECEIPT',
              boundaryId: null,
              boundaryStrength: null,
              duplicatesIgnored: 0,
              staleIgnored: 0,
              reasonExposure: 'EXPOSED',
            },
          ],
        },
      },
    }
    const { nodes } = buildExecutionGraph(deniedTimeline, {
      status: 'FOUND',
      workflowRunId: 'run-1',
      spans: [
        {
          spanId: 'run:run-1',
          parentSpanId: null,
          kind: 'WORKFLOW_RUN',
          name: 'WorkflowRun run-1',
          status: 'COMPLETED',
          startedAt: '2026-12-09T18:00:00Z',
          completedAt: '2026-12-09T18:00:05Z',
          durationMillis: 5000,
          metadata: {},
        },
        {
          spanId: 'gov:run-1',
          parentSpanId: 'run:run-1',
          kind: 'GOVERNANCE_GATE',
          name: 'Governance Policy Gate',
          status: 'DENY',
          startedAt: null,
          completedAt: null,
          durationMillis: null,
          metadata: {},
        },
        {
          spanId: 'step:check-receipt',
          parentSpanId: 'run:run-1',
          kind: 'WORKFLOW_STEP',
          name: 'check-receipt',
          status: 'COMPLETED',
          startedAt: '2026-12-09T18:00:00Z',
          completedAt: '2026-12-09T18:00:01Z',
          durationMillis: 1000,
          metadata: {},
        },
        {
          spanId: 'branch:route-outcome:DENIED',
          parentSpanId: 'step:check-receipt',
          kind: 'BRANCH',
          name: 'Branch -> DENIED',
          status: 'BRANCH_SELECTED',
          startedAt: '2026-12-09T18:00:01Z',
          completedAt: '2026-12-09T18:00:01Z',
          durationMillis: null,
          metadata: { stepName: 'route-outcome', branchTarget: 'DENIED' },
        },
        {
          spanId: 'step:denied-result',
          parentSpanId: 'step:check-receipt',
          kind: 'WORKFLOW_STEP',
          name: 'record-denial',
          status: 'COMPLETED',
          startedAt: '2026-12-09T18:00:01Z',
          completedAt: '2026-12-09T18:00:02Z',
          durationMillis: 1000,
          metadata: { stepExecutionId: 'denied-result', predecessorExecutionIds: 'check-receipt' },
        },
      ],
      edges: [
        { fromSpanId: 'run:run-1', toSpanId: 'gov:run-1', kind: 'GOVERNANCE', label: 'POLICY_DECISION' },
        { fromSpanId: 'run:run-1', toSpanId: 'step:check-receipt', kind: 'CAUSAL', label: null },
        { fromSpanId: 'step:check-receipt', toSpanId: 'branch:route-outcome:DENIED', kind: 'BRANCH', label: 'DENIED' },
        { fromSpanId: 'branch:route-outcome:DENIED', toSpanId: 'step:denied-result', kind: 'BRANCH_PATH', label: 'DENIED' },
      ],
    })

    const runNode = nodes.find(n => n.id === 'run:run-1')!
    expect(runNode.data.durationMillis).toBe(5000)

    const govNode = nodes.find(n => n.id === 'gov:run-1')!
    expect(govNode.data.tone).toBe('deny')
    expect(govNode.data.status).toBe('DENY')

    const stepNode = nodes.find(n => n.id === 'step:check-receipt')!
    expect(stepNode.data.kind).toBe('step')

    const branchNode = nodes.find(n => n.id === 'branch:route-outcome:DENIED')!
    expect(branchNode.data.kind).toBe('branch')
    const deniedResult = nodes.find(n => n.id === 'step:denied-result')!
    expect(branchNode.position.x).toBeGreaterThan(stepNode.position.x)
    expect(deniedResult.position.x).toBeGreaterThan(branchNode.position.x)
  })

  it('keeps repeated step executions distinct and lays out predecessor flow ahead of containment', () => {
    const { nodes, edges } = buildExecutionGraph(sampleTimeline(), {
      status: 'FOUND',
      workflowRunId: 'run-1',
      spans: [
        {
          spanId: 'run:run-1',
          parentSpanId: null,
          kind: 'WORKFLOW_RUN',
          name: 'WorkflowRun run-1',
          status: 'COMPLETED',
          startedAt: null,
          completedAt: null,
          durationMillis: null,
          metadata: {},
        },
        {
          spanId: 'step:exec-1',
          parentSpanId: 'run:run-1',
          kind: 'WORKFLOW_STEP',
          name: 'summarize-expense',
          status: 'COMPLETED',
          startedAt: '2026-12-09T18:00:00Z',
          completedAt: '2026-12-09T18:00:01Z',
          durationMillis: 1000,
          metadata: { stepExecutionId: 'exec-1' },
        },
        {
          spanId: 'step:exec-2',
          parentSpanId: 'run:run-1',
          kind: 'WORKFLOW_STEP',
          name: 'summarize-expense',
          status: 'COMPLETED',
          startedAt: '2026-12-09T18:00:01Z',
          completedAt: '2026-12-09T18:00:02Z',
          durationMillis: 1000,
          metadata: { stepExecutionId: 'exec-2', predecessorExecutionIds: 'exec-1' },
        },
      ],
      edges: [
        { fromSpanId: 'run:run-1', toSpanId: 'step:exec-1', kind: 'CONTAINS', label: null },
        { fromSpanId: 'run:run-1', toSpanId: 'step:exec-2', kind: 'CONTAINS', label: null },
        { fromSpanId: 'step:exec-1', toSpanId: 'step:exec-2', kind: 'PREDECESSOR', label: null },
      ],
    })

    const first = nodes.find(n => n.id === 'step:exec-1')!
    const second = nodes.find(n => n.id === 'step:exec-2')!
    expect(first.data.title).toBe(second.data.title)
    expect(first.data.subtitle).not.toBe(second.data.subtitle)
    expect(second.position.x).toBeGreaterThan(first.position.x)
    expect(edges.find(e => e.kind === 'CONTAINS')?.style?.strokeDasharray).toBe('3 5')
    expect(edges.find(e => e.kind === 'PREDECESSOR')?.style?.stroke).toBe('var(--accent-primary)')
  })
})
