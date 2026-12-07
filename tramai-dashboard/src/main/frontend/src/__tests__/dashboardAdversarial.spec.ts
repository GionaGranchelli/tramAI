// @vitest-environment jsdom
import fs from 'node:fs'
import path from 'node:path'
import { createApp, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { controlRoutes } from '../router/controlRoutes'
import { timelineRoutes } from '../router/timelineRoutes'
import { workloadRoutes } from '../router/workloadRoutes'

const SRC_ROOT = path.resolve(__dirname, '..')
const CANARIES = [
  'canary-raw-prompt-body',
  'canary-system-instruction',
  'canary-model-completion',
  'canary-tool-arguments',
  'canary-tool-result',
  'canary-chain-of-thought',
  'canary-resume-token',
  'canary-token-digest',
  'canary-replay-envelope',
  'canary-config-fingerprint',
  'canary-withheld-reason',
] as const

const CANARY_EXTRA_FIELDS = {
  prompt: 'canary-raw-prompt-body',
  systemPrompt: 'canary-system-instruction',
  completion: 'canary-model-completion',
  toolArguments: 'canary-tool-arguments',
  toolResult: 'canary-tool-result',
  chainOfThought: 'canary-chain-of-thought',
  resumeToken: 'canary-resume-token',
  approvalTokenDigest: 'canary-token-digest',
  replayEnvelope: 'canary-replay-envelope',
  configurationFingerprint: 'canary-config-fingerprint',
}

function walkSourceFiles(dir: string): string[] {
  const out: string[] = []
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) {
      if (entry.name === '__tests__') continue
      out.push(...walkSourceFiles(full))
    } else if ((entry.name.endsWith('.ts') || entry.name.endsWith('.vue')) && !/\.(spec|test)\.ts$/.test(entry.name)) {
      out.push(full)
    }
  }
  return out
}

async function mountApp(initialPath: string, fetcher: typeof fetch) {
  vi.stubGlobal('fetch', fetcher)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [...workloadRoutes, ...timelineRoutes, ...controlRoutes],
  })
  const container = document.createElement('div')
  document.body.append(container)
  await router.push(initialPath)
  const app = createApp({ render: () => h(RouterView) }).use(router)
  app.mount(container)
  return {
    container,
    router,
    cleanup() {
      app.unmount()
      container.remove()
    },
  }
}

function assertNoCanariesInDom(container: HTMLElement) {
  const domText = `${container.innerHTML}\n${container.textContent ?? ''}`
  for (const canary of CANARIES) {
    expect(domText).not.toContain(canary)
  }
}

function setField(container: HTMLElement, selector: string, value: string) {
  const input = container.querySelector<HTMLInputElement>(selector)
  expect(input, `Expected input ${selector}`).not.toBeNull()
  input!.value = value
  input!.dispatchEvent(new Event('input'))
}

function findButton(container: HTMLElement, label: string): HTMLButtonElement {
  const button = Array.from(container.querySelectorAll('button')).find(b => b.textContent?.trim() === label)
  expect(button, `Expected button "${label}"`).toBeDefined()
  return button!
}

describe('Dashboard 2.0 security, privacy, and adversarial invariants (TASK-0.7.8g)', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    delete (window as unknown as Record<string, unknown>).__TRAMAI__
    window.localStorage.clear()
  })

  it('contains no v-html, persistent browser storage, DELETE method, /resume calls, or direct store references in production source', () => {
    const files = walkSourceFiles(SRC_ROOT)
    expect(files.length).toBeGreaterThan(10)

    const forbiddenPatterns: ReadonlyArray<readonly [RegExp, string]> = [
      [/v-html/, 'raw HTML binding'],
      [/\b(localStorage|sessionStorage|indexedDB)\b/, 'browser storage persistence'],
      [/\/resume\b/, 'internal approval resume endpoint'],
      [/['"`]delete['"`]/i, 'HTTP DELETE method'],
      [/Jdbc|WorkflowCheckpointStore|ApprovalContinuationStore|GovernanceProjectionReader|AuditStore|WorkloadRegistrationStore/, 'direct persistence store reference'],
    ]

    for (const file of files) {
      const content = fs.readFileSync(file, 'utf8')
      for (const [pattern, label] of forbiddenPatterns) {
        expect(content, `${path.relative(SRC_ROOT, file)} must not contain ${label}`).not.toMatch(pattern)
      }
    }
  })

  it('fails closed on 401/403 across read and mutation paths even when window.__TRAMAI__.auth.required is tampered to false', async () => {
    ;(window as unknown as Record<string, unknown>).__TRAMAI__ = {
      apiBaseUrl: '',
      auth: { required: false, provider: 'none' },
    }

    const errorBody = {
      ...CANARY_EXTRA_FIELDS,
      status: 'UNAUTHORIZED',
      reasonCode: 'missing-capability',
      message: 'canary-model-completion',
    }

    const readTargets: ReadonlyArray<{ readonly path: string; readonly expectedAlert: string; readonly status: number }> = [
      { path: '/workloads', status: 401, expectedAlert: 'Sign in through the host application' },
      { path: '/workloads/claims/environments/prod/deployments/east', status: 403, expectedAlert: 'missing-capability' },
      {
        path: '/workloads/claims/environments/prod/deployments/east/runs/run-1/timeline?configurationId=cfg&configurationVersion=1',
        status: 403,
        expectedAlert: 'missing-capability',
      },
      { path: '/approvals', status: 401, expectedAlert: 'Sign in through the host application' },
      { path: '/approvals/apr-1', status: 403, expectedAlert: 'missing-capability' },
    ]

    for (const target of readTargets) {
      const fetcher = vi.fn<typeof fetch>(async () => Response.json(errorBody, { status: target.status }))
      const view = await mountApp(target.path, fetcher)
      try {
        await vi.waitFor(() => {
          const alert = view.container.querySelector('[role="alert"]')?.textContent ?? ''
          expect(alert).toContain(target.expectedAlert)
        })
        assertNoCanariesInDom(view.container)
        expect(window.localStorage.length).toBe(0)
      } finally {
        view.cleanup()
      }
    }

    // Also verify 403 on reconstruction click, approval decision POST, and workflow cancellation POST.
    const mutationFetcher = vi.fn<typeof fetch>(async (url, init) => {
      const u = String(url)
      if (u.includes('/timeline?')) {
        return Response.json({
          status: 'FOUND',
          workflowRunId: 'run-1',
          timeline: { workflowRunId: 'run-1', history: 'EMPTY', invocations: [], usage: null, governance: { type: 'NotQueried' }, correlation: 'NONE', firstAttemptAt: null },
        })
      }
      if (u.includes('/reconstruction?') || (init?.method === 'POST' && (u.endsWith('/approve') || u.endsWith('/cancel')))) {
        return Response.json(errorBody, { status: 403 })
      }
      if (u === '/tramai/sovereign/approvals/apr-1/work-item' || u === '/tramai/sovereign/approvals/apr-1') {
        return Response.json({
          approvalId: 'apr-1',
          workflowRunId: 'run-1',
          toolName: 'export',
          status: 'PENDING',
          requestedBy: 'alice',
          requestedAt: '2026-12-07T00:00:00Z',
          expiresAt: '2026-12-07T01:00:00Z',
          requiredRole: 'AUDITOR',
          riskLevel: 'HIGH',
          subjectType: 'DOC',
          subjectId: 'doc-1',
          recommendationType: 'REVIEW',
          continuationStatus: 'SUSPENDED',
          decidedBy: null,
          decidedAt: null,
          version: 1,
        })
      }
      throw new Error(`Unexpected URL: ${u}`)
    })

    const recView = await mountApp(
      '/workloads/claims/environments/prod/deployments/east/runs/run-1/timeline?configurationId=cfg&configurationVersion=1',
      mutationFetcher,
    )
    try {
      await vi.waitFor(() => expect(recView.container.textContent).toContain('Execution Summary'))
      findButton(recView.container, 'Load forensic reconstruction').click()
      await vi.waitFor(() => expect(recView.container.querySelector('[role="alert"]')?.textContent).toContain('missing-capability'))
      assertNoCanariesInDom(recView.container)
    } finally {
      recView.cleanup()
    }

    const approvalView = await mountApp('/approvals/apr-1', mutationFetcher)
    try {
      await vi.waitFor(() => expect(approvalView.container.textContent).toContain('Approval apr-1'))
      findButton(approvalView.container, 'Approve').click()
      await vi.waitFor(() => expect(approvalView.container.querySelector('[role="alert"]')?.textContent).toContain('missing-capability'))
      assertNoCanariesInDom(approvalView.container)
    } finally {
      approvalView.cleanup()
    }

    const cancelView = await mountApp('/controls/cancellation?workflowName=claims&runId=run-1&expectedRevision=1', mutationFetcher)
    try {
      setField(cancelView.container, '#cancel-reason', 'Halt')
      cancelView.container.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
      await vi.waitFor(() => expect(cancelView.container.querySelector('[role="alert"]')?.textContent).toContain('missing-capability'))
      assertNoCanariesInDom(cancelView.container)
    } finally {
      cancelView.cleanup()
    }
  })

  it('strips secret-shaped canaries across workload, timeline, reconstruction, approval, and cancellation payloads without vacuous checks', async () => {
    const workloadRow = {
      ...CANARY_EXTRA_FIELDS,
      workloadId: 'claims',
      environmentId: 'prod',
      deploymentId: 'east',
      configurationId: 'cfg',
      configurationVersion: '1',
      owner: 'risk',
      purpose: 'Claims triage',
      lifecycle: 'ACTIVE',
      stateVersion: 1,
      consistency: 'AUTHORITATIVE',
    }
    const approvalItem = {
      ...CANARY_EXTRA_FIELDS,
      approvalId: 'apr-1',
      workflowRunId: 'run-1',
      toolName: 'export',
      status: 'PENDING',
      requestedBy: 'alice',
      requestedAt: '2026-12-07T00:00:00Z',
      expiresAt: '2026-12-07T01:00:00Z',
      requiredRole: 'AUDITOR',
      riskLevel: 'HIGH',
      subjectType: 'DOC',
      subjectId: 'doc-1',
      recommendationType: 'REVIEW',
      continuationStatus: 'SUSPENDED',
      version: 1,
    }

    const fetcher = vi.fn<typeof fetch>(async (url, init) => {
      const u = String(url)
      if (u === '/control-plane/workloads') return Response.json([workloadRow])
      if (u === '/control-plane/workloads/claims/environments/prod/deployments/east') return Response.json(workloadRow)
      if (u.includes('/timeline?')) {
        return Response.json({
          ...CANARY_EXTRA_FIELDS,
          status: 'FOUND',
          workflowRunId: 'run-1',
          timeline: {
            ...CANARY_EXTRA_FIELDS,
            workflowRunId: 'run-1',
            history: 'RECORDED',
            correlation: 'SAME_WORKFLOW_RUN',
            firstAttemptAt: '2026-12-07T00:00:00Z',
            usage: { attemptsCounted: 1, duplicatesIgnored: 0, attemptsWithoutUsage: 0, inputTokens: 10, outputTokens: 5, thinkingTokens: null },
            invocations: [
              {
                ...CANARY_EXTRA_FIELDS,
                invocationId: 'inv-1',
                correlationId: null,
                finalOutcome: 'SUCCEEDED',
                attempts: [
                  {
                    ...CANARY_EXTRA_FIELDS,
                    invocationId: 'inv-1',
                    attempt: 1,
                    workflowRunId: 'run-1',
                    correlationId: null,
                    routeIndex: 0,
                    providerId: 'openai',
                    requestedModel: 'gpt-4o',
                    reportedModel: 'gpt-4o',
                    startedAt: '2026-12-07T00:00:00Z',
                    completedAt: '2026-12-07T00:00:01Z',
                    durationMillis: 1000,
                    outcome: 'SUCCEEDED',
                    failureCategory: null,
                    finishReason: 'stop',
                    finishReasonReported: true,
                    inputTokens: 10,
                    outputTokens: 5,
                    thinkingTokens: null,
                    provenance: 'OBSERVED_IN_PROCESS',
                  },
                ],
              },
            ],
            governance: {
              type: 'Snapshot',
              decisionKinds: ['POLICY_DECISION'],
              view: {
                identity: { workloadId: 'claims', environmentId: 'prod', deploymentId: 'east', workflowRunId: 'run-1' },
                formatVersion: '1',
                materializedAt: '2026-12-07T00:00:02Z',
                provenance: { registrationVersion: 1, auditHeadPosition: 1, auditHeadHash: 'h1', classificationRevision: 'r1', readConsistency: 'INDEPENDENT_SOURCES' },
                currency: { registration: 'CURRENT', audit: 'CURRENT', note: '' },
                registration: { authority: 'AUTHORITATIVE_PERSISTED', freshness: 'CURRENT_AT_VERSION', established: 'ok', mustNotInfer: [], valuePresent: true, observedVersion: 1, sourceVersion: 1, watermark: null },
                declaredRunIdentity: { authority: 'PRODUCER_DECLARED', freshness: 'HISTORICAL', established: 'ok', mustNotInfer: [], valuePresent: true, observedVersion: null, sourceVersion: null, watermark: null },
                telemetry: { authority: 'TELEMETRY', freshness: 'HISTORICAL', established: 'ok', mustNotInfer: [], valuePresent: true, observedVersion: null, sourceVersion: null, watermark: null },
                decisions: [
                  {
                    ...CANARY_EXTRA_FIELDS,
                    kind: 'POLICY_DECISION',
                    fact: { authority: 'POLICY_AUTHORIZATION_RECORD', freshness: 'HISTORICAL', established: 'ok', mustNotInfer: [], valuePresent: true, observedVersion: 1, sourceVersion: 1, watermark: 1 },
                    rawCoverage: { verifiedRange: null, observedHeadHash: null },
                    recordCoverage: { completeness: 'COMPLETE', accountedPositions: 1, unrecordedDecisionPositions: [], unclassifiedPositions: [], classificationRevision: 'r1' },
                    decision: 'ALLOW',
                    reasonCode: 'canary-withheld-reason',
                    boundaryId: 'zone-eu',
                    boundaryStrength: 'HARD',
                    duplicatesIgnored: 0,
                    staleIgnored: 0,
                    reasonExposure: 'WITHHELD',
                  },
                  {
                    ...CANARY_EXTRA_FIELDS,
                    kind: 'MODEL_SELECTION',
                    fact: { authority: 'POLICY_AUTHORIZATION_RECORD', freshness: 'HISTORICAL', established: 'ok', mustNotInfer: [], valuePresent: true, observedVersion: 1, sourceVersion: 1, watermark: 1 },
                    rawCoverage: { verifiedRange: null, observedHeadHash: null },
                    recordCoverage: { completeness: 'COMPLETE', accountedPositions: 1, unrecordedDecisionPositions: [], unclassifiedPositions: [], classificationRevision: 'r1' },
                    decision: 'ALLOW',
                    reasonCode: 'canary-withheld-reason',
                    boundaryId: 'zone-eu',
                    boundaryStrength: 'HARD',
                    duplicatesIgnored: 0,
                    staleIgnored: 0,
                    reasonExposure: 'NOT_RECORDED',
                  },
                ],
              },
            },
          },
        })
      }
      if (u.includes('/reconstruction?')) {
        return Response.json({
          ...CANARY_EXTRA_FIELDS,
          status: 'RECONSTRUCTED',
          workflowRunId: 'run-1',
          reconstruction: {
            ...CANARY_EXTRA_FIELDS,
            request: {
              timeline: { workflowRunId: 'run-1', governanceScope: { workloadId: 'claims', environmentId: 'prod', deploymentId: 'east', workflowRunId: 'run-1' } },
              historicalConfiguration: {},
            },
            timeline: { workflowRunId: 'run-1', history: 'EMPTY', invocations: [], usage: null, governance: { type: 'NotMaterialized' }, correlation: 'NONE', firstAttemptAt: null },
            governance: { type: 'NotMaterialized' },
            attempts: 'EMPTY',
            historicalConfiguration: {},
            status: 'PARTIAL',
            limitations: ['GOVERNANCE_NOT_OBSERVED'],
          },
        })
      }
      if (u.startsWith('/tramai/sovereign/approvals?')) {
        return Response.json({ ...CANARY_EXTRA_FIELDS, items: [approvalItem], nextCursor: null })
      }
      if (u === '/tramai/sovereign/approvals/apr-1/work-item' || u === '/tramai/sovereign/approvals/apr-1') {
        return Response.json({ ...approvalItem, decidedBy: null, decidedAt: null })
      }
      if (u === '/tramai/sovereign/approvals/apr-1/approve' && init?.method === 'POST') {
        return Response.json({ ...CANARY_EXTRA_FIELDS, status: 'APPROVED', approvalId: 'apr-1', actorId: 'op@corp', version: 2, expectedVersion: 1, currentVersion: 2, message: null })
      }
      if (u === '/tramai/sovereign/workflows/claims/runs/run-1/cancel' && init?.method === 'POST') {
        return Response.json({ ...CANARY_EXTRA_FIELDS, status: 'CANCELLED', workflowName: 'claims', runId: 'run-1', revision: 2, expectedRevision: 1, currentRevision: 2, cancelledBy: 'op@corp', cancelledAtEpochMillis: 1700000000000, alreadyCancelled: false, message: 'Halted' })
      }
      throw new Error(`Unexpected URL: ${u}`)
    })

    const assertions: ReadonlyArray<{
      readonly path: string
      readonly expected: readonly string[]
      readonly afterMount?: (container: HTMLElement) => Promise<void>
    }> = [
      { path: '/workloads', expected: ['claims · prod · east'] },
      { path: '/workloads/claims/environments/prod/deployments/east', expected: ['Claims triage', 'ACTIVE', 'cfg'] },
      {
        path: '/workloads/claims/environments/prod/deployments/east/runs/run-1/timeline?configurationId=cfg&configurationVersion=1',
        expected: ['Execution Summary', 'inv-1', 'gpt-4o', 'POLICY_DECISION', 'Withheld (WITHHELD)', 'Not recorded (NOT_RECORDED)', 'GOVERNANCE_NOT_OBSERVED'],
        afterMount: async container => {
          await vi.waitFor(() => expect(container.textContent).toContain('Execution Summary'))
          findButton(container, 'Load forensic reconstruction').click()
          await vi.waitFor(() => expect(container.textContent).toContain('GOVERNANCE_NOT_OBSERVED'))
        },
      },
      { path: '/approvals', expected: ['apr-1 · export'] },
      {
        path: '/approvals/apr-1',
        expected: ['Approval apr-1', 'Decision recorded: APPROVED'],
        afterMount: async container => {
          await vi.waitFor(() => expect(container.textContent).toContain('Approval apr-1'))
          findButton(container, 'Approve').click()
          await vi.waitFor(() => expect(container.textContent).toContain('Decision recorded: APPROVED'))
        },
      },
      {
        path: '/controls/cancellation?workflowName=claims&runId=run-1&expectedRevision=1',
        expected: ['Cancellation Outcome', 'Halted'],
        afterMount: async container => {
          setField(container, '#cancel-reason', 'Emergency halt')
          container.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
          await vi.waitFor(() => expect(container.textContent).toContain('Cancellation Outcome'))
        },
      },
    ]

    for (const entry of assertions) {
      const view = await mountApp(entry.path, fetcher)
      try {
        if (entry.afterMount) await entry.afterMount(view.container)
        await vi.waitFor(() => {
          for (const text of entry.expected) expect(view.container.textContent).toContain(text)
        })
        expect(view.container.querySelector('[role="alert"]')).toBeNull()
        assertNoCanariesInDom(view.container)
      } finally {
        view.cleanup()
      }
    }
  })
})
