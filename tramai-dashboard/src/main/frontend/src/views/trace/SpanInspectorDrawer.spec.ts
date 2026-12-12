// @vitest-environment jsdom
import { createApp, h, nextTick } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import SpanInspectorDrawer from './SpanInspectorDrawer.vue'
import type { StudioNodeData } from './buildExecutionGraph'

const llmNode: StudioNodeData = {
  id: 'attempt-inv-1-1',
  kind: 'llm',
  title: 'openai · gpt-4o',
  subtitle: 'Invocation inv-1 · Attempt #1',
  status: 'SUCCEEDED',
  tone: 'llm',
  attempt: {
    invocationId: 'inv-1',
    attempt: 1,
    workflowRunId: 'run-1',
    correlationId: 'corr-1',
    routeIndex: 0,
    providerId: 'openai',
    requestedModel: 'gpt-4o',
    reportedModel: 'gpt-4o',
    startedAt: '2026-12-10T00:00:00Z',
    completedAt: '2026-12-10T00:00:01Z',
    durationMillis: 1000,
    outcome: 'SUCCEEDED',
    failureCategory: null,
    finishReason: 'stop',
    finishReasonReported: true,
    inputTokens: 100,
    outputTokens: 50,
    thinkingTokens: null,
    provenance: 'OBSERVED_IN_PROCESS',
  },
}

describe('SpanInspectorDrawer', () => {
  it('requests a payload only after the operator clicks load', async () => {
    const container = document.createElement('div')
    document.body.append(container)
    const load = vi.fn()
    const app = createApp({ render: () => h(SpanInspectorDrawer, { node: llmNode, payloadStatus: 'IDLE', onLoadPayload: load }) })
    app.mount(container)
    try {
      expect(load).not.toHaveBeenCalled()
      const button = Array.from(container.querySelectorAll('button')).find(b => b.textContent?.includes('Load interaction payload'))
      expect(button).toBeTruthy()
      button!.click()
      await nextTick()
      expect(load).toHaveBeenCalledTimes(1)
    } finally {
      app.unmount()
      container.remove()
    }
  })

  it('renders redacted prompt, messages, output, and tool calls tabs', async () => {
    const container = document.createElement('div')
    document.body.append(container)
    const app = createApp({
      render: () =>
        h(SpanInspectorDrawer, {
          node: llmNode,
          payloadStatus: 'FOUND',
          payload: {
            invocationId: 'inv-1',
            attempt: 1,
            systemPrompt: 'Classify claim with Bearer [REDACTED]',
            inputMessages: [{ role: 'user', content: 'Claim #123' }],
            rawOutput: '{"decision":"APPROVE"}',
            parsedStructuredOutput: '{"decision":"APPROVE"}',
            structuredValidationError: null,
            toolCalls: [
              {
                name: 'lookupClaim',
                argumentsJson: '{"id":"123"}',
                resultJson: '{"amount":420}',
                policyVerdict: 'ALLOW',
              },
            ],
            redacted: true,
          },
        }),
    })
    app.mount(container)

    try {
      expect(container.textContent).toContain('REDACTED')
      expect(container.textContent).toContain('Classify claim with Bearer [REDACTED]')
      expect(container.textContent).toContain('Claim #123')
      expect(container.textContent).toContain('{"decision":"APPROVE"}')

      const toolsTab = Array.from(container.querySelectorAll('button')).find(b => b.textContent?.includes('Tool Calls'))
      expect(toolsTab).toBeTruthy()
      toolsTab!.click()
      await nextTick()

      expect(container.textContent).toContain('lookupClaim')
      expect(container.textContent).toContain('ALLOW')
      expect(container.textContent).toContain('{"amount":420}')
    } finally {
      app.unmount()
      container.remove()
    }
  })

  it('keeps authorization failures distinct from missing payloads', () => {
    const container = document.createElement('div')
    document.body.append(container)
    const app = createApp({ render: () => h(SpanInspectorDrawer, {
      node: llmNode, payload: null, payloadStatus: 'ERROR', payloadError: 'Access denied',
    }) })
    app.mount(container)
    try {
      expect(container.textContent).toContain('Access denied')
      expect(container.textContent).not.toContain('No prompt/completion payload recorded')
    } finally {
      app.unmount()
      container.remove()
    }
  })

  it('shows disabled notice when payload capture is disabled', () => {
    const container = document.createElement('div')
    document.body.append(container)
    const app = createApp({
      render: () =>
        h(SpanInspectorDrawer, {
          node: llmNode,
          payload: null,
          payloadStatus: 'DISABLED',
        }),
    })
    app.mount(container)

    try {
      expect(container.textContent).toContain('Trace payload capture is disabled')
    } finally {
      app.unmount()
      container.remove()
    }
  })
})
