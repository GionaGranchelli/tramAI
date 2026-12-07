import type { ControlPlaneError } from '../api'
import { safeReasonSuffix } from './scopeValidation'

export function formatControlError(
  error: ControlPlaneError,
  options: {
    readonly action: string
    readonly notFoundMessage: string
    readonly conflictLabel?: string
  },
): string {
  const reasonCode = 'reasonCode' in error ? error.reasonCode : undefined
  const suffix = safeReasonSuffix(reasonCode)

  if (error.status === 401) {
    return 'Sign in through the host application to continue.'
  }
  if (error.status === 403) {
    return `Your account does not have permission to ${options.action}${suffix}.`
  }
  if (error.kind === 'PRECONDITION_FAILED') {
    if (error.reasonCode === 'STALE') {
      if (error.expectedVersion !== undefined || error.currentVersion !== undefined) {
        return `Stale approval version: expected ${error.expectedVersion ?? 'unknown'}, current ${error.currentVersion ?? 'unknown'}. Reloaded latest state.`
      }
      if (error.expectedRevision !== undefined || error.currentRevision !== undefined) {
        return `Stale run revision: expected ${error.expectedRevision ?? 'unknown'}, current ${error.currentRevision ?? 'unknown'}. Refresh revision before retrying.`
      }
    }
    return `Invalid precondition${suffix}.`
  }
  if (error.status === 404) {
    return options.notFoundMessage
  }
  if (error.kind === 'DOMAIN_CONFLICT') {
    return `${options.conflictLabel ?? 'Control request conflicted'}${suffix}.`
  }
  if (error.status === 400) {
    return `Invalid request${suffix}.`
  }
  if (error.status === 501 || error.status === 503) {
    return `Control-plane service is unavailable${suffix}.`
  }
  return `Could not ${options.action}${suffix}.`
}
