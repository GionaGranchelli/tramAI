<script setup lang="ts">
import type { GovernanceDecisionFact, GovernanceSection } from '../api'

defineProps<{ governance: GovernanceSection }>()

function formatDecisionReason(decision: GovernanceDecisionFact): string {
  if (decision.reasonExposure === 'WITHHELD') return 'Withheld'
  if (decision.reasonExposure === 'NOT_RECORDED') return 'Not recorded'
  return decision.reasonCode ?? 'Not reported'
}
</script>

<template>
  <section class="panel" aria-labelledby="governance-title">
    <h2 id="governance-title">Governance &amp; Audit Provenance</h2>
    <p v-if="governance.type === 'NotQueried'" role="status">Governance projection was not queried.</p>
    <p v-else-if="governance.type === 'NotConfigured'" role="status">Governance query service is not configured.</p>
    <p v-else-if="governance.type === 'NotMaterialized'" role="status">Governance projection not materialized for this run.</p>
    <p v-else-if="governance.type === 'UnsupportedFormat'" role="alert">
      Unsupported governance projection format: {{ governance.reason }}
    </p>
    <p v-else-if="governance.type === 'InvalidStoredProjection'" role="alert">
      Invalid stored governance projection: {{ governance.reason }}
    </p>
    <template v-else-if="governance.type === 'Snapshot'">
      <dl>
        <dt>Format version</dt>
        <dd>{{ governance.view.formatVersion }}</dd>
        <dt>Materialized at</dt>
        <dd>{{ governance.view.materializedAt }}</dd>
        <dt>Read consistency</dt>
        <dd>{{ governance.view.provenance.readConsistency }}</dd>
        <dt>Registration / Audit currency</dt>
        <dd>
          Registration: {{ governance.view.currency.registration }} · Audit: {{ governance.view.currency.audit }}
          <span v-if="governance.view.currency.note"> ({{ governance.view.currency.note }})</span>
        </dd>
        <dt>Audit head</dt>
        <dd>
          Position {{ governance.view.provenance.auditHeadPosition }} ·
          Hash {{ governance.view.provenance.auditHeadHash ?? 'Unavailable' }}
        </dd>
        <dt>Registration authority</dt>
        <dd>{{ governance.view.registration.authority }} ({{ governance.view.registration.freshness }})</dd>
        <dt>Telemetry authority</dt>
        <dd>{{ governance.view.telemetry.authority }} ({{ governance.view.telemetry.freshness }})</dd>
      </dl>

      <h3>Governance Decisions</h3>
      <p v-if="governance.view.decisions.length === 0" role="status">No governance decision facts folded.</p>
      <ul v-else class="decision-list">
        <li v-for="(decision, idx) in governance.view.decisions" :key="`${decision.kind}:${idx}`" class="decision-card">
          <div class="decision-head">
            <strong>{{ decision.kind }}</strong>
            <span class="badge">{{ decision.decision ?? 'Unavailable' }}</span>
            <span class="badge">{{ decision.fact.authority }}</span>
            <span class="badge">{{ decision.recordCoverage.completeness }}</span>
          </div>
          <dl>
            <dt>Reason</dt>
            <dd>{{ formatDecisionReason(decision) }} ({{ decision.reasonExposure }})</dd>
            <dt>Freshness</dt>
            <dd>{{ decision.fact.freshness }}</dd>
            <dt>Established</dt>
            <dd>{{ decision.fact.established }}</dd>
            <dt v-if="decision.fact.mustNotInfer.length">Must not infer</dt>
            <dd v-if="decision.fact.mustNotInfer.length">{{ decision.fact.mustNotInfer.join('; ') }}</dd>
            <dt>Record coverage</dt>
            <dd>
              Accounted: {{ decision.recordCoverage.accountedPositions }} ·
              Unrecorded: {{ decision.recordCoverage.unrecordedDecisionPositions.length }} ·
              Unclassified: {{ decision.recordCoverage.unclassifiedPositions.length }}
            </dd>
            <dt>Verified stream range</dt>
            <dd>
              {{
                decision.rawCoverage.verifiedRange
                  ? `${decision.rawCoverage.verifiedRange.firstPosition}..${decision.rawCoverage.verifiedRange.lastPosition} (span ${decision.rawCoverage.verifiedRange.span})`
                  : 'Unavailable'
              }}
            </dd>
          </dl>
        </li>
      </ul>
    </template>
  </section>
</template>
