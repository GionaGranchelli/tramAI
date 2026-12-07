// @vitest-environment jsdom
import { createApp, h, nextTick } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { workloadRoutes } from '../router/workloadRoutes'

const east = {
  workloadId: 'ledger', environmentId: 'prod', deploymentId: 'east',
  configurationId: 'config', configurationVersion: '1', owner: 'finance',
  purpose: 'Inventory purpose', lifecycle: 'ACTIVE', stateVersion: 1,
  consistency: 'AUTHORITATIVE',
}

async function mountWorkloads(initialPath: string, fetcher: typeof fetch) {
  vi.stubGlobal('fetch', fetcher)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      ...workloadRoutes,
      { path: '/timeline', name: 'timeline', component: { render: () => h('div', 'Timeline') } },
      { path: '/other', name: 'other', component: { render: () => h('div', 'Other') } },
    ],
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

describe('WorkloadsView', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('loads separate inventory and scoped detail responses through the typed transport', async () => {
    const route = '/workloads/ledger/environments/prod/deployments/west'
    const fetcher = vi.fn<typeof fetch>(async url => {
      if (url === '/control-plane/workloads') return Response.json([east, { ...east, deploymentId: 'west' }])
      if (url === '/control-plane' + route) {
        return Response.json({ ...east, deploymentId: 'west', purpose: 'Detail purpose', configurationFingerprint: 'private-canary' })
      }
      throw new Error(`Unexpected URL: ${String(url)}`)
    })
    const view = await mountWorkloads('/workloads', fetcher)
    try {
      await vi.waitFor(() => {
        expect(view.container.textContent).toContain('ledger · prod · east')
        expect(view.container.textContent).toContain('ledger · prod · west')
        expect(view.container.textContent).toContain('ACTIVE · finance · AUTHORITATIVE · State version 1')
      })
      const filter = view.container.querySelector<HTMLInputElement>('#workload-filter')!
      filter.value = 'west'
      filter.dispatchEvent(new Event('input'))
      await nextTick()
      expect(view.container.textContent).not.toContain('ledger · prod · east')
      expect(view.container.textContent).toContain('ledger · prod · west')

      const link = view.container.querySelector<HTMLAnchorElement>('a[data-scope-key]')!
      expect(link.getAttribute('href')).toBe(route)
      link.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, button: 0 }))

      await vi.waitFor(() => expect(view.container.textContent).toContain('Detail purpose'))
      expect(view.container.querySelector('h1')?.textContent).toBe('Workload detail')
      expect(view.container.textContent).toContain('Back to workloads')
      expect(view.container.textContent).not.toContain('Inventory purpose')
      expect(view.container.textContent).not.toContain('private-canary')

      const timelineLink = Array.from(view.container.querySelectorAll<HTMLAnchorElement>('a')).find(
        anchor => anchor.textContent?.trim() === 'Inspect run timeline for this deployment',
      )
      expect(timelineLink).toBeDefined()
      const timelineUrl = new URL(timelineLink!.getAttribute('href')!, 'http://localhost')
      expect(timelineUrl.pathname).toBe('/timeline')
      expect(Object.fromEntries(timelineUrl.searchParams.entries())).toEqual({
        workloadId: 'ledger',
        environmentId: 'prod',
        deploymentId: 'west',
        configurationId: 'config',
        configurationVersion: '1',
      })

      await view.router.push({ name: 'workloads' })
      await vi.waitFor(() => {
        expect(document.activeElement?.getAttribute('href')).toBe(route)
      })
      expect(fetcher.mock.calls.map(([url, options]) => [url, options?.method])).toEqual([
        ['/control-plane/workloads', 'GET'],
        ['/control-plane' + route, 'GET'],
        ['/control-plane/workloads', 'GET'],
      ])
    } finally {
      view.cleanup()
    }
  })

  it('restores focus even when detail route was opened with a trailing slash', async () => {
    const route = '/workloads/ledger/environments/prod/deployments/east'
    const fetcher = vi.fn<typeof fetch>(async url => {
      if (url === '/control-plane/workloads') return Response.json([east])
      if (url === '/control-plane' + route) return Response.json(east)
      throw new Error(`Unexpected URL: ${String(url)}`)
    })
    const view = await mountWorkloads(route + '/', fetcher)
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Inventory purpose'))
      await view.router.push({ name: 'workloads' })
      await vi.waitFor(() => {
        expect(document.activeElement?.getAttribute('href')).toBe(route)
      })
    } finally {
      view.cleanup()
    }
  })

  it('falls back to heading focus when returning from a missing deployment and clears stale focus state', async () => {
    let returnRows = [east]
    const missingRoute = '/workloads/ledger/environments/prod/deployments/west'
    const fetcher = vi.fn<typeof fetch>(async url => {
      if (url === '/control-plane/workloads') return Response.json(returnRows)
      if (url === '/control-plane' + missingRoute) return Response.json({ ...east, deploymentId: 'west' })
      throw new Error(`Unexpected URL: ${String(url)}`)
    })
    const view = await mountWorkloads(missingRoute, fetcher)
    try {
      await vi.waitFor(() => expect(view.container.textContent).toContain('Workload detail'))
      await view.router.push({ name: 'workloads' })
      await vi.waitFor(() => {
        expect(view.container.textContent).toContain('ledger · prod · east')
        expect(document.activeElement?.id).toBe('workloads-title')
      })

      // Interrupted back-navigation before loading finishes must not retain stale scope key
      returnRows = [east, { ...east, deploymentId: 'west' }]
      await view.router.push(missingRoute)
      await vi.waitFor(() => expect(view.container.textContent).toContain('Workload detail'))
      await view.router.push({ name: 'workloads' })
      await view.router.push({ name: 'other' })
      await view.router.push({ name: 'workloads' })
      await vi.waitFor(() => {
        expect(view.container.textContent).toContain('ledger · prod · west')
        expect(document.activeElement?.id).toBe('workloads-title')
      })
    } finally {
      view.cleanup()
    }
  })

  it('renders inventory 403 error, blocks duplicate clicks while loading, and recovers on refresh', async () => {
    let resolveSecond!: (value: Response) => void
    const secondFetch = new Promise<Response>(done => { resolveSecond = done })
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json({ reasonCode: 'missing-capability', message: 'forbidden' }, { status: 403 }))
      .mockReturnValueOnce(secondFetch)
    const view = await mountWorkloads('/workloads', fetcher)
    try {
      await vi.waitFor(() => {
        expect(view.container.querySelector('[role="alert"]')?.textContent).toBe(
          'Your account does not have permission to view workloads (missing-capability).',
        )
      })
      const button = view.container.querySelector<HTMLButtonElement>('button')!
      expect(button.getAttribute('aria-disabled')).toBe('false')
      button.click()
      await nextTick()
      expect(view.container.querySelector('[role="status"]')?.textContent).toBe('Loading workload data…')
      expect(button.getAttribute('aria-disabled')).toBe('true')
      button.click()
      expect(fetcher).toHaveBeenCalledTimes(2)

      resolveSecond(Response.json([east]))
      await vi.waitFor(() => {
        expect(view.container.textContent).toContain('ledger · prod · east')
        expect(view.container.querySelector('[role="alert"]')).toBeNull()
      })
    } finally {
      view.cleanup()
    }
  })

  it('renders detail 404 alert, empty inventory state, and case-insensitive filter no-match state', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json({ reasonCode: 'workload-not-found', detail: 'missing' }, { status: 404 }))
      .mockResolvedValueOnce(Response.json([]))
      .mockResolvedValueOnce(Response.json([east]))
    const view = await mountWorkloads('/workloads/ledger/environments/prod/deployments/east', fetcher)
    try {
      await vi.waitFor(() => {
        expect(view.container.querySelector('[role="alert"]')?.textContent).toBe(
          'Workload deployment not found or unavailable.',
        )
      })

      await view.router.push({ name: 'workloads' })
      await vi.waitFor(() => {
        expect(view.container.querySelector('[role="status"]')?.textContent).toBe(
          'No workload deployments are registered.',
        )
      })

      view.container.querySelector<HTMLButtonElement>('button')!.click()
      await vi.waitFor(() => expect(view.container.textContent).toContain('ledger · prod · east'))

      const filter = view.container.querySelector<HTMLInputElement>('#workload-filter')!
      filter.value = '  FINANCE  '
      filter.dispatchEvent(new Event('input'))
      await nextTick()
      expect(view.container.textContent).toContain('ledger · prod · east')

      filter.value = 'no-such-workload'
      filter.dispatchEvent(new Event('input'))
      await nextTick()
      expect(view.container.querySelector('[role="status"]')?.textContent).toBe(
        'No workloads match the filter.',
      )
    } finally {
      view.cleanup()
    }
  })
})
