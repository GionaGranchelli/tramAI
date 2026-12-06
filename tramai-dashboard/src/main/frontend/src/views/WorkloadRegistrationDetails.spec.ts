import { renderToString } from 'vue/server-renderer'
import { createSSRApp } from 'vue'
import { expect, it } from 'vitest'
import Details from './WorkloadRegistrationDetails.vue'

it('separates authoritative registration from unavailable enforcement evidence', async () => {
  const html = await renderToString(createSSRApp(Details, {
    workload: {
      workloadId: 'ledger', environmentId: 'prod', deploymentId: 'east',
      configurationId: 'config', configurationVersion: '1', owner: 'finance',
      purpose: '<script>unsafe</script>', lifecycle: 'ACTIVE', stateVersion: 2,
      consistency: 'AUTHORITATIVE', configurationFingerprint: 'private-canary',
    },
  }))
  expect(html).toContain('<h2>ledger</h2>')
  expect(html).toContain('<dt>Environment</dt><dd>prod</dd>')
  expect(html).toContain('<dt>Deployment</dt><dd>east</dd>')
  expect(html).toContain('<dt>Configuration</dt><dd>config</dd>')
  expect(html).toContain('<dt>Configuration version</dt><dd>1</dd>')
  expect(html).toContain('<dt>Owner</dt><dd>finance</dd>')
  expect(html).toContain('<dt>Purpose</dt><dd>&lt;script&gt;unsafe&lt;/script&gt;</dd>')
  expect(html).toContain('<dt>Lifecycle</dt><dd>ACTIVE</dd>')
  expect(html).toContain('<dt>Registration state version</dt><dd>2</dd>')
  expect(html).toContain('<dt>Registration read consistency</dt><dd>AUTHORITATIVE</dd>')
  expect(html).toContain('<dt>Governance posture</dt><dd>Unavailable from workload registration</dd>')
  expect(html).toContain('<dt>Runtime and framework</dt><dd>Unavailable from workload registration</dd>')
  expect(html).toContain('<dt>Enforcement provenance</dt><dd>Unavailable from workload registration</dd>')
  expect(html).toContain('<dt>Recent operational state</dt><dd>Unavailable from workload registration</dd>')
  expect(html).not.toContain('private-canary')
})
