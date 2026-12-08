import { effectScope, ref } from 'vue'
import { expect, it, vi } from 'vitest'
import type { ControlPlaneError, ControlPlaneResult, WorkloadRegistrationView } from '../api'
import { useWorkloadRead } from './useWorkloadRead'

const registration: WorkloadRegistrationView = {
  workloadId: 'ledger', environmentId: 'prod', deploymentId: 'east',
  configurationId: 'ledger-config', configurationVersion: '1',
  owner: 'finance', purpose: 'Reconcile ledgers',
  lifecycle: 'ACTIVE', stateVersion: 1, consistency: 'AUTHORITATIVE',
}

it('ignores a late response even when the transport does not abort', async () => {
  const east = pendingRead()
  const west = pendingRead()
  const get = vi.fn().mockReturnValueOnce(east.promise).mockReturnValueOnce(west.promise)
  const deployment = ref('east')
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: deployment.value,
      params: { ...registration, deploymentId: deployment.value },
    }), { listWorkloads: vi.fn(), getWorkloadAuthoritative: get }))!
    deployment.value = 'west'
    expect(get.mock.calls[0][1].aborted).toBe(true)
    expect(read.loading.value).toBe(true)
    expect(read.detail.value).toBeUndefined()
    west.resolve({ ok: true, data: { ...registration, deploymentId: 'west' } })
    await west.promise
    east.resolve({ ok: true, data: registration })
    await east.promise
    expect(read.detail.value?.deploymentId).toBe('west')
    expect(read.loading.value).toBe(false)
  } finally {
    scope.stop()
  }
})

function pendingRead() {
  let resolve!: (value: ControlPlaneResult<WorkloadRegistrationView>) => void
  const promise = new Promise<ControlPlaneResult<WorkloadRegistrationView>>(done => { resolve = done })
  return { promise, resolve }
}

it('rejects a registration returned for a different deployment', async () => {
  const request = pendingRead()
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: '/west',
      params: { ...registration, deploymentId: 'west' },
    }), {
      listWorkloads: vi.fn(),
      getWorkloadAuthoritative: () => request.promise,
    }))!
    request.resolve({ ok: true, data: registration })
    await request.promise
    expect(read.detail.value).toBeUndefined()
    expect(read.error.value).toBe('The server returned a different deployment scope.')
    expect(read.loading.value).toBe(false)
  } finally {
    scope.stop()
  }
})

it.each<{
  label: string
  scoped: boolean
  error: ControlPlaneError
  expectedMessage: string
}>([
  {
    label: '401 unauthenticated inventory read',
    scoped: false,
    error: { kind: 'UNAUTHENTICATED', status: 401, message: 'unauthorized' },
    expectedMessage: 'Sign in through the host application to view workloads.',
  },
  {
    label: '403 unauthorized scoped detail read with typed refusal code',
    scoped: true,
    error: { kind: 'UNAUTHORIZED', status: 403, reasonCode: 'missing-capability', message: 'forbidden' },
    expectedMessage: 'Your account does not have permission to view workloads (missing-capability).',
  },
  {
    label: '403 unauthorized inventory read with generic HTTP_ERROR',
    scoped: false,
    error: { kind: 'UNAUTHORIZED', status: 403, reasonCode: 'HTTP_ERROR', message: 'HTTP_ERROR' },
    expectedMessage: 'Your account does not have permission to view workloads.',
  },
  {
    label: '404 missing scoped deployment',
    scoped: true,
    error: { kind: 'NOT_FOUND', status: 404, reasonCode: 'workload-not-found', message: 'not found' },
    expectedMessage: 'Workload deployment not found or unavailable.',
  },
  {
    label: '404 unavailable inventory',
    scoped: false,
    error: { kind: 'NOT_FOUND', status: 404, reasonCode: 'not-found', message: 'not found' },
    expectedMessage: 'Workload inventory is unavailable.',
  },
  {
    label: '501 not implemented inventory',
    scoped: false,
    error: { kind: 'TRANSPORT_ERROR', status: 501, message: 'not implemented' },
    expectedMessage: 'Workload data is unavailable.',
  },
  {
    label: '500 unexpected server error fallback',
    scoped: true,
    error: { kind: 'TRANSPORT_ERROR', status: 500, message: 'internal error' },
    expectedMessage: 'Could not load workload data.',
  },
  {
    label: '0 network failure fallback',
    scoped: false,
    error: { kind: 'TRANSPORT_ERROR', status: 0, message: 'network failure' },
    expectedMessage: 'Could not load workload data.',
  },
])('maps $label to an explicit user-facing message', async ({ scoped, error, expectedMessage }) => {
  const failure = Promise.resolve<ControlPlaneResult<never>>({ ok: false, error })
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: scoped ? '/workloads/ledger/environments/prod/deployments/east' : '/workloads',
      params: scoped ? { workloadId: 'ledger', environmentId: 'prod', deploymentId: 'east' } : {},
    }), {
      listWorkloads: () => failure,
      getWorkloadAuthoritative: () => failure,
    }))!
    await failure
    expect(read.detail.value).toBeUndefined()
    expect(read.rows.value).toEqual([])
    expect(read.error.value).toBe(expectedMessage)
    expect(read.loading.value).toBe(false)
  } finally {
    scope.stop()
  }
})

it('maps 503 unavailability and recovers on retry', async () => {
  const unavailable = Promise.resolve<ControlPlaneResult<readonly WorkloadRegistrationView[]>>({
    ok: false,
    error: { kind: 'TRANSPORT_ERROR', status: 503, message: 'service unavailable' },
  })
  const recovered = Promise.resolve<ControlPlaneResult<readonly WorkloadRegistrationView[]>>({
    ok: true,
    data: [registration],
  })
  const listWorkloads = vi.fn()
    .mockReturnValueOnce(unavailable)
    .mockReturnValueOnce(recovered)
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: '/workloads',
      params: {},
    }), {
      listWorkloads,
      getWorkloadAuthoritative: vi.fn(),
    }))!
    await unavailable
    expect(read.error.value).toBe('Workload data is unavailable.')
    expect(read.rows.value).toEqual([])
    expect(read.loading.value).toBe(false)

    read.retry.value++
    await recovered
    expect(read.error.value).toBe('')
    expect(read.rows.value).toEqual([registration])
    expect(read.loading.value).toBe(false)
  } finally {
    scope.stop()
  }
})

it('ignores a late inventory response even when the transport does not abort', async () => {
  let resolveFirst!: (value: ControlPlaneResult<readonly WorkloadRegistrationView[]>) => void
  let resolveSecond!: (value: ControlPlaneResult<readonly WorkloadRegistrationView[]>) => void
  const first = new Promise<ControlPlaneResult<readonly WorkloadRegistrationView[]>>(done => { resolveFirst = done })
  const second = new Promise<ControlPlaneResult<readonly WorkloadRegistrationView[]>>(done => { resolveSecond = done })
  const listWorkloads = vi.fn().mockReturnValueOnce(first).mockReturnValueOnce(second)
  const secondRow = { ...registration, deploymentId: 'west' }
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: '/workloads',
      params: {},
    }), {
      listWorkloads,
      getWorkloadAuthoritative: vi.fn(),
    }))!
    read.retry.value++
    expect(listWorkloads.mock.calls[0][0].aborted).toBe(true)
    resolveSecond({ ok: true, data: [secondRow] })
    await second
    resolveFirst({ ok: true, data: [registration] })
    await first
    expect(read.rows.value).toEqual([secondRow])
    expect(read.loading.value).toBe(false)
  } finally {
    scope.stop()
  }
})

it.each([
  { label: 'workloadId mismatch', override: { workloadId: 'other-workload' } },
  { label: 'environmentId mismatch', override: { environmentId: 'staging' } },
])('rejects a detail response on $label', async ({ override }) => {
  const request = pendingRead()
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: '/workloads/ledger/environments/prod/deployments/east',
      params: { ...registration },
      scoped: true,
    }), {
      listWorkloads: vi.fn(),
      getWorkloadAuthoritative: () => request.promise,
    }))!
    request.resolve({ ok: true, data: { ...registration, ...override } })
    await request.promise
    expect(read.detail.value).toBeUndefined()
    expect(read.error.value).toBe('The server returned a different deployment scope.')
    expect(read.loading.value).toBe(false)
  } finally {
    scope.stop()
  }
})

it.each([
  { label: 'array route param', params: { workloadId: ['ledger'], environmentId: 'prod', deploymentId: 'east' } },
  { label: 'missing deploymentId param', params: { workloadId: 'ledger', environmentId: 'prod' } },
  { label: 'dot-segment param', params: { workloadId: 'ledger', environmentId: 'prod', deploymentId: '..' } },
])('fails closed without falling back to listWorkloads on $label', async ({ params }) => {
  const listWorkloads = vi.fn()
  const getWorkloadAuthoritative = vi.fn()
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: '/workloads/ledger/environments/prod/deployments/invalid',
      params,
      scoped: true,
    }), {
      listWorkloads,
      getWorkloadAuthoritative,
    }))!
    expect(listWorkloads).not.toHaveBeenCalled()
    expect(getWorkloadAuthoritative).not.toHaveBeenCalled()
    expect(read.error.value).toBe('Invalid workload deployment scope.')
    expect(read.loading.value).toBe(false)
  } finally {
    scope.stop()
  }
})

it('skips loading when inactive and loads when activated', async () => {
  const listWorkloads = vi.fn(async () => ({ ok: true as const, data: [registration] }))
  const inactive = ref(true)
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: '/workloads',
      params: {},
      inactive: inactive.value,
    }), {
      listWorkloads,
      getWorkloadAuthoritative: vi.fn(),
    }))!
    expect(listWorkloads).not.toHaveBeenCalled()
    expect(read.loading.value).toBe(false)

    inactive.value = false
    await vi.waitFor(() => {
      expect(read.rows.value).toEqual([registration])
      expect(read.loading.value).toBe(false)
    })
  } finally {
    scope.stop()
  }
})

it('clears loading and surfaces fallback error if the injected client rejects', async () => {
  const scope = effectScope()
  try {
    const read = scope.run(() => useWorkloadRead(() => ({
      path: '/workloads',
      params: {},
    }), {
      listWorkloads: () => Promise.reject(new Error('unexpected-rejection')),
      getWorkloadAuthoritative: vi.fn(),
    }))!
    await vi.waitFor(() => {
      expect(read.loading.value).toBe(false)
      expect(read.error.value).toBe('Could not load workload data.')
    })
  } finally {
    scope.stop()
  }
})
