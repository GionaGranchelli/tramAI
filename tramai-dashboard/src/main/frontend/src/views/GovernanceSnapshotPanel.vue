<script setup lang="ts">
import type { GovernanceDecisionFact, GovernanceSection } from '../api'

defineProps<{ governance: GovernanceSection }>()

function formatDecisionReason(decision: GovernanceDecisionFact): string {
  switch (decision.reasonExposure) {
    case 'WITHHELD':
      return 'Withheld'
    case 'NOT_RECORDED':
      return 'Not recorded'
    case 'EXPOSED':
      return decision.reasonCode ?? 'Not reported'
    default:
      return 'Unavailable'
  }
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
        <dt v-if="governance.view.registration.mustNotInfer.length">Registration caveats</dt>
        <dd v-if="governance.view.registration.mustNotInfer.length">{{ governance.view.registration.mustNotInfer.join('; ') }}</dd>
        <dt>Declared run identity</dt>
        <dd>{{ governance.view.declaredRunIdentity.authority }} ({{ governance.view.declaredRunIdentity.freshness }})</dd>
        <dt v-if="governance.view.declaredRunIdentity.mustNotInfer.length">Declared run identity caveats</dt>
        <dd v-if="governance.view.declaredRunIdentity.mustNotInfer.length">{{ governance.view.declaredRunIdentity.mustNotInfer.join('; ') }}</dd>
        <dt>Telemetry authority</dt>
        <dd>{{ governance.view.telemetry.authority }} ({{ governance.view.telemetry.freshness }})</dd>
        <dt v-if="governance.view.telemetry.mustNotInfer.length">Telemetry caveats</dt>
        <dd v-if="governance.view.telemetry.mustNotInfer.length">{{ governance.view.telemetry.mustNotInfer.join('; ') }}</dd>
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

<style scoped>
.panel { background: var(--bg-surface); border: 1px solid var(--border-subtle); padding: 14px 16px; border-radius: 8px; margin-block: 12px; }
h2, h3 { margin: 0 0 8px; font-size: 13.5px; font-weight: 600; color: var(--text-primary); }
h3 { margin-top: 12px; font-size: 12.5px; color: var(--text-secondary); }
.decision-list { list-style: none; padding-left: 0; margin: 0; }
.decision-card { border-top: 1px solid var(--border-subtle); padding-top: 10px; margin-top: 10px; }
.decision-head { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.badge { display: inline-block; padding: 2px 8px; border-radius: 9999px; background: var(--accent-soft); color: var(--accent-hover); font-size: 11px; font-weight: 500; }
dl { display: grid; grid-template-columns: minmax(10rem, 14rem) minmax(0, 1fr); gap: 6px 12px; margin-block: 6px; }
dt { font-size: 12px; color: var(--text-secondary); font-weight: 500; }
dd { margin: 0; font-size: 12px; color: var(--text-primary); font-family: 'JetBrains Mono', monospace; }
</style>
