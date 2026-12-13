import { authenticationAccessAllowed, authenticationAccessDenied, authenticationRequest, getBearerToken } from './authContext'
import type { ControlPlaneError, ControlPlaneResult } from './types/common'

export type HttpMethod = 'GET' | 'POST' | 'PUT'

export interface RequestOptions {
  readonly method?: HttpMethod
  readonly headers?: Readonly<Record<string, string>>
  readonly body?: unknown
  readonly signal?: AbortSignal
  readonly decode?: (payload: unknown) => unknown
}

export interface ControlPlaneTransport {
  request<T>(path: string, options?: RequestOptions): Promise<ControlPlaneResult<T>>
}

export interface TransportOptions {
  readonly baseUrl?: string
  readonly fetcher?: typeof fetch
  readonly tokenProvider?: () => string | null
}

function configuredBaseUrl(): string {
  return typeof window === 'undefined' ? '' : window.__TRAMAI__?.apiBaseUrl ?? ''
}

export function createHttpTransport(options: TransportOptions = {}): ControlPlaneTransport {
  const baseUrl = (options.baseUrl ?? configuredBaseUrl()).replace(/\/+$/, '')
  const fetcher = options.fetcher ?? fetch
  const tokenProvider = options.tokenProvider ?? getBearerToken

  return {
    async request<T>(path: string, request: RequestOptions = {}): Promise<ControlPlaneResult<T>> {
      const headers = new Headers(request.headers)
      headers.set('Accept', 'application/json')
      if (request.body !== undefined) headers.set('Content-Type', 'application/json')
      const token = tokenProvider()
      if (token) headers.set('Authorization', `Bearer ${token}`)

      const authRequest = authenticationRequest(request.signal)
      try {
        const response = await fetcher(`${baseUrl}${path}`, {
          method: request.method ?? 'GET',
          headers,
          body: request.body === undefined ? undefined : JSON.stringify(request.body),
          signal: authRequest.signal,
        })
        let payload: unknown
        try {
          payload = await readJson(response)
        } catch {
          return { ok: false, error: { kind: 'TRANSPORT_ERROR', status: response.status, message: 'response-was-not-valid-json' } }
        }
        if (authRequest.signal.aborted) throw new DOMException('Request cancelled', 'AbortError')
        if (!response.ok) {
          if (response.status === 401 || response.status === 403) authenticationAccessDenied(path)
          return { ok: false, error: normalizeError(response.status, payload) }
        }
        let data: T
        try {
          data = request.decode ? request.decode(payload) as T : payload as T
        } catch (error) {
          return { ok: false, error: { kind: 'TRANSPORT_ERROR', status: response.status, message: error instanceof Error ? error.message : 'response-has-invalid-shape' } }
        }
        authenticationAccessAllowed(path)
        return {
          ok: true,
          data,
          ...(response.headers.get('ETag') ? { etag: response.headers.get('ETag') as string } : {}),
        }
      } catch (error) {
        return {
          ok: false,
          error: {
            kind: 'TRANSPORT_ERROR',
            status: 0,
            message: error instanceof Error ? error.message : 'network-request-failed',
          },
        }
      } finally {
        authRequest.dispose()
      }
    },
  }
}

async function readJson(response: Response): Promise<unknown> {
  if (response.status === 204) return null
  const text = await response.text()
  if (!text) return null
  return JSON.parse(text) as unknown
}

function normalizeError(status: number, payload: unknown): ControlPlaneError {
  const body = isRecord(payload) ? payload : {}
  const reasonCode = firstString(body, ['reasonCode', 'status', 'type']) ?? 'HTTP_ERROR'
  const message = firstString(body, ['message', 'detail', 'title']) ?? reasonCode
  const expectedVersion = numberField(body, 'expectedVersion')
  const currentVersion = numberField(body, 'currentVersion')
  const expectedRevision = numberField(body, 'expectedRevision')
  const currentRevision = numberField(body, 'currentRevision')

  if (status === 401) return { kind: 'UNAUTHENTICATED', status, message }
  if (status === 403) return { kind: 'UNAUTHORIZED', status, reasonCode: firstString(body, ['reasonCode']) ?? (body.status === 'UNAUTHORIZED' ? firstString(body, ['message', 'detail']) : undefined) ?? reasonCode, message }
  if (status === 404) return { kind: 'NOT_FOUND', status, reasonCode, message }
  if (status === 409 && reasonCode !== 'STALE') {
    return { kind: 'DOMAIN_CONFLICT', status, reasonCode, message }
  }
  if (status === 400 && reasonCode !== 'INVALID_PRECONDITION') {
    return { kind: 'BAD_REQUEST', status, reasonCode, message }
  }
  if ([400, 409, 412, 428].includes(status)) {
    const preconditionReason = status === 428 ? 'PRECONDITION_REQUIRED' :
      reasonCode === 'INVALID_PRECONDITION' ? 'INVALID_PRECONDITION' : 'STALE'
    return {
      kind: 'PRECONDITION_FAILED',
      status: status as 400 | 409 | 412 | 428,
      reasonCode: preconditionReason,
      ...(expectedVersion !== undefined ? { expectedVersion } : {}),
      ...(currentVersion !== undefined ? { currentVersion } : {}),
      ...(expectedRevision !== undefined ? { expectedRevision } : {}),
      ...(currentRevision !== undefined ? { currentRevision } : {}),
      message,
    }
  }
  return { kind: 'TRANSPORT_ERROR', status, message }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function firstString(record: Record<string, unknown>, keys: readonly string[]): string | undefined {
  for (const key of keys) {
    const value = record[key]
    if (typeof value === 'string' && value.length > 0) return value
  }
  return undefined
}

function numberField(record: Record<string, unknown>, key: string): number | undefined {
  const value = record[key]
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined
}
