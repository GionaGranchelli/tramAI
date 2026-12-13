// @vitest-environment jsdom
import { createApp, h, nextTick } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { timelineRoutes } from '../router/timelineRoutes'

const timelineRoutePath =
  '/workloads/claims/environments/prod/deployments/east/runs/run-42/timeline?configurationId=cfg&configurationVersion=1'

function dlEntries(root: ParentNode): Record<string, string> {
  const entries: Record<string, string> = {}
  for (const dt of root.querySelectorAll('dt')) {
    const dd = dt.nextElementSibling
    if (dd?.tagName === 'DD') {
      entries[dt.textContent?.trim() ?? ''] = dd.textContent?.replace(/\s+/g, ' ').trim() ?? ''
    }
  }
  return entries
}

function makeSnapshotView(decisions: readonly Record<string, unknown>[] = []) {
  return {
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
      mustNotInfer: ['Does not prove workload authorization'],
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
    decisions,
  }
}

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
            view: makeSnapshotView([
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
            ]),
          },
        },
      })
    })

    const view = await mountTimeline(timelineRoutePath, fetcher)
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Invocation inv-1'))
      expect(fetcher.mock.calls.some(([url]) => String(url).includes('/payload?'))).toBe(false)
      const text = view.container.textContent ?? ''

      const summarySection = view.container.querySelector('section[aria-labelledby="timeline-summary-title"]')!
      const summaryEntries = dlEntries(summarySection)
      expect(summaryEntries['Input tokens']).toBe('250')
      expect(summaryEntries['Output tokens']).toBe('100')
      expect(summaryEntries['Thinking tokens']).toBe('30')

      const attemptRows = view.container.querySelectorAll('.attempt-row')
      expect(attemptRows).toHaveLength(2)
      expect(attemptRows[0].textContent).toContain('Attempt #1')
      expect(attemptRows[0].textContent).toContain('TIMED_OUT')
      expect(attemptRows[0].textContent).toContain('PROVIDER_TIMEOUT')
      expect(dlEntries(attemptRows[0]).Tokens).toBe('Input: Unavailable · Output: Unavailable · Thinking: Unavailable')

      expect(attemptRows[1].textContent).toContain('Attempt #2')
      expect(attemptRows[1].textContent).toContain('RETRY')
      expect(attemptRows[1].textContent).toContain('OBSERVED_IN_PROCESS')
      expect(attemptRows[1].textContent).toContain('o3-mini-2025-01-31')
      expect(dlEntries(attemptRows[1]).Tokens).toBe('Input: 250 · Output: 100 · Thinking: 30')

      const governanceSection = view.container.querySelector('section[aria-labelledby="governance-title"]')!
      const governanceEntries = dlEntries(governanceSection)
      expect(governanceEntries['Declared run identity']).toBe('PRODUCER_DECLARED (HISTORICAL)')
      expect(governanceEntries['Declared run identity caveats']).toBe('Does not prove workload authorization')
      expect(governanceEntries['Telemetry caveats']).toBe('Does not prove durable retention')
      expect(governanceEntries['Must not infer']).toBe('Authorization does not prove provider response completion')

      expect(text).toContain('TTFT and billed cost are not instrumented in 0.7.0')
      expect(text).toContain('GAPS_PRESENT')
      expect(text).toContain('Withheld (WITHHELD)')
      expect(text).not.toContain('secret-reason')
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

  it('renders Refresh timeline only for an active target, refetches on click, and ignores clicks while loading', async () => {
    let resolveSecond!: (value: Response) => void
    const secondFetch = new Promise<Response>(done => {
      resolveSecond = done
    })
    const emptyRunPayload = () =>
      Response.json({
        status: 'FOUND',
        workflowRunId: 'run-42',
        timeline: {
          workflowRunId: 'run-42',
          history: 'EMPTY',
          correlation: 'SAME_WORKFLOW_RUN',
          firstAttemptAt: null,
          usage: null,
          invocations: [],
          governance: { type: 'NotQueried' },
        },
      })
    let timelineCalls = 0
    const fetcher = vi.fn<typeof fetch>(async input => {
      const urlStr = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (urlStr.includes('/spans')) {
        return Response.json({ status: 'UNAVAILABLE', workflowRunId: 'run-42', spans: [], edges: [] }, { status: 404 })
      }
      timelineCalls++
      return timelineCalls === 1 ? emptyRunPayload() : secondFetch
    })

    const findRefreshButton = (container: HTMLElement) =>
      Array.from(container.querySelectorAll<HTMLButtonElement>('button')).find(
        button => button.textContent?.trim() === 'Refresh timeline',
      )

    const view = await mountTimeline('/timeline', fetcher)
    try {
      expect(findRefreshButton(view.container)).toBeUndefined()

      await view.router.push(timelineRoutePath)
      await vi.waitFor(() => expect(view.container.textContent).toContain('No model invocation attempts were recorded.'))
      const refreshButton = findRefreshButton(view.container)!
      expect(refreshButton).toBeDefined()
      expect(refreshButton.getAttribute('aria-disabled')).toBe('false')

      refreshButton.click()
      await nextTick()
      expect(timelineCalls).toBe(2)
      expect(refreshButton.getAttribute('aria-disabled')).toBe('true')
      expect(view.container.querySelector('[role="status"]')?.textContent).toBe('Loading semantic run timeline…')

      refreshButton.click()
      expect(timelineCalls).toBe(2)

      resolveSecond(emptyRunPayload())
      await vi.waitFor(() => {
        expect(refreshButton.getAttribute('aria-disabled')).toBe('false')
        expect(view.container.textContent).toContain('No model invocation attempts were recorded.')
      })
    } finally {
      view.cleanup()
    }
  })

  it('renders [role="alert"] error banners for whitespace-only submit, partial query params, workflowRunId mismatch, and HTTP 403 / 404', async () => {
    const fetcher = vi.fn<typeof fetch>()
    const bareView = await mountTimeline('/timeline', fetcher)
    try {
      for (const selector of [
        '#timeline-run-id',
        '#timeline-workload-id',
        '#timeline-environment-id',
        '#timeline-deployment-id',
        '#timeline-config-id',
        '#timeline-config-version',
      ]) {
        const input = bareView.container.querySelector<HTMLInputElement>(selector)!
        input.value = '   '
        input.dispatchEvent(new Event('input'))
      }
      bareView.container.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
      await nextTick()
      expect(bareView.container.querySelector('[role="alert"]')?.textContent).toBe(
        'Provide a workflow run ID and complete governed workload scope.',
      )
      expect(fetcher).not.toHaveBeenCalled()
    } finally {
      bareView.cleanup()
    }

    const partialView = await mountTimeline('/timeline?workflowRunId=run-42&workloadId=claims', fetcher)
    try {
      expect(partialView.container.querySelector('[role="alert"]')?.textContent).toBe(
        'Provide a workflow run ID and complete governed workload scope.',
      )
      expect(fetcher).not.toHaveBeenCalled()
    } finally {
      partialView.cleanup()
    }

    const mismatchFetcher = vi.fn<typeof fetch>(async () =>
      Response.json({
        status: 'FOUND',
        workflowRunId: 'run-other',
        timeline: {
          workflowRunId: 'run-other',
          history: 'EMPTY',
          correlation: 'NONE',
          firstAttemptAt: null,
          usage: null,
          invocations: [],
          governance: { type: 'NotQueried' },
        },
      }),
    )
    const mismatchView = await mountTimeline(timelineRoutePath, mismatchFetcher)
    try {
      await vi.waitFor(() => {
        expect(mismatchView.container.querySelector('[role="alert"]')?.textContent).toBe(
          'The server returned a timeline for a different workflow run.',
        )
      })
    } finally {
      mismatchView.cleanup()
    }

    for (const [status, body, expectedAlert] of [
      [
        403,
        { reasonCode: 'missing-capability' },
        'Your account does not have permission to inspect run timelines (missing-capability).',
      ],
      [
        404,
        { reasonCode: 'RUN_NOT_FOUND' },
        'Semantic timeline is not materialized for this workflow run (RUN_NOT_FOUND).',
      ],
    ] as const) {
      const errorFetcher = vi.fn<typeof fetch>(async () => Response.json(body, { status }))
      const errorView = await mountTimeline(timelineRoutePath, errorFetcher)
      try {
        await vi.waitFor(() => {
          expect(errorView.container.querySelector('[role="alert"]')?.textContent).toBe(expectedAlert)
        })
      } finally {
        errorView.cleanup()
      }
    }
  })

  it('renders EMPTY history copy and all GovernanceSnapshotPanel variants', async () => {
    const cases: Array<{
      governance: Record<string, unknown>
      assert: (container: HTMLElement) => void
    }> = [
      {
        governance: { type: 'NotQueried' },
        assert: container => {
          expect(container.querySelector('section[aria-labelledby="governance-title"] [role="status"]')?.textContent).toBe(
            'Governance projection was not queried.',
          )
        },
      },
      {
        governance: { type: 'NotConfigured' },
        assert: container => {
          expect(container.querySelector('section[aria-labelledby="governance-title"] [role="status"]')?.textContent).toBe(
            'Governance query service is not configured.',
          )
        },
      },
      {
        governance: { type: 'UnsupportedFormat', reason: 'v99' },
        assert: container => {
          expect(container.querySelector('section[aria-labelledby="governance-title"] [role="alert"]')?.textContent?.trim()).toBe(
            'Unsupported governance projection format: v99',
          )
        },
      },
      {
        governance: { type: 'InvalidStoredProjection', reason: 'corrupt-checksum' },
        assert: container => {
          expect(container.querySelector('section[aria-labelledby="governance-title"] [role="alert"]')?.textContent?.trim()).toBe(
            'Invalid stored governance projection: corrupt-checksum',
          )
        },
      },
      {
        governance: {
          type: 'Snapshot',
          decisionKinds: [],
          view: makeSnapshotView([]),
        },
        assert: container => {
          expect(container.querySelector('section[aria-labelledby="governance-title"] [role="status"]')?.textContent).toBe(
            'No governance decision facts folded.',
          )
        },
      },
      {
        governance: {
          type: 'Snapshot',
          decisionKinds: ['POLICY_DECISION'],
          view: makeSnapshotView([
            {
              kind: 'POLICY_DECISION',
              fact: {
                authority: 'POLICY_AUTHORIZATION_RECORD',
                freshness: 'HISTORICAL',
                established: 'Zone release allowed',
                mustNotInfer: [],
                valuePresent: true,
                observedVersion: 1,
                sourceVersion: 1,
                watermark: null,
              },
              rawCoverage: { verifiedRange: null, observedHeadHash: null },
              recordCoverage: {
                completeness: 'COMPLETE',
                accountedPositions: 0,
                unrecordedDecisionPositions: [],
                unclassifiedPositions: [],
                classificationRevision: 'rev-1',
              },
              decision: 'ALLOW',
              reasonCode: null,
              boundaryId: 'zone-eu',
              boundaryStrength: 'HARD',
              duplicatesIgnored: 0,
              staleIgnored: 0,
              reasonExposure: 'NOT_RECORDED',
            },
          ]),
        },
        assert: container => {
          const decisionCard = container.querySelector('.decision-card')!
          const entries = dlEntries(decisionCard)
          expect(entries.Reason).toBe('Not recorded (NOT_RECORDED)')
          expect(entries['Verified stream range']).toBe('Unavailable')
        },
      },
    ]

    for (const testCase of cases) {
      const fetcher = vi.fn<typeof fetch>(async () =>
        Response.json({
          status: 'FOUND',
          workflowRunId: 'run-42',
          timeline: {
            workflowRunId: 'run-42',
            history: 'EMPTY',
            correlation: 'SAME_WORKFLOW_RUN',
            firstAttemptAt: null,
            usage: null,
            invocations: [],
            governance: testCase.governance,
          },
        }),
      )
      const view = await mountTimeline(timelineRoutePath, fetcher)
      try {
        await vi.waitFor(() =>
          expect(view.container.textContent).toContain('No model invocation attempts were recorded.'),
        )
        expect(view.container.querySelector('section[aria-labelledby="invocations-title"] [role="status"]')?.textContent).toBe(
          'No model invocation attempts recorded for this run.',
        )
        testCase.assert(view.container)
      } finally {
        view.cleanup()
      }
    }
  })

  it('loads side-effect-free forensic reconstruction, renders limitations and historical config, and resets on route change', async () => {
    const bareView = await mountTimeline('/timeline', vi.fn())
    try {
      const bareButtons = Array.from(bareView.container.querySelectorAll('button')).map(b => b.textContent?.trim())
      expect(bareButtons).not.toContain('Load forensic reconstruction')
    } finally {
      bareView.cleanup()
    }

    const fetcher = vi.fn<typeof fetch>(async (url, init) => {
      if (String(url).includes('/timeline?')) {
        return Response.json({
          status: 'FOUND',
          workflowRunId: 'run-42',
          timeline: {
            workflowRunId: 'run-42',
            history: 'EMPTY',
            correlation: 'NONE',
            firstAttemptAt: null,
            usage: null,
            invocations: [],
            governance: { type: 'NotMaterialized' },
          },
        })
      }
      if (url === '/tramai/sovereign/governance/runs/run-42/reconstruction?workloadId=claims&environmentId=prod&deploymentId=east&configurationId=cfg&configurationVersion=1') {
        expect(init?.method ?? 'GET').toBe('GET')
        return Response.json({
          status: 'RECONSTRUCTED',
          workflowRunId: 'run-42',
          reconstruction: {
            request: {
              timeline: {
                workflowRunId: 'run-42',
                governanceScope: { workloadId: 'claims', environmentId: 'prod', deploymentId: 'east', workflowRunId: 'run-42' },
              },
              historicalConfiguration: {},
            },
            timeline: {
              workflowRunId: 'run-42',
              history: 'UNINSTRUMENTED',
              invocations: [],
              usage: null,
              governance: { type: 'NotMaterialized' },
              correlation: 'NONE',
              firstAttemptAt: null,
            },
            governance: { type: 'NotMaterialized' },
            attempts: 'UNINSTRUMENTED',
            historicalConfiguration: {
              configuration: { id: 'cfg', version: '1' },
              policyVersion: 'pol-9',
              workflowDigest: 'sha256:digest',
            },
            status: 'PARTIAL',
            limitations: ['ATTEMPTS_UNINSTRUMENTED', 'GOVERNANCE_NOT_OBSERVED'],
          },
        })
      }
      throw new Error(`Unexpected URL: ${String(url)}`)
    })

    const view = await mountTimeline(
      '/workloads/claims/environments/prod/deployments/east/runs/run-42/timeline?configurationId=cfg&configurationVersion=1',
      fetcher,
    )
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Execution Summary'))
      const loadRecBtn = Array.from(view.container.querySelectorAll('button')).find(
        b => b.textContent?.trim() === 'Load forensic reconstruction',
      )!
      loadRecBtn.click()

      await vi.waitFor(() =>
        expect(view.container.querySelector('section[aria-labelledby="reconstruction-title"]')).not.toBeNull(),
      )
      const panel = view.container.querySelector('section[aria-labelledby="reconstruction-title"]')!
      expect(panel.textContent).toContain('Side-effect-free historical reconstruction')
      const entries = dlEntries(panel)
      expect(entries['Reconstruction status']).toBe('PARTIAL')
      expect(entries['Attempt history']).toBe('UNINSTRUMENTED')
      expect(entries['Correlation evidence']).toBe('NONE')
      expect(entries['Governance evidence']).toBe('NotMaterialized')
      expect(entries['Historical configuration']).toContain('Config: cfg@1 · Policy: pol-9 · Workflow digest: sha256:digest')
      const limitations = Array.from(panel.querySelectorAll('.limitation-list li')).map(li => li.textContent)
      expect(limitations).toEqual(['ATTEMPTS_UNINSTRUMENTED', 'GOVERNANCE_NOT_OBSERVED'])

      await view.router.push('/timeline')
      await vi.waitFor(() =>
        expect(view.container.querySelector('section[aria-labelledby="reconstruction-title"]')).toBeNull(),
      )
    } finally {
      view.cleanup()
    }
  })

  it('renders [role="alert"] when forensic reconstruction fails and aborts on route change', async () => {
    const fetcher = vi.fn<typeof fetch>(async url => {
      if (String(url).includes('/timeline?')) {
        return Response.json({
          status: 'FOUND',
          workflowRunId: 'run-42',
          timeline: {
            workflowRunId: 'run-42',
            history: 'EMPTY',
            correlation: 'NONE',
            firstAttemptAt: null,
            usage: null,
            invocations: [],
            governance: { type: 'NotQueried' },
          },
        })
      }
      return Response.json(
        { status: 'NOT_AVAILABLE', workflowRunId: 'run-42', reasonCode: 'NOT_AVAILABLE' },
        { status: 404 },
      )
    })

    const view = await mountTimeline(
      '/workloads/claims/environments/prod/deployments/east/runs/run-42/timeline?configurationId=cfg&configurationVersion=1',
      fetcher,
    )
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Execution Summary'))
      const loadRecBtn = Array.from(view.container.querySelectorAll('button')).find(
        b => b.textContent?.trim() === 'Load forensic reconstruction',
      )!
      loadRecBtn.click()

      await vi.waitFor(() =>
        expect(view.container.querySelector('[role="alert"]')?.textContent).toContain(
          'Forensic reconstruction is not available for this run.',
        ),
      )

      await view.router.push('/timeline')
      await vi.waitFor(() => expect(view.container.querySelector('[role="alert"]')).toBeNull())
    } finally {
      view.cleanup()
    }
  })

  it('guards Load forensic reconstruction while loading and renders NotRecorded, SUPPORTED/UNSUPPORTED, and null Recorded fields', async () => {
    let resolveRec!: (value: Response) => void
    let recCalls = 0
    const fetcher = vi.fn<typeof fetch>(async url => {
      if (String(url).includes('/timeline?')) {
        return Response.json({
          status: 'FOUND',
          workflowRunId: 'run-42',
          timeline: {
            workflowRunId: 'run-42',
            history: 'EMPTY',
            correlation: 'SAME_WORKFLOW_RUN',
            firstAttemptAt: null,
            usage: null,
            invocations: [],
            governance: { type: 'NotMaterialized' },
          },
        })
      }
      const urlStr = typeof url === 'string' ? url : url instanceof URL ? url.toString() : url.url
      if (urlStr.includes('/spans')) {
        return Response.json({ status: 'UNAVAILABLE', workflowRunId: 'run-42', spans: [], edges: [] }, { status: 404 })
      }
      recCalls++
      if (recCalls === 1) {
        return new Promise<Response>(r => {
          resolveRec = r
        })
      }
      return Response.json({
        status: 'RECONSTRUCTED',
        workflowRunId: 'run-42',
        reconstruction: {
          request: {
            timeline: { workflowRunId: 'run-42', governanceScope: null },
            historicalConfiguration: {},
          },
          timeline: {
            workflowRunId: 'run-42',
            history: 'RECORDED',
            invocations: [],
            usage: null,
            governance: { type: 'NotQueried' },
            correlation: 'SAME_WORKFLOW_RUN',
            firstAttemptAt: null,
          },
          governance: { type: 'NotQueried' },
          attempts: 'RECORDED',
          historicalConfiguration: { configuration: null, policyVersion: null, workflowDigest: null },
          status: 'UNSUPPORTED',
          limitations: [],
        },
      })
    })

    const view = await mountTimeline(
      '/workloads/claims/environments/prod/deployments/east/runs/run-42/timeline?configurationId=cfg&configurationVersion=1',
      fetcher,
    )
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Execution Summary'))
      const findBtn = () =>
        Array.from(view.container.querySelectorAll('button')).find(
          b => b.textContent?.trim() === 'Load forensic reconstruction',
        )!
      expect(findBtn().getAttribute('aria-disabled')).toBe('false')

      findBtn().click()
      await vi.waitFor(() => {
        expect(findBtn().getAttribute('aria-disabled')).toBe('true')
        expect(view.container.textContent).toContain('Loading forensic reconstruction…')
      })
      findBtn().click()
      expect(recCalls).toBe(1)

      resolveRec(
        Response.json({
          status: 'RECONSTRUCTED',
          workflowRunId: 'run-42',
          reconstruction: {
            request: { timeline: { workflowRunId: 'run-42', governanceScope: null }, historicalConfiguration: {} },
            timeline: {
              workflowRunId: 'run-42',
              history: 'RECORDED',
              invocations: [],
              usage: null,
              governance: { type: 'NotMaterialized' },
              correlation: 'SAME_WORKFLOW_RUN',
              firstAttemptAt: null,
            },
            governance: { type: 'NotMaterialized' },
            attempts: 'RECORDED',
            historicalConfiguration: {},
            status: 'SUPPORTED',
            limitations: [],
          },
        }),
      )

      await vi.waitFor(() => expect(findBtn().getAttribute('aria-disabled')).toBe('false'))
      let panel = view.container.querySelector('section[aria-labelledby="reconstruction-title"]')!
      let entries = dlEntries(panel)
      expect(entries['Reconstruction status']).toBe('SUPPORTED')
      expect(entries['Historical configuration']).toBe('Not recorded')
      expect(entries.Limitations).toBe('None')

      findBtn().click()
      await vi.waitFor(() => {
        panel = view.container.querySelector('section[aria-labelledby="reconstruction-title"]')!
        expect(dlEntries(panel)['Reconstruction status']).toBe('UNSUPPORTED')
      })
      entries = dlEntries(panel)
      expect(entries['Historical configuration']).toBe('Config: Unavailable · Policy: Unavailable · Workflow digest: Unavailable')
      expect(entries.Limitations).toBe('None')
    } finally {
      view.cleanup()
    }
  })
})
