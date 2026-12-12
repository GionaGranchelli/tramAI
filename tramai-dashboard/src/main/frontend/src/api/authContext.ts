let bearerToken: string | null = null
const listeners = new Set<(token: string | null) => void>()
const deniedPaths = new Set<string>()
const MAX_DENIED_PATHS = 256

/** Keeps the verified operator credential in memory; no browser storage is used. */
export function setBearerToken(token: string | null): void {
  bearerToken = token?.trim() || null
  deniedPaths.clear()
  listeners.forEach(listener => listener(bearerToken))
}

export function getBearerToken(): string | null {
  return bearerToken
}

export function onBearerTokenChange(listener: (token: string | null) => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** Cancel a request when the operator credential changes or its caller aborts. */
export function authenticationRequest(callerSignal?: AbortSignal): {
  readonly signal: AbortSignal
  readonly dispose: () => void
} {
  const controller = new AbortController()
  const abort = () => controller.abort()
  const unsubscribe = onBearerTokenChange(abort)
  callerSignal?.addEventListener('abort', abort, { once: true })
  if (callerSignal?.aborted) abort()
  return {
    signal: controller.signal,
    dispose: () => {
      unsubscribe()
      callerSignal?.removeEventListener('abort', abort)
    },
  }
}

/** Clear view state when a previously usable endpoint begins refusing access. */
export function authenticationAccessDenied(path: string): void {
  const key = path.split('?', 1)[0]!
  if (deniedPaths.has(key)) return
  if (deniedPaths.size >= MAX_DENIED_PATHS) deniedPaths.delete(deniedPaths.values().next().value!)
  deniedPaths.add(key)
  listeners.forEach(listener => listener(bearerToken))
}

/** A successful response permits a later denial of the same endpoint to invalidate state again. */
export function authenticationAccessAllowed(path: string): void {
  deniedPaths.delete(path.split('?', 1)[0]!)
}
