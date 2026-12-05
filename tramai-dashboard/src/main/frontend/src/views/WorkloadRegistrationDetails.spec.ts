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
  expect(html).toContain('<dt>Registration read consistency</dt><dd>AUTHORITATIVE</dd>')
  expect(html).toContain('<dt>Enforcement provenance</dt><dd>Unavailable from workload registration</dd>')
  expect(html).toContain('&lt;script&gt;unsafe&lt;/script&gt;')
  expect(html).not.toContain('private-canary')
})
