import { afterEach, describe, expect, it, vi } from 'vitest'
import { createControlPlaneClient } from '../index'
import { createHttpTransport } from '../httpTransport'
import { setBearerToken } from '../authContext'
import type { GovernedRunScope } from '../types/common'
import type { WorkloadRegistrationView } from '../types/workload'
import workloadFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/workload-registration.json'
import approvalFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/approval-inbox.json'
import mismatchFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/governance-scope-mismatch.json'
import approvalDecisionFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/approval-decision.json'
import cancellationFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/workflow-cancellation.json'
import problemFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/problem-detail.json'
import timelineFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/semantic-timeline.json'
import reconstructionFixture from '../../../../../../../docs/roadmap/0.7.8/fixtures/reconstruction.json'

const scope: GovernedRunScope = {
  workloadId: 'claims',
  environmentId: 'production',
  deploymentId: 'eu-west-amsterdam-01',
  configurationId: 'claims-prod',
  configurationVersion: '17',
}

afterEach(() => setBearerToken(null))


describe('typed control-plane client', () => {
  it('decodes an authoritative workload response with the safe wire fields', async () => {
    const body = JSON.stringify({ ...workloadFixture, configurationFingerprint: 'must-not-survive' })
    const fetcher = vi.fn<typeof fetch>(async () => new Response(body, { status: 200, headers: { ETag: '"4"' } }))
    const client = createControlPlaneClient({ baseUrl: '/api', fetcher: fetcher as typeof fetch })

    const result = await client.workloads.getWorkloadAuthoritative({
      workloadId: 'claims', environmentId: 'production', deploymentId: 'eu-west-amsterdam-01',
    })

    expect(result.ok).toBe(true)
    if (result.ok) {
      expect(result.data).toMatchObject(workloadFixture as WorkloadRegistrationView)
      expect(result.etag).toBe('"4"')
      expect('configurationFingerprint' in result.data).toBe(false)
      expect(JSON.stringify(result.data)).not.toContain('must-not-survive')
    }
  })

  it('sends the configured bearer token and explicit If-Match version', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => new Response(JSON.stringify(workloadFixture), { status: 200 }))
    setBearerToken('operator-token')
    const client = createControlPlaneClient({ baseUrl: '/api', fetcher: fetcher as typeof fetch })

    await client.workloads.updateWorkloadMetadata({
      workloadId: 'claims', environmentId: 'production', deploymentId: 'eu-west-amsterdam-01',
      expectedVersion: 4, owner: 'New owner', purpose: 'Fraud review',
    })

    const [, request] = fetcher.mock.calls[0] ?? []
    const headers = new Headers(request?.headers)
    expect(headers.get('Authorization')).toBe('Bearer operator-token')
    expect(headers.get('If-Match')).toBe('"4"')
    expect(request?.method).toBe('PUT')
  })

  it('omits bearer authorization when no token is configured', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => new Response('[]', { status: 200 }))
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })
    await client.workloads.listWorkloads()
    expect(new Headers(fetcher.mock.calls[0]?.[1]?.headers).has('Authorization')).toBe(false)
  })

  it('refuses missing mutation preconditions without dispatching', async () => {
    const fetcher = vi.fn<typeof fetch>()
    const client = createControlPlaneClient({ baseUrl: '/api', fetcher: fetcher as typeof fetch })

    const workload = await client.workloads.updateWorkloadMetadata({
      workloadId: 'claims', environmentId: 'production', deploymentId: 'eu-west-amsterdam-01',
      expectedVersion: 0, owner: 'Owner', purpose: 'Purpose',
    })
    const approval = await client.approvals.approveRequest('approval-1', { expectedVersion: -1 })
    const cancellation = await client.cancellation.cancelWorkflowRun({
      workflowName: 'claims', runId: 'run-1', expectedRevision: Number.NaN, reason: 'operator request',
    })

    expect(fetcher).not.toHaveBeenCalled()
    expect(workload.ok).toBe(false)
    expect(approval.ok).toBe(false)
    expect(cancellation.ok).toBe(false)
  })

  it('preserves scope mismatch as a domain conflict', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => new Response(JSON.stringify(mismatchFixture), { status: 409 }))
    const client = createControlPlaneClient({ baseUrl: '/api', fetcher: fetcher as typeof fetch })

    const result = await client.governance.getGovernanceProjection('run-1', scope)

    expect(result).toEqual({
      ok: false,
      error: { kind: 'DOMAIN_CONFLICT', status: 409, reasonCode: 'SCOPE_MISMATCH', message: 'SCOPE_MISMATCH' },
    })
  })

  it('preserves stale mutation codes and both sides of each precondition', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify(problemFixture), { status: 412 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(approvalDecisionFixture), { status: 409 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(cancellationFixture), { status: 409 }))
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })

    const workload = await client.workloads.updateWorkloadMetadata({
      workloadId: 'claims', environmentId: 'production', deploymentId: 'eu-west-amsterdam-01',
      expectedVersion: 4, owner: 'Owner', purpose: 'Purpose',
    })
    const approval = await client.approvals.approveRequest('approval-1', { expectedVersion: 0 })
    const cancellation = await client.cancellation.cancelWorkflowRun({
      workflowName: 'deploy-pipeline', runId: 'run-103', expectedRevision: 1, reason: 'operator request',
    })

    expect(workload).toMatchObject({ ok: false, error: { kind: 'PRECONDITION_FAILED', status: 412, expectedVersion: 4, currentVersion: 5 } })
    expect(approval).toMatchObject({ ok: false, error: { kind: 'PRECONDITION_FAILED', status: 409, reasonCode: 'STALE', expectedVersion: 0, currentVersion: 1 } })
    expect(cancellation).toMatchObject({ ok: false, error: { kind: 'PRECONDITION_FAILED', status: 409, reasonCode: 'STALE', expectedRevision: 1, currentRevision: 5 } })
  })

  it('sends the complete five-field governance scope in the query', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => new Response(JSON.stringify(mismatchFixture), { status: 200 }))
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })
    await client.timeline.getSemanticTimeline('run-1', scope)
    const requestedUrl = String(fetcher.mock.calls[0]?.[0])
    for (const [key, value] of Object.entries(scope)) expect(new URL(requestedUrl, 'http://localhost').searchParams.get(key)).toBe(value)
  })

  it('projects unknown nested evidence fields out of timeline and reconstruction data', async () => {
    const contaminatedTimeline = { ...timelineFixture, timeline: { ...timelineFixture.timeline, secretPayload: 'must-not-survive' } }
    const contaminatedReconstruction = { ...reconstructionFixture, reconstruction: { ...reconstructionFixture.reconstruction, secretPayload: 'must-not-survive' } }
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify(contaminatedTimeline), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(contaminatedReconstruction), { status: 200 }))
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })
    const timeline = await client.timeline.getSemanticTimeline('run-1', scope)
    const reconstruction = await client.timeline.getForensicReconstruction('run-1', scope)
    expect(timeline.ok && timeline.data.timeline?.governance).toMatchObject({
      type: 'Snapshot',
      view: { formatVersion: 'governance-read-model.v1' },
    })
    expect(JSON.stringify(reconstruction)).not.toContain('must-not-survive')
    if (reconstruction.ok) {
      expect(reconstruction.data.reconstruction?.timeline.usage).toBeNull()
      expect(reconstruction.data.reconstruction?.limitations).toEqual(reconstructionFixture.reconstruction.limitations)
      expect(reconstruction.data.reconstruction?.status).toBe('UNSUPPORTED')
      expect(reconstruction.data.reconstruction?.attempts).toBe('UNINSTRUMENTED')
      expect(reconstruction.data.reconstruction?.historicalConfiguration).toEqual({ type: 'NotRecorded' })
      expect(reconstruction.data.reconstruction?.governance).toEqual({ type: 'NotMaterialized' })
    }
  })

  it('normalizes unauthenticated and denied responses without replacing the server reason', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify({ title: 'Unauthorized' }), { status: 401 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'UNAUTHORIZED', message: 'missing-capability' }), { status: 403 }))
    const transport = createHttpTransport({ fetcher: fetcher as typeof fetch })

    expect(await transport.request('/x')).toMatchObject({ ok: false, error: { kind: 'UNAUTHENTICATED', status: 401 } })
    expect(await transport.request('/x')).toMatchObject({
      ok: false, error: { kind: 'UNAUTHORIZED', status: 403, reasonCode: 'missing-capability', message: 'missing-capability' },
    })
  })

  it('rejects malformed JSON and invalid successful response shapes with their HTTP status', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response('{', { status: 200 }))
      .mockResolvedValueOnce(new Response('{}', { status: 200 }))
      .mockResolvedValueOnce(new Response('{"workloadId":"claims"}', { status: 200 }))
    const client = createControlPlaneClient({ fetcher })
    for (const result of [await client.workloads.listWorkloads(), await client.workloads.listWorkloads(), await client.workloads.getWorkloadAuthoritative(scope)]) {
      expect(result).toMatchObject({ ok: false, error: { kind: 'TRANSPORT_ERROR', status: 200 } })
    }
  })

  it('decodes backend historical configuration forms and nullable coverage', async () => {
    const recorded = { configuration: null, policyVersion: 'p1', workflowDigest: null }
    const body = structuredClone(reconstructionFixture)
    Object.assign(body.reconstruction, { historicalConfiguration: recorded })
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify(body), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'FOUND', workflowRunId: 'run-1', projection: { decisions: [{ rawCoverage: { verifiedRange: null, observedHeadHash: null } }] } }), { status: 200 }))
    const client = createControlPlaneClient({ fetcher })
    const reconstruction = await client.timeline.getForensicReconstruction('run-1', scope)
    expect(reconstruction.ok && reconstruction.data.reconstruction?.historicalConfiguration).toEqual({ type: 'Recorded', ...recorded })
    expect(reconstruction.ok && reconstruction.data.reconstruction?.request.historicalConfiguration).toEqual({ type: 'NotRecorded' })
    const governance = await client.governance.getGovernanceProjection('run-1', scope)
    expect(governance.ok && governance.data.projection?.decisions[0]?.rawCoverage.verifiedRange).toBeNull()
  })

  it('preserves unavailable historical configuration provenance distinctly from not recorded', async () => {
    const body = structuredClone(reconstructionFixture)
    Object.assign(body.reconstruction, { historicalConfiguration: { status: 'UNAVAILABLE' } })
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(new Response(JSON.stringify(body), { status: 200 }))
    const client = createControlPlaneClient({ fetcher })

    const reconstruction = await client.timeline.getForensicReconstruction('run-1', scope)

    expect(reconstruction.ok && reconstruction.data.reconstruction?.historicalConfiguration)
      .toEqual({ type: 'Unavailable' })
  })

  it('preserves UnsupportedFormat vs InvalidStoredProjection in timeline governance sections', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify({
        status: 'FOUND',
        workflowRunId: 'run-1',
        timeline: {
          workflowRunId: 'run-1',
          history: 'EMPTY',
          invocations: [],
          usage: null,
          governance: { type: 'UnsupportedFormat', reason: 'v99' },
          correlation: 'NONE',
          firstAttemptAt: null,
        },
      }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({
        status: 'FOUND',
        workflowRunId: 'run-1',
        timeline: {
          workflowRunId: 'run-1',
          history: 'EMPTY',
          invocations: [],
          usage: null,
          governance: { type: 'InvalidStoredProjection', reason: 'corrupt-json' },
          correlation: 'NONE',
          firstAttemptAt: null,
        },
      }), { status: 200 }))
    const client = createControlPlaneClient({ fetcher })

    const unsupported = await client.timeline.getSemanticTimeline('run-1', scope)
    const invalid = await client.timeline.getSemanticTimeline('run-1', scope)

    expect(unsupported.ok && unsupported.data.timeline?.governance).toEqual({ type: 'UnsupportedFormat', reason: 'v99' })
    expect(invalid.ok && invalid.data.timeline?.governance).toEqual({ type: 'InvalidStoredProjection', reason: 'corrupt-json' })
  })

  it('retains explicit and message-based forbidden reason codes', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'UNAUTHORIZED', message: 'role-not-permitted' }), { status: 403 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'UNAUTHORIZED', reasonCode: 'missing-capability', message: 'Denied' }), { status: 403 }))
    const transport = createHttpTransport({ fetcher })
    expect(await transport.request('/x')).toMatchObject({ error: { reasonCode: 'role-not-permitted' } })
    expect(await transport.request('/x')).toMatchObject({ error: { reasonCode: 'missing-capability' } })
  })

  it.each([
    ['NOT_AVAILABLE', 404, 'NOT_FOUND'],
    ['UNSUPPORTED_FORMAT', 409, 'DOMAIN_CONFLICT'],
    ['INVALID_STORED_PROJECTION', 409, 'DOMAIN_CONFLICT'],
  ] as const)('preserves reconstruction failure %s', async (reasonCode, status, kind) => {
    const fetcher = vi.fn<typeof fetch>(async () => new Response(JSON.stringify({
      status: reasonCode, workflowRunId: 'run-1', reconstruction: null, reasonCode,
    }), { status }))
    const client = createControlPlaneClient({ fetcher })

    expect(await client.timeline.getForensicReconstruction('run-1', scope)).toEqual({
      ok: false, error: { kind, status, reasonCode, message: reasonCode },
    })
  })

  it('rejects successful responses missing the payload required by their status', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'FOUND', workflowRunId: 'run-1' }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'FOUND', workflowRunId: 'run-1' }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'RECONSTRUCTED', workflowRunId: 'run-1' }), { status: 200 }))
    const client = createControlPlaneClient({ fetcher })
    for (const result of [
      await client.governance.getGovernanceProjection('run-1', scope),
      await client.timeline.getSemanticTimeline('run-1', scope),
      await client.timeline.getForensicReconstruction('run-1', scope),
    ]) expect(result).toEqual({ ok: false, error: { kind: 'TRANSPORT_ERROR', status: 200, message: 'response-missing-required-fields' } })
  })

  it('rejects incomplete approval items in pages and single work items', async () => {
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify({ items: [{}], nextCursor: null }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ approvalId: 'approval-1', status: 'PENDING', version: 1 }), { status: 200 }))
    const client = createControlPlaneClient({ fetcher })
    for (const result of [await client.approvals.searchApprovalInbox(), await client.approvals.getApprovalWorkItem('approval-1')]) {
      expect(result).toEqual({ ok: false, error: { kind: 'TRANSPORT_ERROR', status: 200, message: 'response-missing-required-fields' } })
    }
  })

  it('propagates caller cancellation to the request', async () => {
    let signal: AbortSignal | undefined
    let resolveRequest!: (response: Response) => void
    const fetcher = vi.fn<typeof fetch>((_url, init) => {
      signal = init?.signal as AbortSignal
      return new Promise(resolve => { resolveRequest = resolve })
    })
    const controller = new AbortController()
    const client = createControlPlaneClient({ baseUrl: '/api', fetcher })
    const pending = client.workloads.listWorkloads(controller.signal)
    controller.abort()
    expect(signal?.aborted).toBe(true)
    resolveRequest(new Response('[]', { status: 200 }))
    expect((await pending).ok).toBe(false)
  })

  it('keeps approval fixtures free of protected continuation and tool payload fields', () => {
    const body = JSON.stringify(approvalFixture)
    for (const forbidden of ['resumeToken', 'approvalTokenDigest', 'argumentsDigest', 'replayEnvelope']) {
      expect(body).not.toContain(forbidden)
    }
  })

  it('projects approval responses through a runtime allowlist', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => new Response(JSON.stringify({ items: [{ ...approvalFixture.items[0], resumeToken: 'secret' }], nextCursor: null }), { status: 200 }))
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })
    const result = await client.approvals.searchApprovalInbox()
    expect(result.ok).toBe(true)
    if (result.ok) expect(JSON.stringify(result.data)).not.toContain('resumeToken')
  })

  it('rejects nested data masquerading as workload metadata', async () => {
    const fetcher = vi.fn<typeof fetch>(async () =>
      Response.json([{ ...workloadFixture, owner: { secret: 'private-canary' } }]),
    )
    const result = await createControlPlaneClient({ fetcher: fetcher as typeof fetch }).workloads.listWorkloads()
    expect(result).toEqual({
      ok: false,
      error: { kind: 'TRANSPORT_ERROR', status: 200, message: 'response-has-invalid-workload-fields' },
    })
    expect(JSON.stringify(result)).not.toContain('private-canary')
  })

  it.each([
    { label: 'invalid lifecycle', patch: { lifecycle: 'UNKNOWN' } },
    { label: 'zero stateVersion', patch: { stateVersion: 0 } },
    { label: 'negative stateVersion', patch: { stateVersion: -1 } },
    { label: 'fractional stateVersion', patch: { stateVersion: 1.5 } },
    { label: 'string stateVersion', patch: { stateVersion: '1' } },
    { label: 'unsafe integer stateVersion', patch: { stateVersion: Number.MAX_SAFE_INTEGER + 1 } },
    { label: 'invalid consistency', patch: { consistency: 'STALE' } },
  ])('rejects workload payloads with $label', async ({ patch }) => {
    const fetcher = vi.fn<typeof fetch>(async () =>
      Response.json({ ...workloadFixture, ...patch }),
    )
    const result = await createControlPlaneClient({ fetcher: fetcher as typeof fetch }).workloads.getWorkloadAuthoritative({
      workloadId: 'claims', environmentId: 'production', deploymentId: 'eu-west-amsterdam-01',
    })
    expect(result).toEqual({
      ok: false,
      error: { kind: 'TRANSPORT_ERROR', status: 200, message: 'response-has-invalid-workload-fields' },
    })
  })

  it.each([
    { lifecycle: 'SUSPENDED' as const, consistency: 'PROJECTION' as const },
    { lifecycle: 'RETIRED' as const, consistency: 'AUTHORITATIVE' as const },
  ])('decodes valid $lifecycle / $consistency workload states', async ({ lifecycle, consistency }) => {
    const fetcher = vi.fn<typeof fetch>(async () =>
      Response.json({ ...workloadFixture, lifecycle, consistency }),
    )
    const result = await createControlPlaneClient({ fetcher: fetcher as typeof fetch }).workloads.getWorkloadAuthoritative({
      workloadId: 'claims', environmentId: 'production', deploymentId: 'eu-west-amsterdam-01',
    })
    expect(result).toMatchObject({ ok: true, data: { lifecycle, consistency } })
  })

  it('encodes special characters in workload path segments', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => Response.json(workloadFixture))
    await createControlPlaneClient({ fetcher: fetcher as typeof fetch }).workloads.getWorkloadAuthoritative({
      workloadId: 'team/claims', environmentId: 'prod?1', deploymentId: 'eu #1',
    })
    expect(fetcher.mock.calls[0]?.[0]).toBe(
      '/control-plane/workloads/team%2Fclaims/environments/prod%3F1/deployments/eu%20%231',
    )
  })

  it.each([
    { workloadId: '', environmentId: 'prod', deploymentId: 'east' },
    { workloadId: '   ', environmentId: 'prod', deploymentId: 'east' },
    { workloadId: 'claims', environmentId: '.', deploymentId: 'east' },
    { workloadId: 'claims', environmentId: 'prod', deploymentId: '..' },
  ])('fails closed before fetch on invalid workload scope %o', async invalidScope => {
    const fetcher = vi.fn<typeof fetch>()
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })
    const readResult = await client.workloads.getWorkloadAuthoritative(invalidScope)
    const metaResult = await client.workloads.updateWorkloadMetadata({
      ...invalidScope, expectedVersion: 1, owner: 'ops', purpose: 'review',
    })
    const lifecycleResult = await client.workloads.transitionWorkloadLifecycle({
      ...invalidScope, expectedVersion: 1, lifecycle: 'SUSPENDED',
    })
    expect(fetcher).not.toHaveBeenCalled()
    for (const result of [readResult, metaResult, lifecycleResult]) {
      expect(result).toEqual({
        ok: false,
        error: {
          kind: 'BAD_REQUEST',
          status: 400,
          reasonCode: 'invalid-workload-scope',
          message: 'Valid workloadId, environmentId, and deploymentId are required',
        },
      })
    }
  })

  it('normalizes trailing slashes on transport baseUrl', async () => {
    const fetcher = vi.fn<typeof fetch>(async () => Response.json([]))
    const transport = createHttpTransport({ baseUrl: '/', fetcher: fetcher as typeof fetch })
    await transport.request('/control-plane/workloads')
    expect(fetcher.mock.calls[0]?.[0]).toBe('/control-plane/workloads')
  })

  it('strips reasonCode when reasonExposure is WITHHELD or NOT_RECORDED and preserves it when EXPOSED', async () => {
    const body = {
      status: 'FOUND',
      workflowRunId: 'run-1',
      projection: {
        decisions: [
          {
            kind: 'EXECUTION',
            decision: 'ALLOW',
            reasonExposure: 'WITHHELD',
            reasonCode: 'SECRET_POLICY',
            rawCoverage: { verifiedRange: null, observedHeadHash: null },
          },
          {
            kind: 'EXECUTION',
            decision: 'DENY',
            reasonExposure: 'NOT_RECORDED',
            reasonCode: 'UNRECORDED_REASON',
            rawCoverage: { verifiedRange: null, observedHeadHash: null },
          },
          {
            kind: 'EXECUTION',
            decision: 'ALLOW',
            reasonExposure: 'EXPOSED',
            reasonCode: 'ALLOWED_BY_POLICY',
            rawCoverage: { verifiedRange: null, observedHeadHash: null },
          },
        ],
      },
    }
    const fetcher = vi.fn<typeof fetch>(async () => new Response(JSON.stringify(body), { status: 200 }))
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })

    const result = await client.governance.getGovernanceProjection('run-1', scope)

    expect(result.ok).toBe(true)
    if (result.ok) {
      expect(result.data.projection?.decisions).toMatchObject([
        { reasonExposure: 'WITHHELD', reasonCode: null },
        { reasonExposure: 'NOT_RECORDED', reasonCode: null },
        { reasonExposure: 'EXPOSED', reasonCode: 'ALLOWED_BY_POLICY' },
      ])
    }
  })

  it.each(['NotQueried', 'NotConfigured', 'NotMaterialized'] as const)(
    'decodes %s governance section in semantic timeline',
    async sectionType => {
      const fetcher = vi.fn<typeof fetch>(async () => new Response(JSON.stringify({
        status: 'FOUND',
        workflowRunId: 'run-1',
        timeline: {
          workflowRunId: 'run-1',
          history: 'EMPTY',
          invocations: [],
          usage: null,
          governance: { type: sectionType },
          correlation: 'NONE',
          firstAttemptAt: null,
        },
      }), { status: 200 }))
      const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })

      const result = await client.timeline.getSemanticTimeline('run-1', scope)

      expect(result.ok).toBe(true)
      if (result.ok) {
        expect(result.data.timeline?.governance).toEqual({ type: sectionType })
      }
    },
  )

  it('rejects invalid decisionKinds and unrecognized governance section types as TRANSPORT_ERROR', async () => {
    const makeTimelineBody = (governance: unknown) => JSON.stringify({
      status: 'FOUND',
      workflowRunId: 'run-1',
      timeline: {
        workflowRunId: 'run-1',
        history: 'EMPTY',
        invocations: [],
        usage: null,
        governance,
        correlation: 'NONE',
        firstAttemptAt: null,
      },
    })
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(makeTimelineBody({
        type: 'Snapshot',
        view: { decisions: [] },
        decisionKinds: ['EXECUTION', 42],
      }), { status: 200 }))
      .mockResolvedValueOnce(new Response(makeTimelineBody({
        type: 'UnrecognizedSection',
      }), { status: 200 }))
    const client = createControlPlaneClient({ fetcher: fetcher as typeof fetch })

    const invalidKinds = await client.timeline.getSemanticTimeline('run-1', scope)
    const unknownType = await client.timeline.getSemanticTimeline('run-1', scope)

    expect(invalidKinds).toEqual({
      ok: false,
      error: { kind: 'TRANSPORT_ERROR', status: 200, message: 'response-has-invalid-decision-kinds' },
    })
    expect(unknownType).toEqual({
      ok: false,
      error: { kind: 'TRANSPORT_ERROR', status: 200, message: 'response-has-invalid-governance-section' },
    })
  })
})
