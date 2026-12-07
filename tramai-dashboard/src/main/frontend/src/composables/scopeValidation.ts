export function isValidScopeSegment(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0 && value.trim() !== '.' && value.trim() !== '..'
}

export function safeReasonSuffix(reasonCode: string | undefined): string {
  return typeof reasonCode === 'string' && reasonCode.length > 0 && reasonCode !== 'HTTP_ERROR' && /^[a-z0-9][a-z0-9._-]*$/i.test(reasonCode)
    ? ` (${reasonCode})`
    : ''
}
