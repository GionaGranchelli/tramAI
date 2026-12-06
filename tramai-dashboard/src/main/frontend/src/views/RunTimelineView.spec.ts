// @vitest-environment jsdom
import { createApp, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { timelineRoutes } from '../router/timelineRoutes'

async function mountTimeline(initialPath: string, fetcher: typeof fetch) {
  vi.stubGlobal('fetch', fetcher)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: timelineRoutes,
  })
  const container = document.createElement('div')
  document.body.append(container)
  await router.push(initialPath)
  const app = createApp({ render: () => h(RouterView) }).use(router)
  app.mount(container)
  return {
    app,
    container,
    router,
    cleanup() {
      app.unmount()
      container.remove()
    },
  }
}

describe('RunTimelineView', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('renders retry attempts, separate thinking tokens, nullable tokens as Unavailable, and governance completeness without fabrication', async () => {
    const fetcher = vi.fn<typeof fetch>(async url => {
      expect(url).toBe(
        '/tramai/sovereign/governance/runs/run-42/timeline?workloadId=claims&environmentId=prod&deploymentId=east&configurationId=cfg&configurationVersion=1',
      )
      return Response.json({
        status: 'FOUND',
        workflowRunId: 'run-42',
        timeline: {
          workflowRunId: 'run-42',
          history: 'RECORDED',
          correlation: 'SAME_WORKFLOW_RUN',
          firstAttemptAt: '2026-12-07T00:00:00Z',
          usage: {
            attemptsCounted: 1,
            duplicatesIgnored: 1,
            attemptsWithoutUsage: 1,
            inputTokens: 250,
            outputTokens: 100,
            thinkingTokens: 30,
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
                  workflowRunId: 'run-42',
                  correlationId: 'corr-1',
                  routeIndex: 0,
                  providerId: 'openai',
                  requestedModel: 'o3-mini',
                  reportedModel: null,
                  startedAt: '2026-12-07T00:00:00Z',
                  completedAt: '2026-12-07T00:00:05Z',
                  durationMillis: 5000,
                  outcome: 'TIMED_OUT',
                  failureCategory: 'PROVIDER_TIMEOUT',
                  finishReason: null,
                  finishReasonReported: false,
                  inputTokens: null,
                  outputTokens: null,
                  thinkingTokens: null,
                  provenance: 'OBSERVED_IN_PROCESS',
                },
                {
                  invocationId: 'inv-1',
                  attempt: 2,
                  workflowRunId: 'run-42',
                  correlationId: 'corr-1',
                  routeIndex: 1,
                  providerId: 'openai',
                  requestedModel: 'o3-mini',
                  reportedModel: 'o3-mini-2025-01-31',
                  startedAt: '2026-12-07T00:00:06Z',
                  completedAt: '2026-12-07T00:00:08Z',
                  durationMillis: 2000,
                  outcome: 'SUCCEEDED',
                  failureCategory: null,
                  finishReason: 'stop',
                  finishReasonReported: true,
                  inputTokens: 250,
                  outputTokens: 100,
                  thinkingTokens: 30,
                  provenance: 'OBSERVED_IN_PROCESS',
                },
              ],
            },
          ],
          governance: {
            type: 'Snapshot',
            decisionKinds: ['POLICY_DECISION'],
            view: {
              identity: { workloadId: 'claims', environmentId: 'prod', deploymentId: 'east', workflowRunId: 'run-42' },
              formatVersion: '1',
              materializedAt: '2026-12-07T00:00:09Z',
              provenance: {
                registrationVersion: 3,
                auditHeadPosition: 10,
                auditHeadHash: 'sha256:abc',
                classificationRevision: 'rev-1',
                readConsistency: 'INDEPENDENT_SOURCES',
              },
              currency: { registration: 'CURRENT', audit: 'CURRENT', note: 'Up to date' },
              registration: {
                authority: 'AUTHORITATIVE_PERSISTED',
                freshness: 'CURRENT_AT_VERSION',
                established: 'Workload registered',
                mustNotInfer: [],
                valuePresent: true,
                observedVersion: 3,
                sourceVersion: 3,
                watermark: null,
              },
              declaredRunIdentity: {
                authority: 'PRODUCER_DECLARED',
                freshness: 'HISTORICAL',
                established: 'Run ID declared',
                mustNotInfer: [],
                valuePresent: true,
                observedVersion: null,
                sourceVersion: null,
                watermark: null,
              },
              telemetry: {
                authority: 'TELEMETRY',
                freshness: 'EVENTUAL_KNOWN_LAG',
                established: 'In-process telemetry observed',
                mustNotInfer: ['Does not prove durable retention'],
                valuePresent: true,
                observedVersion: null,
                sourceVersion: null,
                watermark: null,
              },
              decisions: [
                {
                  kind: 'POLICY_DECISION',
                  fact: {
                    authority: 'POLICY_AUTHORIZATION_RECORD',
                    freshness: 'HISTORICAL',
                    established: 'Zone release allowed',
                    mustNotInfer: ['Authorization does not prove provider response completion'],
                    valuePresent: true,
                    observedVersion: 1,
                    sourceVersion: 1,
                    watermark: 10,
                  },
                  rawCoverage: { verifiedRange: { firstPosition: 1, lastPosition: 10, span: 10 }, observedHeadHash: 'sha256:abc' },
                  recordCoverage: {
                    completeness: 'GAPS_PRESENT',
                    accountedPositions: 9,
                    unrecordedDecisionPositions: [4],
                    unclassifiedPositions: [],
                    classificationRevision: 'rev-1',
                  },
                  decision: 'ALLOW',
                  reasonCode: 'secret-reason',
                  boundaryId: 'zone-eu',
                  boundaryStrength: 'HARD',
                  duplicatesIgnored: 0,
                  staleIgnored: 0,
                  reasonExposure: 'WITHHELD',
                },
              ],
            },
          },
        },
      })
    })

    const view = await mountTimeline(
      '/workloads/claims/environments/prod/deployments/east/runs/run-42/timeline?configurationId=cfg&configurationVersion=1',
      fetcher,
    )
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Invocation inv-1'))
      const text = view.container.textContent ?? ''

      expect(text).toContain('Attempt #1')
      expect(text).toContain('Attempt #2')
      expect(text).toContain('RETRY')
      expect(text).toContain('TIMED_OUT')
      expect(text).toContain('PROVIDER_TIMEOUT')
      expect(text).toContain('OBSERVED_IN_PROCESS')
      expect(text).toContain('o3-mini-2025-01-31')
      expect(text).toContain('Input: Unavailable ·')
      expect(text).toContain('Input tokens250')
      expect(text).toContain('Output tokens100')
      expect(text).toContain('Thinking tokens30')
      expect(text).not.toContain('Output tokens130')
      expect(text).toContain('TTFT and billed cost are not instrumented in 0.7.0')
      expect(text).toContain('GAPS_PRESENT')
      expect(text).toContain('Withheld (WITHHELD)')
      expect(text).not.toContain('secret-reason')
      expect(text).toContain('Authorization does not prove provider response completion')
    } finally {
      view.cleanup()
    }
  })

  it('renders uninstrumented history and unmaterialized governance truthfully without claiming zero violations', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => Response.json({
      status: 'FOUND',
      workflowRunId: 'run-7',
      timeline: {
        workflowRunId: 'run-7',
        history: 'UNINSTRUMENTED',
        correlation: 'NONE',
        firstAttemptAt: null,
        usage: null,
        invocations: [],
        governance: { type: 'NotMaterialized' },
      },
    }))

    const view = await mountTimeline('/timeline', fetcher)
    try {
      expect(view.container.textContent).toContain('Enter a workflow run ID and governed workload scope')
      expect(fetcher).not.toHaveBeenCalled()

      const setField = (selector: string, value: string) => {
        const input = view.container.querySelector<HTMLInputElement>(selector)!
        input.value = value
        input.dispatchEvent(new Event('input'))
      }
      setField('#timeline-run-id', 'run-7')
      setField('#timeline-workload-id', 'claims')
      setField('#timeline-environment-id', 'prod')
      setField('#timeline-deployment-id', 'east')
      setField('#timeline-config-id', 'cfg')
      setField('#timeline-config-version', '1')
      view.container.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))

      await vi.waitFor(() => expect(view.container.textContent).toContain('UNINSTRUMENTED'))
      const text = view.container.textContent ?? ''
      expect(text).toContain('Usage summary: Unavailable')
      expect(text).toContain('Execution attempts are uninstrumented for this run.')
      expect(text).toContain('Governance projection not materialized for this run.')
      expect(text).not.toContain('0 violations')
    } finally {
      view.cleanup()
    }
  })
})
