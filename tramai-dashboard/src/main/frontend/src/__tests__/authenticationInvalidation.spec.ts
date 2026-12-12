// @vitest-environment jsdom
import { createApp, nextTick } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from '../App.vue'
import { getBearerToken, setBearerToken } from '../api/authContext'
import { createHttpTransport } from '../api/httpTransport'
import { timelineRoutes } from '../router/timelineRoutes'
import { controlRoutes } from '../router/controlRoutes'
import { workloadRoutes } from '../router/workloadRoutes'

function runResponse(id: string): Response {
  return Response.json({
    status: 'OK', total: 1,
    runs: [{
      workflowRunId: id, workflowName: 'reimbursement', recoveryState: 'Normal',
      nextStepIndex: 1, stepExecutions: 1, lastCompletedStepName: 'policy', savedAtEpochMillis: 100,
      workloadId: 'claims', environmentId: 'prod', deploymentId: 'east', configurationId: 'cfg', configurationVersion: '1',
    }],
  })
}

async function mount() {
  const router = createRouter({ history: createMemoryHistory(), routes: [...timelineRoutes, ...controlRoutes, ...workloadRoutes, { path: '/', name: 'workflows', component: { template: '<div />' } }] })
  await router.push('/runs')
  const container = document.createElement('div')
  document.body.append(container)
  const app = createApp(App).use(router)
  app.mount(container)
  return { container, cleanup: () => { app.unmount(); container.remove() } }
}

describe('operator authentication changes', () => {
  afterEach(() => { setBearerToken(null); vi.unstubAllGlobals() })

  it('clears previously displayed run data when the operator signs out', async () => {
    setBearerToken('privileged')
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async (_url, init) =>
      new Headers(init?.headers).get('Authorization') === 'Bearer privileged'
        ? runResponse('private-run') : Response.json({ status: 'UNAUTHORIZED' }, { status: 401 }),
    ))
    const view = await mount()
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('private-run'))
      setBearerToken(null)
      await nextTick()
      expect(view.container.textContent).not.toContain('private-run')
      await vi.waitFor(() => expect(view.container.textContent).toContain('Sign in through the host'))
    } finally { view.cleanup() }
  })

  it('clears sensitive state when the same operator loses a capability', async () => {
    setBearerToken('same-operator')
    let downgraded = false
    const fetcher = vi.fn<typeof fetch>(async () => downgraded
      ? Response.json({ status: 'UNAUTHORIZED', reasonCode: 'missing-capability' }, { status: 403 })
      : runResponse('private-run'))
    vi.stubGlobal('fetch', fetcher)
    const view = await mount()
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('private-run'))
      downgraded = true
      const result = await createHttpTransport().request('/tramai/sovereign/runs')
      expect(result.ok).toBe(false)
      await nextTick()
      expect(view.container.textContent).not.toContain('private-run')
      expect(getBearerToken()).toBe('same-operator')
      await vi.waitFor(() => expect(view.container.textContent).toContain('permission'))
      await new Promise(resolve => setTimeout(resolve, 10))
      expect(fetcher.mock.calls.length).toBeLessThan(6)
    } finally { view.cleanup() }
  })

  it('aborts the old request and cannot restore its data after a capability downgrade', async () => {
    setBearerToken('privileged')
    let resolveOld!: (response: Response) => void
    let oldSignal: AbortSignal | undefined
    const oldResponse = new Promise<Response>(resolve => { resolveOld = resolve })
    vi.stubGlobal('fetch', vi.fn<typeof fetch>((_url, init) => {
      const token = new Headers(init?.headers).get('Authorization')
      if (token === 'Bearer privileged') {
        oldSignal = init?.signal as AbortSignal
        return oldResponse // Deliberately ignore abort to exercise stale response handling.
      }
      return Promise.resolve(Response.json({ status: 'UNAUTHORIZED' }, { status: 403 }))
    }))
    const view = await mount()
    try {
      await vi.waitFor(() => expect(oldSignal).toBeDefined())
      setBearerToken('restricted')
      expect(oldSignal?.aborted).toBe(true)
      await vi.waitFor(() => expect(view.container.textContent).toContain('permission'))
      resolveOld(runResponse('stale-private-run'))
      await new Promise(resolve => setTimeout(resolve, 0))
      await nextTick()
      expect(view.container.textContent).not.toContain('stale-private-run')
    } finally { view.cleanup() }
  })
})
