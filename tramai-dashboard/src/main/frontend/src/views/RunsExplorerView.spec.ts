// @vitest-environment jsdom
import { createApp, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { timelineRoutes } from '../router/timelineRoutes'

describe('RunsExplorerView', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('loads persisted runs, filters by query, and navigates to RunTimelineView with scope on click', async () => {
    const fetcher = vi.fn<typeof fetch>(async () =>
      Response.json({
        status: 'OK',
        total: 1,
        runs: [
          {
            workflowRunId: 'run-99',
            workflowName: 'claims-triage',
            recoveryState: 'Normal',
            nextStepIndex: 2,
            stepExecutions: 2,
            lastCompletedStepName: 'classify',
            savedAtEpochMillis: 1700000000000,
            workloadId: 'claims',
            environmentId: 'prod',
            deploymentId: 'east',
            configurationId: 'cfg',
            configurationVersion: '1',
          },
        ],
      }),
    )
    vi.stubGlobal('fetch', fetcher)

    const router = createRouter({
      history: createMemoryHistory(),
      routes: timelineRoutes,
    })
    await router.push('/runs')

    const container = document.createElement('div')
    document.body.append(container)
    const app = createApp({ render: () => h(RouterView) }).use(router)
    app.mount(container)

    try {
      await vi.waitFor(() => expect(container.textContent).toContain('run-99'))
      expect(container.textContent).toContain('claims-triage')
      expect(container.textContent).toContain('claims/prod/east')

      const inspectBtn = Array.from(container.querySelectorAll('button')).find(b => b.textContent?.includes('Inspect'))
      expect(inspectBtn).toBeTruthy()
      inspectBtn!.click()

      await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('timeline'))
      expect(router.currentRoute.value.query).toMatchObject({
        workflowRunId: 'run-99',
        workloadId: 'claims',
        environmentId: 'prod',
        deploymentId: 'east',
        configurationId: 'cfg',
        configurationVersion: '1',
      })
    } finally {
      app.unmount()
      container.remove()
    }
  })

  it('renders [role="alert"] on HTTP 403', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async () => new Response('Forbidden', { status: 403 })))
    const router = createRouter({ history: createMemoryHistory(), routes: timelineRoutes })
    await router.push('/runs')

    const container = document.createElement('div')
    document.body.append(container)
    const app = createApp({ render: () => h(RouterView) }).use(router)
    app.mount(container)

    try {
      await vi.waitFor(() => expect(container.querySelector('[role="alert"]')).toBeTruthy())
    } finally {
      app.unmount()
      container.remove()
    }
  })
})
