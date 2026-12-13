import { createApprovalsClient } from './clients/approvalsClient'
import { createCancellationClient } from './clients/cancellationClient'
import { createGovernanceClient } from './clients/governanceClient'
import { createRunsClient } from './clients/runsClient'
import { createTimelineClient } from './clients/timelineClient'
import { createWorkloadsClient } from './clients/workloadsClient'
import { createHttpTransport } from './httpTransport'

export * from './authContext'
export * from './httpTransport'
export * from './types/common'
export * from './types/workload'
export * from './types/governance'
export * from './types/timeline'
export * from './types/reconstruction'
export * from './types/approval'
export * from './types/cancellation'
export * from './types/runs'
export * from './clients/approvalsClient'
export * from './clients/cancellationClient'
export * from './clients/governanceClient'
export * from './clients/runsClient'
export * from './clients/timelineClient'
export * from './clients/workloadsClient'

export function createControlPlaneClient(options: Parameters<typeof createHttpTransport>[0] = {}) {
  const transport = createHttpTransport(options)
  return {
    workloads: createWorkloadsClient(transport),
    governance: createGovernanceClient(transport),
    timeline: createTimelineClient(transport),
    runs: createRunsClient(transport),
    approvals: createApprovalsClient(transport),
    cancellation: createCancellationClient(transport),
  }
}
