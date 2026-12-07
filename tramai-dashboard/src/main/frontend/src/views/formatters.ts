export function formatTokenCount(value: number | null): string {
  return value === null ? 'Unavailable' : String(value)
}
