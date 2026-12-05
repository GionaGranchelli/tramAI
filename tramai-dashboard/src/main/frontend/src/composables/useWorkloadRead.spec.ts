import { effectScope, ref } from 'vue'
import { expect, it, vi } from 'vitest'
import type { ControlPlaneResult, WorkloadRegistrationView } from '../api'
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
