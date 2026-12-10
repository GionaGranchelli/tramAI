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
        decisions: [],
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
  it('builds a dagre-laid-out DAG with governance gate, retry edge, and outcome node', () => {
    const { nodes, edges } = buildExecutionGraph(sampleTimeline())

    expect(nodes.map(n => n.id)).toEqual([
      'run-start',
      'gov-gate',
      'attempt-inv-1-1',
      'attempt-inv-1-2',
      'run-outcome',
    ])

    const govNode = nodes.find(n => n.id === 'gov-gate')!
    expect(govNode.data.tone).toBe('warn')

    const retryNode = nodes.find(n => n.id === 'attempt-inv-1-2')!
    expect(retryNode.data.badge).toBe('RETRY')
    expect(retryNode.data.tokensLabel).toBe('250 in · 150 out · 40 think')

    const retryEdge = edges.find(e => e.target === 'attempt-inv-1-2')!
    expect(retryEdge.animated).toBe(true)
    expect(retryEdge.label).toBe('retry #2')

    for (const node of nodes) {
      expect(Number.isFinite(node.position.x)).toBe(true)
      expect(Number.isFinite(node.position.y)).toBe(true)
    }
  })

  it('computes hierarchical waterfall spans with proportional offsets and widths', () => {
    const spans = buildWaterfallSpans(sampleTimeline())
    expect(spans.map(s => s.id)).toEqual([
      'run-start',
      'gov-gate',
      'inv-inv-1',
      'attempt-inv-1-1',
      'attempt-inv-1-2',
    ])
    expect(spans[0]!.depth).toBe(0)
    expect(spans[0]!.durationMillis).toBe(1200)
    expect(spans[3]!.depth).toBe(2)
    expect(spans[3]!.offsetPct).toBeGreaterThan(0)
    expect(spans[4]!.offsetPct).toBeGreaterThan(spans[3]!.offsetPct)
  })
})
