// @vitest-environment jsdom
import { createApp, h, nextTick } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { expect, it, vi } from 'vitest'
import { workloadRoutes } from '../router/workloadRoutes'

it('loads separate inventory and scoped detail responses through the typed transport', async () => {
  const east = {
    workloadId: 'ledger', environmentId: 'prod', deploymentId: 'east',
    configurationId: 'config', configurationVersion: '1', owner: 'finance',
    purpose: 'Inventory purpose', lifecycle: 'ACTIVE', stateVersion: 1,
    consistency: 'AUTHORITATIVE',
  }
  const route = '/workloads/ledger/environments/prod/deployments/west'
  const fetcher = vi.fn<typeof fetch>(async url => {
    if (url === '/control-plane/workloads') return Response.json([east, { ...east, deploymentId: 'west' }])
    return Response.json({ ...east, deploymentId: 'west', purpose: 'Detail purpose', configurationFingerprint: 'private-canary' })
  })
  vi.stubGlobal('fetch', fetcher)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: workloadRoutes,
  })
  const container = document.createElement('div')
  document.body.append(container)
  await router.push('/workloads')
  const app = createApp({ render: () => h(RouterView) }).use(router)
  try {
    app.mount(container)
    await vi.waitFor(() => {
      expect(container.textContent).toContain('ledger · prod · east')
      expect(container.textContent).toContain('ledger · prod · west')
    })
    const filter = container.querySelector<HTMLInputElement>("#workload-filter")!
    filter.value = "west"
    filter.dispatchEvent(new Event("input"))
    await nextTick()
    expect(container.textContent).not.toContain("ledger · prod · east")
    expect(container.textContent).toContain("ledger · prod · west")
    const link = container.querySelector("a")!
    expect(link.getAttribute("href")).toBe(route)
    link.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true, button: 0 }))
    await vi.waitFor(() => expect(container.textContent).toContain('Detail purpose'))
    expect(container.textContent).not.toContain('Inventory purpose')
    expect(container.textContent).not.toContain('private-canary')
    expect(fetcher.mock.calls.map(([url, options]) => [url, options?.method])).toEqual([
      ['/control-plane/workloads', 'GET'],
      ['/control-plane' + route, 'GET'],
    ])
    await router.push({ name: "workloads" })
    await vi.waitFor(() => {
      expect(document.activeElement?.getAttribute("href")).toBe(route)
    })
  } finally {
    app.unmount()
    container.remove()
    vi.unstubAllGlobals()
  }
})
