let bearerToken: string | null = null
const listeners = new Set<(token: string | null) => void>()

/** Keeps the verified operator credential in memory; no browser storage is used. */
export function setBearerToken(token: string | null): void {
  bearerToken = token?.trim() || null
  listeners.forEach(listener => listener(bearerToken))
}

export function getBearerToken(): string | null {
  return bearerToken
}

export function onBearerTokenChange(listener: (token: string | null) => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}
