// @vitest-environment jsdom
import { createApp, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { controlRoutes } from '../router/controlRoutes'

const pendingItem = {
  approvalId: 'apr-42',
  workflowRunId: 'run-42',
  toolName: 'wire-transfer',
  status: 'PENDING',
  requestedBy: 'alice',
  requestedAt: '2026-12-07T00:00:00Z',
  expiresAt: '2026-12-07T01:00:00Z',
  requiredRole: 'RISK_OFFICER',
  riskLevel: 'HIGH',
  subjectType: 'ACCOUNT',
  subjectId: 'acct-1',
  recommendationType: 'ESCALATE',
  continuationStatus: 'SUSPENDED',
  version: 1,
}

function dlEntries(container: HTMLElement): Record<string, string> {
  const entries: Record<string, string> = {}
  for (const dl of Array.from(container.querySelectorAll('dl'))) {
    const dts = Array.from(dl.querySelectorAll('dt'))
    const dds = Array.from(dl.querySelectorAll('dd'))
    dts.forEach((dt, index) => {
      entries[dt.textContent?.trim() ?? ''] = dds[index]?.textContent?.trim() ?? ''
    })
  }
  return entries
}

function setInput(container: HTMLElement, selector: string, value: string) {
  const input = container.querySelector<HTMLInputElement>(selector)!
  input.value = value
  input.dispatchEvent(new Event('input'))
}

function findButton(container: HTMLElement, label: string): HTMLButtonElement {
  return Array.from(container.querySelectorAll('button')).find(b => b.textContent?.trim() === label)!
}

function assertNoResumeControls(container: HTMLElement) {
  for (const el of Array.from(container.querySelectorAll('button, a'))) {
    expect(el.textContent ?? '').not.toMatch(/resume/i)
  }
}

async function mountApprovals(initialPath: string, fetcher: typeof fetch) {
  vi.stubGlobal('fetch', fetcher)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: controlRoutes,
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

describe('ApprovalsView', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('lists approvals, navigates via card router-link and Back to approvals, recovers from 409 STALE, and approves with expectedVersion', async () => {
    let currentVersion = 1
    let currentStatus = 'PENDING'
    let approveCalls = 0
    const fetcher = vi.fn<typeof fetch>(async (url, init) => {
      if (url === '/tramai/sovereign/approvals?status=PENDING&limit=50') {
        return Response.json({ items: [pendingItem], nextCursor: 'page-2' })
      }
      if (url === '/tramai/sovereign/approvals/apr-42/work-item') {
        return Response.json({ ...pendingItem, status: currentStatus, version: currentVersion })
      }
      if (url === '/tramai/sovereign/approvals/apr-42') {
        return Response.json({
          approvalId: 'apr-42',
          status: currentStatus,
          version: currentVersion,
          requestedBy: 'alice',
          requestedAt: '2026-12-07T00:00:00Z',
          expiresAt: '2026-12-07T01:00:00Z',
          decidedBy: currentStatus === 'APPROVED' ? 'bob@corp' : null,
          decidedAt: currentStatus === 'APPROVED' ? '2026-12-07T00:10:00Z' : null,
          continuationStatus: 'SUSPENDED',
        })
      }
      if (url === '/tramai/sovereign/approvals/apr-42/approve' && init?.method === 'POST') {
        approveCalls++
        if (approveCalls === 1) {
          currentVersion = 2
          return Response.json({
            status: 'STALE',
            approvalId: 'apr-42',
            expectedVersion: 1,
            currentVersion: 2,
            message: 'tramai-approval-version-stale',
          }, { status: 409 })
        }
        currentStatus = 'APPROVED'
        currentVersion = 3
        return Response.json({
          status: 'APPROVED',
          approvalId: 'apr-42',
          actorId: 'bob@corp',
          version: 3,
          expectedVersion: 2,
          currentVersion: 3,
          message: null,
        })
      }
      throw new Error(`Unexpected request: ${String(url)} (${init?.method})`)
    })

    const view = await mountApprovals('/approvals', fetcher)
    try {
      await vi.waitFor(() => expect(view.container.querySelectorAll('.approval-card')).toHaveLength(1))
      const card = view.container.querySelector('.approval-card')!
      const detailLink = card.querySelector<HTMLAnchorElement>('a')!
      expect(detailLink.textContent?.trim()).toBe('apr-42 · wire-transfer')
      assertNoResumeControls(view.container)

      detailLink.click()
      await vi.waitFor(() => expect(view.container.textContent).toContain('Approval apr-42'))
      assertNoResumeControls(view.container)
      expect(dlEntries(view.container)['Authoritative version']).toBe('1')

      findButton(view.container, 'Approve').click()
      await vi.waitFor(() => expect(view.container.querySelector('[role="alert"]')?.textContent).toContain('expected 1, current 2'))

      await vi.waitFor(() => expect(dlEntries(view.container)['Authoritative version']).toBe('2'))
      findButton(view.container, 'Approve').click()

      await vi.waitFor(() => expect(view.container.textContent).toContain('Decision recorded: APPROVED'))
      await vi.waitFor(() => expect(view.container.textContent).toContain('Approval is terminal (APPROVED)'))
      expect(dlEntries(view.container)).toMatchObject({
        Status: 'APPROVED',
        'Authoritative version': '3',
        'Decided by': 'bob@corp',
      })

      const backLink = Array.from(view.container.querySelectorAll('a')).find(a => a.textContent?.trim() === 'Back to approvals')!
      backLink.click()
      await vi.waitFor(() => expect(view.container.querySelector('h1')?.textContent?.trim()).toBe('Approvals Inbox'))
      await vi.waitFor(() => expect(view.container.querySelectorAll('.approval-card')).toHaveLength(1))
    } finally {
      view.cleanup()
    }
  })

  it('submits Deny with comment and correlationId and refreshes approval details on Refresh approval', async () => {
    let currentVersion = 1
    let currentStatus = 'PENDING'
    let denyBody: unknown
    const fetcher = vi.fn<typeof fetch>(async (url, init) => {
      if (url === '/tramai/sovereign/approvals/apr-42/work-item') {
        return Response.json({ ...pendingItem, status: currentStatus, version: currentVersion })
      }
      if (url === '/tramai/sovereign/approvals/apr-42') {
        return Response.json({
          approvalId: 'apr-42',
          status: currentStatus,
          version: currentVersion,
          requestedBy: 'alice',
          requestedAt: '2026-12-07T00:00:00Z',
          expiresAt: '2026-12-07T01:00:00Z',
          decidedBy: currentStatus === 'DENIED' ? 'sec@corp' : null,
          decidedAt: currentStatus === 'DENIED' ? '2026-12-07T00:12:00Z' : null,
          continuationStatus: currentStatus === 'DENIED' ? 'ABORTED' : 'SUSPENDED',
        })
      }
      if (url === '/tramai/sovereign/approvals/apr-42/deny' && init?.method === 'POST') {
        denyBody = JSON.parse(String(init.body))
        currentStatus = 'DENIED'
        currentVersion = 2
        return Response.json({
          status: 'DENIED',
          approvalId: 'apr-42',
          actorId: 'sec@corp',
          version: 2,
          expectedVersion: 1,
          currentVersion: 2,
          message: null,
        })
      }
      throw new Error(`Unexpected request: ${String(url)} (${init?.method})`)
    })

    const view = await mountApprovals('/approvals/apr-42', fetcher)
    try {
      await vi.waitFor(() => expect(dlEntries(view.container)['Authoritative version']).toBe('1'))

      currentVersion = 2
      findButton(view.container, 'Refresh approval').click()
      await vi.waitFor(() => expect(dlEntries(view.container)['Authoritative version']).toBe('2'))

      currentVersion = 1
      findButton(view.container, 'Refresh approval').click()
      await vi.waitFor(() => expect(dlEntries(view.container)['Authoritative version']).toBe('1'))

      setInput(view.container, '#approval-comment', 'Exceeds threshold')
      setInput(view.container, '#approval-correlation', 'corr-deny-1')
      findButton(view.container, 'Deny').click()

      await vi.waitFor(() => expect(view.container.textContent).toContain('Decision recorded: DENIED'))
      expect(denyBody).toEqual({
        expectedVersion: 1,
        comment: 'Exceeds threshold',
        correlationId: 'corr-deny-1',
      })
      await vi.waitFor(() => expect(dlEntries(view.container)).toMatchObject({
        Status: 'DENIED',
        'Authoritative version': '2',
        'Decided by': 'sec@corp',
        'Continuation status': 'ABORTED',
      }))
    } finally {
      view.cleanup()
    }
  })

  it('applies inbox filters including TIMED_OUT, refreshes inbox, paginates Next/First page, and renders empty state', async () => {
    let refreshCount = 0
    const fetcher = vi.fn<typeof fetch>(async (url) => {
      if (url === '/tramai/sovereign/approvals?status=PENDING&limit=50') {
        refreshCount++
        return Response.json({
          items: [{ ...pendingItem, approvalId: `apr-p1-${refreshCount}` }],
          nextCursor: 'page-2',
        })
      }
      if (url === '/tramai/sovereign/approvals?status=PENDING&limit=50&cursor=page-2') {
        return Response.json({
          items: [{ ...pendingItem, approvalId: 'apr-p2', toolName: 'export' }],
          nextCursor: 'page-3',
        })
      }
      if (url === '/tramai/sovereign/approvals?status=TIMED_OUT&requiredRole=RISK_OFFICER&requestedBy=alice&limit=25') {
        return Response.json({ items: [], nextCursor: null })
      }
      throw new Error(`Unexpected request: ${String(url)}`)
    })

    const view = await mountApprovals('/approvals', fetcher)
    try {
      await vi.waitFor(() => expect(view.container.querySelector('.approval-card')?.textContent).toContain('apr-p1-1'))

      const statusSelect = view.container.querySelector<HTMLSelectElement>('#inbox-status')!
      const optionValues = Array.from(statusSelect.options).map(o => o.value)
      expect(optionValues).toEqual(['PENDING', 'APPROVED', 'DENIED', 'TIMED_OUT'])
      expect(optionValues).not.toContain('EXPIRED')
      expect(optionValues).not.toContain('CANCELLED')

      findButton(view.container, 'Refresh inbox').click()
      await vi.waitFor(() => expect(view.container.querySelector('.approval-card')?.textContent).toContain('apr-p1-2'))

      findButton(view.container, 'Next page').click()
      await vi.waitFor(() => expect(view.container.querySelector('.approval-card')?.textContent).toContain('apr-p2'))

      findButton(view.container, 'First page').click()
      await vi.waitFor(() => expect(view.container.querySelector('.approval-card')?.textContent).toContain('apr-p1-3'))

      statusSelect.value = 'TIMED_OUT'
      statusSelect.dispatchEvent(new Event('change'))
      setInput(view.container, '#inbox-role', 'RISK_OFFICER')
      setInput(view.container, '#inbox-requested-by', 'alice')
      setInput(view.container, '#inbox-limit', '25')
      view.container.querySelector('.filter-form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))

      await vi.waitFor(() => expect(view.container.textContent).toContain('No approvals match the current filter.'))
    } finally {
      view.cleanup()
    }
  })

  it('locks Approve and Deny with aria-disabled="true" on terminal approvals without dispatching HTTP requests', async () => {
    const fetcher = vi.fn<typeof fetch>(async (url) => {
      if (url === '/tramai/sovereign/approvals/apr-42/work-item') {
        return Response.json({ ...pendingItem, status: 'APPROVED', version: 4 })
      }
      if (url === '/tramai/sovereign/approvals/apr-42') {
        return Response.json({
          approvalId: 'apr-42',
          status: 'APPROVED',
          version: 4,
          requestedBy: 'alice',
          requestedAt: '2026-12-07T00:00:00Z',
          expiresAt: '2026-12-07T01:00:00Z',
          decidedBy: 'bob@corp',
          decidedAt: '2026-12-07T00:10:00Z',
          continuationStatus: 'COMPLETED',
        })
      }
      throw new Error(`Unexpected request: ${String(url)}`)
    })

    const view = await mountApprovals('/approvals/apr-42', fetcher)
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Approval is terminal (APPROVED)'))
      const approveBtn = findButton(view.container, 'Approve')
      const denyBtn = findButton(view.container, 'Deny')
      expect(approveBtn.getAttribute('aria-disabled')).toBe('true')
      expect(denyBtn.getAttribute('aria-disabled')).toBe('true')

      const callsBefore = fetcher.mock.calls.length
      approveBtn.click()
      denyBtn.click()
      await Promise.resolve()
      expect(fetcher).toHaveBeenCalledTimes(callsBefore)
    } finally {
      view.cleanup()
    }
  })

  it.each([
    { status: 403, body: { reasonCode: 'approval-inbox-forbidden', message: 'Forbidden' }, expected: 'does not have permission to view approval inbox (approval-inbox-forbidden)' },
    { status: 404, body: { reasonCode: 'NOT_FOUND', message: 'Missing' }, expected: 'Approval inbox is unavailable.' },
  ])('renders $status error alert on inbox load failure', async ({ status, body, expected }) => {
    const fetcher = vi.fn<typeof fetch>(async () => Response.json(body, { status }))
    const view = await mountApprovals('/approvals', fetcher)
    try {
      await vi.waitFor(() => expect(view.container.querySelector('[role="alert"]')?.textContent).toContain(expected))
    } finally {
      view.cleanup()
    }
  })

  it.each([
    { status: 403, body: { reasonCode: 'approval-read-forbidden', message: 'Forbidden' }, expected: 'does not have permission to inspect approval' },
    { status: 404, body: { reasonCode: 'NOT_FOUND', message: 'Missing' }, expected: 'Approval request not found.' },
  ])('renders $status error alert on detail load failure', async ({ status, body, expected }) => {
    const fetcher = vi.fn<typeof fetch>(async () => Response.json(body, { status }))
    const view = await mountApprovals('/approvals/apr-42', fetcher)
    try {
      await vi.waitFor(() => expect(view.container.querySelector('[role="alert"]')?.textContent).toContain(expected))
    } finally {
      view.cleanup()
    }
  })

  it.each([
    { status: 403, body: { reasonCode: 'approval-decide-forbidden', message: 'Forbidden' }, expected: 'does not have permission to approve approval (approval-decide-forbidden)' },
    { status: 404, body: { reasonCode: 'NOT_FOUND', message: 'Missing' }, expected: 'Approval request not found.' },
    { status: 409, body: { status: 'EXPIRED', reasonCode: 'EXPIRED', message: 'Expired' }, expected: 'Approval decision rejected (EXPIRED).' },
  ])('renders $status error alert on decision submit failure', async ({ status, body, expected }) => {
    const fetcher = vi.fn<typeof fetch>(async (url, init) => {
      if (url === '/tramai/sovereign/approvals/apr-42/work-item') {
        return Response.json(pendingItem)
      }
      if (url === '/tramai/sovereign/approvals/apr-42') {
        return Response.json({
          approvalId: 'apr-42',
          status: 'PENDING',
          version: 1,
          requestedBy: 'alice',
          requestedAt: '2026-12-07T00:00:00Z',
          expiresAt: '2026-12-07T01:00:00Z',
          decidedBy: null,
          decidedAt: null,
          continuationStatus: 'SUSPENDED',
        })
      }
      if (url === '/tramai/sovereign/approvals/apr-42/approve' && init?.method === 'POST') {
        return Response.json(body, { status })
      }
      throw new Error(`Unexpected request: ${String(url)} (${init?.method})`)
    })

    const view = await mountApprovals('/approvals/apr-42', fetcher)
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Approval apr-42'))
      findButton(view.container, 'Approve').click()
      await vi.waitFor(() => expect(view.container.querySelector('[role="alert"]')?.textContent).toContain(expected))
    } finally {
      view.cleanup()
    }
  })
})
