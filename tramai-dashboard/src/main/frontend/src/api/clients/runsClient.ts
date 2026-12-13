import type { ControlPlaneTransport } from '../httpTransport'
import { projectObject, requireFields } from '../safeDecode'
import type { ControlPlaneResult, GovernedRunScope } from '../types/common'
import type {
  LlmInteractionPayload,
  RunExplorerFilter,
  RunExplorerResponse,
  RunExplorerSummary,
  TraceEdge,
  TraceMessage,
  TracePayloadResponse,
  TraceSpan,
  TraceSpanResponse,
  TraceToolCall,
} from '../types/runs'
import { scopeQuery, validGovernedScope } from './governanceClient'

const RUN_SUMMARY_FIELDS = [
  'workflowRunId',
  'workflowName',
  'recoveryState',
  'nextStepIndex',
  'stepExecutions',
  'lastCompletedStepName',
  'savedAtEpochMillis',
  'workloadId',
  'environmentId',
  'deploymentId',
  'configurationId',
  'configurationVersion',
] as const

const SPAN_FIELDS = [
  'spanId',
  'parentSpanId',
  'kind',
  'name',
  'status',
  'startedAt',
  'completedAt',
  'durationMillis',
  'metadata',
] as const

const EDGE_FIELDS = ['fromSpanId', 'toSpanId', 'kind', 'label'] as const

const PAYLOAD_FIELDS = [
  'invocationId',
  'attempt',
  'systemPrompt',
  'inputMessages',
  'rawOutput',
  'parsedStructuredOutput',
  'structuredValidationError',
  'toolCalls',
  'redacted',
] as const

const MESSAGE_FIELDS = ['role', 'content'] as const
const TOOL_CALL_FIELDS = ['name', 'argumentsJson', 'resultJson', 'policyVerdict'] as const

function decodePayload(raw: unknown): LlmInteractionPayload {
  requireFields(raw, ['invocationId', 'attempt'])
  const obj = projectObject(raw, PAYLOAD_FIELDS) as Record<string, unknown>
  const rawMsgs = Array.isArray(obj.inputMessages) ? obj.inputMessages : []
  const rawTools = Array.isArray(obj.toolCalls) ? obj.toolCalls : []
  return {
    invocationId: String(obj.invocationId),
    attempt: Number(obj.attempt),
    systemPrompt: typeof obj.systemPrompt === 'string' ? obj.systemPrompt : null,
    inputMessages: rawMsgs.map(m => {
      requireFields(m, ['role', 'content'])
      return projectObject(m, MESSAGE_FIELDS) as unknown as TraceMessage
    }),
    rawOutput: typeof obj.rawOutput === 'string' ? obj.rawOutput : null,
    parsedStructuredOutput: typeof obj.parsedStructuredOutput === 'string' ? obj.parsedStructuredOutput : null,
    structuredValidationError: typeof obj.structuredValidationError === 'string' ? obj.structuredValidationError : null,
    toolCalls: rawTools.map(t => {
      requireFields(t, ['name', 'argumentsJson'])
      return projectObject(t, TOOL_CALL_FIELDS) as unknown as TraceToolCall
    }),
    redacted: Boolean(obj.redacted),
  }
}

function decodeRunSummary(payload: unknown): RunExplorerSummary {
  requireFields(payload, [
    'workflowRunId',
    'workflowName',
    'recoveryState',
    'nextStepIndex',
    'stepExecutions',
    'savedAtEpochMillis',
  ])
  return projectObject(payload, RUN_SUMMARY_FIELDS) as unknown as RunExplorerSummary
}

function decodeSpan(payload: unknown): TraceSpan {
  requireFields(payload, ['spanId', 'kind', 'name', 'status'])
  return projectObject(payload, SPAN_FIELDS) as unknown as TraceSpan
}

function decodeEdge(payload: unknown): TraceEdge {
  requireFields(payload, ['fromSpanId', 'toSpanId', 'kind'])
  return projectObject(payload, EDGE_FIELDS) as unknown as TraceEdge
}

export interface RunsClient {
  listRuns(filter?: RunExplorerFilter, options?: { signal?: AbortSignal }): Promise<ControlPlaneResult<RunExplorerResponse>>
  getRunSpans(
    workflowRunId: string,
    scope: GovernedRunScope,
    options?: { signal?: AbortSignal },
  ): Promise<ControlPlaneResult<TraceSpanResponse>>
  getAttemptPayload(
    workflowRunId: string,
    invocationId: string,
    attempt: number,
    scope: GovernedRunScope,
    options?: { signal?: AbortSignal },
  ): Promise<ControlPlaneResult<TracePayloadResponse>>
}

export function createRunsClient(transport: ControlPlaneTransport): RunsClient {
  return {
    listRuns(filter = {}, { signal } = {}) {
      const params = new URLSearchParams()
      if (filter.status?.trim()) params.set('status', filter.status.trim())
      if (filter.query?.trim()) params.set('query', filter.query.trim())
      if (filter.limit !== undefined) params.set('limit', String(filter.limit))
      if (filter.offset !== undefined) params.set('offset', String(filter.offset))
      const qs = params.toString()
      const path = qs ? `/tramai/sovereign/runs?${qs}` : '/tramai/sovereign/runs'
      return transport.request<RunExplorerResponse>(path, {
        signal,
        decode: (payload: unknown) => {
          requireFields(payload, ['status', 'runs', 'total'])
          const obj = payload as Record<string, unknown>
          const rawRuns = Array.isArray(obj.runs) ? obj.runs : []
          return {
            status: String(obj.status),
            runs: rawRuns.map(decodeRunSummary),
            total: Number(obj.total),
          }
        },
      })
    },
    getRunSpans(workflowRunId, scope, { signal } = {}) {
      if (!validGovernedScope(workflowRunId, scope)) {
        return Promise.resolve({
          ok: false,
          error: {
            kind: 'BAD_REQUEST',
            status: 400,
            reasonCode: 'invalid-governance-query-scope',
            message: 'Invalid governed run scope.',
          },
        })
      }
      return transport.request<TraceSpanResponse>(
        `/tramai/sovereign/governance/runs/${encodeURIComponent(workflowRunId)}/spans?${scopeQuery(scope)}`,
        {
          signal,
          decode: (payload: unknown) => {
            requireFields(payload, ['status', 'workflowRunId'])
            const obj = payload as Record<string, unknown>
            const rawSpans = Array.isArray(obj.spans) ? obj.spans : []
            const rawEdges = Array.isArray(obj.edges) ? obj.edges : []
            return {
              status: String(obj.status),
              workflowRunId: String(obj.workflowRunId),
              spans: rawSpans.map(decodeSpan),
              edges: rawEdges.map(decodeEdge),
              reasonCode: typeof obj.reasonCode === 'string' ? obj.reasonCode : undefined,
            }
          },
        },
      )
    },
    getAttemptPayload(workflowRunId, invocationId, attempt, scope, { signal } = {}) {
      if (!validGovernedScope(workflowRunId, scope) || !invocationId.trim() || attempt < 0) {
        return Promise.resolve({
          ok: false,
          error: {
            kind: 'BAD_REQUEST',
            status: 400,
            reasonCode: 'invalid-governance-query-scope',
            message: 'Invalid governed run scope.',
          },
        })
      }
      return transport.request<TracePayloadResponse>(
        `/tramai/sovereign/governance/runs/${encodeURIComponent(workflowRunId)}/invocations/${encodeURIComponent(invocationId)}/attempts/${attempt}/payload?${scopeQuery(scope)}`,
        {
          signal,
          decode: (payload: unknown) => {
            requireFields(payload, ['status', 'workflowRunId', 'invocationId', 'attempt'])
            const obj = payload as Record<string, unknown>
            return {
              status: String(obj.status),
              workflowRunId: String(obj.workflowRunId),
              invocationId: String(obj.invocationId),
              attempt: Number(obj.attempt),
              payload: obj.payload !== undefined && obj.payload !== null ? decodePayload(obj.payload) : undefined,
              reasonCode: typeof obj.reasonCode === 'string' ? obj.reasonCode : undefined,
            }
          },
        },
      )
    },
  }
}
