/** Copies only documented response keys into client-owned objects. */
export function projectObject(payload: unknown, fields: readonly string[]): Record<string, unknown> {
  if (!isRecord(payload)) throw new Error('response-has-invalid-object')
  return Object.fromEntries(fields.filter(key => key in payload).map(key => [key, payload[key]]))
}

export function projectArray(payload: unknown, fields: readonly string[]): readonly Record<string, unknown>[] {
  if (!Array.isArray(payload)) throw new Error('response-has-invalid-array')
  return payload.map(item => projectObject(item, fields))
}

export function projectRecord(
  payload: unknown,
  fields: Readonly<Record<string, readonly string[] | ((value: unknown) => unknown)>>,
): Record<string, unknown> {
  const source = projectObject(payload, Object.keys(fields))
  return Object.fromEntries(Object.entries(source).map(([key, value]) => {
    const projection = fields[key]
    if (typeof projection === 'function') return [key, projection(value)]
    if (value === null) return [key, null]
    if (projection.length === 0 && (typeof value !== 'object' || (Array.isArray(value) && value.every(item => item === null || ['string', 'number', 'boolean'].includes(typeof item))))) return [key, value]
    return [key, projectObject(value, projection)]
  }))
}

export function projectArrayRecords(
  payload: unknown,
  fields: Readonly<Record<string, readonly string[] | ((value: unknown) => unknown)>>,
): readonly Record<string, unknown>[] {
  if (!Array.isArray(payload)) throw new Error('response-has-invalid-array')
  return payload.map(item => projectRecord(item, fields))
}

export function projectGovernanceProjection(value: unknown): unknown {
  return projectRecord(value, {
    identity: ['workloadId', 'environmentId', 'deploymentId', 'workflowRunId'],
    formatVersion: [], materializedAt: [],
    provenance: ['registrationVersion', 'auditHeadPosition', 'auditHeadHash', 'classificationRevision', 'readConsistency'],
    currency: ['registration', 'audit', 'note'],
    registration: FACT_SUMMARY_FIELDS,
    declaredRunIdentity: FACT_SUMMARY_FIELDS,
    decisions: (items) => projectArrayRecords(items, DECISION_FACT_FIELDS).map(decision =>
      decision.reasonExposure !== 'EXPOSED' ? { ...decision, reasonCode: null } : decision,
    ),
    telemetry: FACT_SUMMARY_FIELDS,
  })
}

const FACT_SUMMARY_FIELDS = ['authority', 'freshness', 'established', 'mustNotInfer', 'valuePresent', 'observedVersion', 'sourceVersion', 'watermark'] as const
const COVERAGE_FIELDS = ['completeness', 'accountedPositions', 'unrecordedDecisionPositions', 'unclassifiedPositions', 'classificationRevision'] as const
const DECISION_FACT_FIELDS = {
  kind: [], fact: FACT_SUMMARY_FIELDS,
  rawCoverage: (coverage: unknown) => projectRecord(coverage, {
    verifiedRange: ['firstPosition', 'lastPosition', 'span'], observedHeadHash: [],
  }),
  recordCoverage: COVERAGE_FIELDS,
  decision: [], reasonCode: [], boundaryId: [], boundaryStrength: [], duplicatesIgnored: [], staleIgnored: [], reasonExposure: [],
} as const

export function projectTimeline(value: unknown): unknown {
  return projectRecord(value, {
    workflowRunId: [], history: [],
    invocations: (items) => projectArrayRecords(items, {
      invocationId: [], correlationId: [], finalOutcome: [],
      attempts: (attempts) => projectArray(attempts, ['invocationId', 'attempt', 'workflowRunId', 'correlationId', 'routeIndex', 'providerId', 'requestedModel', 'reportedModel', 'startedAt', 'completedAt', 'durationMillis', 'outcome', 'failureCategory', 'finishReason', 'finishReasonReported', 'inputTokens', 'outputTokens', 'thinkingTokens', 'provenance']),
    }),
    usage: ['attemptsCounted', 'duplicatesIgnored', 'attemptsWithoutUsage', 'inputTokens', 'outputTokens', 'thinkingTokens'],
    governance: (section) => projectGovernanceSection(section),
    correlation: [], firstAttemptAt: [],
  })
}

function projectGovernanceSection(value: unknown): unknown {
  const source = projectObject(value, ['type', 'view', 'decisionKinds', 'reason'])
  if (source.view !== undefined) {
    if (!Array.isArray(source.decisionKinds) || !source.decisionKinds.every(kind => typeof kind === 'string')) {
      throw new Error('response-has-invalid-decision-kinds')
    }
    return { type: 'Snapshot', view: projectGovernanceProjection(source.view), decisionKinds: source.decisionKinds }
  }
  if (source.reason !== undefined) {
    const type = source.type === 'UnsupportedFormat' ? 'UnsupportedFormat' : 'InvalidStoredProjection'
    return { type, reason: source.reason }
  }
  if (source.type === 'NotQueried' || source.type === 'NotConfigured' || source.type === 'NotMaterialized') {
    return { type: source.type }
  }
  if (isRecord(value) && Object.keys(value).length === 0) return { type: 'NotMaterialized' }
  throw new Error('response-has-invalid-governance-section')
}

export function projectReconstruction(value: unknown): unknown {
  return projectRecord(value, {
    request: (request: unknown) => {
      const source = projectObject(request, ['timeline', 'historicalConfiguration'])
      const timeline = projectRecord(source.timeline, {
        workflowRunId: [],
        governanceScope: (scope: unknown) => scope === null ? null : projectObject(scope, ['workloadId', 'environmentId', 'deploymentId', 'workflowRunId']),
      })
      return {
        timeline,
        historicalConfiguration: projectHistoricalConfiguration(source.historicalConfiguration),
      }
    },
    timeline: (timeline) => projectTimeline(timeline),
    governance: (governance) => projectGovernanceSection(governance),
    attempts: [],
    historicalConfiguration: (configuration) => projectHistoricalConfiguration(configuration),
    status: [], limitations: [],
  })
}

function projectHistoricalConfiguration(value: unknown): unknown {
  const source = projectObject(value, ['type', 'status', 'configuration', 'policyVersion', 'workflowDigest'])
  if (isRecord(value) && Object.keys(value).length === 0) return { type: 'NotRecorded' }
  if (source.status === 'UNAVAILABLE') return { type: 'Unavailable' }
  if ('status' in source) throw new Error('response-has-invalid-historical-configuration')
  if (!('configuration' in source) || !('policyVersion' in source) || !('workflowDigest' in source) ||
      !(source.configuration === null || (isRecord(source.configuration) && typeof source.configuration.id === 'string' && typeof source.configuration.version === 'string')) ||
      !(source.policyVersion === null || typeof source.policyVersion === 'string') ||
      !(source.workflowDigest === null || typeof source.workflowDigest === 'string')) throw new Error('response-has-invalid-historical-configuration')
  return { type: 'Recorded', ...projectRecord(source, {
    configuration: (configuration) => configuration === null ? null : projectObject(configuration, ['id', 'version']),
    policyVersion: [], workflowDigest: [],
  }) }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

export function requireFields(payload: unknown, fields: readonly string[]): void {
  if (!isRecord(payload) || fields.some(field => !(field in payload) || payload[field] === undefined || payload[field] === null)) {
    throw new Error('response-missing-required-fields')
  }
}
