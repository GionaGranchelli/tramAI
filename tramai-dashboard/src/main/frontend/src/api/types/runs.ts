export interface RunExplorerSummary {
  readonly workflowRunId: string
  readonly workflowName: string
  readonly recoveryState: string
  readonly nextStepIndex: number
  readonly stepExecutions: number
  readonly lastCompletedStepName: string | null
  readonly savedAtEpochMillis: number
  readonly workloadId: string | null
  readonly environmentId: string | null
  readonly deploymentId: string | null
  readonly configurationId: string | null
  readonly configurationVersion: string | null
}

export interface RunExplorerResponse {
  readonly status: string
  readonly runs: readonly RunExplorerSummary[]
  readonly total: number
}

export interface RunExplorerFilter {
  readonly status?: string
  readonly query?: string
  readonly limit?: number
  readonly offset?: number
}

export interface TraceSpan {
  readonly spanId: string
  readonly parentSpanId: string | null
  readonly kind: string
  readonly name: string
  readonly status: string
  readonly startedAt: string | null
  readonly completedAt: string | null
  readonly durationMillis: number | null
  readonly metadata: Readonly<Record<string, string>>
}

export interface TraceEdge {
  readonly fromSpanId: string
  readonly toSpanId: string
  readonly kind: string
  readonly label: string | null
}

export interface TraceSpanResponse {
  readonly status: string
  readonly workflowRunId: string
  readonly spans: readonly TraceSpan[]
  readonly edges: readonly TraceEdge[]
  readonly reasonCode?: string
}

export interface TraceMessage {
  readonly role: string
  readonly content: string
}

export interface TraceToolCall {
  readonly name: string
  readonly argumentsJson: string
  readonly resultJson: string | null
  readonly policyVerdict: string | null
}

export interface LlmInteractionPayload {
  readonly invocationId: string
  readonly attempt: number
  readonly systemPrompt: string | null
  readonly inputMessages: readonly TraceMessage[]
  readonly rawOutput: string | null
  readonly parsedStructuredOutput: string | null
  readonly structuredValidationError: string | null
  readonly toolCalls: readonly TraceToolCall[]
  readonly redacted: boolean
}

export interface TracePayloadResponse {
  readonly status: 'FOUND' | 'DISABLED' | 'NOT_RECORDED' | string
  readonly workflowRunId: string
  readonly invocationId: string
  readonly attempt: number
  readonly payload?: LlmInteractionPayload
  readonly reasonCode?: string
}
