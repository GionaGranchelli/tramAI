let bearerToken: string | null = null

/** Keeps the verified operator credential in memory; no browser storage is used. */
export function setBearerToken(token: string | null): void {
  bearerToken = token?.trim() || null
}

export function getBearerToken(): string | null {
  return bearerToken
}
