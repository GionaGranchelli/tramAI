// @vitest-environment jsdom
import { createApp, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { controlRoutes } from '../router/controlRoutes'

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

function setField(container: HTMLElement, selector: string, value: string) {
  const input = container.querySelector<HTMLInputElement>(selector)!
  input.value = value
  input.dispatchEvent(new Event('input'))
}

function submitForm(container: HTMLElement) {
  container.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
}

async function mountCancellation(initialPath: string, fetcher: typeof fetch) {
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

describe('RunCancellationView', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('dispatches POST cancellation from query params, surfaces 409 STALE, renders Cancellation Outcome pairs, and never uses DELETE', async () => {
    const fetcher = vi.fn<typeof fetch>(async (url, init) => {
      expect(init?.method).toBe('POST')
      expect(url).toBe('/tramai/sovereign/workflows/claims/runs/run-9/cancel')
      const body = JSON.parse(String(init?.body))
      if (body.expectedRevision === 1) {
        return Response.json({
          status: 'STALE',
          workflowName: 'claims',
          runId: 'run-9',
          expectedRevision: 1,
          currentRevision: 4,
          alreadyCancelled: false,
          message: 'tramai-workflow-version-conflict',
        }, { status: 409 })
      }
      return Response.json({
        status: 'CANCELLED',
        workflowName: 'claims',
        runId: 'run-9',
        revision: 5,
        expectedRevision: 4,
        currentRevision: 5,
        cancelledBy: 'op@corp',
        cancelledAtEpochMillis: 1700000000000,
        alreadyCancelled: true,
        message: 'Run halted',
      })
    })

    const view = await mountCancellation('/controls/cancellation?workflowName=claims&runId=run-9&expectedRevision=1', fetcher)
    try {
      setField(view.container, '#cancel-reason', 'Emergency stop')
      submitForm(view.container)

      await vi.waitFor(() => expect(view.container.querySelector('[role="alert"]')?.textContent).toContain('expected 1, current 4'))

      setField(view.container, '#cancel-expected-revision', '4')
      submitForm(view.container)
      await vi.waitFor(() => expect(view.container.textContent).toContain('Cancellation Outcome'))
      expect(dlEntries(view.container)).toEqual({
        Status: 'CANCELLED',
        'Workflow / Run': 'claims / run-9',
        Revision: '5',
        'Cancelled by': 'op@corp',
        'Already cancelled': 'Yes',
        Message: 'Run halted',
      })
      expect(fetcher.mock.calls.every(([, opts]) => opts?.method === 'POST')).toBe(true)
    } finally {
      view.cleanup()
    }
  })

  it('supports manual form entry for workflow name, run ID, revision, reason, and correlation ID', async () => {
    let requestBody: unknown
    const fetcher = vi.fn<typeof fetch>(async (url, init) => {
      expect(init?.method).toBe('POST')
      expect(url).toBe('/tramai/sovereign/workflows/billing/runs/run-77/cancel')
      requestBody = JSON.parse(String(init?.body))
      return Response.json({
        status: 'CANCELLED',
        workflowName: 'billing',
        runId: 'run-77',
        revision: 3,
        expectedRevision: 2,
        currentRevision: 3,
        cancelledBy: 'admin@corp',
        cancelledAtEpochMillis: 1700000000000,
        alreadyCancelled: false,
        message: 'Operator cancelled',
      })
    })

    const view = await mountCancellation('/controls/cancellation', fetcher)
    try {
      setField(view.container, '#cancel-workflow-name', 'billing')
      setField(view.container, '#cancel-run-id', 'run-77')
      setField(view.container, '#cancel-expected-revision', '2')
      setField(view.container, '#cancel-reason', 'Duplicate trigger')
      setField(view.container, '#cancel-correlation', 'corr-cancel-77')
      submitForm(view.container)

      await vi.waitFor(() => expect(view.container.textContent).toContain('Cancellation Outcome'))
      expect(requestBody).toEqual({
        expectedRevision: 2,
        reason: 'Duplicate trigger',
        correlationId: 'corr-cancel-77',
      })
      expect(dlEntries(view.container)).toEqual({
        Status: 'CANCELLED',
        'Workflow / Run': 'billing / run-77',
        Revision: '3',
        'Cancelled by': 'admin@corp',
        'Already cancelled': 'No',
        Message: 'Operator cancelled',
      })
    } finally {
      view.cleanup()
    }
  })

  it('renders alreadyCancelled: false and Unavailable for nullable revision and cancelledBy', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => Response.json({
      status: 'CANCELLED',
      workflowName: 'claims',
      runId: 'run-12',
      revision: null,
      expectedRevision: 0,
      currentRevision: null,
      cancelledBy: null,
      cancelledAtEpochMillis: null,
      alreadyCancelled: false,
      message: null,
    }))

    const view = await mountCancellation('/controls/cancellation?workflowName=claims&runId=run-12&expectedRevision=0', fetcher)
    try {
      setField(view.container, '#cancel-reason', 'Policy halt')
      submitForm(view.container)

      await vi.waitFor(() => expect(view.container.textContent).toContain('Cancellation Outcome'))
      expect(dlEntries(view.container)).toEqual({
        Status: 'CANCELLED',
        'Workflow / Run': 'claims / run-12',
        Revision: 'Unavailable',
        'Cancelled by': 'Unavailable',
        'Already cancelled': 'No',
      })
    } finally {
      view.cleanup()
    }
  })

  it.each(['-2', 'abc', '9007199254740992'])(
    'rejects invalid expected revision %s without calling fetch',
    async (invalidRevision) => {
      const fetcher = vi.fn<typeof fetch>()
      const view = await mountCancellation('/controls/cancellation?workflowName=claims&runId=run-9', fetcher)
      try {
        setField(view.container, '#cancel-expected-revision', invalidRevision)
        setField(view.container, '#cancel-reason', 'Emergency stop')
        submitForm(view.container)

        await vi.waitFor(() =>
          expect(view.container.querySelector('[role="alert"]')?.textContent).toContain('non-negative integer'),
        )
        expect(fetcher).not.toHaveBeenCalled()
      } finally {
        view.cleanup()
      }
    },
  )

  it.each([
    {
      status: 403,
      body: { reasonCode: 'workflow-policy-unavailable', message: 'Policy unavailable' },
      expected: 'Your account does not have permission to cancel workflow run (workflow-policy-unavailable).',
    },
    {
      status: 401,
      body: { message: 'Unauthorized' },
      expected: 'Sign in through the host application to continue.',
    },
    {
      status: 404,
      body: { reasonCode: 'NOT_FOUND', message: 'Missing' },
      expected: 'Workflow run not found.',
    },
    {
      status: 409,
      body: { status: 'CONFLICT', reasonCode: 'CONFLICT', message: 'Terminal run' },
      expected: 'Workflow run cancellation rejected (CONFLICT).',
    },
  ])('renders $status error alert on cancellation failure', async ({ status, body, expected }) => {
    const fetcher = vi.fn<typeof fetch>(async () => Response.json(body, { status }))
    const view = await mountCancellation('/controls/cancellation?workflowName=claims&runId=run-9&expectedRevision=1', fetcher)
    try {
      setField(view.container, '#cancel-reason', 'Emergency stop')
      submitForm(view.container)

      await vi.waitFor(() => expect(view.container.querySelector('[role="alert"]')?.textContent).toContain(expected))
    } finally {
      view.cleanup()
    }
  })
})
